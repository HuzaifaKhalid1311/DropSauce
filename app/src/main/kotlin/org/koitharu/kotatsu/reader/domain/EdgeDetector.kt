package org.koitharu.kotatsu.reader.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Point
import android.graphics.Rect
import androidx.annotation.ColorInt
import androidx.core.graphics.alpha
import androidx.core.graphics.blue
import androidx.core.graphics.green
import androidx.core.graphics.red
import com.davemorrissey.labs.subscaleview.ImageSource
import org.koitharu.kotatsu.core.image.AvifCapableRegionDecoder
import org.koitharu.kotatsu.core.util.ext.isLowRamDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.core.util.SynchronizedSieveCache
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

class EdgeDetector(private val context: Context) {

	private val mutex = Mutex()
	private val cache = SynchronizedSieveCache<ImageSource, Rect>(CACHE_SIZE)

	suspend fun getBounds(imageSource: ImageSource): Rect? {
		cache[imageSource]?.let { rect ->
			return if (rect.isEmpty) null else rect
		}
		return mutex.withLock {
			withContext(Dispatchers.IO) {
				val decoder = AvifCapableRegionDecoder(Bitmap.Config.RGB_565, context.isLowRamDevice())
				try {
					val size = runInterruptible {
						decoder.init(context, imageSource)
					}
					val scaleFactor = calculateScaleFactor(size)
					val sampleSize = (1f / scaleFactor).toInt().coerceAtLeast(1)

					val fullBitmap = decoder.decodeRegion(
						Rect(0, 0, size.x, size.y),
						sampleSize,
					)

					try {
						val edges = detectEdges(fullBitmap, size, sampleSize)
						var hasEdges = false
						for (edge in edges) {
							if (edge > 0) {
								hasEdges = true
							} else if (edge < 0) {
								return@withContext null
							}
						}
						if (hasEdges) {
							Rect(edges[0], edges[1], size.x - edges[2], size.y - edges[3])
						} else {
							null
						}
					} finally {
						fullBitmap.recycle()
					}
				} finally {
					decoder.recycle()
				}
			}
		}.also {
			cache.put(imageSource, it ?: EMPTY_RECT)
		}
	}

	/** Margins of the whole page, in source pixels: left, top, right, bottom. A negative value means "don't crop". */
	private fun detectEdges(bitmap: Bitmap, size: Point, sampleSize: Int): IntArray {
		val w = bitmap.width
		val h = bitmap.height
		val pixels = IntArray(w * h)
		bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
		// Like Mihon, top and bottom first, then left and right only between them: a page number or a stray mark
		// outside the artwork shouldn't hold the side margins back.
		val top = findMargin(pixels, w, h, 0, h, isHorizontal = true, fromStart = true)
		val bottom = findMargin(pixels, w, h, 0, h, isHorizontal = true, fromStart = false)
		val from = top.coerceAtLeast(0).coerceAtMost(h)
		val to = (h - bottom.coerceAtLeast(0)).coerceAtLeast(from)
		val left = findMargin(pixels, w, h, from, to, isHorizontal = false, fromStart = true)
		val right = findMargin(pixels, w, h, from, to, isHorizontal = false, fromStart = false)
		return intArrayOf(left, top, right, bottom).map { if (it < 0) it else it * sampleSize }.toIntArray()
	}

	/**
	 * Distance from the page edge to the first line that holds real content, in bitmap pixels; -1 if that is deeper
	 * than a third of the page. A line only counts as content when more than [FILLED_RATIO] of it is not white,
	 * so single specks and dust in the margin are ignored.
	 *
	 * @param isHorizontal scan rows (top/bottom margins) instead of columns (left/right margins)
	 * @param rangeFrom,rangeTo the part of the other axis to look at (rows, for the side margins)
	 */
	private fun findMargin(
		pixels: IntArray, w: Int, h: Int, rangeFrom: Int, rangeTo: Int, isHorizontal: Boolean, fromStart: Boolean,
	): Int {
		val depth = if (isHorizontal) h else w
		val lineLength = if (isHorizontal) w else rangeTo - rangeFrom
		if (lineLength <= 0) return 0
		val limit = max(2, (lineLength * FILLED_RATIO).roundToInt())
		val maxDepth = depth / 3
		for (i in 0 until depth) {
			if (i > maxDepth) return -1
			val line = if (fromStart) i else depth - 1 - i
			var count = 0
			if (isHorizontal) {
				val base = line * w
				for (x in 0 until w) {
					if (pixels[base + x].isNotWhite() && ++count > limit) return i
				}
			} else {
				for (y in rangeFrom until rangeTo) {
					if (pixels[y * w + line].isNotWhite() && ++count > limit) return i
				}
			}
		}
		return depth
	}

	/**
	 * Calculate scale factor for performance optimization.
	 * Large images can be downscaled for edge detection without losing accuracy.
	 */
	private fun calculateScaleFactor(size: Point): Float {
		val maxDimension = max(size.x, size.y)
		return when {
			maxDimension <= 1024 -> 1.0f
			maxDimension <= 2048 -> 0.75f
			maxDimension <= 4096 -> 0.5f
			else -> 0.25f
		}
	}

	companion object {

		private const val BLOCK_SIZE = 100
		private const val COLOR_TOLERANCE = 16

		/** Share of a line that must be non-white to count as content. Same value Mihon uses. */
		private const val FILLED_RATIO = 0.0025f
		private const val CACHE_SIZE = 24
		private val EMPTY_RECT = Rect(0, 0, 0, 0)

		fun isColorTheSame(@ColorInt a: Int, @ColorInt b: Int, tolerance: Int): Boolean {
			return abs(a.red - b.red) <= tolerance &&
				abs(a.green - b.green) <= tolerance &&
				abs(a.blue - b.blue) <= tolerance &&
				abs(a.alpha - b.alpha) <= tolerance
		}

		private fun Int.isNotWhite() = !isColorTheSame(this, Color.WHITE, COLOR_TOLERANCE)
	}
}
