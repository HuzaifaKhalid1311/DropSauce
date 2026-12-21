package org.koitharu.kotatsu.core.network

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Connection
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Drives real OkHttp HTTP/2 connections through a relay that can silently stop forwarding the connections
 * it already has, the way a carrier forgets an idle TCP flow, while still accepting new ones.
 */
class StaleConnectionInterceptorTest {

	private val server = MockWebServer()
	private lateinit var relay: BlackHoleRelay
	private val watch = FakeWatch()

	@Before
	fun setUp() {
		server.protocols = listOf(Protocol.H2_PRIOR_KNOWLEDGE)
		server.start(InetAddress.getLoopbackAddress(), 0)
		relay = BlackHoleRelay(server.socketAddress)
	}

	@After
	fun tearDown() {
		relay.close()
		server.close()
	}

	@Test
	fun deadReusedConnectionIsRetriedOnANewOne() {
		val client = client()
		server.enqueue(MockResponse(body = "first"))
		server.enqueue(MockResponse(body = "second"))
		assertEquals("first", client.get("/first"))

		relay.blackHoleExistingConnections()
		val started = System.nanoTime()
		assertEquals("second", client.get("/second"))
		val tookMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)

		// 1 s stall timeout + 1.2 s for OkHttp's ping verdict + a new connection, not the 10 s read timeout.
		assertTrue("took ${tookMs}ms", tookMs < 4_000)
		assertEquals(2, relay.acceptedConnections)
		assertEquals(1, watch.deadConnections.get())
	}

	@Test
	fun deadConnectionItDidNotExpectToReuseIsStillRetriedAfterTheFullTimeout() {
		val client = client(readTimeoutMs = 2_000)
		watch.neverLikelyReused = true
		server.enqueue(MockResponse(body = "first"))
		server.enqueue(MockResponse(body = "second"))
		assertEquals("first", client.get("/first"))

		relay.blackHoleExistingConnections()
		assertEquals("second", client.get("/second"))
		assertEquals(2, relay.acceptedConnections)
	}

	/** The behaviour the interceptor exists for: plain OkHttp waits out the timeout, then reuses the corpse. */
	@Test
	fun withoutTheInterceptorAnImmediateRetryRidesTheSameDeadConnection() {
		val client = client(withInterceptor = false, readTimeoutMs = 1_000)
		server.enqueue(MockResponse(body = "first"))
		assertEquals("first", client.get("/first"))

		relay.blackHoleExistingConnections()
		repeat(2) {
			try {
				client.get("/again")
				fail("expected a timeout")
			} catch (_: SocketTimeoutException) {
			}
		}
		assertEquals(1, relay.acceptedConnections)
	}

	@Test
	fun slowServerOnALiveReusedConnectionKeepsTheConnection() {
		val client = client()
		server.enqueue(MockResponse(body = "first"))
		server.enqueue(MockResponse.Builder().body("too slow").headersDelay(1_500, TimeUnit.MILLISECONDS).build())
		server.enqueue(MockResponse(body = "second"))
		assertEquals("first", client.get("/first"))

		assertEquals("second", client.get("/second"))
		// The connection answered OkHttp's ping, so the retry stayed on it.
		assertEquals(1, relay.acceptedConnections)
		assertEquals(3, server.requestCount)
	}

	@Test
	fun shortenedTimeoutOnANewConnectionIsRetriedWithTheFullOne() {
		val client = client()
		watch.forceLikelyReused = true // wrong guess: there is no pooled connection yet
		server.enqueue(MockResponse.Builder().body("too slow").headersDelay(1_500, TimeUnit.MILLISECONDS).build())
		server.enqueue(MockResponse(body = "ok"))

		assertEquals("ok", client.get("/slow"))
		assertEquals(1, relay.acceptedConnections)
		assertEquals(0, watch.deadConnections.get())
	}

	@Test
	fun postIsNotRetriedButStillClearsThePool() {
		val client = client(readTimeoutMs = 1_500)
		server.enqueue(MockResponse(body = "first"))
		assertEquals("first", client.get("/first"))

		relay.blackHoleExistingConnections()
		val post = Request.Builder().url(relay.url("/post")).post("x".toRequestBody()).build()
		try {
			client.newCall(post).execute().close()
			fail("expected a timeout")
		} catch (_: SocketTimeoutException) {
		}
		assertEquals(1, relay.acceptedConnections)
		assertEquals(1, watch.deadConnections.get())
	}

	@Test
	fun errorResponsesAreNotRetried() {
		val client = client()
		server.enqueue(MockResponse(code = 503, body = "busy"))
		client.newCall(Request.Builder().url(relay.url("/busy")).build()).execute().use {
			assertEquals(503, it.code)
		}
		assertEquals(1, server.requestCount)
	}

	private fun client(withInterceptor: Boolean = true, readTimeoutMs: Long = 10_000): OkHttpClient =
		OkHttpClient.Builder()
			.protocols(listOf(Protocol.H2_PRIOR_KNOWLEDGE))
			.readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
			.apply {
				if (withInterceptor) {
					addInterceptor(StaleConnectionInterceptor(watch, stallTimeoutMs = 1_000))
				}
			}
			.build()

	private fun OkHttpClient.get(path: String): String =
		newCall(Request.Builder().url(relay.url(path)).build()).execute().use { it.body.string() }

	private class FakeWatch : ConnectionWatch {

		@Volatile
		var forceLikelyReused = false

		@Volatile
		var neverLikelyReused = false

		val deadConnections = AtomicInteger()

		private val released = ConcurrentHashMap.newKeySet<String>()
		private val generationCounter = AtomicInteger()

		override val generation: Int
			get() = generationCounter.get()

		override fun beforeRequest() = Unit

		override fun isLikelyReused(url: HttpUrl) =
			!neverLikelyReused && (forceLikelyReused || url.port.toString() in released)

		override fun onConnectionReleased(connection: Connection) {
			released += connection.route().address.url.port.toString()
		}

		override fun onDeadConnection(reason: String) {
			deadConnections.incrementAndGet()
			released.clear()
			generationCounter.incrementAndGet()
		}
	}

	/** TCP relay whose existing connections can be made to drop every byte, in both directions, without closing. */
	private class BlackHoleRelay(private val target: InetSocketAddress) : Closeable {

		private val serverSocket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
		private val links = CopyOnWriteArrayList<Link>()
		private val accepted = AtomicInteger()

		val acceptedConnections: Int
			get() = accepted.get()

		init {
			thread(isDaemon = true, name = "relay-accept") {
				while (!serverSocket.isClosed) {
					val client = try {
						serverSocket.accept()
					} catch (_: Exception) {
						break
					}
					accepted.incrementAndGet()
					val link = Link(client, Socket(target.address, target.port))
					links += link
					link.start()
				}
			}
		}

		fun url(path: String): HttpUrl = "http://127.0.0.1:${serverSocket.localPort}$path".toHttpUrl()

		fun blackHoleExistingConnections() = links.forEach { it.blackHoled = true }

		override fun close() {
			serverSocket.close()
			links.forEach { it.close() }
		}

		private class Link(private val client: Socket, private val upstream: Socket) : Closeable {

			@Volatile
			var blackHoled = false

			fun start() {
				pump(client.getInputStream(), upstream.getOutputStream())
				pump(upstream.getInputStream(), client.getOutputStream())
			}

			private fun pump(from: InputStream, to: OutputStream) = thread(isDaemon = true, name = "relay-pump") {
				val buffer = ByteArray(16 * 1024)
				try {
					while (true) {
						val read = from.read(buffer)
						if (read < 0) break
						if (!blackHoled) {
							to.write(buffer, 0, read)
							to.flush()
						}
					}
				} catch (_: Exception) {
				}
				close()
			}

			override fun close() {
				runCatching { client.close() }
				runCatching { upstream.close() }
			}
		}
	}
}
