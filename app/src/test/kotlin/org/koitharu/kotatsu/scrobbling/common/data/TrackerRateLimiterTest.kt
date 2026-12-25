package org.koitharu.kotatsu.scrobbling.common.data

import android.content.SharedPreferences
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.core.exceptions.CloudFlareBlockedException
import org.koitharu.kotatsu.core.exceptions.CloudFlareProtectedException
import org.koitharu.kotatsu.core.network.CloudFlareInterceptor
import org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions
import org.koitharu.kotatsu.scrobbling.anilist.data.AniListInterceptor
import org.koitharu.kotatsu.scrobbling.comick.data.ComickInterceptor
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerManga
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerMangaInfo
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerMangaType
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerUser
import org.koitharu.kotatsu.scrobbling.kitsu.data.KitsuInterceptor
import org.koitharu.kotatsu.scrobbling.mal.data.MALInterceptor
import org.koitharu.kotatsu.scrobbling.mangabaka.data.MangaBakaInterceptor
import org.koitharu.kotatsu.scrobbling.shikimori.data.ShikimoriInterceptor
import javax.inject.Provider

class TrackerRateLimiterTest {

	@Test
	fun `sustained AniList load stays under 30 requests per minute with headroom`() {
		var now = 10_000L
		val limiter = TrackerRateLimiter(
			service = ScrobblerService.ANILIST,
			monotonicNow = { now },
			wallClockNow = { 1_700_000_000_000L + now },
			waiter = { _, ms -> now += ms },
		)
		val url = "https://graphql.anilist.co".toHttpUrl()
		val acquiredTimes = (1..120).map {
			limiter.acquire(url, url.toString()) { false }
		}

		// Every 60-second sliding window must contain at most 24 requests (leaving 6/min headroom below 30)
		for (i in acquiredTimes.indices) {
			val windowStart = acquiredTimes[i]
			val countInWindow = acquiredTimes.count { it in windowStart until (windowStart + 60_000L) }
			assertTrue("Window had $countInWindow requests", countInWindow <= 24)
		}
		// Consecutive requests must be spaced at least 2500ms apart to avoid burst triggers
		for (i in 1 until acquiredTimes.size) {
			assertTrue(acquiredTimes[i] - acquiredTimes[i - 1] >= 2_500L)
		}
	}

	@Test
	fun `sustained Shikimori load stays under 5 rps and 90 rpm with headroom`() {
		var now = 0L
		val limiter = TrackerRateLimiter(
			service = ScrobblerService.SHIKIMORI,
			monotonicNow = { now },
			wallClockNow = { 1_700_000_000_000L + now },
			waiter = { _, ms -> now += ms },
		)
		val url = "https://shikimori.one/api/v2/user_rates".toHttpUrl()
		val acquiredTimes = (1..200).map {
			limiter.acquire(url, url.toString()) { false }
		}

		for (i in acquiredTimes.indices) {
			val start = acquiredTimes[i]
			val inMinute = acquiredTimes.count { it in start until (start + 60_000L) }
			val inSecond = acquiredTimes.count { it in start until (start + 1_000L) }
			assertTrue("Minute window had $inMinute requests", inMinute <= 70)
			assertTrue("Second window had $inSecond requests", inSecond <= 2)
		}
	}

	@Test
	fun `MangaBaka paces search at 24 per minute and library separately at 90 per minute`() {
		var now = 0L
		val limiter = TrackerRateLimiter(
			service = ScrobblerService.MANGABAKA,
			monotonicNow = { now },
			wallClockNow = { 1_700_000_000_000L + now },
			waiter = { _, ms -> now += ms },
		)
		val searchUrl = "https://api.mangabaka.org/v1/series/search?q=naruto".toHttpUrl()
		val libraryUrl = "https://api.mangabaka.org/v1/my/library/1".toHttpUrl()

		val t1 = limiter.acquire(searchUrl, searchUrl.toString()) { false }
		val t2 = limiter.acquire(searchUrl, searchUrl.toString()) { false }
		assertEquals(2_500L, t2 - t1)

		// Library endpoint uses its own higher-budget bucket without blocking behind search
		val lib1 = limiter.acquire(libraryUrl, libraryUrl.toString()) { false }
		assertEquals(t2, lib1)
		val lib2 = limiter.acquire(libraryUrl, libraryUrl.toString()) { false }
		assertEquals(670L, lib2 - lib1)
	}

