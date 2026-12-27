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

	/**
	 * Margins of the page in source pixels (left, top, right, bottom). A direct port of the border detection Mihon
	 * uses (borders.cpp in its subsampling-scale-image-view fork), so pages crop the way they do there.
	 */
	private fun detectEdges(bitmap: Bitmap, size: Point, sampleSize: Int): IntArray {
		val w = bitmap.width
		val h = bitmap.height
		val argb = IntArray(w * h)
		bitmap.getPixels(argb, 0, w, 0, 0, w, h)
		val gray = IntArray(w * h) { i ->
			val p = argb[i]
			(p.red * 299 + p.green * 587 + p.blue * 114) / 1000
		}
		val top = findTop(gray, w, h)
		val bottom = findBottom(gray, w, h)
		val left = findLeft(gray, w, h, top, bottom)
		val right = findRight(gray, w, h, top, bottom)
		return intArrayOf(left, top, w - right, h - bottom).map { it * sampleSize }.toIntArray()
	}

	private fun isBlack(v: Int) = v < THRESHOLD_BLACK

	private fun isWhite(v: Int) = v > THRESHOLD_WHITE

	/**
	 * Picks what counts as content on a page: dark marks on a light page, or light marks on a dark page.
	 * Returns null when the first line is a mix of both, in which case nothing is cropped.
	 */
	private inline fun contentTest(
		from: Int, to: Int, filledLimit: Int, pixelAt: (Int) -> Int,
	): ((Int) -> Boolean)? {
		var white = 0
		var black = 0
		var i = from
		while (i < to) {
			val v = pixelAt(i)
			if (isBlack(v)) black++ else if (isWhite(v)) white++
			i += 2
		}
		return when {
			white > filledLimit && black > filledLimit -> null
			black > filledLimit -> ::isWhite
			else -> ::isBlack
		}
	}

	private fun limitFor(length: Int) = (length * FILLED_RATIO / 2f).roundToInt()

	private fun findTop(g: IntArray, w: Int, h: Int): Int {
		val limit = limitFor(w)
		val test = contentTest(0, w, limit) { g[it] } ?: return 0
		for (y in 1 until h) {
			var count = 0
			var x = 0
			while (x < w) {
				if (test(g[y * w + x])) count++
				x += 2
			}
			if (count > limit) return y
		}
		return 0
	}

	private fun findBottom(g: IntArray, w: Int, h: Int): Int {
		val limit = limitFor(w)
		val test = contentTest(0, w, limit) { g[(h - 1) * w + it] } ?: return h
		for (y in h - 2 downTo 1) {
			var count = 0
			var x = 0
			while (x < w) {
				if (test(g[y * w + x])) count++
				x += 2
			}
			if (count > limit) return y + 1
		}
		return h
	}

	private fun findLeft(g: IntArray, w: Int, h: Int, top: Int, bottom: Int): Int {
		val limit = limitFor(h)
		val test = contentTest(top, bottom, limit) { g[it * w] } ?: return 0
		for (x in 1 until w) {
			var count = 0
			var y = top
			while (y < bottom) {
				if (test(g[y * w + x])) count++
				y += 2
			}
			if (count > limit) return x
		}
		return 0
	}

	private fun findRight(g: IntArray, w: Int, h: Int, top: Int, bottom: Int): Int {
		val limit = limitFor(h)
		val test = contentTest(top, bottom, limit) { g[it * w + w - 1] } ?: return w
		for (x in w - 2 downTo 1) {
			var count = 0
			var y = top
			while (y < bottom) {
				if (test(g[y * w + x])) count++
				y += 2
			}
			if (count > limit) return x + 1
		}
		return w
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

		/** Share of a line that must be filled to count as content; Mihon's value. */
		private const val FILLED_RATIO = 0.0025f

		/** Mihon's threshold of 0.75: a pixel below 255 * 0.75 is "black", above 255 - 255 * 0.75 is "white". */
		private const val THRESHOLD_BLACK = 191
		private const val THRESHOLD_WHITE = 63
		private const val CACHE_SIZE = 24
		private val EMPTY_RECT = Rect(0, 0, 0, 0)

		fun isColorTheSame(@ColorInt a: Int, @ColorInt b: Int, tolerance: Int): Boolean {
			return abs(a.red - b.red) <= tolerance &&
				abs(a.green - b.green) <= tolerance &&
				abs(a.blue - b.blue) <= tolerance &&
				abs(a.alpha - b.alpha) <= tolerance
		}
	}
}
