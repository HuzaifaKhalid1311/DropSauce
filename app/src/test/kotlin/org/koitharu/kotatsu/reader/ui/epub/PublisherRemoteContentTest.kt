package org.koitharu.kotatsu.reader.ui.epub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PublisherRemoteContentTest {
	@Test fun resolvesChapterRelativeResources() {
		assertEquals("https://example.com/novel/art.png",
			PublisherRemoteContent.resolveHttp("https://example.com/novel/ch1.html", "art.png"))
		assertEquals("https://cdn.example.com/art.png",
			PublisherRemoteContent.resolveHttp("https://example.com/novel/ch1.html", "//cdn.example.com/art.png"))
		assertEquals("https://example.com/style.css",
			PublisherRemoteContent.resolveHttp("https://example.com/novel/ch1.html", "/style.css"))
	}

	@Test fun blocksNonHttpAndCredentialUrls() {
		for (url in listOf("file:///sdcard/book", "javascript:alert(1)", "content://book", "https://user:pass@example.com/a")) {
			assertNull(PublisherRemoteContent.resolveHttp("https://example.com/chapter", url))
		}
		assertNull(PublisherRemoteContent.resolveHttp(null, "relative.png"))
	}
}