	@Test
	fun `low X-RateLimit-Remaining without reset header stretches quota across the minute`() {
		var now = 0L
		val limiter = TrackerRateLimiter(
			service = ScrobblerService.ANILIST,
			monotonicNow = { now },
			wallClockNow = { 1_700_000_000_000L + now },
			waiter = { _, ms -> now += ms },
		)
		val url = "https://graphql.anilist.co".toHttpUrl()
		var totalPaused = 0L

		// Simulate another client having drained AniList down to 4 remaining (reserve threshold)
		for (remaining in listOf(4, 3, 2, 1)) {
			val before = now
			val acquiredAt = limiter.acquire(url, url.toString()) { false }
			totalPaused += (now - before)
			limiter.onResponse(
				url = url,
				headers = Headers.headersOf(
					"X-RateLimit-Limit",
					"30",
					"X-RateLimit-Remaining",
					remaining.toString(),
				),
				resetBackoff = true,
				acquiredAt = acquiredAt,
			)
		}
		val beforeFinal = now
		limiter.acquire(url, url.toString()) { false }
		totalPaused += (now - beforeFinal)

		// Stretching 4 -> 3 -> 2 -> 1 must exceed a full 60s window so remaining never hits 0
		assertTrue("Expected > 60s total pause, got $totalPaused ms", totalPaused > 60_000L)
	}

	@Test
	fun `Comick relative X-RateLimit-Reset pauses until refill when remaining hits reserve`() {
		var now = 1_000L
		val limiter = TrackerRateLimiter(
			service = ScrobblerService.COMICK,
			monotonicNow = { now },
			wallClockNow = { 1_700_000_000_000L + now },
			waiter = { _, ms -> now += ms },
		)
		val url = "https://api.comick.dev/integrations/v1/titles".toHttpUrl()

		val acquiredAt = limiter.acquire(url, url.toString()) { false }
		limiter.onResponse(
			url = url,
			headers = Headers.headersOf(
				"X-RateLimit-Limit",
				"120",
				"X-RateLimit-Remaining",
				"10",
				"X-RateLimit-Reset",
				"22.5",
			),
			resetBackoff = true,
			acquiredAt = acquiredAt,
		)
		val next = limiter.acquire(url, url.toString()) { false }
		// 22.5s reset + 1.5s safety buffer
		assertEquals(24_000L, next - 1_000L)
	}

	@Test
	fun `long proactive quota reset fast-fails instead of blocking threads or draining reserve`() {
		var now = 0L
		val limiter = TrackerRateLimiter(
			service = ScrobblerService.COMICK,
			monotonicNow = { now },
			wallClockNow = { 1_700_000_000_000L + now },
			waiter = { _, ms -> now += ms },
		)
		val url = "https://api.comick.dev/integrations/v1/titles".toHttpUrl()

		val acquiredAt = limiter.acquire(url, url.toString()) { false }
		limiter.onResponse(
			url = url,
			headers = Headers.headersOf(
				"X-RateLimit-Limit",
				"120",
				"X-RateLimit-Remaining",
				"2",
				"X-RateLimit-Reset",
				"900",
			),
			resetBackoff = true,
			acquiredAt = acquiredAt,
		)
		val thrown = assertThrows(TooManyRequestExceptions::class.java) {
			limiter.acquire(url, url.toString()) { false }
		}
		assertEquals(0L, now) // did not sleep on calling thread
		assertTrue(thrown.getRetryDelay() in 895_000L..902_000L)
	}

