package org.koitharu.kotatsu.core.network

import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.koitharu.kotatsu.core.logs.breadcrumb
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ProtocolException
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.UnknownServiceException
import java.security.cert.CertificateException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * Recovers GET/HEAD requests that land on a dead connection.
 *
 * A pooled connection can die without either end hearing about it: a carrier or router forgets an idle TCP
 * flow, the phone moves to another network, a server restarts behind a load balancer. A request written to it
 * goes nowhere, and plain OkHttp makes that worse twice over: the request waits the whole read timeout
 * (60 s here), and an immediate retry rides the same dead HTTP/2 connection, because OkHttp only stops
 * trusting it once a ping it sends on the timeout goes unanswered for a second. A fresh connection would
 * have answered in under a second each time.
 *
 * Per call:
 * - A request that will probably reuse a pooled connection gets [stallTimeoutMs] to start answering instead
 *   of the full read timeout. Healthy connections answer far sooner; if the server was just slow, the retry
 *   below still gets the full timeout.
 * - An attempt that fails before any response headers arrive is retried once when the connection was reused,
 *   when the pool was invalidated meanwhile (network change, sleep), or when it was the shortened timeout that
 *   fired. After an HTTP/2 timeout it first waits for OkHttp's ping verdict, so the retry gets a new
 *   connection if the old one is dead and keeps it if it is merely slow.
 * - A reused connection that died drops the pool's other idle connections, which are likely dead too.
 *
 * Only GET/HEAD without a body are retried; other requests fail as before, but still clear the pool.
 */
class StaleConnectionInterceptor(
	private val watch: ConnectionWatch,
	private val stallTimeoutMs: Int = DEFAULT_STALL_TIMEOUT_MS,
) : Interceptor {

	override fun intercept(chain: Interceptor.Chain): Response {
		val request = chain.request()
		val call = chain.call()
		if (call.tag(AttemptTracker::class) != null) {
			// Another copy of this interceptor further out already owns the call.
			return chain.proceed(request)
		}
		val tracker = call.tag(AttemptTracker::class) { AttemptTracker(watch) }
		call.addEventListener(tracker)
		watch.beforeRequest()

		val replayable = request.isReplayable()
		val readTimeout = chain.readTimeoutMillis()
		val shortened = replayable &&
			(readTimeout == 0 || readTimeout > stallTimeoutMs) &&
			watch.isLikelyReused(request.url)
		val generation = watch.generation
		val startNs = System.nanoTime()
		tracker.startAttempt()
		val failure = try {
			val firstChain = if (shortened) chain.withReadTimeout(stallTimeoutMs, TimeUnit.MILLISECONDS) else chain
			return firstChain.proceed(request)
		} catch (e: IOException) {
			e
		}

		if (call.isCanceled() || tracker.gotResponseHeaders || failure.isPermanent()) {
			throw failure
		}
		val reused = tracker.isReusedConnection
		val timedOut = failure is SocketTimeoutException
		val poolInvalidated = watch.generation != generation
		if (reused) {
			watch.onDeadConnection("${request.url.host} stopped answering on a reused connection")
		}
		if (!replayable || !(reused || poolInvalidated || (shortened && timedOut))) {
			throw failure
		}
		val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs)
		breadcrumb(TAG) {
			val connection = if (reused) "a reused" else "a new"
			"${request.method} ${request.url} got no response on $connection connection after ${elapsedMs}ms ($failure), retrying"
		}
		if (timedOut && reused && tracker.isMultiplexed) {
			// The timed-out stream made OkHttp ping the connection; it is skipped once that ping goes unanswered
			// for a second. Retrying sooner would ride the same dead connection again.
			if (!sleepUnlessCanceled(call, DEGRADED_PING_GRACE_MS)) throw failure
		}
		tracker.startAttempt()
		try {
			return chain.proceed(request)
		} catch (e: IOException) {
			e.addSuppressed(failure)
			throw e
		}
	}

	/** Follows the connection each exchange of a call uses, to tell a reused connection from a new one. */
	private class AttemptTracker(private val watch: ConnectionWatch) : EventListener() {

		@Volatile
		private var connecting = false

		@Volatile
		private var connection: Connection? = null

		@Volatile
		private var isNewConnection = false

		@Volatile
		var gotResponseHeaders = false
			private set

		/** The latest exchange ran on a connection that this call took from the pool. */
		val isReusedConnection: Boolean
			get() = connection != null && !isNewConnection

		val isMultiplexed: Boolean
			get() = when (connection?.protocol()) {
				Protocol.HTTP_2, Protocol.H2_PRIOR_KNOWLEDGE -> true
				else -> false
			}

		fun startAttempt() {
			connecting = false
			connection = null
			isNewConnection = false
			gotResponseHeaders = false
		}

		override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
			connecting = true
		}

		override fun connectionAcquired(call: Call, connection: Connection) {
			// A follow-up (redirect, auth) can move to another connection; judge the latest one.
			this.isNewConnection = connecting
			this.connecting = false
			this.connection = connection
		}

		override fun requestHeadersStart(call: Call) {
			gotResponseHeaders = false
		}

		override fun responseHeadersEnd(call: Call, response: Response) {
			gotResponseHeaders = true
		}

		override fun connectionReleased(call: Call, connection: Connection) {
			watch.onConnectionReleased(connection)
		}
	}

	companion object {

		/** Time a reused connection gets to start answering before it is presumed dead. */
		const val DEFAULT_STALL_TIMEOUT_MS = 20_000

		/** OkHttp's degraded-pong deadline is one second after a stream times out. */
		private const val DEGRADED_PING_GRACE_MS = 1_200L

		private const val TAG = "HTTP"

		private fun Request.isReplayable(): Boolean =
			(method == "GET" || method == "HEAD") && body == null && header("Upgrade") == null

		/** Failures a new connection would not fix. */
		private fun IOException.isPermanent(): Boolean = this is ProtocolException ||
			this is UnknownServiceException ||
			this is SSLPeerUnverifiedException ||
			(this is SSLHandshakeException && cause is CertificateException)

		private fun sleepUnlessCanceled(call: Call, millis: Long): Boolean {
			val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis)
			while (!call.isCanceled()) {
				val left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
				if (left <= 0) return true
				try {
					Thread.sleep(left.coerceAtMost(100L) + 1)
				} catch (_: InterruptedException) {
					Thread.currentThread().interrupt()
					return false
				}
			}
			return false
		}
	}
}
