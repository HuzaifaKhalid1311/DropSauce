package org.koitharu.kotatsu.reader.ui.pager

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.recyclerView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val CURL_COMMIT_THRESHOLD = 0.30f

/** Turns the visible artwork around a fold running across the page, in any reading direction. */
class PageCurlLayout @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
	defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

	enum class CurlMode { LTR, RTL, VERTICAL }

	private val isVertical get() = curlMode == CurlMode.VERTICAL
	private val pageSpan get() = if (isVertical) topPageRect.height() else topPageRect.width()
	private val crossSpan get() = if (isVertical) topPageRect.width() else topPageRect.height()
	private val dragSpan get() = pageSpan * 0.88f

	var curlMode: CurlMode = CurlMode.LTR
		set(value) {
			if (field != value) {
				resetDragState()
				cancelTurn(commit = true)
				field = value
			}
		}

	var isCurlEnabled: Boolean = false
		set(value) {
			if (field == value) return
			field = value
			updateSwipeFriction()
			if (!value) {
				resetDragState()
				cancelTurn(commit = true)
				releaseBitmaps()
			}
		}

	internal var swipeFriction = 0
		set(value) {
			if (field == value) return
			field = value
			updateSwipeFriction()
		}

	private var touchSlopPx = ViewConfiguration.get(context).scaledPagingTouchSlop

	/** Reader background color behind transparent margins. */
	var readerBackgroundColor: Int = Color.BLACK

	private var pager: ViewPager2? = null
	// Two-page reading uses a scrolling list of half-width slots instead of a pager.
	private val isSpread get() = pager == null
	private var isCurling = false
	private var curlProgress = 0f
	private var smoothedTilt = 0f

	// Direct touch-drag state
	private var activePointerId = MotionEvent.INVALID_POINTER_ID
	private var downX = 0f
	private var downY = 0f
	private var dragStartPrimary = 0f
	private var isDragging = false
	private var dragIsForward = true
	private var dragTargetPos = -1
	private var velocityTracker: VelocityTracker? = null

	private var topBitmap: Bitmap? = null
	private var bottomBitmap: Bitmap? = null
	private var topCanvas: Canvas? = null
	private var bottomCanvas: Canvas? = null
	private var capturedTopPos = -1
	private var capturedBottomPos = -1
	private var pendingSlots = 0 // One bit per page, left and right on each spread.
	private val topPageRect = RectF()
	private val slotBounds = RectF()
	private var paperColor = Color.WHITE

	private var turnAnimator: ValueAnimator? = null
	private var pendingTurnCallback: (() -> Unit)? = null

	private val shaderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
	private val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
	private val tintPaint = Paint()
	// Unit gradients are scaled to the moving fold on older versions of Android.
	private val castPaint by lazy {
		Paint().apply {
			shader = LinearGradient(0f, 0f, 1f, 0f, 0x66000000, Color.TRANSPARENT, Shader.TileMode.CLAMP)
		}
	}
	private val bendPaint by lazy {
		Paint().apply {
			shader = LinearGradient(
				-1f, 0f, 0f, 0f, intArrayOf(0x00000000, 0x26FFFFFF, 0x55000000),
				floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP,
			)
		}
	}

	private val pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
		override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
			// Fallback if ViewPager2 is scrolled programmatically or via fake drag while curl is not owning touch.
			if (!isCurlEnabled || isDragging || turnAnimator?.isRunning == true) return
			if (positionOffset <= EPSILON || positionOffset >= 1f - EPSILON) {
				if (pager?.scrollState == ViewPager2.SCROLL_STATE_IDLE) {
					endCurl()
				}
				return
			}
			val topPos: Int
			val bottomPos: Int
			val progress: Float
			if (curlMode == CurlMode.RTL) {
				topPos = position + 1
				bottomPos = position
				progress = 1f - positionOffset
			} else {
				topPos = position
				bottomPos = position + 1
				progress = positionOffset
			}
			if (!ensurePagesCaptured(topPos, bottomPos)) {
				endCurl()
				return
			}
			smoothedTilt = 0f
			isCurling = true
			curlProgress = progress.coerceIn(0f, 1f)
			invalidate()
		}

		override fun onPageScrollStateChanged(state: Int) {
			if (state == ViewPager2.SCROLL_STATE_IDLE && !isDragging && turnAnimator?.isRunning != true) {
				endCurl()
			}
		}
	}

	fun attachPager(viewPager: ViewPager2) {
		pager?.unregisterOnPageChangeCallback(pageChangeCallback)
		pager = viewPager
		viewPager.registerOnPageChangeCallback(pageChangeCallback)
	}

	/** The curl and its scrolling child must start together or the child can steal a short drag. */
	private fun updateSwipeFriction() {
		val list = pager?.recyclerView ?: getChildAt(0) as? RecyclerView
		if (isSpread && !isCurlEnabled) {
			list?.setScrollingTouchSlop(RecyclerView.TOUCH_SLOP_DEFAULT)
			return
		}
		val extraDp = if (isCurlEnabled && swipeFriction == 0) 14 else swipeFriction * 28
		touchSlopPx = ViewConfiguration.get(context).scaledPagingTouchSlop +
			(extraDp * resources.displayMetrics.density).roundToInt()
		// RecyclerView only exposes two fixed slop presets.
		if (list != null) runCatching {
			RecyclerView::class.java.getDeclaredField("mTouchSlop").apply {
				isAccessible = true
				setInt(list, touchSlopPx)
			}
		}.onFailure { it.printStackTraceDebug() }
	}

	/** Follow the list's real scroll so snapping, zoom, fling sensitivity and reading progress stay in sync. */
	internal fun showSpreadTurn(list: RecyclerView, start: Int, offset: Float, dx: Int) {
		if (offset <= EPSILON || offset >= 1f - EPSILON) return endCurl()
		// Lift the edge being pulled. Keep that same leaf if the drag reverses or snaps back.
		if (!isCurling || start != min(capturedTopPos, capturedBottomPos)) {
			val rtl = list.layoutDirection == LAYOUT_DIRECTION_RTL
			val fromEnd = if (dx == 0) offset > 0.5f else (dx < 0) != rtl
			curlMode = if (fromEnd != rtl) CurlMode.RTL else CurlMode.LTR
			if (width <= 0 || height <= 0 || !allocateBitmapsIfNeeded(width, height)) return endCurl()
			capturedTopPos = if (fromEnd) start + 2 else start
			capturedBottomPos = if (fromEnd) start else start + 2
			captureSpread(list, initial = true)
			smoothedTilt = if (list.scrollState == RecyclerView.SCROLL_STATE_DRAGGING) {
				fingerTilt(downX, downY)
			} else 0.16f
		}
		isCurling = true
		curlProgress = if (capturedTopPos == start) offset else 1f - offset
		invalidate()
	}

	/**
	 * Runs a smooth programmatic page turn for tap, slider, or volume-key single-page turns.
	 * Returns true if the animation took over; false if the caller should use ViewPager2 directly.
	 */
	fun animatePageTurn(targetPosition: Int, onCommit: () -> Unit): Boolean {
		val vp = pager ?: return false
		if (!isCurlEnabled || width <= 0 || height <= 0) return false
		if (isDragging) return false
		if (turnAnimator?.isRunning == true) {
			cancelTurn(commit = true)
		}
		if (vp.scrollState != ViewPager2.SCROLL_STATE_IDLE) return false
		val current = vp.currentItem
		if (abs(targetPosition - current) != 1) return false
		val count = vp.adapter?.itemCount ?: 0
		if (targetPosition !in 0 until count) return false

		val isForward = when (curlMode) {
			CurlMode.RTL -> targetPosition < current
			CurlMode.LTR, CurlMode.VERTICAL -> targetPosition > current
		}
		val topPos = if (isForward) current else targetPosition
		val bottomPos = if (isForward) targetPosition else current
		if (!ensurePagesCaptured(topPos, bottomPos)) return false

		val startProgress = if (isForward) 0f else 1f
		val endProgress = if (isForward) 1f else 0f
		smoothedTilt = 0.18f
		isCurling = true
		curlProgress = startProgress
		startSettleAnimation(endProgress, 420L, onCommit)
		return true
	}

	/** Finishes any in-flight turn immediately so rapid key/button turns chain cleanly. */
	fun commitPendingTurn() {
		if (turnAnimator != null) cancelTurn(commit = true)
	}

	private fun startSettleAnimation(
		toProgress: Float,
		durationMs: Long,
		onCommit: (() -> Unit)?,
		initialSlope: Float = 0f,
	) {
		val fromProgress = curlProgress
		if (abs(toProgress - fromProgress) < EPSILON) {
			onCommit?.invoke()
			endCurl()
			return
		}
		pendingTurnCallback = onCommit
		val animator = ValueAnimator.ofFloat(fromProgress, toProgress)
		turnAnimator = animator
		animator.duration = durationMs
		// The initial slope continues a flick at its release speed. A tap starts from rest.
		animator.interpolator = PathInterpolator(0.29f, (0.29f * initialSlope).coerceIn(0.04f, 1f), 0.27f, 1f)
		animator.addUpdateListener {
			curlProgress = it.animatedValue as Float
			invalidate()
		}
		animator.addListener(object : AnimatorListenerAdapter() {
			override fun onAnimationEnd(animation: Animator) {
				if (animation !== turnAnimator) return
				turnAnimator = null
				val callback = pendingTurnCallback
				pendingTurnCallback = null
				callback?.invoke()
				endCurl()
			}
		})
		animator.start()
	}

	private fun cancelTurn(commit: Boolean) {
		val animator = turnAnimator
		turnAnimator = null
		animator?.cancel()
		val callback = pendingTurnCallback
		pendingTurnCallback = null
		if (commit) callback?.invoke()
		endCurl()
	}

	override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
		super.onSizeChanged(w, h, oldw, oldh)
		if (w != oldw || h != oldh) {
			resetDragState()
			cancelTurn(commit = true)
			releaseBitmaps()
		}
	}

	override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
		if (!isCurlEnabled || width <= 0 || height <= 0) {
			return super.onInterceptTouchEvent(ev)
		}
		if (isSpread && ev.actionMasked == MotionEvent.ACTION_DOWN) downY = ev.y
		val vp = pager ?: return super.onInterceptTouchEvent(ev)

		when (ev.actionMasked) {
			MotionEvent.ACTION_DOWN -> {
				if (turnAnimator?.isRunning == true) {
					cancelTurn(commit = true)
				}
				resetDragState()
				activePointerId = ev.getPointerId(0)
				downX = ev.x
				downY = ev.y
				velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
				return false
			}

			MotionEvent.ACTION_POINTER_DOWN -> {
				// Pinch-to-zoom: never intercept multi-touch gestures.
				resetDragState()
				return false
			}

			MotionEvent.ACTION_MOVE -> {
				if (ev.pointerCount > 1 || activePointerId == MotionEvent.INVALID_POINTER_ID) {
					resetDragState()
					return false
				}
				velocityTracker?.addMovement(ev)
				val idx = ev.findPointerIndex(activePointerId)
				if (idx < 0) return false
				val x = ev.getX(idx)
				val y = ev.getY(idx)
				val dx = x - downX
				val dy = y - downY
				val primaryDelta = if (isVertical) dy else dx
				val crossDelta = if (isVertical) dx else dy

				val crossRatio = if (canCurrentPagePan(crossDelta, !isVertical)) 1.15f else 1f
				if (abs(primaryDelta) > touchSlopPx && abs(primaryDelta) >= abs(crossDelta) * crossRatio) {
					if (canCurrentPagePan(primaryDelta, isVertical)) {
						// Page is zoomed in and can still pan in this direction; let SSIV handle it.
						return false
					}
					if (vp.scrollState != ViewPager2.SCROLL_STATE_IDLE) return false
					if (tryStartDrag(vp, x, y, primaryDelta)) {
						parent?.requestDisallowInterceptTouchEvent(true)
						return true
					}
				}
				return false
			}

			MotionEvent.ACTION_UP,
			MotionEvent.ACTION_CANCEL -> {
				resetDragState()
				return false
			}
		}
		return false
	}

	@SuppressLint("ClickableViewAccessibility")
	override fun onTouchEvent(ev: MotionEvent): Boolean {
		if (!isCurlEnabled || !isDragging) {
			return super.onTouchEvent(ev)
		}
		velocityTracker?.addMovement(ev)

		when (ev.actionMasked) {
			MotionEvent.ACTION_MOVE -> {
				val idx = ev.findPointerIndex(activePointerId)
				if (idx < 0) return true
				val x = ev.getX(idx)
				val y = ev.getY(idx)
				updateDragProgress(x, y)
				return true
			}

			MotionEvent.ACTION_POINTER_UP -> {
				val upIndex = ev.actionIndex
				if (ev.getPointerId(upIndex) == activePointerId) {
					val newIndex = if (upIndex == 0) 1 else 0
					if (newIndex < ev.pointerCount) {
						val oldPrimary = if (isVertical) ev.getY(upIndex) else ev.getX(upIndex)
						val newPrimary = if (isVertical) ev.getY(newIndex) else ev.getX(newIndex)
						dragStartPrimary += (newPrimary - oldPrimary)
						activePointerId = ev.getPointerId(newIndex)
					}
				}
				return true
			}

			MotionEvent.ACTION_UP -> {
				val idx = ev.findPointerIndex(activePointerId)
				if (idx >= 0) updateDragProgress(ev.getX(idx), ev.getY(idx))
				finishDrag(cancelled = false)
				return true
			}

			MotionEvent.ACTION_CANCEL -> {
				finishDrag(cancelled = true)
				return true
			}
		}
		return true
	}

	private fun tryStartDrag(vp: ViewPager2, x: Float, y: Float, primaryDelta: Float): Boolean {
		val current = vp.currentItem
		val count = vp.adapter?.itemCount ?: 0
		if (count <= 1) return false

		val isForward = (primaryDelta > 0f) == (curlMode == CurlMode.RTL)
		val targetPos = if (primaryDelta < 0f) current + 1 else current - 1
		if (targetPos !in 0 until count) return false

		val topPos = if (isForward) current else targetPos
		val bottomPos = if (isForward) targetPos else current
		if (!ensurePagesCaptured(topPos, bottomPos)) return false

		isDragging = true
		dragIsForward = isForward
		dragTargetPos = targetPos
		// Keep the part of the first move beyond touch slop, even on a very quick swipe.
		dragStartPrimary = (if (isVertical) downY else downX) + if (primaryDelta > 0f) touchSlopPx else -touchSlopPx
		isCurling = true
		smoothedTilt = fingerTilt(x, y)
		updateDragProgress(x, y)
		return true
	}

	private fun updateDragProgress(x: Float, y: Float) {
		val travel = if (isVertical) dragStartPrimary - y else dragStartPrimary - x
		val delta = if (curlMode == CurlMode.RTL) -travel else travel
		curlProgress = ((if (dragIsForward) 0f else 1f) + delta / dragSpan).coerceIn(0f, 1f)
		smoothedTilt += (fingerTilt(x, y) - smoothedTilt) * 0.25f
		invalidate()
	}

	/** A corner leads the turn, and pulling it toward the centre deepens the bend. */
	private fun fingerTilt(x: Float, y: Float): Float {
		val start = if (isVertical) downX else downY
		val center = if (isVertical) topPageRect.centerX() else topPageRect.centerY()
		val across = if (isVertical) x else y
		return ((0.48f * (start - center) + 0.65f * (start - across)) / crossSpan).coerceIn(-0.32f, 0.32f)
	}

	private fun finishDrag(cancelled: Boolean) {
		val vp = pager
		val vt = velocityTracker
		var primaryVel = 0f
		if (vt != null) {
			vt.computeCurrentVelocity(1000)
			primaryVel = if (isVertical) {
				vt.getYVelocity(activePointerId)
			} else {
				vt.getXVelocity(activePointerId)
			}
		}
		val targetPos = dragTargetPos
		val isForward = dragIsForward
		resetDragState()

		if (vp == null || !isCurling) {
			endCurl()
			return
		}

		// Velocity oriented positively toward completing the active drag's intended direction.
		val directedVel = when (curlMode) {
			CurlMode.LTR -> if (isForward) -primaryVel else primaryVel
			CurlMode.RTL -> if (isForward) primaryVel else -primaryVel
			CurlMode.VERTICAL -> if (isForward) -primaryVel else primaryVel
		}
		val density = resources.displayMetrics.density
		val flingThreshold = FLING_VELOCITY_DP * density
		val cancelThreshold = CANCEL_VELOCITY_DP * density

		val progressTowardGoal = if (isForward) curlProgress else (1f - curlProgress)
		val shouldCommit = !cancelled && targetPos in 0 until (vp.adapter?.itemCount ?: 0) && when {
			directedVel >= flingThreshold -> true
			directedVel <= -cancelThreshold -> false
			else -> progressTowardGoal >= CURL_COMMIT_THRESHOLD
		}

		val endProgress = if (shouldCommit == isForward) 1f else 0f
		val remaining = abs(endProgress - curlProgress)
		val speed = (if (shouldCommit) directedVel else -directedVel).coerceAtLeast(0f) / dragSpan
		val duration = ((120f + 270f * remaining) / (1f + 0.12f * speed)).toLong().coerceAtLeast(110L)
		startSettleAnimation(
			toProgress = endProgress,
			durationMs = duration,
			onCommit = if (shouldCommit) ({ vp.setCurrentItem(targetPos, false) }) else null,
			initialSlope = speed * duration / (1000f * remaining.coerceAtLeast(EPSILON)),
		)
	}

	private fun resetDragState() {
		isDragging = false
		activePointerId = MotionEvent.INVALID_POINTER_ID
		dragTargetPos = -1
		velocityTracker?.recycle()
		velocityTracker = null
	}

	/**
	 * Returns true if the current page's [SubsamplingScaleImageView] is zoomed in and still has
	 * room to pan in the user's drag direction, so zoomed panning is never hijacked by a page turn.
	 */
	private fun canCurrentPagePan(primaryDelta: Float, isVertical: Boolean): Boolean {
		val vp = pager ?: return false
		val rv = vp.recyclerView ?: return false
		val holderView = rv.findViewHolderForAdapterPosition(vp.currentItem)?.itemView ?: return false
		val ssiv = holderView.findViewById<SubsamplingScaleImageView>(R.id.ssiv) ?: return false
		if (!ssiv.isReady || ssiv.sWidth <= 0 || ssiv.sHeight <= 0) return false
		val origin = ssiv.sourceToViewCoord(0f, 0f) ?: return false
		val rotated = ssiv.orientation == SubsamplingScaleImageView.ORIENTATION_90 ||
			ssiv.orientation == SubsamplingScaleImageView.ORIENTATION_270
		val shownW = ssiv.scale * (if (rotated) ssiv.sHeight else ssiv.sWidth)
		val shownH = ssiv.scale * (if (rotated) ssiv.sWidth else ssiv.sHeight)
		return if (isVertical) {
			if (primaryDelta > 0f) {
				origin.y < -PAN_EDGE_SLOP_PX
			} else {
				origin.y + shownH > ssiv.height + PAN_EDGE_SLOP_PX
			}
		} else {
			if (primaryDelta > 0f) {
				origin.x < -PAN_EDGE_SLOP_PX
			} else {
				origin.x + shownW > ssiv.width + PAN_EDGE_SLOP_PX
			}
		}
	}

	override fun onDescendantInvalidated(child: View, target: View) {
		super.onDescendantInvalidated(child, target)
		if (pendingSlots != 0 && target is SubsamplingScaleImageView) invalidate()
	}

	override fun dispatchDraw(canvas: Canvas) {
		val top = topBitmap
		val bottom = bottomBitmap
		if (!isCurlEnabled || !isCurling || top == null || bottom == null || width <= 0 || height <= 0) {
			super.dispatchDraw(canvas)
			return
		}
		if (pendingSlots != 0) {
			// Tiled images need their normal draw pass to start decoding, even under the curl.
			super.dispatchDraw(canvas)
			captureSpread(getChildAt(0) as RecyclerView, initial = false)
		}
		// Let the sheet cover the binding, then ease the last bend flat against the new spread.
		// Its real centre gap is part of that spread and must never be drawn across the flap.
		val t = if (isSpread && curlProgress > 0.7f) {
			val remaining = 1f - curlProgress
			val x = remaining / 0.3f
			1f - remaining * x * x * (3f - 2f * x)
		} else curlProgress
		if (curlProgress <= EPSILON || curlProgress >= 1f - EPSILON || t == 1f) {
			canvas.drawBitmap(if (t < 0.5f) top else bottom, 0f, 0f, null)
			return
		}

		// Position the crest, not the base of the bend, at the drag distance. Limit the tilt
		// on narrow pages so even the far corner keeps moving toward the spine.
		val lift = sin(t * PI).toFloat()
		val sheet = if (isSpread) pageSpan * 0.5f else pageSpan
		val maxTilt = (if (isSpread) 0.28f else 0.4f) * sheet / crossSpan
		val tilt = smoothedTilt.coerceIn(-maxTilt, maxTilt) * lift
		val along = cos(tilt)
		val across = sin(tilt)
		val direction = if (curlMode == CurlMode.RTL) -1f else 1f
		val nx = if (isVertical) across else direction * along
		val ny = if (isVertical) along else across
		val offset = if (isSpread) (1f - t) * sheet else (0.5f - t) * sheet
		val cx = topPageRect.centerX() + if (isVertical) 0f else direction * offset
		val cy = topPageRect.centerY() + if (isVertical) offset else 0f
		val radius = min(sheet, crossSpan * 1.15f) * 0.135f * lift
		val reveal = (t * 7f).coerceAtMost(1f)

		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && canvas.isHardwareAccelerated) {
			val shader = shaderPaint.shader as RuntimeShader
			shader.setFloatUniform("fold", cx, cy, nx, ny)
			shader.setFloatUniform("book", if (isSpread) topPageRect.centerX() else 0f, lift)
			// A wider roll at the lifted corner tapers the curl toward the other end.
			val taper = 1.65f * tilt / crossSpan
			shader.setFloatUniform("bend", radius, if (isVertical) taper else 0f, if (isVertical) 0f else taper, reveal)
			canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shaderPaint)
		} else {
			drawCanvasCurl(canvas, top, bottom, cx, cy, atan2(ny, nx) * 180f / PI.toFloat(), radius, reveal)
		}
		// Resolve the last few pixels of curvature gradually instead of snapping on the final frame.
		if (isSpread && offset < 2f) {
			fallbackPaint.alpha = ((1f - offset / 2f) * 255f).roundToInt()
			canvas.drawBitmap(bottom, 0f, 0f, fallbackPaint)
			fallbackPaint.alpha = 255
		}
	}

	/** In fold-local coordinates the front is always on the left and the shadow on the right. */
	private fun drawCanvasCurl(
		canvas: Canvas, top: Bitmap, bottom: Bitmap, cx: Float, cy: Float,
		angle: Float, radius: Float, reveal: Float,
	) {
		val reach = (width + height).toFloat()
		canvas.drawColor(readerBackgroundColor)
		fallbackPaint.alpha = (reveal * 255f).roundToInt()
		canvas.drawBitmap(bottom, 0f, 0f, fallbackPaint)
		fallbackPaint.alpha = 255
		canvas.withSave {
			clipRect(topPageRect)
			translate(cx, cy)
			rotate(angle)
			withSave {
				scale(radius * 1.3f, 1f)
				drawRect(0f, -reach, 1f, reach, castPaint)
			}
			clipRect(-reach, -reach, 0f, reach)
			withSave {
				rotate(-angle)
				drawBitmap(top, -cx, -cy, fallbackPaint)
			}
			// Reflect the same sheet about its moving crease, including its actual edges.
			scale(-1f, 1f)
			rotate(-angle)
			translate(-cx, -cy)
			clipRect(topPageRect)
			if (isSpread) {
				withSave {
					scale(-1f, 1f, topPageRect.centerX(), 0f)
					drawBitmap(bottom, 0f, 0f, fallbackPaint)
				}
			} else {
				drawBitmap(top, 0f, 0f, fallbackPaint)
				tintPaint.color = ColorUtils.setAlphaComponent(paperColor, 190)
				drawRect(topPageRect, tintPaint)
			}
			translate(cx, cy)
			rotate(angle)
			scale(-radius * 1.4f, 1f)
			drawRect(-1f, -reach, 0f, reach, bendPaint)
		}
	}

	@RequiresApi(Build.VERSION_CODES.TIRAMISU)
	private fun prepareShader(top: Bitmap, bottom: Bitmap) {
		val shader = shaderPaint.shader as? RuntimeShader ?: RuntimeShader(CURL_AGSL).also { shaderPaint.shader = it }
		val clamp = Shader.TileMode.CLAMP
		shader.setInputShader("topPage", BitmapShader(top, clamp, clamp))
		shader.setInputShader("bottomPage", BitmapShader(bottom, clamp, clamp))
		shader.setColorUniform("paper", paperColor)
		topPageRect.let { shader.setFloatUniform("rect", it.left, it.top, it.right, it.bottom) }
	}

	private fun ensurePagesCaptured(topPos: Int, bottomPos: Int): Boolean {
		if (width <= 0 || height <= 0) return false
		val existingTop = topBitmap
		if (
			capturedTopPos == topPos &&
			capturedBottomPos == bottomPos &&
			existingTop != null &&
			existingTop.width == width &&
			existingTop.height == height &&
			bottomBitmap != null
		) {
			return true
		}
		val rv = pager?.recyclerView ?: return false
		val topView = rv.findViewHolderForAdapterPosition(topPos)?.itemView ?: return false
		val bottomView = rv.findViewHolderForAdapterPosition(bottomPos)?.itemView ?: return false
		if (topView.width <= 0 || topView.height <= 0 || bottomView.width <= 0 || bottomView.height <= 0) {
			return false
		}
		if (!allocateBitmapsIfNeeded(width, height)) return false
		val tc = topCanvas ?: return false
		val bc = bottomCanvas ?: return false

		measureRenderedPageBounds(topView, topPageRect)

		tc.drawColor(readerBackgroundColor)
		topView.draw(tc)
		bc.drawColor(readerBackgroundColor)
		bottomView.draw(bc)

		val top = topBitmap ?: return false
		paperColor = samplePaperColor(top)
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			prepareShader(top, bottomBitmap ?: return false)
		}

		capturedTopPos = topPos
		capturedBottomPos = bottomPos
		return true
	}

	/** Only capture printed pages. A late image fills its own half without moving the fold. */
	private fun captureSpread(list: RecyclerView, initial: Boolean) {
		val top = topCanvas ?: return
		val bottom = bottomCanvas ?: return
		val rtl = list.layoutDirection == LAYOUT_DIRECTION_RTL
		if (initial) {
			top.drawColor(readerBackgroundColor)
			bottom.drawColor(readerBackgroundColor)
			topPageRect.setEmpty()
			pendingSlots = 0b1111
		}
		val before = pendingSlots
		for (i in 0..3) {
			val bit = 1 shl i
			if (pendingSlots and bit == 0) continue
			val right = i % 2 == 1
			val start = if (i < 2) capturedTopPos else capturedBottomPos
			val position = if (right == rtl) start else start + 1
			val slot = list.findViewHolderForAdapterPosition(position)?.itemView ?: continue
			if (slot.width == 0 || slot.height == 0) continue
			if (slot.findViewById<SubsamplingScaleImageView>(R.id.ssiv)?.isReady == false) continue

			val x = if (right) slot.width.toFloat() else 0f
			val canvas = if (i < 2) top else bottom
			canvas.withSave {
				translate(x, 0f)
				clipRect(0, 0, slot.width, slot.height)
				if (!initial) drawColor(readerBackgroundColor)
				slot.draw(canvas)
			}
			if (initial) {
				measureRenderedPageBounds(slot, slotBounds)
				slotBounds.offset(x, 0f)
				topPageRect.union(slotBounds)
			}
			pendingSlots = pendingSlots and bit.inv()
		}
		if (initial) {
			if (topPageRect.isEmpty) topPageRect.set(0f, 0f, width.toFloat(), height.toFloat())
			val margin = min(topPageRect.left, width - topPageRect.right)
			topPageRect.left = margin
			topPageRect.right = width - margin
			// A loading indicator belongs to the stationary reader, never printed on the paper.
			tintPaint.color = ColorUtils.blendARGB(readerBackgroundColor, Color.GRAY, 0.32f)
			for (i in 0..3) {
				if (pendingSlots and (1 shl i) == 0) continue
				slotBounds.set(topPageRect)
				if (i % 2 == 1) slotBounds.left = width / 2f else slotBounds.right = width / 2f
				(if (i < 2) top else bottom).drawRect(slotBounds, tintPaint)
			}
		}
		if ((initial || before != pendingSlots) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			prepareShader(topBitmap ?: return, bottomBitmap ?: return)
		}
	}

	/** A gradual change of paper tone keeps darker artwork from flashing white on the turn. */
	private fun samplePaperColor(bitmap: Bitmap): Int {
		var brightness = 0f
		for (row in 1..5) {
			val y = (topPageRect.top + topPageRect.height() * row / 6f).toInt().coerceAtMost(bitmap.height - 1)
			for (col in 1..5) {
				val x = (topPageRect.left + topPageRect.width() * col / 6f).toInt().coerceAtMost(bitmap.width - 1)
				val rgb = bitmap.getPixel(x, y)
				brightness += 0.3f * Color.red(rgb) + 0.59f * Color.green(rgb) + 0.11f * Color.blue(rgb)
			}
		}
		val light = ((brightness / 25f - 42f) / 128f).coerceIn(0f, 1f)
		return ColorUtils.blendARGB(0xFF424449.toInt(), 0xFFFAF8F2.toInt(), light)
	}

	/**
	 * Measures the actual rendered image bounds inside [itemView] so empty top/bottom or side
	 * reader margins are never bent or shaded as paper. Falls back to full view for chapter cards
	 * or pages that are still loading.
	 */
	private fun measureRenderedPageBounds(itemView: View, out: RectF) {
		val ssiv = itemView.findViewById<SubsamplingScaleImageView>(R.id.ssiv)
		if (ssiv != null && ssiv.isReady && ssiv.sWidth > 0 && ssiv.sHeight > 0) {
			val origin = ssiv.sourceToViewCoord(0f, 0f)
			if (origin != null) {
				val rotated = ssiv.orientation == SubsamplingScaleImageView.ORIENTATION_90 ||
					ssiv.orientation == SubsamplingScaleImageView.ORIENTATION_270
				val shownW = ssiv.scale * (if (rotated) ssiv.sHeight else ssiv.sWidth)
				val shownH = ssiv.scale * (if (rotated) ssiv.sWidth else ssiv.sHeight)
				var ox = 0f
				var oy = 0f
				var v: View? = ssiv
				while (v != null && v !== itemView) {
					ox += v.x
					oy += v.y
					v = v.parent as? View
				}
				val left = (ox + origin.x).coerceIn(0f, width.toFloat())
				val top = (oy + origin.y).coerceIn(0f, height.toFloat())
				val right = (ox + origin.x + shownW).coerceIn(0f, itemView.width.toFloat())
				val bottom = (oy + origin.y + shownH).coerceIn(0f, height.toFloat())
				if (right - left > 4f && bottom - top > 4f) {
					out.set(left, top, right, bottom)
					return
				}
			}
		}
		out.set(0f, 0f, itemView.width.toFloat(), itemView.height.toFloat())
	}

	private fun allocateBitmapsIfNeeded(w: Int, h: Int): Boolean {
		val curTop = topBitmap
		if (curTop != null && curTop.width == w && curTop.height == h && bottomBitmap != null) return true
		releaseBitmaps()
		return try {
			val t = createBitmap(w, h, Bitmap.Config.ARGB_8888)
			val b = createBitmap(w, h, Bitmap.Config.ARGB_8888)
			topBitmap = t
			bottomBitmap = b
			topCanvas = Canvas(t)
			bottomCanvas = Canvas(b)
			true
		} catch (_: OutOfMemoryError) {
			releaseBitmaps()
			false
		}
	}

	private fun endCurl() {
		val wasCurling = isCurling
		isCurling = false
		pendingSlots = 0
		curlProgress = 0f
		capturedTopPos = -1
		capturedBottomPos = -1
		if (wasCurling) invalidate()
	}

	private fun releaseBitmaps() {
		shaderPaint.shader = null
		topCanvas = null
		bottomCanvas = null
		topBitmap?.recycle()
		topBitmap = null
		bottomBitmap?.recycle()
		bottomBitmap = null
		capturedTopPos = -1
		capturedBottomPos = -1
	}

	override fun onDetachedFromWindow() {
		resetDragState()
		cancelTurn(commit = false)
		pager?.unregisterOnPageChangeCallback(pageChangeCallback)
		releaseBitmaps()
		super.onDetachedFromWindow()
	}

	private companion object {
		const val EPSILON = 0.0005f
		const val PAN_EDGE_SLOP_PX = 2f
		const val FLING_VELOCITY_DP = 420f
		const val CANCEL_VELOCITY_DP = 360f

		// One cross-section for every reading direction. The normal points toward the lifted edge.
		const val CURL_AGSL = """
			uniform shader topPage;
			uniform shader bottomPage;
			uniform float4 rect;
			uniform float4 fold;
			uniform float4 bend;
			uniform float2 book;
			layout(color) uniform half4 paper;

			float edge(float2 p) {
				float2 inset = min(p - rect.xy, rect.zw - p);
				return min(inset.x, inset.y);
			}

			half4 main(float2 p) {
				// Never draw the flap or its shadow in the margins, even when page sizes differ.
				if (edge(p) < 0.0) {
					return mix(topPage.eval(p), bottomPage.eval(p), half(bend.w));
				}
				float2 n = fold.zw;
				float2 offset = p - fold.xy;
				float r = max(0.5, bend.x * (1.0 + dot(offset, bend.yz)));
				float dist = dot(offset, n);
				if (dist > 0.5) {
					float u = dist / r;
					float shadow = 0.23 * exp(-2.6 * u) + 0.24 * exp(-12.0 * u);
					return half4(bottomPage.eval(p).rgb * half(1.0 - shadow), 1.0);
				}

				// Unroll the front and reverse arcs of the paper back to their printed positions.
				float d = dist + r;
				float u = clamp(d / r, 0.0, 1.0);
				float arc = r * asin(u);
				float2 front = p + (arc - max(d, 0.0)) * n;
				float2 back = p + (3.14159265 * r - arc - d - min(d, 0.0)) * n;
				float flap = edge(back);
				half3 color = half3(0.0);
				if (flap < 1.0) {
					float shade = 1.0 - 0.21 * u * u - 0.26 * exp(4.0 * min(flap, 0.0) / r);
					color = topPage.eval(front).rgb * half(shade);
					float coverage = smoothstep(-0.75, 0.75, edge(front));
					if (coverage < 1.0) color = mix(bottomPage.eval(p).rgb, color, half(coverage));
				}
				if (flap > -1.0) {
					half3 reverse;
					float shade = 0.89 + 0.09 * exp(min(d, 0.0) / (2.5 * r)) - 0.31 * u * u * u;
					float glint = (u - 0.42) * 4.0;
					float light = 0.062 * exp(-glint * glint) + 0.095 * (1.0 - smoothstep(0.0, 2.0, flap));
					if (book.x > 0.0) {
						// The back of a turning leaf is the facing page of the next spread.
						reverse = bottomPage.eval(float2(2.0 * book.x - back.x, back.y)).rgb;
						shade = mix(1.0, shade, book.y);
						light *= book.y;
					} else {
						reverse = mix(paper.rgb, topPage.eval(back).rgb, 0.25);
					}
					reverse = min(half3(1.0), reverse * half(shade) + half3(light));
					if (flap >= 1.0) color = reverse;
					else color = mix(color, reverse, half(smoothstep(-1.0, 1.0, flap)));
				}
				if (dist > -0.5) color = mix(color, bottomPage.eval(p).rgb * 0.53, half(dist + 0.5));
				return half4(color, 1.0);
			}
		"""
	}
}
