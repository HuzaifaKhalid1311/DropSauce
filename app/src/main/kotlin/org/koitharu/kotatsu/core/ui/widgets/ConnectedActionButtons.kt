package org.koitharu.kotatsu.core.ui.widgets

import android.view.View
import android.view.ViewGroup
import androidx.core.view.children
import androidx.core.view.isVisible
import com.google.android.material.button.MaterialButton
import com.google.android.material.shape.CornerFamily

/**
 * Shapes a row's connected action buttons (a `MaterialButtonGroup`) by hand: round outer ends, tight
 * inner joins, counted over the visible buttons only, so hiding one never leaves a square end.
 */
fun ViewGroup.applyConnectedActionShapes(outerCornerSize: Float, innerCornerSize: Float) {
	val buttons = children.filterIsInstance<MaterialButton>().filter { it.isVisible }.toList()
	val isRtl = if (isAttachedToWindow) {
		layoutDirection == View.LAYOUT_DIRECTION_RTL
	} else {
		resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
	}
	buttons.forEachIndexed { index, button ->
		val isFirst = index == 0
		val isLast = index == buttons.lastIndex
		button.applyConnectedActionShape(
			roundLeft = if (isRtl) isLast else isFirst,
			roundRight = if (isRtl) isFirst else isLast,
			outerCornerSize = outerCornerSize,
			innerCornerSize = innerCornerSize,
		)
	}
}

private fun MaterialButton.applyConnectedActionShape(
	roundLeft: Boolean,
	roundRight: Boolean,
	outerCornerSize: Float,
	innerCornerSize: Float,
) {
	val leftCornerSize = if (roundLeft) outerCornerSize else innerCornerSize
	val rightCornerSize = if (roundRight) outerCornerSize else innerCornerSize
	shapeAppearanceModel = shapeAppearanceModel.toBuilder()
		.setTopLeftCorner(CornerFamily.ROUNDED, leftCornerSize)
		.setBottomLeftCorner(CornerFamily.ROUNDED, leftCornerSize)
		.setTopRightCorner(CornerFamily.ROUNDED, rightCornerSize)
		.setBottomRightCorner(CornerFamily.ROUNDED, rightCornerSize)
		.build()
}
