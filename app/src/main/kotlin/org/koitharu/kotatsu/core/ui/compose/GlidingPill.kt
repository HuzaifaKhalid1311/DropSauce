package org.koitharu.kotatsu.core.ui.compose

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.PI
import kotlin.math.sin

/**
 * The pill behind the selected tab of a switcher, gliding along with the pager and stretching a little
 * halfway between two tabs.
 *
 * @param start distance from the start side of the switcher
 * @param fraction how far it is from one tab to the next, 0 to 1
 */
fun DrawScope.drawGlidingPill(start: Float, width: Float, fraction: Float, maxStretch: Float, color: Color) {
	val stretch = sin(fraction * PI).toFloat() * maxStretch
	val rawLeft = (start - stretch * 0.5f).coerceAtLeast(0f)
	val drawWidth = (width + stretch).coerceAtMost(size.width - rawLeft)
	val drawLeft = if (layoutDirection == LayoutDirection.Rtl) {
		size.width - rawLeft - drawWidth
	} else {
		rawLeft
	}
	val r = size.height * 0.5f
	drawRoundRect(
		color = color,
		topLeft = Offset(drawLeft, 0f),
		size = Size(drawWidth, size.height),
		cornerRadius = CornerRadius(r, r),
	)
}
