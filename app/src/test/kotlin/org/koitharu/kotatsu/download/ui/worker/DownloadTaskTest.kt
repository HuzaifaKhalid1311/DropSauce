package org.koitharu.kotatsu.download.ui.worker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DownloadTaskTest {

	@get:Rule
	val folder = TemporaryFolder()

	private fun task(ids: LongArray?) = DownloadTask(1L, false, false, ids, File("/storage/books"), null, true)

	@Test
	fun longChapterListsSurviveTheTripThroughWorkManager() {
		for (size in listOf(1, 1000, 1001, 5000)) {
			val file = File(folder.root, "ids/$size")
			val expected = task(LongArray(size) { Long.MAX_VALUE - it })
			assertEquals(expected, DownloadTask(expected.toData(file)))
			assertEquals(size > 1000, file.exists())
		}
	}

	@Test
	fun lostChapterListNeverBecomesTheWholeTitle() {
		val file = File(folder.root, "lost")
		val data = task(LongArray(2000) { it.toLong() }).toData(file)
		assertTrue(file.delete())
		assertEquals(0, DownloadTask(data).chaptersIds?.size)
	}

	@Test
	fun wholeTitleStaysWholeTitle() {
		val file = File(folder.root, "none")
		assertEquals(null, DownloadTask(task(null).toData(file)).chaptersIds)
		assertFalse(file.exists())
	}
}
