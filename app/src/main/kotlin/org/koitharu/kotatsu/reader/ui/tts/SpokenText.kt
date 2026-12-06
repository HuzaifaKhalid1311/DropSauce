package org.koitharu.kotatsu.reader.ui.tts

import org.koitharu.kotatsu.reader.ui.epub.EpubHtmlCompiler
import java.text.BreakIterator

/**
 * Normalised speech string for one sentence/chunk paired with UTF-16 character offsets back into
 * the original chapter text. Lets TTS strip line breaks and invisible placeholders (`\u200B`,
 * `\uFFFC`) while still mapping engine `onRangeStart` indices back to the exact chapter position.
 */
internal class SpokenText(
	val text: String,
	private val sourceOffsets: IntArray,
) {
	val length: Int get() = text.length

	fun sourceOffsetFor(spokenIndex: Int): Int {
		if (sourceOffsets.isEmpty()) return 0
		return sourceOffsets[spokenIndex.coerceIn(0, sourceOffsets.lastIndex)]
	}

	fun sourceRangeFor(spokenStart: Int, spokenEnd: Int): IntRange {
		val from = sourceOffsetFor(spokenStart)
		val to = sourceOffsetFor(spokenEnd.coerceAtLeast(spokenStart)).coerceAtLeast(from)
		return from..to
	}

	companion object {
		fun fromSlice(source: String, start: Int, end: Int): SpokenText {
			val safeStart = start.coerceIn(0, source.length)
			val safeEnd = end.coerceIn(safeStart, source.length)
			val sb = StringBuilder(safeEnd - safeStart)
			val offsets = IntArray(safeEnd - safeStart + 1)
			var outLen = 0
			var pendingSpace = false
			var pendingSpaceSourceIdx = safeStart
			var lastNonSpaceEnd = safeStart

			var i = safeStart
			while (i < safeEnd) {
				val c = source[i]
				when {
					c == '\u200B' || c == '\uFFFC' || c == '\uFEFF' -> Unit
					c.isWhitespace() -> {
						if (outLen > 0 && !pendingSpace) {
							pendingSpace = true
							pendingSpaceSourceIdx = i
						}
					}
					else -> {
						if (pendingSpace) {
							sb.append(' ')
							offsets[outLen++] = pendingSpaceSourceIdx
							pendingSpace = false
						}
						sb.append(c)
						offsets[outLen++] = i
						lastNonSpaceEnd = i + 1
					}
				}
				i++
			}
			offsets[outLen] = lastNonSpaceEnd
			return SpokenText(sb.toString(), offsets.copyOf(outLen + 1))
		}
	}
}

internal class TtsChunk(
	val start: Int,
	val end: Int,
	val spoken: SpokenText,
)

/**
 * Splits [text] into speakable chunks using the platform sentence breaker, skipping non-speakable
 * scene breaks / ornament-only lines and breaking very long sentences safely under Android's
 * 4,000-char TTS utterance cap.
 */
internal fun splitTtsChunks(text: String, maxChunkChars: Int = MAX_TTS_CHUNK_CHARS): List<TtsChunk> {
	if (text.isBlank()) return emptyList()
	val iterator = BreakIterator.getSentenceInstance()
	val result = ArrayList<TtsChunk>()
	var lineStart = 0
	val len = text.length
	while (lineStart < len) {
		val nl = text.indexOf('\n', lineStart)
		val lineEnd = if (nl < 0) len else nl
		if (lineEnd > lineStart) {
			val line = text.substring(lineStart, lineEnd)
			iterator.setText(line)
			var start = iterator.first()
			var end = iterator.next()
			while (end != BreakIterator.DONE) {
				appendSpeakableSlices(text, lineStart + start, lineStart + end, maxChunkChars, result)
				start = end
				end = iterator.next()
			}
		}
		if (nl < 0) break
		lineStart = nl + 1
	}
	return result
}

private fun appendSpeakableSlices(
	text: String,
	rawStart: Int,
	rawEnd: Int,
	maxChunkChars: Int,
	out: MutableList<TtsChunk>,
) {
	var from = rawStart
	var to = rawEnd
	while (from < to && isEdgeIgnored(text[from])) from++
	while (to > from && isEdgeIgnored(text[to - 1])) to--
	if (from >= to) return

	var cursor = from
	while (cursor < to) {
		val sliceEnd = if (to - cursor <= maxChunkChars) {
			to
		} else {
			findSplitPoint(text, cursor, cursor + maxChunkChars)
		}
		var s = cursor
		var e = sliceEnd
		while (s < e && isEdgeIgnored(text[s])) s++
		while (e > s && isEdgeIgnored(text[e - 1])) e--
		if (s < e) {
			val spoken = SpokenText.fromSlice(text, s, e)
			if (isSpeakable(spoken.text)) {
				out.add(TtsChunk(s, e, spoken))
			}
		}
		cursor = sliceEnd
	}
}

private fun findSplitPoint(text: String, start: Int, limit: Int): Int {
	val minClause = start + (limit - start) / 2
	// Prefer a clause boundary (comma, semicolon, colon, dash) in the second half of the window.
	for (i in (limit - 1) downTo minClause) {
		val c = text[i]
		if (c == ',' || c == ';' || c == ':' || c == '\u2014' || c == '\u2013' || c == '\u3001' || c == '\uFF0C') {
			return i + 1
		}
	}
	// Otherwise split on whitespace.
	for (i in (limit - 1) downTo (start + 1)) {
		if (text[i].isWhitespace()) return i + 1
	}
	return limit
}

private fun isEdgeIgnored(c: Char): Boolean =
	c.isWhitespace() || c == '\u200B' || c == '\uFFFC' || c == '\uFEFF'

private fun isSpeakable(spoken: String): Boolean {
	if (spoken.isEmpty()) return false
	if (EpubHtmlCompiler.isSceneBreakText(spoken)) return false
	return spoken.any { it.isLetterOrDigit() }
}

internal const val MAX_TTS_CHUNK_CHARS = 1500
