package org.koitharu.kotatsu.parsers.exception

import okio.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit

public class TooManyRequestExceptions(
	public val url: String,
	retryAfter: Long,
) : IOException("Too man requests") {

	public val retryAt: Instant? = if (retryAfter > 0 && retryAfter < Long.MAX_VALUE) {
		Instant.now().plusMillis(retryAfter)
	} else {
		null
	}

	private val hasRetryDelay: Boolean = retryAfter > 0 && retryAfter < Long.MAX_VALUE

	// Monotonic deadline keeps getRetryDelay() immune to wall-clock / NTP adjustments
	private val retryDeadlineNanos: Long = if (hasRetryDelay) {
		System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(retryAfter.coerceAtMost(MAX_MONOTONIC_DELAY_MS))
	} else {
		0L
	}

	public fun getRetryDelay(): Long {
		if (!hasRetryDelay) {
			return -1L
		}
		return TimeUnit.NANOSECONDS.toMillis((retryDeadlineNanos - System.nanoTime()).coerceAtLeast(0L))
	}

	override val message: String?
		get() = if (retryAt != null) {
			"${super.message}, retry at $retryAt"
		} else {
			super.message
		}

	private companion object {
		const val MAX_MONOTONIC_DELAY_MS = 365L * 24 * 60 * 60 * 1_000L
	}
}
