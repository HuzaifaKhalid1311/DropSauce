package org.koitharu.kotatsu.list.ui.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

internal val CardOuterCorner = 24.dp
internal val CardInnerCorner = 4.dp
internal val CardPressedSeamCorner = 14.dp
internal val CardJoinedGap = 2.dp

/** A joined item's inner (seam) corner: it rounds off a little while pressed. */
@Composable
internal fun pressedSeam(interactionSource: MutableInteractionSource): Dp {
	val isPressed by interactionSource.collectIsPressedAsState()
	return animateDpAsState(
		targetValue = if (isPressed) CardPressedSeamCorner else CardInnerCorner,
		animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
		label = "cardSeam",
	).value
}

/** A full-width row of a joined group: round at the group's ends, a seam corner where another row follows on. */
@Composable
internal fun joinedRowShape(hasAbove: Boolean, hasBelow: Boolean, interactionSource: MutableInteractionSource): Shape {
	val seam = pressedSeam(interactionSource).coerceAtLeast(0.dp)
	val top = if (hasAbove) seam else CardOuterCorner
	val bottom = if (hasBelow) seam else CardOuterCorner
	return RoundedCornerShape(topStart = top, topEnd = top, bottomEnd = bottom, bottomStart = bottom)
}

/** An item's scale: it dips to [depth] and springs back whenever it is picked or dropped. */
@Composable
internal fun rememberSelectionDip(isSelected: Boolean, depth: Float = 0.94f): State<Float> {
	val scale = remember { Animatable(1f) }
	val isFirst = remember { booleanArrayOf(true) }
	LaunchedEffect(isSelected) {
		if (isFirst[0]) {
			isFirst[0] = false
			return@LaunchedEffect
		}
		scale.animateTo(depth, spring(stiffness = Spring.StiffnessHigh))
		scale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow))
	}
	return scale.asState()
}

/**
 * How rows move to a new place, or `null` for [foldMillis] after one of them folds or unfolds: the rows
 * below then move along with its own animation instead of overlapping it.
 */
@Composable
internal fun rememberRowPlacementSpec(ids: Set<Any>, unfoldedIds: Set<Any>, foldMillis: Long): FiniteAnimationSpec<IntOffset>? {
	var lastUnfoldedIds by remember { mutableStateOf(unfoldedIds) }
	var isFolding by remember { mutableStateOf(false) }
	if (unfoldedIds != lastUnfoldedIds) {
		val toggled = (unfoldedIds - lastUnfoldedIds) + (lastUnfoldedIds - unfoldedIds)
		lastUnfoldedIds = unfoldedIds
		if (toggled.any { it in ids }) {
			isFolding = true
		}
	}
	LaunchedEffect(unfoldedIds) {
		if (isFolding) {
			delay(foldMillis)
			isFolding = false
		}
	}
	return if (isFolding) null else ItemPlacementSpec
}

/** Whether the last item of a group in the compact list is alone in its row, which it then fills. */
internal fun hasWideEnd(count: Int, columns: Int) = columns == 2 && count % 2 == 1

/**
 * One joined group across the grid: a corner is round only where it is on the group's outer edge,
 * and square where the selection merges into a selected neighbour.
 */
internal fun joinedGridShape(
	index: Int,
	count: Int,
	columns: Int,
	inner: Dp,
	selection: Int,
	hasWideEnd: Boolean = false,
): Shape {
	val column = index % columns
	val isWide = hasWideEnd && index == count - 1
	val hasAbove = index >= columns
	val hasBelow = index + columns < count + if (hasWideEnd && !isWide) 1 else 0
	val hasLeft = column > 0
	val hasRight = column < columns - 1 && index + 1 < count
	val above = selection.isSelectedAt(0, -1)
	val aboveEnd = if (isWide) selection.isSelectedAt(1, -1) else above
	val below = selection.isSelectedAt(0, 1)
	val before = selection.isSelectedAt(-1, 0)
	val after = !isWide && selection.isSelectedAt(1, 0)
	fun corner(isOuter: Boolean, isMerged: Boolean) = when {
		isMerged -> 0.dp
		isOuter -> CardOuterCorner
		else -> inner.coerceAtLeast(0.dp)
	}
	return RoundedCornerShape(
		topStart = corner(!hasAbove && !hasLeft, above || before),
		topEnd = corner(!hasAbove && !hasRight, aboveEnd || after),
		bottomEnd = corner(!hasBelow && !hasRight, below || after),
		bottomStart = corner(!hasBelow && !hasLeft, below || before),
	)
}