	@Test
	fun `dynamic lower X-RateLimit-Limit tightens AniList but ignores OAuth and non-minute services`() {
		var now = 0L
		val aniList = TrackerRateLimiter(
			service = ScrobblerService.ANILIST,
			monotonicNow = { now },
			wallClockNow = { 1_700_000_000_000L + now },
			waiter = { _, ms -> now += ms },
		)
		val apiUrl = "https://graphql.anilist.co".toHttpUrl()
		val oauthUrl = "https://anilist.co/api/v2/oauth/token".toHttpUrl()

		// OAuth endpoint headers must not poison API bucket limits
		aniList.onResponse(oauthUrl, Headers.headersOf("X-RateLimit-Limit", "5", "X-RateLimit-Remaining", "4"), resetBackoff = true)
		val a1 = aniList.acquire(apiUrl, apiUrl.toString()) { false }
		val a2 = aniList.acquire(apiUrl, apiUrl.toString()) { false }
		assertEquals(2_500L, a2 - a1)

		// Degraded AniList API limit (15/min -> 80% = 12/min -> 5000ms gap) DOES tighten
		aniList.onResponse(apiUrl, Headers.headersOf("X-RateLimit-Limit", "15", "X-RateLimit-Remaining", "14"), resetBackoff = true)
		val a3 = aniList.acquire(apiUrl, apiUrl.toString()) { false }
		assertEquals(5_000L, a3 - a2)

		// Services with undocumented/per-second headers (e.g. Shikimori) must not collapse to 60s division
		var shikiNow = 0L
		val shiki = TrackerRateLimiter(
			service = ScrobblerService.SHIKIMORI,
			monotonicNow = { shikiNow },
			wallClockNow = { 1_700_000_000_000L + shikiNow },
			waiter = { _, ms -> shikiNow += ms },
		)
		val shikiUrl = "https://shikimori.one/api/mangas".toHttpUrl()
		shiki.acquire(shikiUrl, shikiUrl.toString()) { false }
		shiki.onResponse(shikiUrl, Headers.headersOf("X-RateLimit-Limit", "5", "X-RateLimit-Remaining", "4"), resetBackoff = true)
		val s2 = shiki.acquire(shikiUrl, shikiUrl.toString()) { false }
		assertEquals(860L, s2)
	}

	@Test
	fun `429 honors Retry-After with buffer, escalates on consecutive hits, and fast-fails during lockout`() {
		var now = 0L
		val limiter = TrackerRateLimiter(
			service = ScrobblerService.MANGABAKA,
			monotonicNow = { now },
			wallClockNow = { 1_700_000_000_000L + now },
			waiter = { _, ms -> now += ms },
		)
		val url = "https://api.mangabaka.org/v1/series/search?q=test".toHttpUrl()

		val firstCooldown = limiter.onRateLimited(url, Headers.headersOf("Retry-After", "10"), acquiredAt = 0L)
		assertEquals(11_500L, firstCooldown)

		// Stale in-flight response started before the 429 must neither double-escalate nor reset backoff
		val stale429 = limiter.onRateLimited(url, Headers.headersOf("Retry-After", "10"), acquiredAt = -1L)
		assertEquals(11_500L, stale429)
		limiter.onResponse(url, Headers.headersOf(), resetBackoff = true, acquiredAt = -1L)

		// Another caller during the lockout must fail fast without touching the network
		now += 3_000L
		val blocked = assertThrows(TooManyRequestExceptions::class.java) {
			limiter.acquire(url, url.toString()) { false }
		}
		assertTrue(blocked.getRetryDelay() in 7_500L..9_000L)

		// After lockout expires, a fresh second consecutive 429 escalates to at least 30s
		now += 9_000L
		val secondCooldown = limiter.onRateLimited(url, Headers.headersOf("Retry-After", "10"), acquiredAt = now)
		assertEquals(30_000L, secondCooldown)

		// A fresh successful response after the lockout resets escalation back to normal
		now += 30_000L
		limiter.onResponse(url, Headers.headersOf(), resetBackoff = true, acquiredAt = now)
		val afterSuccess = limiter.onRateLimited(url, Headers.headersOf("Retry-After", "10"), acquiredAt = now)
		assertEquals(11_500L, afterSuccess)
	}

