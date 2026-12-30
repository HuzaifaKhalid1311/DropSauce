package org.koitharu.kotatsu.reader.ui.upscale

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import kotlin.math.max
import kotlin.math.min

/**
 * Where a page is drawn in a [viewWidth] x [viewHeight] preview: [scale] times its size, with its top left
 * corner at [x], [y]. Starts with the page's point [centerX], [centerY] in the middle. The page never
 * leaves a gap on one side only: it's centered while it's smaller than the preview.
 */
internal class PreviewTransform(
	private val imageWidth: Int,
	private val imageHeight: Int,
	private val viewWidth: Int,
	private val viewHeight: Int,
	startScale: Float,
	centerX: Float,
	centerY: Float,
) {

	var scale by mutableFloatStateOf(startScale)
		private set
	var x by mutableFloatStateOf(viewWidth / 2f - centerX * startScale)
		private set
	var y by mutableFloatStateOf(viewHeight / 2f - centerY * startScale)
		private set

	init {
		keepInside()
	}

	fun pan(dx: Float, dy: Float) {
		x += dx
		y += dy
		keepInside()
	}

	fun zoom(factor: Float, focusX: Float, focusY: Float) {
		zoomAround(factor, focusX, focusY)
		keepInside()
	}

	private fun zoomAround(factor: Float, focusX: Float, focusY: Float) {
		scale *= factor
		x = focusX + (x - focusX) * factor
		y = focusY + (y - focusY) * factor
	}

	private fun keepInside() {
		val fitScale = min(viewWidth / imageWidth.toFloat(), viewHeight / imageHeight.toFloat())
		val clamped = scale.coerceIn(fitScale * 0.5f, max(fitScale, 1f) * 10f)
		if (clamped != scale) {
			zoomAround(clamped / scale, viewWidth / 2f, viewHeight / 2f)
		}
		x = clampOffset(x, imageWidth * scale, viewWidth.toFloat())
		y = clampOffset(y, imageHeight * scale, viewHeight.toFloat())
	}

	private fun clampOffset(offset: Float, imageSize: Float, viewSize: Float) = if (imageSize <= viewSize) {
		(viewSize - imageSize) / 2f
	} else {
		offset.coerceIn(viewSize - imageSize, 0f)
	}
}
