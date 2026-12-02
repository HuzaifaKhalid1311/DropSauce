package org.koitharu.kotatsu.scrobbling.common.data

import android.os.SystemClock
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.internal.closeQuietly
import okio.IOException
import org.koitharu.kotatsu.core.network.CommonHeaders
import org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import java.net.HttpURLConnection
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.EnumMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.Condition
import java.util.concurrent.locks.ReentrantLock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.concurrent.withLock
import kotlin.math.ceil

internal data class RateBucketConfig(
	val permits: Int,
	val periodMs: Long,
	val minIntervalMs: Long,
	/** Whether the server's `X-RateLimit-Limit` header uses this bucket's [periodMs] window. */
	val limitHeaderUsesBucketPeriod: Boolean = false,
)

internal fun interface RateWaiter {
	fun await(condition: Condition, millis: Long)
}

/**
 * Holds each tracker's bulk-mode [TrackerRateLimiter]. General tracker requests run unthrottled;
 * [org.koitharu.kotatsu.scrobbling.bulk.BulkTrackWorker] enters [withBulkMode] so mass scanning
 * and linking pace every HTTP request safely below the tracker's limits.
 */
@Singleton
class TrackerRateLimitRegistry @Inject constructor() {

	private val limiters = EnumMap<ScrobblerService, TrackerRateLimiter>(ScrobblerService::class.java).apply {
		for (service in ScrobblerService.entries) {
			put(service, TrackerRateLimiter(service))
		}
	}

	internal fun limiter(service: ScrobblerService): TrackerRateLimiter = checkNotNull(limiters[service])

	suspend fun <T> withBulkMode(service: ScrobblerService, block: suspend () -> T): T {
		val limiter = limiter(service)
		limiter.beginBulk()
		return try {
			block()
		} finally {
			limiter.endBulk()
		}
	}
}

/**
 * Per-tracker rate limiter active only while bulk library tracking is running for [service].
 *
 * Keeps bulk traffic comfortably below each tracker's real limit with minimum spacing to avoid
 * burst triggers, watches server `X-RateLimit-*` / `RateLimit-*` headers so we pause before
 * exhausting the quota, and enforces shared cooldowns with escalating backoff when a tracker
 * returns 429.
 */