	@Test
	fun `429 without headers uses exponential backoff capped at 5 minutes`() {
		var now = 0L
		val limiter = TrackerRateLimiter(
			service = ScrobblerService.MAL,
			monotonicNow = { now },
			wallClockNow = { 1_700_000_000_000L + now },
			waiter = { _, ms -> now += ms },
		)
		val url = "https://api.myanimelist.net/v2/manga".toHttpUrl()
		val empty = Headers.headersOf()

		assertEquals(30_000L, limiter.onRateLimited(url, empty))
		assertEquals(60_000L, limiter.onRateLimited(url, empty))
		assertEquals(120_000L, limiter.onRateLimited(url, empty))
		assertEquals(240_000L, limiter.onRateLimited(url, empty))
		assertEquals(300_000L, limiter.onRateLimited(url, empty))
	}

	@Test
	fun `429 parses Unix epoch seconds, epoch millis, and RFC-1123 Retry-After using server Date`() {
		val serverDate = "Wed, 02 Dec 2026 15:00:00 GMT"
		val retryDate = "Wed, 02 Dec 2026 15:00:35 GMT"
		val serverEpochSec = TrackerRateLimiter.parseHttpDate(serverDate)!! / 1_000L
		// Deliberately skew device wall clock by 10 minutes to verify server Date is used
		val skewedWall = (serverEpochSec + 600L) * 1_000L

		val secLimiter = TrackerRateLimiter(ScrobblerService.ANILIST, { 0L }, { skewedWall })
		val url = "https://graphql.anilist.co".toHttpUrl()
		assertEquals(
			46_500L,
			secLimiter.onRateLimited(url, Headers.headersOf("Date", serverDate, "X-RateLimit-Reset", (serverEpochSec + 45L).toString())),
		)

		val msLimiter = TrackerRateLimiter(ScrobblerService.ANILIST, { 0L }, { skewedWall })
		assertEquals(
			21_500L,
			msLimiter.onRateLimited(url, Headers.headersOf("Date", serverDate, "X-RateLimit-Reset", ((serverEpochSec + 20L) * 1_000L).toString())),
		)

		val httpDateLimiter = TrackerRateLimiter(ScrobblerService.MAL, { 0L }, { skewedWall })
		assertEquals(
			36_500L,
			httpDateLimiter.onRateLimited(url, Headers.headersOf("Date", serverDate, "Retry-After", retryDate)),
		)
	}

	@Test
	fun `cancellation during wait aborts promptly`() {
		var now = 0L
		var canceled = false
		val limiter = TrackerRateLimiter(
			service = ScrobblerService.ANILIST,
			monotonicNow = { now },
			wallClockNow = { 1_700_000_000_000L + now },
			waiter = { _, ms ->
				now += ms
				canceled = true
			},
		)
		val url = "https://graphql.anilist.co".toHttpUrl()
		limiter.acquire(url, url.toString()) { false }
		assertThrows(IOException::class.java) {
			limiter.acquire(url, url.toString()) { canceled }
		}
		assertEquals(200L, now)
	}

