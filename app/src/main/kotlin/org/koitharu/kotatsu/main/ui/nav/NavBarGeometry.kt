package org.koitharu.kotatsu.main.ui.nav

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.util.lerp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.tanh

private const val HOVER_HYSTERESIS = 0.58f

internal class NavBarLayoutState(count: Int) {
	var rowCoords: LayoutCoordinates? = null
	private var lastRowSize: Long = Long.MIN_VALUE
	val itemCoords = arrayOfNulls<LayoutCoordinates>(count)
	private val lastPos = LongArray(count) { Long.MIN_VALUE }
	private val lastSize = LongArray(count) { Long.MIN_VALUE }
	val geomStart = FloatArray(4)
	val geomEnd = FloatArray(4)
	var layoutTick by mutableIntStateOf(0)

	fun onRowPlaced(coords: LayoutCoordinates) {
		val size = coords.size.packedValue
		if (rowCoords !== coords || lastRowSize != size) {
			rowCoords = coords
			lastRowSize = size
			layoutTick++
		}
	}

	fun onItemPlaced(index: Int, coords: LayoutCoordinates) {
		if (index !in itemCoords.indices) return
		val rc = rowCoords
		val pos = if (rc != null && rc.isAttached) {
			rc.localPositionOf(coords, Offset.Zero).packedValue
		} else {
			coords.positionInParent().packedValue
		}
		val size = coords.size.packedValue
		if (itemCoords[index] !== coords || lastPos[index] != pos || lastSize[index] != size) {
			itemCoords[index] = coords
			lastPos[index] = pos
			lastSize[index] = size
			layoutTick++
		}
	}

	fun itemCenterX(index: Int): Float? {
		val rc = rowCoords ?: return null
		if (!rc.isAttached || index !in itemCoords.indices) return null
		val ic = itemCoords[index] ?: return null
		if (!ic.isAttached) return null
		return rc.localPositionOf(ic, Offset.Zero).x + ic.size.width * 0.5f
	}

	fun slotToCenterX(slot: Float, count: Int): Float? {
		if (count <= 0) return null
		val clamped = slot.coerceIn(0f, (count - 1).toFloat())
		val i0 = clamped.toInt().coerceIn(0, count - 1)
		val i1 = (i0 + 1).coerceAtMost(count - 1)
		val c0 = itemCenterX(i0) ?: return null
		val c1 = itemCenterX(i1) ?: return null
		return lerp(c0, c1, clamped - i0)
	}

	fun slotGeometry(slot: Float, count: Int, out: FloatArray): Boolean {
		val rc = rowCoords ?: return false
		if (!rc.isAttached || count <= 0) return false
		val lastIdx = count - 1
		val clamped = slot.coerceIn(0f, lastIdx.toFloat())
		val i0 = clamped.toInt().coerceIn(0, lastIdx)
		val i1 = (i0 + 1).coerceAtMost(lastIdx)
		val frac = (clamped - i0).coerceIn(0f, 1f)
		val c0 = itemCoords[i0]
		val c1 = itemCoords[i1]
		if (c0 == null || !c0.isAttached || c1 == null || !c1.isAttached) return false
		val p0 = rc.localPositionOf(c0, Offset.Zero)
		val p1 = rc.localPositionOf(c1, Offset.Zero)
		val w0 = c0.size.width.toFloat()
		val h0 = c0.size.height.toFloat()
		val w1 = c1.size.width.toFloat()
		val h1 = c1.size.height.toFloat()
		if (w0 <= 0f || h0 <= 0f) return false
		val easedFrac = smoothstep(frac)
		out[0] = lerp(p0.x + w0 * 0.5f, p1.x + w1 * 0.5f, frac)
		out[1] = lerp(p0.y, p1.y, easedFrac)
		out[2] = lerp(w0, w1, easedFrac)
		out[3] = lerp(h0, h1, easedFrac)
		return true
	}
}

