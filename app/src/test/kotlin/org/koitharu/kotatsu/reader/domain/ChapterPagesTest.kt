package org.koitharu.kotatsu.reader.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.core.model.UnknownMangaSource
import org.koitharu.kotatsu.reader.ui.pager.ReaderPage
import kotlin.random.Random

class ChapterPagesTest {

	@Test
	fun getChaptersSize() {
		val pages = ChapterPages()
		pages.addFirst(1L, List(12) { page(1L) })
		pages.addFirst(2L, List(17) { page(2L) })
		assertEquals(2, pages.chaptersSize)
	}

	@Test
	fun removeFirst() {
		val pages = ChapterPages()
		pages.addLast(1L, List(12) { page(1L) })
		pages.addLast(2L, List(17) { page(2L) })
		pages.addLast(4L, List(2) { page(4L) })
		pages.removeFirst()
		assertEquals(2, pages.chaptersSize)
		assertEquals(17 + 2, pages.size)
	}

	@Test
	fun removeFirst_singleChapter() {
		val pages = ChapterPages()
		pages.addLast(1L, List(5) { page(1L) })
		pages.removeFirst()
		assertEquals(0, pages.chaptersSize)
		assertEquals(0, pages.size)
		// Removing when already empty should not throw
		pages.removeFirst()
		assertEquals(0, pages.chaptersSize)
	}

	@Test
	fun removeLast() {
		val pages = ChapterPages()
		pages.addLast(1L, List(12) { page(1L) })
		pages.addLast(2L, List(17) { page(2L) })
		pages.addLast(4L, List(2) { page(4L) })
		pages.removeLast()
		assertEquals(2, pages.chaptersSize)
		assertEquals(12 + 17, pages.size)
	}

	@Test
	fun removeLast_singleChapter() {
		val pages = ChapterPages()
		pages.addLast(1L, List(5) { page(1L) })
		pages.removeLast()
		assertEquals(0, pages.chaptersSize)
		assertEquals(0, pages.size)
		// Removing when already empty should not throw
		pages.removeLast()
		assertEquals(0, pages.chaptersSize)
	}

	@Test
	fun clear() {
		val pages = ChapterPages()
		pages.addLast(1L, List(12) { page(1L) })
		pages.addLast(2L, List(17) { page(2L) })
		pages.addLast(4L, List(2) { page(4L) })
		pages.clear()
		assertEquals(0, pages.chaptersSize)
		assertEquals(0, pages.size)
		assertEquals(0, pages.size(1L))
		assertEquals(0, pages.size(2L))
		assertEquals(0, pages.size(4L))
	}

	@Test
	fun subList() {
		val pages = ChapterPages()
		pages.addLast(1L, List(12) { page(1L) })
		pages.addLast(2L, List(17) { page(2L) })
		pages.addFirst(4L, List(2) { page(4L) })
		val subList = pages.subList(2L)
		assertEquals(17, subList.size)
		assertEquals(2L, subList.first().chapterId)
		assertEquals(2L, subList.last().chapterId)
		assertTrue(subList.all { it.chapterId == 2L })
		assertEquals(subList.size, pages.size(2L))
	}

	@Test
	fun trim_keepsNeighbourOfShortChapterBetweenLongChapters() {
		val pages = ChapterPages()
		// Long previous chapter (138) + 1-page current chapter: loading next must not drop prev.
		pages.addLast(45L, List(138) { page(45L) })
		pages.addLast(46L, List(1) { page(46L) })
		pages.trim(fromStart = true, minRemainingPages = 120)
		assertTrue(45L in pages)
		assertTrue(46L in pages)

		pages.addLast(47L, List(138) { page(47L) })
		assertEquals(3, pages.chaptersSize)
		assertEquals(277, pages.size)

		// Symmetrically, starting with [46 (1), 47 (138)] and loading prev must not drop next.
		val reversed = ChapterPages()
		reversed.addLast(46L, List(1) { page(46L) })
		reversed.addLast(47L, List(138) { page(47L) })
		reversed.trim(fromStart = false, minRemainingPages = 120)
		assertTrue(46L in reversed)
		assertTrue(47L in reversed)
	}

	@Test
	fun trim_dropsOldChaptersOnceEnoughPagesRemain() {
		val pages = ChapterPages()
		pages.addLast(45L, List(138) { page(45L) })
		pages.addLast(46L, List(1) { page(46L) })
		pages.addLast(47L, List(138) { page(47L) })

		// Moving past chapter 47 drops 45 and 46 while keeping 47 (138 >= 120).
		pages.trim(fromStart = true, minRemainingPages = 120)
		assertFalse(45L in pages)
		assertFalse(46L in pages)
		assertTrue(47L in pages)
		assertEquals(1, pages.chaptersSize)
		assertEquals(138, pages.size)
	}

	@Test
	fun trim_doesNotDropMultipleConsecutiveShortChaptersPrematurely() {
		val pages = ChapterPages()
		pages.addLast(1L, List(138) { page(1L) })
		pages.addLast(2L, List(1) { page(2L) })
		pages.addLast(3L, List(1) { page(3L) })

		pages.trim(fromStart = true, minRemainingPages = 120)
		assertTrue(1L in pages)
		assertTrue(2L in pages)
		assertTrue(3L in pages)
	}

	@Test
	fun emptyChapter_isRejectedAndDoesNotCorruptTrim() {
		val pages = ChapterPages()
		pages.addLast(1L, List(138) { page(1L) })
		pages.addLast(2L, List(138) { page(2L) })
		assertFalse(pages.addLast(3L, emptyList()))
		assertFalse(pages.addFirst(0L, emptyList()))
		assertFalse(3L in pages)
		assertFalse(0L in pages)
		assertEquals(2, pages.chaptersSize)

		pages.trim(fromStart = false, minRemainingPages = 120)
		assertTrue(1L in pages)
		assertFalse(2L in pages)
		assertEquals(1, pages.chaptersSize)
		assertEquals(138, pages.size)
	}

	private fun page(chapterId: Long) = ReaderPage(
		id = Random.nextLong(),
		url = "http://localhost",
		preview = null,
		chapterId = chapterId,
		index = Random.nextInt(),
		source = UnknownMangaSource,
	)
}
