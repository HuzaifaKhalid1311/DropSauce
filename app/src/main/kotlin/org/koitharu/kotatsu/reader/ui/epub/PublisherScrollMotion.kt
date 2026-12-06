package org.koitharu.kotatsu.reader.ui.epub

import kotlin.math.abs
import kotlin.math.roundToInt

/** Device-bounded launch velocity and overflow-safe relative scroll coordinates. */
internal object PublisherScrollMotion {
	fun velocity(raw: Float, minimum: Int, maximum: Int, gain: Float = 1f): Int {
		if (!raw.isFinite() || maximum <= 0 || !gain.isFinite() || gain <= 0f) return 0
		val threshold = minimum.coerceAtLeast(0)
		if (abs(raw) < threshold) return 0
		val capped = (raw * gain).coerceIn(-maximum.toFloat(), maximum.toFloat()).roundToInt()
		return if (abs(capped.toLong()) >= threshold) capped else 0
	}

	// Use the current actual position, not the scroller's absolute origin.
	// Continuous iframe window insertion/removal can rebase the native offset.
	fun advance(current: Int, delta: Int, maximum: Int): Int =
		(current.toLong() + delta.toLong()).coerceIn(0L, maximum.coerceAtLeast(0).toLong()).toInt()
}
