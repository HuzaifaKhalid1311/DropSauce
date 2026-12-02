package org.koitharu.kotatsu.scrobbling.bulk

import kotlinx.coroutines.test.runTest
import okio.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.core.exceptions.CloudFlareBlockedException
import org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions
import org.koitharu.kotatsu.scrobbling.common.domain.ScrobblerAuthRequiredException
import org.koitharu.kotatsu.scrobbling.common.domain.isTrackerStopError
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService

class BulkTrackRetryTest {

	@Test
	fun `retryOnRateLimit waits for server delay and retries until success`() = runTest {
		val waits = mutableListOf<Long>()
		val call = retryOnRateLimit { waits += it }
		var attempts = 0

		call {
			attempts++
			if (attempts == 1) {
				throw TooManyRequestExceptions("https://api.mangabaka.org", 11_500L)
			}
		}

		assertEquals(2, attempts)
		assertEquals(1, waits.size)
		assertTrue("Expected ~11.75s wait, got ${waits[0]}", waits[0] in 11_000L..12_000L)
	}

	@Test
	fun `retryOnRateLimit escalates on repeated short 429s and stops after max retries`() = runTest {
		val waits = mutableListOf<Long>()
		val call = retryOnRateLimit { waits += it }

		val thrown = runCatching {
			call {
				throw TooManyRequestExceptions("https://api.mangabaka.org", 5_000L)
			}
		}.exceptionOrNull()

		assertTrue(thrown is TooManyRequestExceptions)
		assertEquals(6, waits.size)
		// 1st honors ~5s + margin; subsequent hits escalate 30s, 60s, 120s, 240s, 300s
		assertTrue(waits[0] in 4_500L..6_000L)
		assertEquals(30_000L, waits[1])
		assertEquals(60_000L, waits[2])
		assertEquals(120_000L, waits[3])
		assertEquals(240_000L, waits[4])
		assertEquals(300_000L, waits[5])
	}

	@Test
	fun `retryOnRateLimit aborts immediately on multi-hour lockout instead of sleeping`() = runTest {
		val waits = mutableListOf<Long>()
		val call = retryOnRateLimit { waits += it }

		val thrown = runCatching {
			call {
				throw TooManyRequestExceptions("https://graphql.anilist.co", 3_600_000L)
			}
		}.exceptionOrNull()

		assertTrue(thrown is TooManyRequestExceptions)
		assertTrue(waits.isEmpty())
	}

	@Test
	fun `isTrackerStopError detects rate limit, auth, and Cloudflare blocks including wrapped causes`() {
		assertTrue(TooManyRequestExceptions("https://example.com", 10_000L).isTrackerStopError())
		assertTrue(ScrobblerAuthRequiredException(ScrobblerService.ANILIST).isTrackerStopError())
		assertTrue(CloudFlareBlockedException("https://example.com", null).isTrackerStopError())
		assertTrue(IOException("wrapped", TooManyRequestExceptions("https://example.com", 0L)).isTrackerStopError())
		assertFalse(IOException("transient network error").isTrackerStopError())
	}
}
