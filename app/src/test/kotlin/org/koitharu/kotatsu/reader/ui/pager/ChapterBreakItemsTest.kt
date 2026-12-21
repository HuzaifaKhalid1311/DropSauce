package org.koitharu.kotatsu.reader.ui.pager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.core.model.UnknownMangaSource

class ChapterBreakItemsTest {

	private fun page(chapterId: Long, index: Int) = ReaderPage(
		id = chapterId * 100 + index,
		url = "https://example.com/$chapterId/$index",
		preview = null,
		chapterId = chapterId,
		index = index,
		source = UnknownMangaSource,
	)

	@Test
	fun `no chapter breaks inserted when setting is off`() {
		val pages = listOf(page(1, 0), page(1, 1), page(2, 0))
		val items = buildReaderItems(pages, insertChapterBreaks = false)
		assertEquals(3, items.size)
		assertTrue(items.all { it is ReaderItem.Page })
	}

	@Test
	fun `single page LTR inserts full break with finished and next ids in order`() {
		val pages = listOf(page(1, 0), page(1, 1), page(2, 0))
		val items = buildReaderItems(pages, insertChapterBreaks = true)
		assertEquals(4, items.size)
		val brk = items[2] as ReaderItem.ChapterBreak
		assertEquals(1L, brk.finishedChapterId)
		assertEquals(2L, brk.nextChapterId)
		assertEquals(ChapterBreakSlot.FULL, brk.slot)
	}

	@Test
	fun `single page RTL flips finished and next chapter ids for reversed list`() {
		// ReversedReaderFragment passes pages.reversed(): chapter 2 appears before chapter 1.
		val reversedPages = listOf(page(1, 0), page(1, 1), page(2, 0)).reversed()
		val items = buildReaderItems(reversedPages, isReversed = true, insertChapterBreaks = true)
		assertEquals(4, items.size)
		val brk = items[1] as ReaderItem.ChapterBreak
		assertEquals(1L, brk.finishedChapterId)
		assertEquals(2L, brk.nextChapterId)
		assertEquals(ChapterBreakSlot.FULL, brk.slot)
	}

	@Test
	fun `double page LTR pads odd chapter and starts break and next chapter on even spreads`() {
		// Chapter 1 has 3 pages (odd) -> index 0,1 | 2,PADDING | FINISHED,NEXT | ch2_0,ch2_1
		val pages = listOf(page(1, 0), page(1, 1), page(1, 2), page(2, 0), page(2, 1))
		val items = buildReaderItems(pages, isDoublePage = true, insertChapterBreaks = true)
		assertEquals(8, items.size)
		assertEquals(ChapterBreakSlot.PADDING, (items[3] as ReaderItem.ChapterBreak).slot)
		assertEquals(ChapterBreakSlot.FINISHED, (items[4] as ReaderItem.ChapterBreak).slot)
		assertEquals(ChapterBreakSlot.NEXT, (items[5] as ReaderItem.ChapterBreak).slot)
		assertEquals(page(2, 0), (items[6] as ReaderItem.Page).page)
	}

	@Test
	fun `double page RTL puts next on left half and finished on right half of break spread`() {
		val reversedPages = listOf(page(1, 0), page(1, 1), page(2, 0), page(2, 1)).reversed()
		val items = buildReaderItems(reversedPages, isReversed = true, isDoublePage = true, insertChapterBreaks = true)
		assertEquals(6, items.size)
		val left = items[2] as ReaderItem.ChapterBreak
		val right = items[3] as ReaderItem.ChapterBreak
		assertEquals(ChapterBreakSlot.NEXT, left.slot)
		assertEquals(ChapterBreakSlot.FINISHED, right.slot)
		assertEquals(1L, left.finishedChapterId)
		assertEquals(2L, left.nextChapterId)
	}

	@Test
	fun `wide images occupy a complete spread in both directions without losing neighbouring pages`() {
		val wide = page(1, 1)
		val pages = listOf(page(1, 0), wide, page(1, 2))
		for (rtl in listOf(false, true)) {
			val source = if (rtl) pages.reversed() else pages
			val items = buildReaderItems(source, setOf(wide), isReversed = rtl, isDoublePage = true)
			assertEquals(6, items.size)
			assertEquals(ReaderItem.Page(source.first()), items[if (rtl) 1 else 0])
			assertEquals(ChapterBreakSlot.PADDING, (items[if (rtl) 0 else 1] as ReaderItem.ChapterBreak).slot)
			assertEquals(ReaderItem.Page(wide.copy(isSecondHalf = rtl)), items[2])
			assertEquals(ReaderItem.Page(wide.copy(isSecondHalf = !rtl)), items[3])
			assertEquals(ReaderItem.Page(source.last()), items[if (rtl) 5 else 4])
			assertEquals(ChapterBreakSlot.PADDING, (items[if (rtl) 4 else 5] as ReaderItem.ChapterBreak).slot)
		}
	}

	@Test
	fun `odd RTL chapter pairs its first two pages and pads the last beside the break`() {
		val pages = listOf(page(1, 0), page(1, 1), page(1, 2), page(2, 0)).reversed()
		val items = buildReaderItems(pages, isReversed = true, isDoublePage = true, insertChapterBreaks = true)
		assertEquals(ReaderItem.Page(page(1, 0)), items[7])
		assertEquals(ReaderItem.Page(page(1, 1)), items[6])
		assertEquals(ReaderItem.Page(page(1, 2)), items[5])
		val pad = items[4] as ReaderItem.ChapterBreak
		assertEquals(ChapterBreakSlot.PADDING, pad.slot)
		assertEquals(page(1, 2), pages[pad.anchorSourceIndex])
		assertEquals(ChapterBreakSlot.FINISHED, (items[3] as ReaderItem.ChapterBreak).slot)
		assertEquals(ChapterBreakSlot.NEXT, (items[2] as ReaderItem.ChapterBreak).slot)
	}

	@Test
	fun `consecutive spreads and chapter breaks each take one turn`() {
		val pages = listOf(page(1, 0), page(1, 1), page(2, 0))
		val items = buildReaderItems(pages, pages.toSet(), isDoublePage = true, insertChapterBreaks = true)
		assertEquals(8, items.size)
		assertEquals(ChapterBreakSlot.FINISHED, (items[4] as ReaderItem.ChapterBreak).slot)
		assertEquals(ChapterBreakSlot.NEXT, (items[5] as ReaderItem.ChapterBreak).slot)
		assertEquals(pages, items.filterIsInstance<ReaderItem.Page>().map { it.page }.filterNot { it.isSecondHalf })
	}

	@Test
	fun `missing chapter count ignores consecutive, decimal, and unnumbered chapters`() {
		assertEquals(0, computeMissingChapterCount(12f, 13f))
		assertEquals(0, computeMissingChapterCount(12f, 12.5f))
		assertEquals(0, computeMissingChapterCount(12.5f, 13f))
		assertEquals(0, computeMissingChapterCount(-1f, 5f))
		assertEquals(0, computeMissingChapterCount(0f, 3f))
		assertEquals(1, computeMissingChapterCount(12f, 14f))
		assertEquals(3, computeMissingChapterCount(10f, 14f))
	}
}