internal class TrackerRateLimiter(
	private val service: ScrobblerService,
	private val monotonicNow: () -> Long = SystemClock::elapsedRealtime,
	private val wallClockNow: () -> Long = System::currentTimeMillis,
	private val waiter: RateWaiter = RateWaiter { condition, millis ->
		condition.await(millis, TimeUnit.MILLISECONDS)
	},
) {

	private val bulkDepth = AtomicInteger(0)
	private val defaultBucket = BucketState(defaultConfigFor(service))
	private val mangaBakaSearchBucket = if (service == ScrobblerService.MANGABAKA) {
		BucketState(MANGABAKA_SEARCH_CONFIG)
	} else {
		null
	}

	val isBulkActive: Boolean
		get() = bulkDepth.get() > 0

	fun beginBulk() {
		bulkDepth.incrementAndGet()
	}

	fun endBulk() {
		bulkDepth.updateAndGet { (it - 1).coerceAtLeast(0) }
	}

	/**
	 * Waits until a request to [url] is safe to send, then reserves a slot and returns its
	 * acquisition timestamp. Throws [TooManyRequestExceptions] immediately without touching the
	 * network when the tracker is already in a server-enforced 429 lockout or a multi-minute
	 * quota reset pause.
	 */
	fun acquire(url: HttpUrl, requestUrl: String, isCanceled: () -> Boolean): Long {
		val state = bucketFor(url)
		state.lock.withLock {
			while (true) {
				if (isCanceled()) throw IOException("Canceled")
				val now = monotonicNow()
				while (state.timestamps.isNotEmpty() && now - state.timestamps.first() >= state.config.periodMs) {
					state.timestamps.removeFirst()
				}
				val waitUntilRateLimit = state.remainingSince(state.rateLimitedUntil, now)
				if (waitUntilRateLimit > FAST_FAIL_LOCKOUT_THRESHOLD_MS) {
					throw TooManyRequestExceptions(requestUrl, waitUntilRateLimit)
				}
				val waitUntilProactive = state.remainingSince(state.proactivePauseUntil, now)
				if (waitUntilProactive > MAX_BLOCKING_PROACTIVE_WAIT_MS) {
					// Long window reset (e.g. hourly quota): don't tie up Dispatcher threads or drain reserve
					throw TooManyRequestExceptions(requestUrl, waitUntilProactive)
				}
				val waitUntilGap = if (state.lastRequestAt == UNSET) {
					0L
				} else {
					(state.lastRequestAt + state.effectiveMinIntervalMs - now).coerceAtLeast(0L)
				}
				val permits = state.effectivePermits
				val waitUntilWindow = if (state.timestamps.size >= permits) {
					val excessIndex = state.timestamps.size - permits
					(state.timestamps[excessIndex] + state.config.periodMs - now).coerceAtLeast(0L)
				} else {
					0L
				}
				val waitMs = maxOf(waitUntilRateLimit, waitUntilProactive, waitUntilGap, waitUntilWindow)
				if (waitMs <= 0L) {
					state.timestamps.addLast(now)
					state.lastRequestAt = now
					return now
				}
				val sliceMs = minOf(waitMs, CANCEL_POLL_MS)
				try {
					waiter.await(state.condition, sliceMs)
				} catch (e: InterruptedException) {
					Thread.currentThread().interrupt()
					throw IOException("Interrupted while waiting for rate limit", e)
				}
			}
		}
	}

	/** Refunds a reserved slot when a response was served purely from the local HTTP cache. */
	fun refund(url: HttpUrl, acquiredAt: Long) {
		val state = bucketFor(url)
		state.lock.withLock {
			val index = state.timestamps.lastIndexOf(acquiredAt)
			if (index >= 0) {
				state.timestamps.removeAt(index)
				if (state.lastRequestAt == acquiredAt) {
					state.lastRequestAt = state.timestamps.lastOrNull() ?: UNSET
				}
				state.condition.signalAll()
			}
		}
	}

	/**
	 * Feeds response headers from a non-429 network response back into the limiter so we tighten
	 * dynamically if a server lowers its cap and pause proactively before `Remaining` hits zero.
	 */
	fun onResponse(url: HttpUrl, headers: Headers, resetBackoff: Boolean, acquiredAt: Long = UNSET) {
		if (isOAuthUrl(url)) return
		val state = bucketFor(url)
		val serverDateMs = parseHttpDate(headers["Date"])
		val serverNow = serverDateMs ?: wallClockNow()
		val limit = parsePositiveInt(headers["X-RateLimit-Limit"] ?: headers["RateLimit-Limit"])
		val remaining = parseNonNegativeInt(headers["X-RateLimit-Remaining"] ?: headers["RateLimit-Remaining"])
		val resetHeader = headers["X-RateLimit-Reset"] ?: headers["RateLimit-Reset"]
		val reset = parseReset(resetHeader, serverNow, hasServerDate = serverDateMs != null)
		state.lock.withLock {
			// Only reset 429 escalation for responses to requests started after the last 429
			if (resetBackoff && (acquiredAt == UNSET || state.lastRateLimitedAt == UNSET || acquiredAt >= state.lastRateLimitedAt)) {
				state.consecutive429s = 0
			}
			if (limit != null && state.config.limitHeaderUsesBucketPeriod) {
				state.observedServerLimit = limit
			}
			if (remaining != null) {
				val effectiveLimit = limit ?: state.observedServerLimit
				val reserve = if (effectiveLimit != null) {
					(effectiveLimit * RESERVE_PERCENT / 100)
						.coerceIn(MIN_RESERVE, MAX_RESERVE)
						.coerceAtMost(effectiveLimit / 2)
				} else {
					DEFAULT_RESERVE
				}
				if (remaining <= reserve) {
					val pauseMs = when {
						reset != null && reset.delayMs > 0L ->
							(reset.delayMs + SAFETY_BUFFER_MS).coerceAtMost(MAX_LOCKOUT_MS)
						reset != null && reset.delayMs == 0L && reset.isTrustworthyZero && remaining > 0 ->
							SAFETY_BUFFER_MS
						else ->
							(state.config.periodMs / (remaining + 1))
								.coerceIn(MIN_PROACTIVE_WAIT_MS, state.config.periodMs)
					}
					val until = monotonicNow() + pauseMs
					if (state.proactivePauseUntil == UNSET || until > state.proactivePauseUntil) {
						state.proactivePauseUntil = until
					}
					if (pauseMs > MAX_BLOCKING_PROACTIVE_WAIT_MS) {
						state.condition.signalAll()
					}
				}
			}
		}
	}

	/**
	 * Records a 429 (or retryable 503) lockout across active bulk runs, honoring `Retry-After` /
	 * `X-RateLimit-Reset` plus a safety buffer and escalating on repeated hits.
	 */
	fun onRateLimited(url: HttpUrl, headers: Headers, acquiredAt: Long = UNSET): Long {
		val state = bucketFor(url)
		val serverDateMs = parseHttpDate(headers["Date"])
		val serverNow = serverDateMs ?: wallClockNow()
		val limit = parsePositiveInt(headers["X-RateLimit-Limit"] ?: headers["RateLimit-Limit"])
		val serverWaitMs = parseServerWaitMs(headers, serverNow, hasServerDate = serverDateMs != null)
		return state.lock.withLock {
			if (!isOAuthUrl(url) && limit != null && state.config.limitHeaderUsesBucketPeriod) {
				state.observedServerLimit = limit
			}
			val now = monotonicNow()
			// A stale sibling request sent before an already-recorded 429 shouldn't double-escalate
			val isNewHit = acquiredAt == UNSET || state.lastRateLimitedAt == UNSET || acquiredAt >= state.lastRateLimitedAt
			if (isNewHit || state.consecutive429s == 0) {
				state.consecutive429s++
			}
			state.lastRateLimitedAt = now
			val attempt = state.consecutive429s
			val cooldownMs = if (serverWaitMs > 0L) {
				val escalatingFloor = if (attempt <= 1) {
					0L
				} else {
					(BASE_429_BACKOFF_MS * (1L shl (attempt - 2).coerceAtMost(4))).coerceAtMost(MAX_BACKOFF_MS)
				}
				maxOf(serverWaitMs + SAFETY_BUFFER_MS, escalatingFloor).coerceAtMost(MAX_LOCKOUT_MS)
			} else {
				(BASE_429_BACKOFF_MS * (1L shl (attempt - 1).coerceAtMost(4))).coerceAtMost(MAX_BACKOFF_MS)
			}
			val until = now + cooldownMs
			if (state.rateLimitedUntil == UNSET || until > state.rateLimitedUntil) {
				state.rateLimitedUntil = until
			}
			if (state.proactivePauseUntil == UNSET || until > state.proactivePauseUntil) {
				state.proactivePauseUntil = until
			}
			state.condition.signalAll()
			cooldownMs
		}
	}

	/** Stateless retry-delay parsing used on 429s outside bulk mode so general use keeps zero limiter state. */
	fun parseDirectRetryDelayMs(headers: Headers): Long {
		val serverDateMs = parseHttpDate(headers["Date"])
		val serverNow = serverDateMs ?: wallClockNow()
		return parseServerWaitMs(headers, serverNow, hasServerDate = serverDateMs != null)
	}

	private fun parseServerWaitMs(headers: Headers, serverNow: Long, hasServerDate: Boolean): Long {
		val retryAfterMs = parseRetryAfterMs(headers[CommonHeaders.RETRY_AFTER], serverNow)
		val resetDelayMs = parseReset(
			headers["X-RateLimit-Reset"] ?: headers["RateLimit-Reset"],
			serverNow,
			hasServerDate = hasServerDate,
		)?.delayMs
		return when {
			retryAfterMs != null && retryAfterMs > 0L -> retryAfterMs
			resetDelayMs != null && resetDelayMs > 0L -> resetDelayMs
			else -> 0L
		}
	}

	private fun bucketFor(url: HttpUrl): BucketState {
		val searchBucket = mangaBakaSearchBucket
		if (searchBucket != null && url.encodedPath.endsWith("/series/search")) {
			return searchBucket
		}
		return defaultBucket
	}

	private class BucketState(val config: RateBucketConfig) {
		val lock = ReentrantLock(true)
		val condition: Condition = lock.newCondition()
		val timestamps = ArrayDeque<Long>(config.permits)
		var lastRequestAt: Long = UNSET
		var proactivePauseUntil: Long = UNSET
		var rateLimitedUntil: Long = UNSET
		var lastRateLimitedAt: Long = UNSET
		var consecutive429s: Int = 0
		var observedServerLimit: Int? = null

		val effectivePermits: Int
			get() {
				val serverLimit = observedServerLimit ?: return config.permits
				val serverTarget = (serverLimit * SERVER_LIMIT_UTILIZATION_PERCENT / 100).coerceAtLeast(1)
				return minOf(config.permits, serverTarget)
			}

		val effectiveMinIntervalMs: Long
			get() = maxOf(config.minIntervalMs, config.periodMs / effectivePermits)

		fun remainingSince(until: Long, now: Long): Long =
			if (until == UNSET) 0L else (until - now).coerceAtLeast(0L)
	}

	internal data class ParsedReset(
		val delayMs: Long,
		val isTrustworthyZero: Boolean,
	)

	companion object {

		internal const val UNSET = Long.MIN_VALUE
		private const val MINUTE_MS = 60_000L
		private const val CANCEL_POLL_MS = 200L
		private const val FAST_FAIL_LOCKOUT_THRESHOLD_MS = 2_000L
		private const val MAX_BLOCKING_PROACTIVE_WAIT_MS = 65_000L
		private const val SAFETY_BUFFER_MS = 1_500L
		private const val BASE_429_BACKOFF_MS = 30_000L
		private const val MAX_BACKOFF_MS = 300_000L
		private const val MIN_PROACTIVE_WAIT_MS = 5_000L
		private const val MAX_LOCKOUT_MS = 3_600_000L
		private const val SERVER_LIMIT_UTILIZATION_PERCENT = 80
		private const val RESERVE_PERCENT = 15
		private const val MIN_RESERVE = 2
		private const val MAX_RESERVE = 10
		private const val DEFAULT_RESERVE = 3
		private const val EPOCH_SECONDS_THRESHOLD = 1_000_000_000.0
		private const val EPOCH_MILLIS_THRESHOLD = 1_000_000_000_000.0

		// Official MangaBaka docs: Search (/series/search) is 30/min (burst 5)
		private val MANGABAKA_SEARCH_CONFIG = RateBucketConfig(
			permits = 24,
			periodMs = MINUTE_MS,
			minIntervalMs = 2_500L,
		)

		internal fun defaultConfigFor(service: ScrobblerService): RateBucketConfig = when (service) {
			// Degraded cap is 30/min + burst limiter (normal 90/min); 24/min leaves 6/min headroom
			ScrobblerService.ANILIST -> RateBucketConfig(
				permits = 24,
				periodMs = MINUTE_MS,
				minIntervalMs = 2_500L,
				limitHeaderUsesBucketPeriod = true,
			)
			// Official MangaBaka docs: Default (/my/*, /series/{id}) is 180/min (burst 5); stay at 50%
			ScrobblerService.MANGABAKA -> RateBucketConfig(
				permits = 90,
				periodMs = MINUTE_MS,
				minIntervalMs = 670L,
			)
			// Official Shikimori docs: 5 req/s and 90 req/min; 70/min (~1.16/s) leaves 20/min headroom
			ScrobblerService.SHIKIMORI -> RateBucketConfig(
				permits = 70,
				periodMs = MINUTE_MS,
				minIntervalMs = 860L,
			)
			// 60-120/min behind Cloudflare anti-DoS; 45/min avoids bursts and adapts via X-RateLimit-*
			ScrobblerService.COMICK -> RateBucketConfig(
				permits = 45,
				periodMs = MINUTE_MS,
				minIntervalMs = 1_350L,
				limitHeaderUsesBucketPeriod = true,
			)
			// Undocumented strict burst and rolling limits; spaced 40/min avoids temporary bans
			ScrobblerService.MAL -> RateBucketConfig(
				permits = 40,
				periodMs = MINUTE_MS,
				minIntervalMs = 1_500L,
			)
			// Undocumented limits behind CDN; spaced 45/min keeps well clear of throttling
			ScrobblerService.KITSU -> RateBucketConfig(
				permits = 45,
				periodMs = MINUTE_MS,
				minIntervalMs = 1_350L,
			)
		}

		private fun isOAuthUrl(url: HttpUrl): Boolean =
			url.pathSegments.any { it.equals("oauth", ignoreCase = true) || it.equals("oauth2", ignoreCase = true) }

		internal fun parsePositiveInt(value: String?): Int? =
			value?.trim()?.toIntOrNull()?.takeIf { it > 0 }

		internal fun parseNonNegativeInt(value: String?): Int? =
			value?.trim()?.toIntOrNull()?.takeIf { it >= 0 }

		internal fun parseHttpDate(value: String?): Long? {
			if (value.isNullOrBlank()) return null
			return runCatching {
				ZonedDateTime.parse(value.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
			}.getOrNull()
		}

		internal fun parseRetryAfterMs(value: String?, serverNowMs: Long): Long? {
			if (value.isNullOrBlank()) return null
			val trimmed = value.trim()
			trimmed.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }?.let { seconds ->
				return ceil(seconds * 1_000.0).toLong().coerceAtMost(MAX_LOCKOUT_MS)
			}
			val retryAt = parseHttpDate(trimmed) ?: return null
			return (retryAt - serverNowMs).coerceAtLeast(0L).coerceAtMost(MAX_LOCKOUT_MS)
		}

		internal fun parseReset(value: String?, serverNowMs: Long, hasServerDate: Boolean): ParsedReset? {
			if (value.isNullOrBlank()) return null
			val raw = value.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
			val isRelative = raw < EPOCH_SECONDS_THRESHOLD
			val delayMs = when {
				// Unix epoch in milliseconds
				raw >= EPOCH_MILLIS_THRESHOLD -> (ceil(raw).toLong() - serverNowMs).coerceAtLeast(0L)
				// Unix epoch in seconds (e.g., AniList)
				raw >= EPOCH_SECONDS_THRESHOLD -> (ceil(raw * 1_000.0).toLong() - serverNowMs).coerceAtLeast(0L)
				// Relative delta in seconds (e.g., Comick / IETF RateLimit-Reset)
				else -> ceil(raw * 1_000.0).toLong()
			}
			return ParsedReset(
				delayMs = delayMs.coerceAtMost(MAX_LOCKOUT_MS),
				isTrustworthyZero = isRelative || hasServerDate,
			)
		}
	}
}

