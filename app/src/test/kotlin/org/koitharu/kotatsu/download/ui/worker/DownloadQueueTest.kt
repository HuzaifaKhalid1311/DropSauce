package org.koitharu.kotatsu.download.ui.worker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.download.ui.worker.DownloadQueueManager.ActiveSnapshot
import java.util.UUID

class DownloadQueueTest {

	private fun title(mangaId: Long, source: String = "source$mangaId", isPaused: Boolean = false) = QueuedDownload(
		id = UUID.randomUUID(),
		sourceName = source,
		task = DownloadTask(mangaId, isPaused, false, null, null, null, true),
		timestamp = mangaId,
	)

	private fun ActiveSnapshot.next(vararg queue: QueuedDownload) = takeNext(queue.toList()).map { it.task.mangaId }

	@Test
	fun `titles start in queue order until all slots are taken`() {
		val queue = Array(8) { title(it + 1L) }
		assertEquals((1L..DownloadQueueManager.MAX_CONCURRENT_DOWNLOADS).toList(), ActiveSnapshot().next(*queue))
	}

	@Test
	fun `a busy source lets titles from other sources go first`() {
		val started = ActiveSnapshot().next(title(1, "a"), title(2, "a"), title(3, "a"), title(4, "b"))
		assertEquals(listOf(1L, 2L, 4L), started)
	}

	@Test
	fun `paused titles stay in the queue without taking a slot`() {
		assertEquals(listOf(2L, 3L), ActiveSnapshot().next(title(1, "a", isPaused = true), title(2, "a"), title(3, "a")))
	}

	@Test
	fun `the same title never downloads twice at once`() {
		assertEquals(listOf(1L), ActiveSnapshot().next(title(1), title(1)))
		assertEquals(listOf(2L), ActiveSnapshot(activeMangaIds = hashSetOf(1L)).next(title(1), title(2)))
	}

	@Test
	fun `a resumed title goes before new ones`() {
		val snapshot = ActiveSnapshot(activeTotal = DownloadQueueManager.MAX_CONCURRENT_DOWNLOADS - 1)
		assertTrue(snapshot.takeSlot("resumed"))
		assertEquals(emptyList<Long>(), snapshot.next(title(1)))
		assertFalse(snapshot.takeSlot("another"))
	}

	@Test
	fun `paused jobs still count towards the total WorkManager can hold`() {
		val snapshot = ActiveSnapshot(liveWorkCount = DownloadQueueManager.MAX_LIVE_WORKERS - 1)
		assertEquals(listOf(1L), snapshot.next(title(1), title(2)))
	}
}
