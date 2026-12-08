package org.koitharu.kotatsu.local.data.output

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfTextToHtmlTest {

    @Test
    fun `lines join into paragraphs across pages, short lines end them, page numbers dropped`() {
        val page1 = "The quick brown fox jumps over a\r\nlazy dog and keeps on running far\r\naway.\r\n" +
            "A new paragraph starts here, hyph-\r\nenated, and it goes on further to\r\n12"
        val page2 = "the next page.\nEnd."
        assertEquals(
            "<p>The quick brown fox jumps over a lazy dog and keeps on running far away.</p>" +
                "<p>A new paragraph starts here, hyphenated, and it goes on further to the next page.</p><p>End.</p>",
            pdfTextToHtml(listOf(PdfPageText(page1), PdfPageText(page2))),
        )
    }

    @Test
    fun `headings replace the lines that repeat them, pictures go in their place`() {
        val page = "Chapter 1\nThe Start\nSome text that is long enough here.\n1.1 First steps\nMore text."
        assertEquals(
            "<h2>Chapter 1: The Start</h2><p>Some text that is long enough here.</p>" +
                "<h3>1.1 First steps</h3><p>More text.</p>" +
                "<p><img src=\"img_00000.jpg\" alt=\"\"/></p>",
            pdfTextToHtml(
                listOf(
                    PdfPageText(page, listOf("h2" to "Chapter 1: The Start", "h3" to "1.1 First steps")),
                    PdfPageText("", image = "img_00000.jpg"),
                ),
            ),
        )
    }

    @Test
    fun `text is escaped`() {
        assertEquals("<p>a &lt; b &amp; c</p>", pdfTextToHtml(listOf(PdfPageText("a < b & c"))))
    }
}
