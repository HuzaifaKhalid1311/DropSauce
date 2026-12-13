package org.koitharu.kotatsu.reader.ui.pager

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.activity.OnBackPressedCallback
import androidx.core.animation.doOnEnd
import androidx.core.graphics.withSave
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.ancestors
import androidx.core.view.descendants
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.reader.ui.pager.webtoon.WebtoonImageView
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** A temporary close-up. The pager, scroll position and the user's own zoom never move. */
internal class SpeechBubbleZoom(private val root: ViewGroup, private val reader: ViewGroup) : OnBackPressedCallback(false) {
	private var animation: ValueAnimator? = null

	override fun handleOnBackPressed() {
		dismiss()
	}

	fun dismiss(animate: Boolean = true) {
		val motion = animation ?: return
		val wasOpen = isEnabled
		isEnabled = false
		if (animate && wasOpen) motion.reverse() else motion.end()
	}

	suspend fun show(rawX: Float, rawY: Float, showAt: Long, size: Int): Boolean {
		val pages = reader.descendants.filterIsInstance<SubsamplingScaleImageView>()
			.filter { it.isShown && it.isReady && it.getTag(R.id.tag_pdf_layer) == null }
			.mapNotNull { it.visiblePage() }.toList()
		val page = pages.firstOrNull { it.bounds.contains(rawX, rawY) } ?: return false
		val center = page.image.getCenter()
		// A webtoon balloon can straddle two image files. A two-page spread cannot.
		val sources = if (page.image is WebtoonImageView) pages else listOf(page)
		val viewport = RectF(page.bounds)
		for (source in sources) viewport.union(source.bounds)
		if (viewport.width() < 50) return false
		val density = root.resources.displayMetrics.density
		val margin = 12 * density
		val insets = ViewCompat.getRootWindowInsets(root)?.getInsets(
			WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
		) ?: return false
		val room = RectF(
			insets.left.toFloat(), insets.top.toFloat(),
			(root.width - insets.right).toFloat(), (root.height - insets.bottom).toFloat(),
		)
		room.inset(margin, margin)

		var clipped = false
		var hasInk = false
		var retryDetail = false
		suspend fun sample(
			radiusFraction: Float, resolution: Float, wide: Boolean = false, padEdges: Boolean = false,
			centerX: Float = rawX, centerY: Float = rawY,
		): Target? {
			val radius = viewport.width() * radiusFraction
			val scale = minOf(resolution / viewport.width(), 2f)
			// Anchor sampling to the page. Shifting the grid with the tap can erase a
			// narrow join on one tap and leave it intact on the next.
			val left = viewport.left + floor((centerX - radius - viewport.left) * scale) / scale
			val top = viewport.top + floor((centerY - radius - viewport.top) * scale) / scale
			val patch = RectF(left, top, centerX + radius, centerY + radius)
			// Leave a transparent pixel beyond the page. A balloon ending there is
			// complete, so we can keep the fine lettering from the first sample.
			val pad = if (padEdges) 1f / scale else 0f
			patch.intersect(viewport.left - pad, viewport.top - pad, viewport.right + pad, viewport.bottom + pad)
			val w = ceil(patch.width() * scale).toInt()
			val h = ceil(patch.height() * scale).toInt()
			val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
			val pixels = IntArray(w * h)
			try {
				sources.draw(Canvas(bitmap), patch, scale, unfiltered = true)
				bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
			} catch (_: IllegalArgumentException) {
				// Hardware-only tiles cannot be sampled with a software canvas.
				return null
			} finally {
				bitmap.recycle()
			}
			val tapRadius = (24 * density * scale).roundToInt()
			val detector = SpeechBubbleDetector(pixels, w, h)
			detector.pageBounds = BubbleBounds(
				((viewport.left - patch.left) * scale).roundToInt(), ((viewport.top - patch.top) * scale).roundToInt(),
				((viewport.right - patch.left) * scale).roundToInt(), ((viewport.bottom - patch.top) * scale).roundToInt(),
			)
			val result = withContext(Dispatchers.Default) {
				val x = ((rawX - patch.left) * scale).toInt()
				val y = ((rawY - patch.top) * scale).toInt()
				detector.find(x, y, wide, tapRadius) { box ->
					bubbleZoomFactor(box.width / scale, box.height / scale, room.width(), room.height()) >= 1.1f
				}
			}
			clipped = detector.clipped
			hasInk = detector.hasInk
			retryDetail = detector.retryDetail
			return result?.let { Target(patch, it, scale) }
		}

		val first = sample(0.33f, 760f, padEdges = true)
		val found = first ?: when {
			clipped -> sample(0.71f, 450f, wide = true)
			retryDetail -> sample(0.25f, 1240f)
			hasInk -> sample(0.19f, 1240f)
			else -> null
		} ?: return false
		// Centre the retry on the balloon so a hold near one end can still
		// include the other. Small, complete first hits already have room.
		val box = found.bubble.bounds
		val target = if (first == null || clipped || retryDetail ||
			maxOf(box.width, box.height) >= viewport.width() * found.scale * 0.33f
		) {
			sample(
				0.42f, 760f, padEdges = true,
				centerX = found.patch.left + (box.left + box.right) / (2 * found.scale),
				centerY = found.patch.top + (box.top + box.bottom) / (2 * found.scale),
			)?.takeIf { it.bubble.bodies >= found.bubble.bodies && it.fit(room) >= 1.1f } ?: found
		} else found
		// Count detection time toward the hold. A slow result can open immediately.
		delay(showAt - SystemClock.uptimeMillis())
		return page.image.isShown && page.image.getCenter() == center && page.image.visiblePage() == page &&
			enlarge(sources, target, page, center, room, size)
	}

