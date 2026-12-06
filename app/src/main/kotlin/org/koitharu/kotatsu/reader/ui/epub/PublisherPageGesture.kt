package org.koitharu.kotatsu.reader.ui.epub

import kotlin.math.abs
import kotlin.math.roundToLong

/** Pure gesture decisions; coordinates and velocity are in Android pixels. */
internal object PublisherPageGesture {
	fun direction(dx: Float, velocity: Float, width: Int, slop: Int, minVelocity: Int, rtl: Boolean): Int {
		val distance = abs(dx)
		if (distance < slop * 2f) return 0
		val fling = abs(velocity) >= minVelocity && velocity * dx > 0
		if (!fling && distance < width * .25f) return 0
		return if ((dx < 0) != rtl) 1 else -1
	}

	fun duration(distance: Int, width: Int, velocity: Float): Long {
		val ratio = abs(distance).toDouble() / width.coerceAtLeast(1)
		val speed = abs(velocity)
		return if (speed >= 1f) (abs(distance) * 1000.0 / speed * 1.5).roundToLong().coerceIn(90L, 280L)
		else (100 + 110 * ratio).roundToLong().coerceIn(100L, 210L)
	}
}