/**
 * Which cells of the 3x3 block around [index] are selected, in grid order (column -1 is the start side).
 * 0 when the item itself is not selected. A wide last item ([hasWideEnd]) counts as both cells of its row.
 */
internal inline fun selectionMask(
	size: Int,
	index: Int,
	columns: Int,
	selectedIds: Set<Long>,
	hasWideEnd: Boolean = false,
	idAt: (Int) -> Long,
): Int {
	if (idAt(index) !in selectedIds) return 0
	val row = index / columns
	val column = index % columns
	var mask = 0
	for (dy in -1..1) {
		for (dx in -1..1) {
			val c = column + dx
			val i = if (hasWideEnd && row + dy == size / columns) size - 1 else (row + dy) * columns + c
			if (c in 0 until columns && i in 0 until size && idAt(i) in selectedIds) {
				mask = mask or selectionBit(dx, dy)
			}
		}
	}
	return mask
}

internal fun selectionBit(dx: Int, dy: Int) = 1 shl ((dy + 1) * 3 + dx + 1)

private fun Int.isSelectedAt(dx: Int, dy: Int) = (this and selectionBit(dx, dy)) != 0

/**
 * Selected items that touch share one outline. Each item draws the part of it over itself and over the
 * gaps after and below it, so a group is drawn once and still follows each item's own dip.
 * [isWide] is for the last item that fills a row of two: it takes up both cells, 0 and 1.
 */
internal fun Modifier.mergedSelection(
	selection: Int,
	shape: Shape,
	fill: Color,
	stroke: Color,
	isWide: Boolean = false,
) = drawWithCache {
	val gap = CardJoinedGap.roundToPx().toFloat()
	val strokeWidth = 2.dp.toPx()
	val isRtl = layoutDirection == LayoutDirection.Rtl
	val cellWidth = if (isWide) (size.width - gap) / 2f else size.width
	fun isSelected(dx: Int, dy: Int) = selection.isSelectedAt(if (!isRtl) dx else if (isWide) 1 - dx else -dx, dy)
	// Neighbours are taken to be this item's size; only their edges next to it matter here.
	fun cell(dx: Int, dy: Int) = Rect(
		left = dx * (cellWidth + gap),
		top = dy * (size.height + gap),
		right = dx * (cellWidth + gap) + cellWidth,
		bottom = dy * (size.height + gap) + size.height,
	)
	val pieces = ArrayList<Rect>()
	val bridges = ArrayList<Rect>(3)
	for (dy in -1..1) {
		for (dx in (if (isWide) 0 else -1)..1) {
			if (!isSelected(dx, dy)) continue
			val c = cell(dx, dy)
			if (dy != 0 || (dx != 0 && !isWide)) pieces += c
			val hasRight = dx < 1 && isSelected(dx + 1, dy)
			val hasBelow = dy < 1 && isSelected(dx, dy + 1)
			val gaps = listOfNotNull(
				if (hasRight) Rect(c.right, c.top, c.right + gap, c.bottom) else null,
				if (hasBelow) Rect(c.left, c.bottom, c.right, c.bottom + gap) else null,
				if (hasRight && hasBelow && isSelected(dx + 1, dy + 1)) Rect(c.right, c.bottom, c.right + gap, c.bottom + gap) else null,
			)
			pieces += gaps
			if (dx == 0 && dy == 0 && !isWide) bridges += gaps
		}
	}
	val outline = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
	for (piece in pieces) {
		outline.op(outline, Path().apply { addRect(piece) }, PathOperation.Union)
	}
	val owned = Rect(
		left = 0f,
		top = 0f,
		right = size.width + if (!isWide && isSelected(1, 0)) gap else 0f,
		bottom = size.height + if (isSelected(0, 1)) gap else 0f,
	)
	onDrawWithContent {
		drawContent()
		bridges.forEach { drawRect(fill, it.topLeft, it.size) }
		clipRect(owned.left, owned.top, owned.right, owned.bottom) {
			clipPath(outline) {
				drawPath(outline, stroke, style = Stroke(strokeWidth * 2f))
			}
		}
	}
}