/**
 * OkHttp interceptor placed inner to each tracker's auth/error interceptor (and outer to
 * [org.koitharu.kotatsu.core.network.CloudFlareInterceptor]).
 *
 * Outside bulk mode, normal tracker requests pass straight through with zero throttling; only 429s
 * (and non-Cloudflare 503 + `Retry-After`) are turned into [TooManyRequestExceptions] before
 * tracker interceptors can swallow them. While bulk tracking is active for this service, every
 * HTTP request is paced and header-monitored through [limiter].
 */
class TrackerRateLimitInterceptor internal constructor(
	private val limiter: TrackerRateLimiter,
) : Interceptor {

	override fun intercept(chain: Interceptor.Chain): Response {
		val request = chain.request()
		val url = request.url
		val isBulk = limiter.isBulkActive
		val acquiredAt = if (isBulk) {
			limiter.acquire(url, url.toString(), chain.call()::isCanceled)
		} else {
			TrackerRateLimiter.UNSET
		}
		val response = chain.proceed(request)
		val networkResponse = response.networkResponse
		if (networkResponse == null) {
			if (isBulk) limiter.refund(url, acquiredAt)
			return response
		}
		// Read raw network headers so a 304 never feeds stale cached quota headers into the limiter
		val networkHeaders = networkResponse.headers
		val isRetryableOverload = response.code == HTTP_TOO_MANY_REQUESTS ||
			(response.code == HttpURLConnection.HTTP_UNAVAILABLE &&
				networkHeaders[CommonHeaders.RETRY_AFTER] != null &&
				networkHeaders[HEADER_CF_MITIGATED] == null)
		if (isRetryableOverload) {
			val cooldownMs = if (isBulk) {
				limiter.onRateLimited(url, networkHeaders, acquiredAt)
			} else {
				limiter.parseDirectRetryDelayMs(networkHeaders)
			}
			response.closeQuietly()
			throw TooManyRequestExceptions(url.toString(), cooldownMs)
		}
		if (isBulk) {
			limiter.onResponse(
				url = url,
				headers = networkHeaders,
				resetBackoff = response.isSuccessful || response.code == HttpURLConnection.HTTP_NOT_FOUND,
				acquiredAt = acquiredAt,
			)
		}
		return response
	}

	private companion object {
		const val HTTP_TOO_MANY_REQUESTS = 429
		const val HEADER_CF_MITIGATED = "cf-mitigated"
	}
}
