package org.koitharu.kotatsu.reader.ui.epub

import kotlin.math.abs
import kotlin.math.roundToInt

/** Check the compositor range before converting a CSS location to native pixels. */
internal object PublisherScrollRestore {
	fun rangeReady(cssRange: Double, scale: Double, nativeRange: Int, viewportHeight: Int, settled: Boolean): Boolean {
		val expected = cssRange * scale
		return settled && scale.isFinite() && scale > 0 && expected.isFinite() && expected >= 0 &&
			abs(expected - nativeRange) <= maxOf(4.0, viewportHeight * .05, expected * .01) &&
			(expected <= 2 || nativeRange > 0)
	}

	fun target(nativeRange: Int, scale: Double, anchorY: Double, fraction: Double): Int {
		val max = nativeRange.coerceAtLeast(0)
		val fallback = fraction.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.0
		// A failed text match at the top must not erase a nonzero saved fraction.
		val useAnchor = anchorY.isFinite() && scale.isFinite() && scale > 0 &&
			(anchorY > 1 || fallback < .02 || max == 0)
		val position = if (useAnchor) anchorY * scale else max * fallback
		return position.coerceIn(0.0, max.toDouble()).roundToInt()
	}
}
