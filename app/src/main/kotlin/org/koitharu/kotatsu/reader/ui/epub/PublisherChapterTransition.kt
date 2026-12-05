package org.koitharu.kotatsu.reader.ui.epub

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import kotlin.math.sqrt
import kotlin.math.roundToInt

/**
 * Keep a viewport-sized snapshot above the WebView while the next document loads.
 * Once the incoming page is positioned and drawn, slide both pages together.
 * No extra WebView, retained chapter DOM or full-document bitmap is needed.
 */
internal class PublisherChapterTransition private constructor(
	private val view: View,
	private val host: ViewGroup,
	private val bitmap: Bitmap,
	private val direction: Int,
	private val originalTranslation: Float,
	private val onFinished: (PublisherChapterTransition) -> Unit,
) {
	private val viewport = Rect(view.left, view.top, view.right, view.bottom)
	private val drawable = object : Drawable() {
		private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
		var offset = 0f
		override fun draw(canvas: Canvas) {
			val saved = canvas.save()
			try {
				canvas.clipRect(viewport)
				canvas.translate(offset, 0f)
				canvas.drawBitmap(bitmap, null, viewport, paint)
			} finally {
				canvas.restoreToCount(saved)
			}
		}
		override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
		override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
		@Suppress("DEPRECATION")
		override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
	}
	private var animator: ValueAnimator? = null
	private var closed = false
	private var started = false
	private var appliedTranslation: Float? = null

	init {
		drawable.bounds = viewport
		host.overlay.add(drawable)
	}

	fun reveal() {
		if (closed || started) return
		started = true
		if (view.parent !== host || view.width != viewport.width() ||
			view.height != viewport.height() || view.scaleX != 1f || view.scaleY != 1f) {
			close()
			return
		}
		val distance = direction * viewport.width().toFloat()
		fun frame(fraction: Float) {
			drawable.offset = -distance * fraction
			drawable.invalidateSelf()
			val translation = originalTranslation + distance * (1f - fraction)
			view.translationX = translation
			appliedTranslation = translation
		}
		frame(0f)
		animator = ValueAnimator.ofFloat(0f, 1f).apply {
			duration = 210L
			interpolator = DecelerateInterpolator()
			addUpdateListener { frame(it.animatedValue as Float) }
			addListener(object : AnimatorListenerAdapter() {
				override fun onAnimationEnd(animation: Animator) = close()
			})
			start()
		}
	}

	fun close() {
		if (closed) return
		closed = true
		val running = animator
		animator = null
		running?.cancel()
		host.overlay.remove(drawable)
		// Do not overwrite a new transform installed by the zoom container.
		if (appliedTranslation == view.translationX) view.translationX = originalTranslation
		// The render thread may still hold the last display list; allow GC to
		// reclaim the bitmap after the overlay is detached rather than recycling it.
		onFinished(this)
	}

	companion object {
		private const val MAX_PIXELS = 2_000_000.0

		fun capture(view: View, direction: Int, background: Int,
			onFinished: (PublisherChapterTransition) -> Unit): PublisherChapterTransition? {
			val host = view.parent as? ViewGroup ?: return null
			if (view.width <= 0 || view.height <= 0 || !view.isAttachedToWindow ||
				view.scaleX != 1f || view.scaleY != 1f || view.translationX != 0f ||
				view.translationY != 0f) return null
			val scale = sqrt(MAX_PIXELS / (view.width.toDouble() * view.height)).coerceAtMost(1.0).toFloat()
			return try {
				val bitmap = Bitmap.createBitmap((view.width * scale).roundToInt().coerceAtLeast(1),
					(view.height * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
				bitmap.eraseColor(background)
				val canvas = Canvas(bitmap)
				canvas.scale(scale, scale)
				canvas.translate(-view.scrollX.toFloat(), -view.scrollY.toFloat())
				view.draw(canvas)
				PublisherChapterTransition(view, host, bitmap, direction, view.translationX, onFinished)
			} catch (_: RuntimeException) {
				null
			} catch (_: OutOfMemoryError) {
				null
			}
		}
	}
}
