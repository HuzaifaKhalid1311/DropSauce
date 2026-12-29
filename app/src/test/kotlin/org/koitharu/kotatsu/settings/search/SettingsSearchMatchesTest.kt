package org.koitharu.kotatsu.settings.search

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsSearchMatchesTest {

	private fun marked(title: String, query: String) = findSearchMatches(title, query).map { title.substring(it) }

	@Test
	fun `whole query is marked once`() {
		assertEquals(listOf("Reader"), marked("Reader actions", "reader"))
		assertEquals(listOf("Wi-Fi"), marked("Download only via Wi-Fi", "wi fi"))
	}

	@Test
	fun `words are marked one by one when they are apart`() {
		assertEquals(listOf("mode", "reader"), marked("Autodetect reader mode", "mode reader"))
		assertEquals(listOf("reader"), marked("Autodetect reader mode", "reader zoom"))
	}

	@Test
	fun `accents and vowel signs keep their place`() {
		assertEquals(listOf("théme"), marked("Le « théme »", "theme"))
		assertEquals(listOf("the\u0301"), marked("the\u0301me", "the"))
		assertEquals(listOf("री"), marked("रीडर", "र"))
	}

	@Test
	fun `nothing is marked when the match is elsewhere`() {
		assertEquals(emptyList<String>(), marked("Background", "reader"))
	}
}
