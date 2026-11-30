package org.koitharu.kotatsu.scrobbling.common.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleMatchTest {

	@Test
	fun `case accents punctuation and spacing are ignored`() {
		assertTrue(isTitleMatch("Kaguya-sama: Love is War", listOf(null, "kaguya sama  love is war")))
		assertTrue(isTitleMatch("Pokémon Adventures!", listOf("Pokemon Adventures")))
	}

	@Test
	fun `different words never match`() {
		assertFalse(isTitleMatch("Solo Leveling", listOf("Solo Leveling: Ragnarok")))
		assertFalse(isTitleMatch("!!!", listOf("")))
		// Voicing marks change the word, unlike accents on Latin letters
		assertFalse(isTitleMatch("かき", listOf("がき")))
	}

	@Test
	fun `bracketed notes are dropped`() {
		assertEquals("Look Back", "Look Back (FUJIMOTO Tatsuki)".withoutBracketNotes())
		assertEquals("Homunculus", "Homunculus [Omnibus Edition]".withoutBracketNotes())
		assertEquals("(Untitled)", "(Untitled)".withoutBracketNotes())
	}

	@Test
	fun `related only when a real word is shared`() {
		assertFalse(isTitleRelated(listOf("Look Back (FUJIMOTO Tatsuki)", "ルックバック"), listOf("BERSERK", "ベルセルク")))
		assertTrue(isTitleRelated(listOf("Hero Killer (Beolkkul)"), listOf("The Hero's Killer Bride")))
		assertTrue(isTitleRelated(listOf("ルックバック"), listOf("Look Back", "ルックバック")))
		assertFalse(isTitleRelated(listOf("The Rose of Versailles"), listOf("The King of Fighters")))
	}

	@Test
	fun `non latin titles still match`() {
		assertTrue(isTitleMatch("나 혼자만 레벨업", listOf("Solo Leveling", "나 혼자만 레벨업")))
	}
}