	private class Target(val patch: RectF, val bubble: DetectedBubble, val scale: Float) {
		fun fit(room: RectF, bubble: DetectedBubble = this.bubble) = bubbleZoomFactor(
			bubble.bounds.width / scale, bubble.bounds.height / scale,
			room.width(), room.height(), bubble.joined,
		)
	}

	private fun enlarge(pages: List<Page>, target: Target, page: Page, center: PointF?, room: RectF, size: Int): Boolean {
		val density = root.resources.displayMetrics.density
		// If the page is already zoomed in too far to enlarge both, keep the held one usable.
		var bubble = target.bubble
		var zoom = target.fit(room)
		if (zoom < 1.1f) {
			bubble = bubble.single ?: return false
			zoom = target.fit(room, bubble)
			if (zoom < 1.1f) return false
		}
		zoom = adjustBubbleZoom(zoom, size)
		val box = bubble.bounds
		val crop = RectF(
			target.patch.left + box.left / target.scale, target.patch.top + box.top / target.scale,
			target.patch.left + box.right / target.scale, target.patch.top + box.bottom / target.scale,
		)
		if (!crop.intersect(target.patch)) return false
		val location = IntArray(2)
		root.getLocationOnScreen(location)
		val cx = crop.centerX() - location[0]
		val cy = crop.centerY() - location[1]
		val w = crop.width() * zoom
		val h = crop.height() * zoom
		val x = (cx - w / 2).coerceIn(room.left, maxOf(room.left, room.right - w)).roundToInt()
		val y = (cy - h / 2).coerceIn(room.top, maxOf(room.top, room.bottom - h)).roundToInt()
		val path = bubble.toPath(zoom / target.scale)
		// Clamping near an edge can leave part of the original visible. Blank only
		// that bubble with its own paper colour, underneath the moving close-up.
		val paper = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			color = bubble.paperColor
			colorFilter = page.image.colorFilter
			style = Paint.Style.FILL_AND_STROKE
			strokeJoin = Paint.Join.ROUND
			strokeWidth = 3 * density * zoom
		}
		// A slow system animation may still be closing the previous bubble.
		animation?.end()
		val cover = object : View(root.context) {
			override fun onDraw(canvas: Canvas) {
				canvas.translate(crop.left - location[0], crop.top - location[1])
				canvas.scale(1f / zoom, 1f / zoom)
				canvas.drawPath(path, paper)
			}
		}.also {
			it.layout(0, 0, root.width, root.height)
			root.overlay.add(it)
		}
		val view = object : View(root.context) {
			override fun onDraw(canvas: Canvas) {
				canvas.clipPath(path)
				pages.draw(canvas, crop, zoom)
			}
		}
		view.layout(x, y, x + ceil(w).toInt(), y + ceil(h).toInt())
		root.overlay.add(view)
		val positionCheck = ViewTreeObserver.OnPreDrawListener {
			// If the page moves, there is no longer a valid position to return to.
			if (!page.image.isShown || page.image.getCenter() != center || page.image.visiblePage() != page) {
				dismiss(animate = false)
			}
			true
		}
		root.viewTreeObserver.addOnPreDrawListener(positionCheck)
		isEnabled = true
		val motion = ValueAnimator.ofFloat(0f, 1f)
		animation = motion
		motion.duration = 150
		motion.addUpdateListener {
			val remaining = 1f - it.animatedFraction
			view.scaleX = 1f - remaining * (1f - 1f / zoom)
			view.scaleY = view.scaleX
			view.translationX = (cx - x - w / 2) * remaining
			view.translationY = (cy - y - h / 2) * remaining
		}
		motion.doOnEnd {
			if (!isEnabled) {
				root.viewTreeObserver.removeOnPreDrawListener(positionCheck)
				root.overlay.remove(view)
				root.overlay.remove(cover)
				animation = null
			}
		}
		motion.start()
		return true
	}

	// Smooth the steps of the pixel boundary with short curves in display coordinates.
	private fun DetectedBubble.toPath(scale: Float) = Path().apply {
		val stride = 4
		// Average five neighbouring samples around the closed contour. Keep
		// sharp corners and tail tips if averaging would move them a pixel.
		fun smooth(i: Int, origin: Int): Float {
			val center = points[i]
			val n = points.size
			val delta = points[(i + n - 8) % n] + points[(i + n - 4) % n] +
				points[(i + 4) % n] + points[(i + 8) % n] - 4 * center
			val shift = if (delta in -4..4) delta / 5f else 0f
			return (center - origin + shift) * scale
		}
		val last = (points.size - 2) / stride * stride
		var x = smooth(0, bounds.left)
		var y = smooth(1, bounds.top)
		moveTo((smooth(last, bounds.left) + x) / 2, (smooth(last + 1, bounds.top) + y) / 2)
		for (i in 0..last step stride) {
			val next = if (i == last) 0 else i + stride
			val nx = smooth(next, bounds.left)
			val ny = smooth(next + 1, bounds.top)
			quadTo(x, y, (x + nx) / 2, (y + ny) / 2)
			x = nx
			y = ny
		}
		close()
	}

	private data class Page(
		val image: SubsamplingScaleImageView, val bounds: RectF, val left: Int, val top: Int, val scale: Float,
	)

	private fun SubsamplingScaleImageView.visiblePage(): Page? {
		val visible = Rect()
		if (!getGlobalVisibleRect(visible)) return null
		val location = IntArray(2)
		rootView.getLocationOnScreen(location)
		visible.offset(location[0], location[1])
		getLocationOnScreen(location)
		var factor = 1f
		for (parent in ancestors) if (parent is View) factor *= parent.scaleX
		val origin = sourceToViewCoord(0f, 0f) ?: return null
		val rotated = orientation == SubsamplingScaleImageView.ORIENTATION_90 ||
			orientation == SubsamplingScaleImageView.ORIENTATION_270
		val left = location[0] + origin.x * factor
		val top = location[1] + origin.y * factor
		val bounds = RectF(
			left, top, left + scale * factor * (if (rotated) sHeight else sWidth),
			top + scale * factor * (if (rotated) sWidth else sHeight),
		)
		if (!bounds.intersect(RectF(visible))) return null
		return Page(this, bounds, location[0], location[1], factor)
	}

	private fun List<Page>.draw(canvas: Canvas, crop: RectF, zoom: Float, unfiltered: Boolean = false) {
		canvas.scale(zoom, zoom)
		canvas.translate(-crop.left, -crop.top)
		for (page in this) {
			if (!RectF.intersects(crop, page.bounds)) continue
			canvas.withSave {
				clipRect(page.bounds)
				translate(page.left.toFloat(), page.top.toFloat())
				scale(page.scale, page.scale)
				// Sample the original ink even when the reader dims or inverts the page.
				val filter = page.image.colorFilter
				if (unfiltered && filter != null) {
					page.image.colorFilter = null
					try {
						page.image.draw(this)
					} finally {
						page.image.colorFilter = filter
					}
				} else {
					page.image.draw(this)
				}
			}
		}
	}
}
