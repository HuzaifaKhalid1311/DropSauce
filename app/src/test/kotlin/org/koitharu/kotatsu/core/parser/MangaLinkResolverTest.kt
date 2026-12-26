package org.koitharu.kotatsu.core.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MangaLinkResolverTest {

	@Test
	fun findsLinkInsideText() {
		val link = "https://example.org/title/one-piece?tab=1"
		assertEquals(link, MangaLinkResolver.findLink(link))
		assertEquals(link, MangaLinkResolver.findLink("Read One Piece here: $link it's great"))
		assertEquals(link, MangaLinkResolver.findLink("Have you read this ($link)?"))
		assertEquals(link, MangaLinkResolver.findLink("[One Piece]($link)."))
		assertEquals("https://example.org/a_(b)", MangaLinkResolver.findLink("see https://example.org/a_(b), ok"))
	}

	@Test
	fun findsLinkWithoutHttps() {
		assertEquals("https://example.org/title/1", MangaLinkResolver.findLink("read example.org/title/1, it's great"))
		assertEquals("https://www.example.org/title/1", MangaLinkResolver.findLink("(www.example.org/title/1)"))
		assertEquals("https://www.example.org", MangaLinkResolver.findLink("www.example.org"))
		assertEquals("http://example.org/a", MangaLinkResolver.findLink("http://example.org/a"))
		assertEquals("https://m.example.co.uk/a", MangaLinkResolver.findLink("链接m.example.co.uk/a"))
	}

	@Test
	fun ignoresTextWithoutLink() {
		for (text in listOf("", "one piece https", "Dr.Stone", "Re:Zero", "Fate/stay night", "vol.1/2", "www.", "me@example.org/a")) {
			assertNull(text, MangaLinkResolver.findLink(text))
		}
	}
}
