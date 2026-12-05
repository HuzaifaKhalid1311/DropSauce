package org.koitharu.kotatsu.reader.ui.epub

/**
 * Some EPUB generators write HTML-style void elements into otherwise valid XHTML.
 * Keep the original XML parser and publisher styles; only repair the bare line
 * breaks that would otherwise cause Chromium to stop parsing the chapter.
 */
internal object PublisherXhtmlCompatibility {
	private val tokens = Regex("""<!--[\s\S]*?-->|<!\[CDATA\[[\s\S]*?]]>|<\?[\s\S]*?\?>|<(?:"[^"]*"|'[^']*'|[^'"<>])*>""")
	private val bareBreak = Regex("""<br\s*>""")
	private val closingBreak = Regex("""\s*</br\s*>""")

	fun repair(bytes: ByteArray): ByteArray {
		val source = bytes.toString(Charsets.UTF_8)
		if (!source.contains("<br")) return bytes
		// Do not change documents in a different encoding or invalid UTF-8.
		if (!source.toByteArray(Charsets.UTF_8).contentEquals(bytes)) return bytes
		val declaration = source.removePrefix("\uFEFF").take(256)
		val encoding = Regex("""<\?xml\b[^?]*\bencoding\s*=\s*["']([^"']+)["']""")
			.find(declaration)?.groupValues?.get(1)
		if (encoding != null && !encoding.equals("utf-8", true) && !encoding.equals("utf8", true)) return bytes

		val repaired = tokens.replace(source) { match ->
			if (!bareBreak.matches(match.value)) match.value
			else if (closingBreak.matchAt(source, match.range.last + 1) != null) match.value
			else "<br/>"
		}
		return if (repaired == source) bytes else repaired.toByteArray(Charsets.UTF_8)
	}
}
