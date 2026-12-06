package org.koitharu.kotatsu.reader.ui.epub

import androidx.core.text.HtmlCompat
import org.jsoup.Jsoup
import java.util.Arrays
import kotlin.math.abs

/** Recreates the text that older versions used for their saved character offsets. */
internal fun legacyEpubText(raw: String): String {
	val document = Jsoup.parse(raw)
	document.select("script,style,noscript").remove()
	for (svg in document.select("svg")) {
		val image = svg.selectFirst("image") ?: continue
		val source = image.attr("href").ifBlank { image.attr("xlink:href") }
		if (source.isNotBlank()) svg.replaceWith(image.clone().tagName("img").attr("src", source))
	}
	// HtmlCompat inserts the same object character with or without an image getter.
	return HtmlCompat.fromHtml(document.body().html(), HtmlCompat.FROM_HTML_MODE_LEGACY)
		.toString().trim().replace('\u00A0', ' ')
}

internal fun resolveLegacyEpubOffset(oldText: String, newText: String, offset: Int): Int {
	if (offset <= 0 || newText.isEmpty()) return 0
	if (oldText == newText) return offset.coerceAtMost(newText.lastIndex)
	val old = EpubTextWithoutLayout(oldText)
	val current = EpubTextWithoutLayout(newText)
	val from = old.indexAt(offset.coerceAtMost(oldText.length))
	if (old.text == current.text) return current.sourceOffsets[from]
	val prefix = old.text.commonPrefixWith(current.text).length
	if (from < prefix) return current.sourceOffsets[from]

	val suffix = old.text.commonSuffixWith(current.text).length.coerceAtMost(minOf(old.text.length, current.text.length) - prefix)
	val oldEnd = old.text.length - suffix
	val newEnd = current.text.length - suffix
	if (from >= oldEnd) return current.sourceOffsets[newEnd + from - oldEnd]

	// Between unchanged passages, look for text around the old position. The proportional
	// estimate is only a tie-breaker for repeated passages and a fallback for removed text.
	val expected = prefix + ((from - prefix).toLong() * (newEnd - prefix) / (oldEnd - prefix)).toInt()
	for (length in listOf(48, 24, 12)) {
		for (delta in listOf(0, -length / 2, -length, length)) {
			val start = from + delta
			if (start < 0 || start > old.text.length - length) continue
			val quote = old.text.substring(start, start + length)
			val found = current.text.nearestOccurrence(quote, expected + delta)
			if (found >= 0) return current.sourceOffsets[(found - delta).coerceIn(0, current.text.length)]
		}
	}
	return current.sourceOffsets[expected]
}

/** Locate a saved quote again after the chapter's text or formatting has shifted. */
internal fun resolveHighlightRange(text: CharSequence, start: Int, end: Int, snippet: String): IntRange? {
	val clampedStart = start.coerceIn(0, text.length)
	val clampedEnd = end.coerceIn(clampedStart, text.length)
	if (snippet.isNotEmpty()) {
		if (snippet.length == clampedEnd - clampedStart && text.subSequence(clampedStart, clampedEnd).toString() == snippet) {
			return clampedStart until clampedEnd
		}
		val plain = text.toString()
		val found = plain.nearestOccurrence(snippet, clampedStart)
		if (found >= 0) return found until (found + snippet.length)

		val quote = EpubTextWithoutLayout(snippet).text
		if (quote.isNotEmpty()) {
			val current = EpubTextWithoutLayout(plain)
			val expected = current.indexAt(clampedStart)
			val match = current.text.nearestOccurrence(quote, expected)
			if (match >= 0) return current.sourceOffsets[match]..current.sourceOffsets[match + quote.lastIndex]
			// A table can gain labels inside a saved selection. Match both ends without selecting
			// a distant occurrence of the trailing text.
			if (quote.length >= 24) {
				val first = current.text.nearestOccurrence(quote.take(12), expected)
				if (first >= 0) {
					val last = current.text.indexOf(quote.takeLast(12), first + 12)
					if (last - first in 12..(quote.length + 48)) {
						return current.sourceOffsets[first]..current.sourceOffsets[last + 11]
					}
				}
			}
		}
	}
	return (clampedStart until clampedEnd).takeUnless { it.isEmpty() }
}

private class EpubTextWithoutLayout(source: String) {
	val sourceOffsets = IntArray(source.length + 1)
	val text = buildString(source.length) {
		for ((index, char) in source.withIndex()) {
			if (char.isWhitespace() || char in "\u200B\uFFFC•◦") continue
			sourceOffsets[length] = index
			append(char)
		}
		sourceOffsets[length] = source.length
	}

	fun indexAt(offset: Int): Int {
		val index = Arrays.binarySearch(sourceOffsets, 0, text.length + 1, offset)
		return if (index >= 0) index else -index - 1
	}
}

private fun String.nearestOccurrence(quote: String, expected: Int): Int {
	val after = indexOf(quote, expected.coerceAtLeast(0))
	if (after == expected) return after
	val before = lastIndexOf(quote, expected)
	return if (after < 0 || before >= 0 && abs(expected - before) <= abs(after - expected)) before else after
}
