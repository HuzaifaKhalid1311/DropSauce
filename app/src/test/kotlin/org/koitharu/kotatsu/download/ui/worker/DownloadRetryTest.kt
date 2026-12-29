package org.koitharu.kotatsu.download.ui.worker

import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import okhttp3.Headers
import okio.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.core.exceptions.CloudFlareProtectedException
import org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions

class DownloadRetryTest {

	private val captcha = CloudFlareProtectedException("https://example.org", null, Headers.EMPTY)
	private val pageError = IOException("page is broken")

	private fun rateLimit(delay: Long) = TooManyRequestExceptions("https://example.org", delay)

	@Test
	fun `a failed page is tried again until the attempts run out`() {
		assertEquals(2_000L, DownloadWorker.getRetryDelay(pageError, 2))
		assertEquals(2_000L, DownloadWorker.getRetryDelay(pageError, 1))
		assertNull(DownloadWorker.getRetryDelay(pageError, 0))
	}

	@Test
	fun `a rate limit waits as long as the site asks, up to two hours`() {
		assertTrue(DownloadWorker.getRetryDelay(rateLimit(60_000L), 1)!! in 50_000L..60_000L)
		assertNull(DownloadWorker.getRetryDelay(rateLimit(3 * 3_600_000L), 1))
		assertNull(DownloadWorker.getRetryDelay(rateLimit(0L), 1))
	}

	@Test
	fun `a captcha is never retried on its own`() {
		assertNull(DownloadWorker.getRetryDelay(captcha, 2))
	}

	@Test
	fun `only what stops every chapter waits for the user`() {
		assertTrue(DownloadWorker.isBlockedForAll(captcha, isOnline = true))
		assertTrue(DownloadWorker.isBlockedForAll(rateLimit(0L), isOnline = true))
		assertTrue(DownloadWorker.isBlockedForAll(pageError, isOnline = false))
		assertFalse(DownloadWorker.isBlockedForAll(pageError, isOnline = true))
		assertFalse(DownloadWorker.isBlockedForAll(IllegalStateException(), isOnline = false))
	}

	@Test
	fun `pausing waits for resume, and skipping counts once`() = runTest {
		val handle = PausingHandle()
		handle.pause()
		val waiting = async { handle.awaitResumed() }
		testScheduler.runCurrent()
		assertFalse(waiting.isCompleted)
		handle.skip()
		waiting.await()
		assertTrue(handle.skipCurrentError())
		assertFalse(handle.skipCurrentError())
		assertFalse(handle.skipAllErrors())
		handle.pause()
		handle.resume()
		assertFalse(handle.skipCurrentError())
		handle.skipAll()
		assertTrue(handle.skipAllErrors())
	}
}
