package org.koitharu.kotatsu.reader.ui.epub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PublisherTocPagesTest {
    @Test
    fun resolvesDedicatedContentsPaths() {
        assertEquals("OEBPS/toc.html", PublisherTocPages.resolve("OEBPS/content.opf", "toc.html"))
        assertEquals("Text/my toc.xhtml", PublisherTocPages.resolve("OPS/content.opf", "../Text/my%20toc.xhtml"))
        assertNull(PublisherTocPages.resolve("OPS/content.opf", "chapter.xhtml#toc"))
        assertNull(PublisherTocPages.resolve("OPS/content.opf", "https://example.com/toc.html"))
    }

    @Test
    fun retainsOriginalIndicesAndSkipsContentsInEitherDirection() {
        val visible = PublisherTocPages.visibleIndices(5, setOf(1))
        assertEquals(listOf(0, 2, 3, 4), visible)
        assertEquals(1, PublisherTocPages.targetIndex(visible, 1, 0))
        assertEquals(0, PublisherTocPages.targetIndex(visible, 1, 2))
        assertEquals(2, PublisherTocPages.targetIndex(visible, 3, 2))
        assertEquals(listOf(0, 1), PublisherTocPages.visibleIndices(2, setOf(0, 1)))
    }
}
