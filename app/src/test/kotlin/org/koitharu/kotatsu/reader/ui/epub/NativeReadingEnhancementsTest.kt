package org.koitharu.kotatsu.reader.ui.epub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeReadingEnhancementsTest {
	@Test
	fun sceneBreaksUseOriginalOffsetsAndDoNotMatchInlineAsterisks() {
		val text = "A sentence with *** inside.\n\n**\n * * * \n****\n\u00a0**\u00a0\nEnd."
		val matches = NativeReadingEnhancements.sceneBreaks(text).map { text.substring(it) }
		assertEquals(listOf("**", " * * * ", "\u00a0**\u00a0"), matches)
		assertEquals(2, NativeReadingEnhancements.sceneBreaks("**\r\n***\r\n").size)
	}

	@Test
	fun titleIsAddedOnlyWhenMissingFromNarrativeContent() {
		val title = "Chapter 1 Nightmare Begins"
		assertEquals(title, NativeReadingEnhancements.missingTitle(title, "Story prose.", false))
		assertNull(NativeReadingEnhancements.missingTitle(title, "Chapter 1: Nightmare Begins\nStory prose.", false))
		assertNull(NativeReadingEnhancements.missingTitle(title, "Ch 1\nStory prose.", false))
		assertNull(NativeReadingEnhancements.missingTitle("Contents", "Chapter links", false))
		assertNull(NativeReadingEnhancements.missingTitle(title, "***", false))
		assertNull(NativeReadingEnhancements.missingTitle(title, "Chapter links", true))
	}
}
