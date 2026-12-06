package org.koitharu.kotatsu.reader.ui.tts

import org.junit.Assert.assertEquals
import org.junit.Test

class SpokenTextTest {
	@Test fun collapsedWhitespaceMapsToOriginalOffsets() {
		val source = "  Alpha\n\t beta  gamma.  "
		val spoken = SpokenText.from(source, 0, source.length)
		assertEquals("Alpha beta gamma.", spoken.text)
		assertEquals(source.indexOf("Alpha"), spoken.sourceOffset(0))
		assertEquals(source.indexOf("beta"), spoken.sourceOffset(spoken.text.indexOf("beta")))
		assertEquals(source.indexOf("gamma"), spoken.sourceOffset(spoken.text.indexOf("gamma")))
	}
	@Test fun chapterRelativeOffsetsAndMidSentenceResume() {
		val source = "Previous. The\n next word."
		val start = source.indexOf("The")
		val spoken = SpokenText.from(source, start, source.length)
		assertEquals("The next word.", spoken.text)
		assertEquals(source.indexOf("next"), spoken.sourceOffset(4))
		assertEquals(source.indexOf("word"), spoken.sourceOffset(9))
	}
	@Test fun unicodeUsesUtf16Offsets() {
		val source = "A 😀\n B"
		val spoken = SpokenText.from(source, 0, source.length)
		assertEquals("A 😀 B", spoken.text)
		assertEquals(source.indexOf("B"), spoken.sourceOffset(spoken.text.indexOf("B")))
		assertEquals(source.length, spoken.sourceOffset(1000))
		assertEquals(0, spoken.sourceOffset(-1))
	}
	@Test fun unicodeWhitespaceAndTrailingSpace() {
		val source = "  one\u00a0\u2003two  "
		val spoken = SpokenText.from(source, 0, source.length)
		assertEquals("one two", spoken.text)
		assertEquals(source.indexOf("two"), spoken.sourceOffset(4))
		assertEquals(source.length, spoken.sourceOffset(spoken.text.length))
	}
}
