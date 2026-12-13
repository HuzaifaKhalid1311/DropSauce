package org.koitharu.kotatsu.reader.ui.pager

import kotlin.math.abs

/**
 * Bounded online cache of glyph bitmaps and chapter-level typography statistics
 * learned from high-confidence enclosed speech bubbles (zero pre-trained weights).
 */
internal class LetterBank {
	private val glyph = LongArray(768)
	private val sizes = IntArray(glyph.size)
	private val heightHist = IntArray(64)
	private val swHist = IntArray(40)
	private var profileSamples = 0
	private var modeHeight = 0
	var count = 0
		private set
	var modeSw10 = 0
		private set

	fun add(bits: Long, size: Int) {
		if (bits.countOneBits() !in 10..53) return
		val i = count++ % glyph.size
		glyph[i] = bits
		sizes[i] = size
	}

	fun recordTypography(h: Int, sw10: Int) {
		if (h in 4 until heightHist.size) heightHist[h]++
		val swBin = (sw10 / 2).coerceIn(0, swHist.lastIndex)
		swHist[swBin]++
		profileSamples++
		if (profileSamples % 8 == 0 || modeHeight == 0) {
			var bestH = 0; var bestHCount = 0
			for (k in 4 until heightHist.size - 1) {
				val v = heightHist[k - 1] + heightHist[k] * 2 + heightHist[k + 1]
				if (v > bestHCount) { bestHCount = v; bestH = k }
			}
			modeHeight = bestH
			var bestSw = 0; var bestSwCount = 0
			for (k in 1 until swHist.size - 1) {
				val v = swHist[k - 1] + swHist[k] * 2 + swHist[k + 1]
				if (v > bestSwCount) { bestSwCount = v; bestSw = k * 2 }
			}
			modeSw10 = bestSw
		}
	}

	fun matchesProfile(medH: Int, medSw10: Int): Boolean {
		if (profileSamples < 24 || modeHeight < 5) return true
		val hOk = medH * 10 in (modeHeight * 5)..(modeHeight * 20)
		val swOk = modeSw10 < 10 || medSw10 * 100 in (modeSw10 * 64)..(modeSw10 * 195)
		return hOk && swOk
	}

	fun matches(bits: Long, size: Int): Boolean {
		if (bits.countOneBits() !in 10..53) return false
		for (i in 0 until minOf(count, glyph.size)) {
			if (abs(sizes[i] - size) * 4 > size) continue
			val diff = (glyph[i] xor bits).countOneBits()
			if (diff <= 5 && diff * 5 <= bits.countOneBits()) return true
		}
		return false
	}
}
