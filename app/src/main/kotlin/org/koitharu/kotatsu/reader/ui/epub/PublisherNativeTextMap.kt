package org.koitharu.kotatsu.reader.ui.epub

/** Normalized text offsets shared by Chromium and the native EPUB parser. */
internal data class PublisherTextAnchor(val index: Int, val quote: String = "")

/**
 * The native parser inserts paragraph separators and image placeholders that the
 * publisher DOM does not. Index meaningful UTF-16 units instead of comparing raw
 * offsets. A short forward quote corrects shifts caused by differing markup.
 * Built once per cached chapter; no HTML parsing or scanning on a page turn.
 */
internal class PublisherNativeTextMap(text: CharSequence) {
	val sourceText = text.toString()
	val length = sourceText.length
	private val offsets: IntArray
	private val normalized: String

	init {
		val positions = IntArray(text.length)
		val builder = StringBuilder(text.length)
		var count = 0
		for (i in text.indices) {
			val c = text[i]
			if (c.isWhitespace() || c in "\u200b\u2060\ufeff\u00ad\ufffc") continue
			positions[count++] = i
			builder.append(c)
		}
		offsets = positions.copyOf(count)
		normalized = builder.toString()
	}

	fun anchorAt(offset: Int): PublisherTextAnchor {
		if (offsets.isEmpty()) return PublisherTextAnchor(-1)
		val found = offsets.binarySearch(offset.coerceIn(0, length))
		val index = (if (found >= 0) found else -found - 1).coerceIn(offsets.indices)
		return PublisherTextAnchor(index, normalized.substring(index, (index + 40).coerceAtMost(normalized.length)))
	}

	fun nativeOffset(anchor: PublisherTextAnchor): Int? {
		if (offsets.isEmpty() || anchor.index < 0) return null
		val expected = anchor.index.coerceIn(offsets.indices)
		val quote = anchor.quote
		if (quote.isEmpty()) return offsets[expected]
		if (normalized.startsWith(quote, expected)) return offsets[expected]
		for (size in listOf(quote.length, minOf(24, quote.length), minOf(12, quote.length)).distinct()) {
			if (size < 6 && size != quote.length) continue
			val needle = quote.substring(0, size)
			// Choose the nearest match, including repeated phrases. Most chapters
			// match directly; only mismatched DOM/native markup needs this search.
			val before = normalized.lastIndexOf(needle, expected)
			val after = normalized.indexOf(needle, expected)
			val match = when {
				before < 0 -> after
				after < 0 -> before
				expected - before <= after - expected -> before
				else -> after
			}
			if (match in offsets.indices) return offsets[match]
		}
		// No reliable textual match: let history retain the page/fraction fallback.
		return null
	}

	/** Inclusive meaningful characters at both ends of a native half-open range. */
	fun rangeAt(start: Int, end: Int): Pair<PublisherTextAnchor, PublisherTextAnchor>? {
		if (start < 0 || end > length || start >= end || offsets.isEmpty()) return null
		val a = offsets.binarySearch(start).let { if (it >= 0) it else -it - 1 }
		val b = offsets.binarySearch(end - 1).let { if (it >= 0) it else -it - 2 }
		if (a !in offsets.indices || b !in offsets.indices || a > b) return null
		return anchorAt(offsets[a]) to anchorAt(offsets[b])
	}

	/** Never persist a guessed range: check the complete selected text, not only its endpoints. */
	fun nativeRange(start: PublisherTextAnchor, end: PublisherTextAnchor, selected: String): IntRange? {
		val first = nativeOffset(start) ?: return null
		val last = nativeOffset(end) ?: return null
		if (first > last) return null
		val a = offsets.binarySearch(first)
		val b = offsets.binarySearch(last)
		if (a < 0 || b < a) return null
		val expected = selected.filterNot { it.isWhitespace() || it in "\u200b\u2060\ufeff\u00ad\ufffc" }
		if (expected.isEmpty() || normalized.substring(a, b + 1) != expected) return null
		return first..last
	}
}