	@Test
	fun `general tracker use outside bulk mode is completely unthrottled`() {
		var now = 0L
		val limiter = TrackerRateLimiter(
			service = ScrobblerService.ANILIST,
			monotonicNow = { now },
			wallClockNow = { 1_700_000_000_000L + now },
			waiter = { _, ms -> now += ms },
		)
		val client = OkHttpClient.Builder()
			.addInterceptor(TrackerRateLimitInterceptor(limiter))
			.addInterceptor { chain ->
				val req = chain.request()
				val net = Response.Builder()
					.request(req)
					.protocol(Protocol.HTTP_2)
					.code(200)
					.message("OK")
					.headers(Headers.headersOf("X-RateLimit-Limit", "30", "X-RateLimit-Remaining", "1"))
					.build()
				net.newBuilder()
					.body("{}".toResponseBody("application/json".toMediaType()))
					.networkResponse(net)
					.build()
			}
			.build()
		val req = Request.Builder().url("https://graphql.anilist.co").build()

		// Rapid back-to-back calls outside bulk mode incur zero delay
		repeat(5) {
			client.newCall(req).execute().close()
		}
		assertEquals(0L, now)

		// Entering bulk mode activates pacing; exiting restores zero-delay general use
		limiter.beginBulk()
		client.newCall(req).execute().close()
		client.newCall(req).execute().close()
		assertTrue(now >= 2_500L)
		val afterBulk = now
		limiter.endBulk()
		repeat(3) {
			client.newCall(req).execute().close()
		}
		assertEquals(afterBulk, now)
	}

	@Test
	fun `cached response triggers refund and 304 ignores stale merged headers`() {
		var now = 0L
		val limiter = TrackerRateLimiter(
			service = ScrobblerService.ANILIST,
			monotonicNow = { now },
			wallClockNow = { 1_700_000_000_000L + now },
			waiter = { _, ms -> now += ms },
		).apply { beginBulk() }
		var serveCacheOnly = true
		val client = OkHttpClient.Builder()
			.addInterceptor(TrackerRateLimitInterceptor(limiter))
			.addInterceptor { chain ->
				val req = chain.request()
				if (serveCacheOnly) {
					// Pure local cache hit: networkResponse == null
					Response.Builder()
						.request(req)
						.protocol(Protocol.HTTP_2)
						.code(200)
						.message("OK")
						.body("{}".toResponseBody("application/json".toMediaType()))
						.build()
				} else {
					// Conditional 304: outer response carries stale merged X-RateLimit-Remaining: 0,
					// while fresh networkResponse has no quota headers
					val net304 = Response.Builder()
						.request(req)
						.protocol(Protocol.HTTP_2)
						.code(304)
						.message("Not Modified")
						.build()
					Response.Builder()
						.request(req)
						.protocol(Protocol.HTTP_2)
						.code(200)
						.message("OK")
						.headers(Headers.headersOf("X-RateLimit-Limit", "30", "X-RateLimit-Remaining", "0"))
						.body("{}".toResponseBody("application/json".toMediaType()))
						.networkResponse(net304)
						.build()
				}
			}
			.build()
		val req = Request.Builder().url("https://graphql.anilist.co").build()

		// Pure cache hit refunds slot -> second call runs at t=0 without waiting 2.5s
		client.newCall(req).execute().close()
		serveCacheOnly = false
		client.newCall(req).execute().close()
		assertEquals(0L, now)

		// Next call waits normal 2.5s gap, NOT 60s from the stale merged 304 header
		client.newCall(req).execute().close()
		assertEquals(2_500L, now)
	}