/**
 * [mergedSelection] for full-width rows of different heights. Each draws its own part of the shared
 * outline and fills the [gap] to a selected row below it.
 */
internal fun Modifier.mergedRowSelection(
	hasSelectedAbove: Boolean,
	hasSelectedBelow: Boolean,
	topCorner: Dp,
	bottomCorner: Dp,
	gap: Dp,
	fill: Color,
	stroke: Color,
) = drawWithCache {
	val strokeWidth = 2.dp.toPx()
	val half = strokeWidth / 2f
	val gapPx = if (hasSelectedBelow) gap.toPx() else 0f
	val outline = Path().apply {
		addMergedRowStroke(
			bounds = Rect(
				left = half,
				top = if (hasSelectedAbove) 0f else half,
				right = (size.width - half).coerceAtLeast(half),
				bottom = if (hasSelectedBelow) size.height + gapPx else size.height - half,
			),
			topRadius = if (hasSelectedAbove) 0f else (topCorner.toPx() - half).coerceAtLeast(0f),
			bottomRadius = if (hasSelectedBelow) 0f else (bottomCorner.toPx() - half).coerceAtLeast(0f),
			hasSelectedAbove = hasSelectedAbove,
			hasSelectedBelow = hasSelectedBelow,
		)
	}
	onDrawWithContent {
		drawContent()
		if (gapPx > 0f) drawRect(fill, Offset(0f, size.height), Size(size.width, gapPx))
		drawPath(outline, stroke, style = Stroke(strokeWidth))
	}
}

/** One row's part of the outline around selected rows of different heights: open where it runs on into a selected neighbour. */
private fun Path.addMergedRowStroke(
	bounds: Rect,
	topRadius: Float,
	bottomRadius: Float,
	hasSelectedAbove: Boolean,
	hasSelectedBelow: Boolean,
) {
	when {
		!hasSelectedAbove && !hasSelectedBelow -> {
			addRoundRect(
				RoundRect(
					rect = bounds,
					topLeft = CornerRadius(topRadius, topRadius),
					topRight = CornerRadius(topRadius, topRadius),
					bottomRight = CornerRadius(bottomRadius, bottomRadius),
					bottomLeft = CornerRadius(bottomRadius, bottomRadius),
				),
			)
		}

		!hasSelectedAbove -> {
			val r = topRadius
			moveTo(bounds.left, bounds.bottom)
			lineTo(bounds.left, bounds.top + r)
			if (r > 0f) {
				arcTo(Rect(bounds.left, bounds.top, bounds.left + 2 * r, bounds.top + 2 * r), 180f, 90f, false)
			}
			lineTo(bounds.right - r, bounds.top)
			if (r > 0f) {
				arcTo(Rect(bounds.right - 2 * r, bounds.top, bounds.right, bounds.top + 2 * r), 270f, 90f, false)
			}
			lineTo(bounds.right, bounds.bottom)
		}

		!hasSelectedBelow -> {
			val r = bottomRadius
			moveTo(bounds.left, bounds.top)
			lineTo(bounds.left, bounds.bottom - r)
			if (r > 0f) {
				arcTo(Rect(bounds.left, bounds.bottom - 2 * r, bounds.left + 2 * r, bounds.bottom), 180f, -90f, false)
			}
			lineTo(bounds.right - r, bounds.bottom)
			if (r > 0f) {
				arcTo(Rect(bounds.right - 2 * r, bounds.bottom - 2 * r, bounds.right, bounds.bottom), 90f, -90f, false)
			}
			lineTo(bounds.right, bounds.top)
		}

		else -> {
			moveTo(bounds.left, bounds.top)
			lineTo(bounds.left, bounds.bottom)
			moveTo(bounds.right, bounds.top)
			lineTo(bounds.right, bounds.bottom)
		}
	}
}
