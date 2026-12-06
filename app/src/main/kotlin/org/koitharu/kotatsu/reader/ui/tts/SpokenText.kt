package org.koitharu.kotatsu.reader.ui.tts

/** UTF-16 engine offsets mapped back to the unmodified chapter, including collapsed whitespace. */
internal class SpokenText private constructor(val text: String, private val offsets: IntArray) {
	fun sourceOffset(offset: Int): Int = offsets[offset.coerceIn(offsets.indices)]

	companion object {
		fun from(source: String, start: Int, end: Int): SpokenText {
			require(start in 0 until end && end <= source.length)
			val result = StringBuilder(end - start)
			val positions = ArrayList<Int>()
			var pendingSpace = -1
			for (i in start until end) {
				val c = source[i]
				if (c.isWhitespace()) {
					if (result.isNotEmpty() && pendingSpace < 0) pendingSpace = i
				} else {
					if (pendingSpace >= 0) {
						result.append(' ')
						positions.add(pendingSpace)
						pendingSpace = -1
					}
					result.append(c)
					positions.add(i)
				}
			}
			positions.add(end)
			return SpokenText(result.toString(), positions.toIntArray())
		}
	}
}
