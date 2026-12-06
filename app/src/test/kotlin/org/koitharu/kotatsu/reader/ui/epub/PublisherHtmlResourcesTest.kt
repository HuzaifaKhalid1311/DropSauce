package org.koitharu.kotatsu.reader.ui.epub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PublisherHtmlResourcesTest {
	@Test
	fun mixedRemoteChapterPathsAreNamespacedAndRoundTrip() {
		val path = PublisherHtmlResources.mixedRemotePath("chapters/69.html")
		assertEquals("__dropsauce_remote_chapter__/chapters/69.html", path)
		assertEquals("chapters/69.html", PublisherHtmlResources.mixedRemoteEntry(path))
		assertNull(PublisherHtmlResources.mixedRemoteEntry("OEBPS/00070.xhtml"))
		assertNull(PublisherHtmlResources.mixedRemoteEntry("__dropsauce_remote_asset__/abc"))
		assertNull(PublisherHtmlResources.mixedRemoteEntry("__dropsauce_remote_chapter__/../secret"))
		assertNull(PublisherHtmlResources.mixedRemoteEntry("__dropsauce_remote_chapter__/"))
	}

	@Test
	fun resourceNamesPreserveDecodedSpacesPlusAndPercent() {
		assertEquals("OPS/art/a+b %20.png", PublisherHtmlResources.safeEntry("/OPS/art/a+b %20.png"))
	}

	@Test
	fun invalidPathsAreRejected() {
		listOf(null, "", "/", "/../secret", "/OPS/./chapter.xhtml", "/OPS//chapter.xhtml", "/OPS\\book", "/a\u0000b").forEach {
			assertNull(PublisherHtmlResources.safeEntry(it))
		}
	}

	@Test
	fun publisherContentHasCorrectMimeTypes() {
		mapOf(
			"chapter.xhtml" to "application/xhtml+xml",
			"style.CSS" to "text/css",
			"cover.svg" to "image/svg+xml",
			"font.woff2" to "font/woff2",
			"art.jpg" to "image/jpeg",
		).forEach { (path, mime) ->
			assertEquals(mime, PublisherHtmlResources.resourceMime(path))
		}
	}

	@Test
	fun repairsBareBreaksWithoutChangingPublisherMarkup() {
		val original = """<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><link rel="stylesheet" href="style.css"/></head><body><p>First<br>Second<br >Third</p><img src="../art/cover.png"/></body></html>"""
		val expected = original.replace("<br>", "<br/>").replace("<br >", "<br/>")
		assertEquals(expected, PublisherXhtmlCompatibility.repair(original.toByteArray()).toString(Charsets.UTF_8))
	}

	@Test
	fun leavesValidBreaksAndLiteralMarkupIntact() {
		val original = """<html><body><!-- <br> --><![CDATA[<br>]]><p title="&lt;br&gt;">One<br/>Two<br />Three<br></br></p></body></html>"""
		assertEquals(original, PublisherXhtmlCompatibility.repair(original.toByteArray()).toString(Charsets.UTF_8))
	}

	@Test
	fun leavesDifferentEncodingsIntact() {
		val original = """<?xml version="1.0" encoding="ISO-8859-1"?><p>One<br>Two</p>"""
		assertEquals(original, PublisherXhtmlCompatibility.repair(original.toByteArray()).toString(Charsets.UTF_8))
	}
}