	@Test
	fun `all 6 real tracker interceptor stacks surface 429 and Cloudflare 403 and 503 properly`() {
		val storage = ScrobblerStorage(InMemorySharedPreferences()).apply { accessToken = "tok" }
		val cases: List<Triple<ScrobblerService, Interceptor, String>> = listOf(
			Triple(ScrobblerService.ANILIST, AniListInterceptor(storage), "https://graphql.anilist.co"),
			Triple(ScrobblerService.COMICK, ComickInterceptor(storage), "https://api.comick.dev/integrations/v1/titles"),
			Triple(ScrobblerService.KITSU, KitsuInterceptor(storage), "https://kitsu.app/api/edge/manga"),
			Triple(ScrobblerService.MAL, MALInterceptor(storage), "https://api.myanimelist.net/v2/manga"),
			Triple(ScrobblerService.MANGABAKA, MangaBakaInterceptor(storage), "https://api.mangabaka.org/v1/series/search"),
			Triple(ScrobblerService.SHIKIMORI, ShikimoriInterceptor(storage), "https://shikimori.one/api/mangas"),
		)

		for ((service, trackerInterceptor, url) in cases) {
			var now = 0L
			val limiter = TrackerRateLimiter(
				service = service,
				monotonicNow = { now },
				wallClockNow = { 1_700_000_000_000L + now },
				waiter = { _, ms -> now += ms },
			).apply { beginBulk() }
			var nextCode = 429
			var nextHeaders = Headers.headersOf("Retry-After", "15")
			var nextBody = "<html><title>Rate limited</title></html>"
			var nextContentType = "text/html"

			// Exact ScrobblingModule order: tracker interceptor -> TrackerRateLimitInterceptor -> CloudFlareInterceptor
			val client = OkHttpClient.Builder()
				.addInterceptor(trackerInterceptor)
				.addInterceptor(TrackerRateLimitInterceptor(limiter))
				.addInterceptor(CloudFlareInterceptor())
				.addInterceptor { chain ->
					val req = chain.request()
					val net = Response.Builder()
						.request(req)
						.protocol(Protocol.HTTP_2)
						.code(nextCode)
						.message("Status $nextCode")
						.headers(nextHeaders)
						.build()
					net.newBuilder()
						.body(nextBody.toResponseBody(nextContentType.toMediaType()))
						.networkResponse(net)
						.build()
				}
				.build()
			val request = Request.Builder().url(url).build()

			// 1. HTML or JSON 429 must ALWAYS throw TooManyRequestExceptions on every tracker
			val tooMany = assertThrows("$service swallowed 429", TooManyRequestExceptions::class.java) {
				client.newCall(request).execute()
			}
			assertTrue("$service bad delay: ${tooMany.getRetryDelay()}", tooMany.getRetryDelay() in 15_500L..17_000L)

			// 2. Cloudflare 503 JS challenge (even with Retry-After and no cf-mitigated) must throw CloudFlareProtectedException
			now += 20_000L
			nextCode = 503
			nextHeaders = Headers.headersOf("Retry-After", "10")
			nextBody = "<html><head><title>Just a moment...</title></head><body>Verify you are human</body></html>"
			nextContentType = "text/html"
			assertThrows("$service swallowed CF 503", CloudFlareProtectedException::class.java) {
				client.newCall(request).execute()
			}

			// 3. Cloudflare 403 block must throw CloudFlareBlockedException
			now += 5_000L
			nextCode = 403
			nextHeaders = Headers.headersOf()
			nextBody = "<html><body><h2 data-translate=\"blocked_why_headline\">Sorry, you have been blocked</h2></body></html>"
			nextContentType = "text/html"
			assertThrows("$service swallowed CF 403", CloudFlareBlockedException::class.java) {
				client.newCall(request).execute()
			}

			// 4. Non-Cloudflare 503 with Retry-After must throw TooManyRequestExceptions
			now += 5_000L
			nextCode = 503
			nextHeaders = Headers.headersOf("Retry-After", "12")
			nextBody = """{"error":"temporarily overloaded"}"""
			nextContentType = "application/json"
			assertThrows("$service missed 503 Retry-After", TooManyRequestExceptions::class.java) {
				client.newCall(request).execute()
			}
		}
	}

