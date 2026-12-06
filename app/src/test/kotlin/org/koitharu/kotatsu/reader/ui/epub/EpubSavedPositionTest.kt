package org.koitharu.kotatsu.reader.ui.epub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.reader.ui.ReaderState

class EpubSavedPositionTest {
	@Test
	fun `rich offsets are distinct from legacy offsets and fractions`() {
		val scroll = ReaderState.encodeEpubOffset(8123)
		val saved = ReaderState(1, ReaderState.encodeEpubPage(4), scroll)
		assertTrue(saved.hasRichEpubOffset)
		assertEquals(4, saved.epubPage)
		assertEquals(8123, ReaderState.decodeEpubOffset(scroll))
		assertFalse(saved.copy(page = 4).hasRichEpubOffset)
		assertFalse(saved.copy(page = ReaderState.EPUB_PAGE_CENTERED).hasRichEpubOffset)
		assertFalse(saved.copy(scroll = 500).hasRichEpubOffset)
		assertNull(ReaderState.decodeEpubOffset(1000))
	}

	@Test
	fun `legacy progress follows the passage through changed list formatting`() {
		val old = "Chapter\n\nOne\n\nTwo\n\nThe passage to resume"
		val current = "Chapter\n\n• One\n• Two\n\nThe passage to resume"
		assertEquals(current.indexOf("Two"), resolveLegacyEpubOffset(old, current, old.indexOf("Two")))
		assertEquals(current.indexOf("The passage"), resolveLegacyEpubOffset(old, current, old.indexOf("The passage")))
	}

	@Test
	fun `legacy progress follows the text between inserted and removed blocks`() {
		val passage = "The mouse slipped into a crevice beneath the old stone bridge."
		val old = "Start\n\n" + passage + "\n\nChapter comments\n\nEnd"
		val current = "Start\n\nSetting: A forest stream\n\n" + passage + "\n\nEnd"
		assertEquals(current.indexOf(passage), resolveLegacyEpubOffset(old, current, old.indexOf(passage)))
	}

	@Test
	fun `a saved highlight follows text across new list markers and line breaks`() {
		val quote = "First item\n\nSecond item"
		val current = "New introduction\n\n• First item\n• Second item\n\nThe rest of the page"
		assertEquals(
			current.indexOf("First item") until current.indexOf("\n\nThe rest"),
			resolveHighlightRange(current, 0, quote.length, quote),
		)
	}

	@Test
	fun `a saved highlight still spans the passage when the renderer inserts a table label`() {
		val quote = "The opening details    The closing details"
		val passage = "The opening details\nSummary: The closing details"
		val current = "Introduction\n\n$passage\n\nChapter continues"
		val start = current.indexOf(passage)
		assertEquals(start until (start + passage.length), resolveHighlightRange(current, 0, quote.length, quote))
	}
}