internal fun findTouchedItemIndex(
	localX: Float,
	selectedIndex: Int,
	edgeMarginPx: Float,
	layoutState: NavBarLayoutState,
	itemCount: Int,
): Int {
	val rCoords = layoutState.rowCoords
	if (rCoords == null || !rCoords.isAttached) return selectedIndex.coerceIn(0, itemCount - 1)
	if (selectedIndex in 0 until itemCount) {
		val selCoords = layoutState.itemCoords[selectedIndex]
		if (selCoords != null && selCoords.isAttached) {
			val selLeft = rCoords.localPositionOf(selCoords, Offset.Zero).x
			val selRight = selLeft + selCoords.size.width
			if (localX in (selLeft - edgeMarginPx)..(selRight + edgeMarginPx)) {
				return selectedIndex
			}
		}
	}
	var closestIdx = selectedIndex.coerceIn(0, itemCount - 1)
	var closestDist = Float.MAX_VALUE
	for (i in 0 until itemCount) {
		val center = layoutState.itemCenterX(i) ?: continue
		val dist = abs(localX - center)
		if (dist < closestDist) {
			closestDist = dist
			closestIdx = i
		}
	}
	return closestIdx
}

/**
 * Maps a desired pill center X (in [NavBarLayoutState.rowCoords] space) onto:
 * - piecewise fractional slot index in `[0, itemCount - 1]` across actual measured item centers
 *   (handles both variable-width labeled tabs and uniform-width unlabeled tabs, in LTR and RTL),
 * - normalized wall stretch in `[-1, +1]` when pulling past the leftmost or rightmost item.
 */
internal fun projectDragCenter(
	desiredCenterX: Float,
	layoutState: NavBarLayoutState,
	itemCount: Int,
	maxWallPullPx: Float,
	out: FloatArray,
): Boolean {
	if (itemCount < 2) return false
	val firstCenter = layoutState.itemCenterX(0) ?: return false
	val lastCenter = layoutState.itemCenterX(itemCount - 1) ?: return false
	val direction = if (firstCenter <= lastCenter) 1f else -1f
	val minX = min(firstCenter, lastCenter)
	val maxX = max(firstCenter, lastCenter)

	val rawWallPx = when {
		desiredCenterX < minX -> desiredCenterX - minX
		desiredCenterX > maxX -> desiredCenterX - maxX
		else -> 0f
	}
	val wallStretch = if (rawWallPx == 0f || maxWallPullPx <= 0f) {
		0f
	} else {
		sign(rawWallPx) * tanh(abs(rawWallPx) / maxWallPullPx)
	}

	val clampedX = desiredCenterX.coerceIn(minX, maxX)
	var slot = 0f
	// A crowded bar can give several trailing tabs the same center. The end still selects the last tab.
	if (clampedX == lastCenter && firstCenter != lastCenter) {
		slot = (itemCount - 1).toFloat()
	} else if (clampedX != firstCenter) {
		for (i in 0 until itemCount - 1) {
			val c0 = layoutState.itemCenterX(i) ?: return false
			val c1 = layoutState.itemCenterX(i + 1) ?: return false
			if ((c1 - clampedX) * direction >= 0f) {
				val span = ((c1 - c0) * direction).coerceAtLeast(1f)
				slot = i + ((clampedX - c0) * direction / span).coerceIn(0f, 1f)
				break
			}
		}
	}
	out[0] = slot
	out[1] = wallStretch
	return true
}

internal fun computeHoveredIndex(slot: Float, current: Int, count: Int): Int {
	val clamped = slot.coerceIn(0f, (count - 1).toFloat())
	if (abs(clamped - current) <= HOVER_HYSTERESIS) return current
	return clamped.roundToInt().coerceIn(0, count - 1)
}

internal fun smoothstep(x: Float): Float {
	val t = x.coerceIn(0f, 1f)
	return t * t * (3f - 2f * t)
}