	@Test
	fun `ScrobblerAuthenticator caps refresh to once per chain, tolerates 301, and propagates 429`() {
		val storage = ScrobblerStorage(InMemorySharedPreferences()).apply { accessToken = "old" }
		var authorizeCalls = 0
		var throw429OnRefresh = false
		val repo = object : StubScrobblerRepository() {
			override suspend fun authorize(code: String?) {
				authorizeCalls++
				if (throw429OnRefresh) throw TooManyRequestExceptions("https://example.com/oauth/token", 30_000L)
				storage.accessToken = "new-$authorizeCalls"
			}
		}
		val auth = object : ScrobblerAuthenticator(storage, Provider { repo }) {}
		val req = Request.Builder().url("https://shikimori.io/api/mangas").header("Authorization", "Bearer old").build()

		// 301 redirect followed by 401 MUST still refresh once
		val redirect301 = Response.Builder().request(req).protocol(Protocol.HTTP_2).code(301).message("Moved").build()
		val first401 = Response.Builder().request(req).protocol(Protocol.HTTP_2).code(401).message("Unauthorized").priorResponse(redirect301).build()
		val retried = auth.authenticate(null, first401)
		assertNotNull(retried)
		assertEquals("Bearer new-1", retried!!.header("Authorization"))
		assertEquals(1, authorizeCalls)

		// Second 401 in the same chain MUST stop instead of looping 20x
		val second401 = Response.Builder().request(retried).protocol(Protocol.HTTP_2).code(401).message("Unauthorized").priorResponse(first401).build()
		assertNull(auth.authenticate(null, second401))
		assertEquals(1, authorizeCalls)

		// 429 on token refresh MUST propagate TooManyRequestExceptions rather than returning null
		storage.accessToken = "expired"
		throw429OnRefresh = true
		val expiredReq = Request.Builder().url("https://api.comick.dev/integrations/v1/titles").header("Authorization", "Bearer expired").build()
		val expired401 = Response.Builder().request(expiredReq).protocol(Protocol.HTTP_2).code(401).message("Unauthorized").build()
		assertThrows(TooManyRequestExceptions::class.java) {
			auth.authenticate(null, expired401)
		}
	}

	private open class StubScrobblerRepository : ScrobblerRepository {
		override val oauthUrl: String = ""
		override val isAuthorized: Boolean = true
		override val cachedUser: ScrobblerUser? = null
		override suspend fun authorize(code: String?) = Unit
		override suspend fun loadUser(): ScrobblerUser = error("unused")
		override fun logout() = Unit
		override suspend fun unregister(mangaId: Long) = Unit
		override suspend fun deleteRate(entity: ScrobblingEntity) = Unit
		override suspend fun findManga(query: String, offset: Int, type: ScrobblerMangaType): List<ScrobblerManga> = emptyList()
		override suspend fun getMangaInfo(id: Long): ScrobblerMangaInfo = error("unused")
		override suspend fun createRate(mangaId: Long, scrobblerMangaId: Long): Boolean = false
		override suspend fun refreshRate(entity: ScrobblingEntity): ScrobblingEntity = error("unused")
		override suspend fun updateRate(rateId: Int, mangaId: Long, chapter: Int) = Unit
		override suspend fun updateRate(rateId: Int, mangaId: Long, rating: Float, status: String?, comment: String?, setStartDate: Boolean, chapter: Int?) = Unit
	}

	private class InMemorySharedPreferences : SharedPreferences {
		private val map = LinkedHashMap<String, Any?>()
		override fun getAll(): MutableMap<String, *> = LinkedHashMap(map)
		override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
		@Suppress("UNCHECKED_CAST")
		override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = map[key] as? MutableSet<String> ?: defValues
		override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
		override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
		override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
		override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
		override fun contains(key: String?): Boolean = map.containsKey(key)
		override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
		override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
		override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
			private val staged = LinkedHashMap<String, Any?>()
			private var clear = false
			override fun putString(key: String?, value: String?) = apply { if (key != null) staged[key] = value }
			override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) staged[key] = values }
			override fun putInt(key: String?, value: Int) = apply { if (key != null) staged[key] = value }
			override fun putLong(key: String?, value: Long) = apply { if (key != null) staged[key] = value }
			override fun putFloat(key: String?, value: Float) = apply { if (key != null) staged[key] = value }
			override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) staged[key] = value }
			override fun remove(key: String?) = apply { if (key != null) staged[key] = null }
			override fun clear() = apply { clear = true }
			override fun commit(): Boolean {
				apply()
				return true
			}
			override fun apply() {
				if (clear) map.clear()
				for ((k, v) in staged) {
					if (v == null) map.remove(k) else map[k] = v
				}
			}
		}
	}
}
