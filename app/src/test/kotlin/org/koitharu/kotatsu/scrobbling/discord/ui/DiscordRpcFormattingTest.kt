package org.koitharu.kotatsu.scrobbling.discord.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscordRpcFormattingTest {

	@Test
	fun shortAndBlankTitlesUseFallbackForDetails() {
		assertEquals("Reading K", discordDetailsText("K", "Reading K"))
		assertEquals("Reading ", discordDetailsText("   ", "Reading "))
		assertEquals("One Piece", discordDetailsText("  One Piece  ", "Reading One Piece"))
	}

	@Test
	fun truncateDoesNotSplitSurrogatePair() {
		val text = "a".repeat(127) + "\uD83D\uDD25" // fire emoji spans indices 127..128
		val truncated = text.truncateDiscordText(128)
		assertEquals(127, truncated.length)
		assertFalse(truncated.last().isHighSurrogate())
	}

	@Test
	fun urlValidationRejectsBrokenWhitespaceAndOverlongUrls() {
		assertTrue("https://example.com/cover.jpg".isValidDiscordUrl(256))
		assertFalse("https://".isValidDiscordUrl(256))
		assertFalse("https://example.com/my cover.jpg".isValidDiscordUrl(256))
		assertFalse("file:///storage/emulated/0/cover.jpg".isValidDiscordUrl(256))
		assertFalse(("https://example.com/" + "a".repeat(250)).isValidDiscordUrl(256))
	}
}
