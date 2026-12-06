package org.koitharu.kotatsu.reader.ui.epub

import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.core.animation.doOnEnd
import org.koitharu.kotatsu.core.util.ext.getAnimationDuration
import kotlin.math.abs

class EpubZoomFrame @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
	defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

	private val scaleDetector = ScaleGestureDetector(context, ScaleListener())
	private val gestureDetector = GestureDetector(context, GestureListener())
	private var zoomScale = MIN_SCALE
	private var translationXValue = 0f
	private var translationYValue = 0f
	private var isPanning = false
	private var htmlDoubleTap = false
	private var htmlDownX = 0f
	private var htmlDownY = 0f
	private var htmlMultiTouch = false
	private var animator: ValueAnimator? = null
	internal var onReaderInteraction: (() -> Unit)? = null
	private val zoomDiagnostic = Runnable { (activeChild() as? PublisherHtmlView)?.diagnoseZoom(zoomScale, translationXValue, translationYValue) }

	private fun activeChild(): android.view.View? = (0 until childCount).map { getChildAt(it) }
		.firstOrNull { it !is PublisherHtmlView || !it.warmStandby }

	var isVerticalReadingMode = true
		set(value) {
			if (field == value) return
			field = value
			resetZoom()
		}

	override fun dispatchTouchEvent(event: MotionEvent): Boolean {
		if (event.actionMasked == MotionEvent.ACTION_DOWN) onReaderInteraction?.invoke()
		val html = activeChild() as? PublisherHtmlView
		if (html?.usesBrowserZoom == true && !html.hasTextSelection) {
			// The native novel TextView still uses the existing Android
			// scale detector; the HTML renderer owns its pinch/pan stream.
			if (event.actionMasked == MotionEvent.ACTION_DOWN) {
				htmlDoubleTap = false
				htmlMultiTouch = false
				htmlDownX = event.x
				htmlDownY = event.y
			}
			if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
				htmlMultiTouch = true
				htmlDoubleTap = false
				val cancel = MotionEvent.obtain(event)
				cancel.action = MotionEvent.ACTION_CANCEL
				gestureDetector.onTouchEvent(cancel)
				cancel.recycle()
			}
			if (event.actionMasked == MotionEvent.ACTION_MOVE &&
				maxOf(abs(event.x-htmlDownX),abs(event.y-htmlDownY)) > android.view.ViewConfiguration.get(context).scaledTouchSlop) {
				htmlDoubleTap = false
			}
			if (!htmlMultiTouch) gestureDetector.onTouchEvent(event)
			// Wait until the second tap is released. A second finger joining
			// before then is a pinch, not a double tap intercepted by the parent.
			val handled = if (event.actionMasked == MotionEvent.ACTION_UP && htmlDoubleTap && !htmlMultiTouch) {
				val cancel = MotionEvent.obtain(event)
				cancel.action = MotionEvent.ACTION_CANCEL
				super.dispatchTouchEvent(cancel)
				cancel.recycle()
				html.adjustBrowserZoom(1f,toggle = true)
				true
			} else super.dispatchTouchEvent(event)
			if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
				htmlDoubleTap = false
				htmlMultiTouch = false
			}
			return handled
		}
		if (html?.hasTextSelection == true) {
			if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
				gestureDetector.onTouchEvent(event)
				scaleDetector.onTouchEvent(event)
			}
			isPanning = false
			return super.dispatchTouchEvent(event)
		}
		isPanning = false
		gestureDetector.onTouchEvent(event)
		scaleDetector.onTouchEvent(event)
		val handled = super.dispatchTouchEvent(event)
		if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
			isPanning = false
		}
		return handled
	}

	override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
		val html = activeChild() as? PublisherHtmlView
		if (html?.hasTextSelection == true) return false
		if (html?.usesBrowserZoom == true) return false
		return scaleDetector.isInProgress ||
			event.pointerCount > 1 ||
			isPanning
	}

	override fun onTouchEvent(event: MotionEvent): Boolean = true

	override fun onViewAdded(child: android.view.View) {
		super.onViewAdded(child)
		if (child !is PublisherHtmlView || !child.warmStandby) applyTransform()
	}

	fun zoomIn() {
		val html = activeChild() as? PublisherHtmlView
		if (html?.usesBrowserZoom == true) { html.adjustBrowserZoom(ZOOM_IN_FACTOR); return }
		animateScaleTo(zoomScale * ZOOM_IN_FACTOR, width / 2f, height / 2f)
	}

	fun zoomOut() {
		val html = activeChild() as? PublisherHtmlView
		if (html?.usesBrowserZoom == true) { html.adjustBrowserZoom(ZOOM_OUT_FACTOR); return }
		animateScaleTo(zoomScale * ZOOM_OUT_FACTOR, width / 2f, height / 2f)
	}

	internal fun resetReaderZoom() {
		(activeChild() as? PublisherHtmlView)?.resetBrowserZoom()
		resetZoom()
	}
	internal fun refreshReaderTransform() = applyTransform()

	private fun cancelZoomAnimation() {
		val previous = animator
		animator = null
		previous?.cancel()
	}

	private fun resetZoom() {
		cancelZoomAnimation()
		zoomScale = MIN_SCALE
		translationXValue = 0f
		translationYValue = 0f
		applyTransform()
	}

	private fun setScale(target: Float, focusX: Float, focusY: Float) {
		val newScale = target.coerceIn(MIN_SCALE, MAX_SCALE)
		if (newScale == zoomScale) return
		val oldScale = zoomScale
		val ratio = newScale / oldScale
		translationXValue = focusX - (focusX - translationXValue) * ratio
		translationYValue = focusY - (focusY - translationYValue) * ratio
		zoomScale = newScale
		constrainTranslation()
		applyTransform()
	}

	private fun panBy(distanceX: Float, distanceY: Float) {
		translationXValue -= distanceX
		if (!isVerticalReadingMode) translationYValue -= distanceY
		constrainTranslation()
		applyTransform()
	}

	private fun constrainTranslation() {
		translationXValue = translationXValue.coerceIn(width * (1f - zoomScale), 0f)
		translationYValue = translationYValue.coerceIn(height * (1f - zoomScale), 0f)
	}

	private fun applyTransform() {
		val child = activeChild() ?: return
		val native = (child as? PublisherHtmlView)?.usesBrowserZoom == true
		child.pivotX = 0f
		child.pivotY = 0f
		child.scaleX = if (native) 1f else zoomScale
		child.scaleY = if (native) 1f else zoomScale
		child.translationX = if (native) 0f else translationXValue
		child.translationY = if (native) 0f else translationYValue
		if (child is PublisherHtmlView) {
			removeCallbacks(zoomDiagnostic)
			postDelayed(zoomDiagnostic, 220L)
		}
	}

	override fun onDetachedFromWindow() {
		removeCallbacks(zoomDiagnostic)
		cancelZoomAnimation()
		super.onDetachedFromWindow()
	}

	private fun animateScaleTo(target: Float, focusX: Float, focusY: Float) {
		val newScale = target.coerceIn(MIN_SCALE, MAX_SCALE)
		cancelZoomAnimation()
		val next = ValueAnimator.ofFloat(zoomScale, newScale).apply {
			duration = context.getAnimationDuration(android.R.integer.config_shortAnimTime)
			interpolator = DecelerateInterpolator()
			addUpdateListener { setScale(it.animatedValue as Float, focusX, focusY) }
			doOnEnd { ended ->
				if (animator === ended) {
					animator = null
					if (newScale == MIN_SCALE) resetZoom()
				}
			}
		}
		animator = next
		next.start()
	}

	private inner class ScaleListener : ScaleGestureDetector.SimpleOnScaleGestureListener() {
		override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
			cancelZoomAnimation()
			return true
		}

		override fun onScale(detector: ScaleGestureDetector): Boolean {
			setScale(zoomScale * detector.scaleFactor, detector.focusX, detector.focusY)
			return true
		}
	}

	private inner class GestureListener : GestureDetector.SimpleOnGestureListener() {
		override fun onDown(e: MotionEvent): Boolean = true

		override fun onDoubleTap(e: MotionEvent): Boolean {
			val html = activeChild() as? PublisherHtmlView
			if (html?.usesBrowserZoom == true) {
				htmlDoubleTap = true
				return true
			}
			val target = if (zoomScale > MIN_SCALE) MIN_SCALE else DOUBLE_TAP_SCALE
			animateScaleTo(target, e.x, e.y)
			return true
		}

		override fun onScroll(
			e1: MotionEvent?,
			e2: MotionEvent,
			distanceX: Float,
			distanceY: Float,
		): Boolean {
			if ((activeChild() as? PublisherHtmlView)?.usesBrowserZoom == true || zoomScale <= MIN_SCALE) return false
			isPanning = !isVerticalReadingMode || abs(distanceX) > abs(distanceY)
			if (!isPanning) return false
			panBy(distanceX, distanceY)
			return true
		}
	}

	private companion object {
		const val MIN_SCALE = 1f
		const val MAX_SCALE = 2.5f
		const val DOUBLE_TAP_SCALE = 2f
		const val ZOOM_IN_FACTOR = 1.2f
		const val ZOOM_OUT_FACTOR = 0.8f
	}
}
