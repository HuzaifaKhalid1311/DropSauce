package org.koitharu.kotatsu.reader.ui.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpokenTextTest {

	@Test
	fun `maps collapsed whitespace and strips invisible placeholders accurately`() {
		val source = "Hello\u200B   world\n\t\uFFFCagain!"
		val spoken = SpokenText.fromSlice(source, 0, source.length)

		assertEquals("Hello world again!", spoken.text)
		val worldIdx = spoken.text.indexOf("world")
		assertEquals(source.indexOf("world"), spoken.sourceOffsetFor(worldIdx))
		val againIdx = spoken.text.indexOf("again")
		assertEquals(source.indexOf("again"), spoken.sourceOffsetFor(againIdx))
		val range = spoken.sourceRangeFor(againIdx, againIdx + 5)
		assertEquals("again", source.substring(range.first, range.last))
	}

	@Test
	fun `skips scene breaks and placeholder-only lines while splitting oversized chunks`() {
		val longClause = List(60) { "word$it," }.joinToString(" ")
		val chapter = "First sentence.\n\n***\n\n\u200B\n\n\uFFFC\n\n$longClause\n\nFinal line."
		val chunks = splitTtsChunks(chapter, maxChunkChars = 120)

		assertEquals("First sentence.", chunks.first().spoken.text)
		assertEquals("Final line.", chunks.last().spoken.text)
		assertTrue(chunks.none { it.spoken.text.contains("***") })
		assertTrue(chunks.all { it.spoken.length <= 120 })
		assertTrue(chunks.size >= 5)
	}
}
