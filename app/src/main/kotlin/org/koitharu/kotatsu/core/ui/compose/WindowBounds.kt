package org.koitharu.kotatsu.core.ui.compose

import android.graphics.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import kotlin.math.roundToInt

/** Where a Compose element sits in the window, to open a menu or popup from it. Empty when it's gone. */
fun LayoutCoordinates?.windowBounds(): Rect {
	if (this == null || !isAttached) return Rect()
	val pos = positionInWindow()
	val left = pos.x.roundToInt()
	val top = pos.y.roundToInt()
	return Rect(left, top, left + size.width, top + size.height)
}
