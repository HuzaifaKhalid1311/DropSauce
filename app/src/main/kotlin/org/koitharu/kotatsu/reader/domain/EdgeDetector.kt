package org.koitharu.kotatsu.reader.domain

import android.content.Context
import android.graphics.Bitmap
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
						detectBounds(fullBitmap, size, sampleSize)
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

	private fun detectBounds(bitmap: Bitmap, size: Point, sampleSize: Int): Rect? {
		val w = bitmap.width
		val h = bitmap.height
		val pixels = IntArray(w * h)
		bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
		for (i in pixels.indices) {
			val p = pixels[i]
			pixels[i] = (p.red * 299 + p.green * 587 + p.blue * 114) / 1000
		}
		val (left, top, right, bottom) = findMargins(pixels, w, h) ?: return null
		return Rect(left * sampleSize, top * sampleSize, size.x - right * sampleSize, size.y - bottom * sampleSize)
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

		/** Share of a line that must be filled to count as content; Mihon's value. */
		private const val FILLED_RATIO = 0.0025f

		/** Mihon's threshold of 0.75: a pixel below 255 * 0.75 is "black", above 255 - 255 * 0.75 is "white". */
		private const val THRESHOLD_BLACK = 191
		private const val THRESHOLD_WHITE = 63

		/** A crop leaving less than 1/10 of the page is a blank or two-tone page, not a margin. */
		private const val MIN_CONTENT_DIVIDER = 10
		private const val CACHE_SIZE = 24
		private val EMPTY_RECT = Rect(0, 0, 0, 0)

		/**
		 * Margins (left, top, right, bottom) of a page in shades of gray, or null when there is nothing to crop.
		 * Follows Mihon's border detection (borders.cpp in its image-decoder, MPL 2.0), so pages crop the way they do there.
		 */
		internal fun findMargins(gray: IntArray, w: Int, h: Int): IntArray? {
			val top = findMargin(h, 0, w, w) { y, x -> gray[y * w + x] }
			val bottom = findMargin(h, 0, w, w) { y, x -> gray[(h - 1 - y) * w + x] }
			val left = findMargin(w, top, h - bottom, h) { x, y -> gray[y * w + x] }
			val right = findMargin(w, top, h - bottom, h) { x, y -> gray[y * w + w - 1 - x] }
			return intArrayOf(left, top, right, bottom).takeIf {
				it.any { margin -> margin > 0 } &&
					w - left - right >= w / MIN_CONTENT_DIVIDER && h - top - bottom >= h / MIN_CONTENT_DIVIDER
			}
		}

		/**
		 * The first line with enough content, counting from the edge. Content is dark marks on a light edge or light
		 * marks on a dark one; an edge with both isn't cropped.
		 */
		private inline fun findMargin(lines: Int, from: Int, to: Int, length: Int, pixel: (line: Int, i: Int) -> Int): Int {
			val limit = (length * FILLED_RATIO / 2f).roundToInt()
			var black = 0
			var white = 0
			for (i in from until to step 2) {
				val v = pixel(0, i)
				if (v < THRESHOLD_BLACK) black++ else white++
			}
			if (black > limit && white > limit) return 0
			val isDark = black > limit
			for (line in 1 until lines - 1) {
				var filled = 0
				for (i in from until to step 2) {
					val v = pixel(line, i)
					if (if (isDark) v > THRESHOLD_WHITE else v < THRESHOLD_BLACK) filled++
				}
				if (filled > limit) return line
			}
			return 0
		}

		fun isColorTheSame(@ColorInt a: Int, @ColorInt b: Int, tolerance: Int): Boolean {
			return abs(a.red - b.red) <= tolerance &&
				abs(a.green - b.green) <= tolerance &&
				abs(a.blue - b.blue) <= tolerance &&
				abs(a.alpha - b.alpha) <= tolerance
		}
	}
}
