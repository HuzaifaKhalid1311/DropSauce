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
import android.graphics.Matrix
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
import androidx.core.graphics.withClip
import androidx.core.graphics.withSave
import androidx.viewpager2.widget.ViewPager2
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.util.ext.getAnimationDuration
import org.koitharu.kotatsu.core.util.ext.recyclerView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Interactive Apple Books-style page-turn host wrapping [ViewPager2].
 *
 * - Horizontal modes (LTR / RTL): analytical cylindrical AGSL page curl (API 33+, Canvas fallback
 *   on API 26–32) bounded strictly to the real rendered manga image so empty margins never bend,
 *   with page-brightness-aware paper backface and direct 1:1 finger tracking + velocity settle.
 * - Vertical paged mode: smooth depth card-stack lift where the current page glides cleanly off
 *   the top edge with a soft drop shadow while the next page rises gently into focus underneath.
 * - Taps, double-taps, long-presses, pinch zooms, zoomed-in panning, and Swipe Friction are
 *   preserved cleanly.
 */
class PageCurlLayout @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
	defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

	enum class CurlMode {
		/** Left-to-right reading: pages peel from the right edge toward the left spine. */
		LTR,

		/** Right-to-left (reversed manga): pages peel from the left edge toward the right spine. */
		RTL,

		/** Vertical paged mode: smooth layered vertical lift-and-reveal. */
		VERTICAL,
	}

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
			if (!value) {
				resetDragState()
				cancelTurn(commit = true)
				endCurl()
				releaseBitmaps()
			}
		}

	/** Matches BasePagerReaderFragment's swipe friction levels (0..4). */
	var swipeFriction: Int = 0
		set(value) {
			field = value.coerceAtLeast(0)
			updateTouchSlop()
		}

	/** Reader background color behind transparent margins. */
	var readerBackgroundColor: Int = Color.BLACK
	var isReaderBackgroundLight: Boolean = false

	private var pager: ViewPager2? = null
	private var isCurling = false
	private var curlProgress = 0f
	private var targetTilt = 0f
	private var smoothedTilt = 0f

	// Direct touch-drag state
	private var touchSlopPx = ViewConfiguration.get(context).scaledPagingTouchSlop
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
	private var topShader: BitmapShader? = null
	private var bottomShader: BitmapShader? = null
	private var capturedTopPos = -1
	private var capturedBottomPos = -1
	private val topPageRect = RectF()
	private var topPageIsDark = false

	private var turnAnimator: ValueAnimator? = null
	private var pendingTurnCallback: (() -> Unit)? = null

	private val shaderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
	private val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
	private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
	private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
	private val fallbackMatrix = Matrix()

	private var curlShader: Any? = null // RuntimeShader on API 33+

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
			if (!isCurling) {
				targetTilt = 0f
				smoothedTilt = 0f
			}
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

	init {
		updateTouchSlop()
	}

	private fun updateTouchSlop() {
		val base = ViewConfiguration.get(context).scaledPagingTouchSlop
		val extra = (swipeFriction * SWIPE_FRICTION_DP * resources.displayMetrics.density).roundToInt()
		touchSlopPx = base + extra
	}

	fun attachPager(viewPager: ViewPager2) {
		pager?.unregisterOnPageChangeCallback(pageChangeCallback)
		pager = viewPager
		viewPager.registerOnPageChangeCallback(pageChangeCallback)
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
		targetTilt = if (isForward) 0.13f else 0.07f
		smoothedTilt = targetTilt
		isCurling = true
		curlProgress = startProgress

		val durationMs = context.getAnimationDuration(android.R.integer.config_mediumAnimTime)
			.coerceAtLeast(320L)
			.coerceAtMost(420L)
		startSettleAnimation(
			fromProgress = startProgress,
			toProgress = endProgress,
			durationMs = durationMs,
			onCommit = onCommit,
		)
		return true
	}

	/** Finishes any in-flight turn immediately so rapid key/button turns chain cleanly. */
	fun commitPendingTurn() {
		if (turnAnimator?.isRunning == true) {
			cancelTurn(commit = true)
			return
		}
		val callback = pendingTurnCallback ?: return
		pendingTurnCallback = null
		callback.invoke()
		endCurl()
	}

	private fun startSettleAnimation(
		fromProgress: Float,
		toProgress: Float,
		durationMs: Long,
		onCommit: (() -> Unit)?,
	) {
		turnAnimator?.cancel()
		pendingTurnCallback = onCommit
		val startTilt = smoothedTilt
		val endTilt = startTilt * 0.55f
		turnAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
			duration = durationMs.coerceAtLeast(120L)
			interpolator = APPLE_CURL_INTERPOLATOR
			addUpdateListener { anim ->
				val f = anim.animatedValue as Float
				curlProgress = fromProgress + (toProgress - fromProgress) * f
				smoothedTilt = startTilt + (endTilt - startTilt) * f
				invalidate()
			}
			addListener(object : AnimatorListenerAdapter() {
				private var cancelled = false

				override fun onAnimationCancel(animation: Animator) {
					cancelled = true
				}

				override fun onAnimationEnd(animation: Animator) {
					turnAnimator = null
					if (!cancelled) {
						val cb = pendingTurnCallback
						pendingTurnCallback = null
						cb?.invoke()
						endCurl()
					}
				}
			})
			start()
		}
		invalidate()
	}

	private fun cancelTurn(commit: Boolean) {
		val animator = turnAnimator
		turnAnimator = null
		animator?.cancel()
		if (commit) {
			val callback = pendingTurnCallback
			pendingTurnCallback = null
			callback?.invoke()
			endCurl()
		} else {
			pendingTurnCallback = null
			endCurl()
		}
	}

	override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
		super.onSizeChanged(w, h, oldw, oldh)
		if (w != oldw || h != oldh) {
			resetDragState()
			cancelTurn(commit = true)
			endCurl()
			releaseBitmaps()
		}
	}

	override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
		if (!isCurlEnabled || width <= 0 || height <= 0) {
			return super.onInterceptTouchEvent(ev)
		}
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
				val isVertical = curlMode == CurlMode.VERTICAL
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
						val oldPrimary = if (curlMode == CurlMode.VERTICAL) ev.getY(upIndex) else ev.getX(upIndex)
						val newPrimary = if (curlMode == CurlMode.VERTICAL) ev.getY(newIndex) else ev.getX(newIndex)
						dragStartPrimary += (newPrimary - oldPrimary)
						activePointerId = ev.getPointerId(newIndex)
					}
				}
				return true
			}

			MotionEvent.ACTION_UP -> {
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

		// Positive drag direction = user pulling to reveal next page (forward) vs previous (backward).
		val isForward = when (curlMode) {
			CurlMode.LTR -> primaryDelta < 0f
			CurlMode.RTL -> primaryDelta > 0f
			CurlMode.VERTICAL -> primaryDelta < 0f
		}
		val targetPos = when (curlMode) {
			CurlMode.RTL -> if (isForward) current - 1 else current + 1
			CurlMode.LTR, CurlMode.VERTICAL -> if (isForward) current + 1 else current - 1
		}
		if (targetPos !in 0 until count) return false

		val topPos = if (isForward) current else targetPos
		val bottomPos = if (isForward) targetPos else current
		if (!ensurePagesCaptured(topPos, bottomPos)) return false

		isDragging = true
		dragIsForward = isForward
		dragTargetPos = targetPos
		dragStartPrimary = if (curlMode == CurlMode.VERTICAL) y else x
		isCurling = true
		curlProgress = if (isForward) 0f else 1f
		updateTiltFromTouch(x, y, snap = true)
		invalidate()
		return true
	}

	private fun updateDragProgress(x: Float, y: Float) {
		val currentPrimary = if (curlMode == CurlMode.VERTICAL) y else x
		// Distance moved in the forward-peel direction (positive = peeling forward, negative = pulling back).
		val signedTravel = when (curlMode) {
			CurlMode.LTR -> dragStartPrimary - currentPrimary
			CurlMode.RTL -> currentPrimary - dragStartPrimary
			CurlMode.VERTICAL -> dragStartPrimary - currentPrimary
		}
		val dragSpan = if (curlMode == CurlMode.VERTICAL) {
			(height * VERTICAL_DRAG_SPAN_FACTOR).coerceAtLeast(1f)
		} else {
			(topPageRect.width() * HORIZONTAL_DRAG_SPAN_FACTOR).coerceAtLeast(1f)
		}
		curlProgress = if (dragIsForward) {
			(signedTravel / dragSpan).coerceIn(0f, 1f)
		} else {
			// Backward drag moves opposite to forward direction (signedTravel is negative as previous page returns).
			(1f + signedTravel / dragSpan).coerceIn(0f, 1f)
		}
		updateTiltFromTouch(x, y, snap = false)
		invalidate()
	}

	private fun updateTiltFromTouch(x: Float, y: Float, snap: Boolean) {
		if (curlMode == CurlMode.VERTICAL) {
			targetTilt = 0f
			smoothedTilt = 0f
			return
		}
		val span = topPageRect.height().coerceAtLeast(1f)
		val cornerRatio = ((y - topPageRect.top) / span).coerceIn(0f, 1f)
		targetTilt = ((cornerRatio - 0.5f) * 0.42f).coerceIn(-MAX_TILT_RAD, MAX_TILT_RAD)
		if (snap) {
			smoothedTilt = targetTilt
		} else {
			smoothedTilt += (targetTilt - smoothedTilt) * TILT_SMOOTHING
		}
	}

	private fun finishDrag(cancelled: Boolean) {
		val vp = pager
		val vt = velocityTracker
		var primaryVel = 0f
		if (vt != null) {
			vt.computeCurrentVelocity(1000)
			primaryVel = if (curlMode == CurlMode.VERTICAL) {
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
			else -> progressTowardGoal >= COMMIT_PROGRESS_THRESHOLD
		}

		val endProgress = if (shouldCommit) {
			if (isForward) 1f else 0f
		} else {
			if (isForward) 0f else 1f
		}
		val remaining = abs(endProgress - curlProgress)
		val speedFactor = (abs(directedVel) / (2600f * density)).coerceIn(0f, 1f)
		val durationMs = ((170f + 220f * remaining) * (1f - 0.35f * speedFactor))
			.roundToInt()
			.toLong()
			.coerceIn(170L, 400L)

		startSettleAnimation(
			fromProgress = curlProgress,
			toProgress = endProgress,
			durationMs = durationMs,
			onCommit = if (shouldCommit) {
				{ vp.setCurrentItem(targetPos, false) }
			} else {
				null
			},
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

	override fun dispatchDraw(canvas: Canvas) {
		val top = topBitmap
		val bottom = bottomBitmap
		if (!isCurlEnabled || !isCurling || top == null || bottom == null || width <= 0 || height <= 0) {
			super.dispatchDraw(canvas)
			return
		}
		if (curlMode == CurlMode.VERTICAL) {
			drawVerticalDepthLift(canvas, top, bottom)
		} else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			drawWithShader(canvas, top, bottom)
		} else {
			drawHorizontalFallback(canvas, top, bottom)
		}
	}

	/**
	 * Vertical paged mode has no side spine and nowhere for a curled paper flap to fold at the top,
	 * so it uses a silky layered lift-and-reveal: the current page glides cleanly off the top edge
	 * with a soft drop shadow under its real bottom edge while the next page gently rises into focus.
	 */
	private fun drawVerticalDepthLift(canvas: Canvas, top: Bitmap, bottom: Bitmap) {
		val w = width.toFloat()
		val h = height.toFloat()
		val t = curlProgress.coerceIn(0f, 1f)
		val easedT = t * t * (3f - 2f * t)

		canvas.drawColor(readerBackgroundColor)

		// 1. Underlying page gently scaling up from 95.5% -> 100% and brightening as top lifts away.
		// Fade in smoothly over the first 12% so a taller next page never pops into the margins on frame 1.
		val revealAlpha = ((t / 0.12f).coerceIn(0f, 1f) * 255f).roundToInt()
		val underScale = 0.955f + 0.045f * easedT
		fallbackPaint.alpha = revealAlpha
		canvas.withSave {
			scale(underScale, underScale, w * 0.5f, h * 0.5f)
			drawBitmap(bottom, 0f, 0f, fallbackPaint)
		}
		fallbackPaint.alpha = 255
		val dimAlpha = ((1f - easedT) * 72f * (revealAlpha / 255f)).roundToInt().coerceIn(0, 255)
		if (dimAlpha > 0) {
			tintPaint.color = Color.argb(dimAlpha, 0, 0, 0)
			canvas.drawRect(0f, 0f, w, h, tintPaint)
		}

		// 2. Top page lifting cleanly upward off the top edge by its exact bottom coordinate so
		// backward drags slide in immediately with zero dead zone.
		val liftSpan = topPageRect.bottom.coerceAtLeast(1f)
		val liftY = -liftSpan * t
		val bottomEdgeY = topPageRect.bottom + liftY
		if (bottomEdgeY > 0f && t > EPSILON && t < 1f - EPSILON) {
			val shadowH = (38f * resources.displayMetrics.density * sin(t * PI).toFloat()).coerceAtLeast(1f)
			shadowPaint.shader = LinearGradient(
				0f, bottomEdgeY, 0f, bottomEdgeY + shadowH,
				intArrayOf(Color.argb((120 * sin(t * PI)).toInt(), 0, 0, 0), Color.TRANSPARENT),
				null, Shader.TileMode.CLAMP,
			)
			canvas.drawRect(topPageRect.left, bottomEdgeY, topPageRect.right, min(h, bottomEdgeY + shadowH), shadowPaint)
		}
		canvas.withSave {
			translate(0f, liftY)
			clipRect(topPageRect)
			drawBitmap(top, 0f, 0f, fallbackPaint)
		}
	}

	@RequiresApi(Build.VERSION_CODES.TIRAMISU)
	private fun drawWithShader(canvas: Canvas, top: Bitmap, bottom: Bitmap) {
		val shader = (curlShader as? RuntimeShader) ?: RuntimeShader(CURL_AGSL).also { curlShader = it }
		val w = width.toFloat()
		val h = height.toFloat()
		val paperColor = resolvePaperBackfaceColor()
		val ts = topShader ?: BitmapShader(top, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also { topShader = it }
		val bs = bottomShader ?: BitmapShader(bottom, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also { bottomShader = it }

		shader.setInputShader("topPage", ts)
		shader.setInputShader("bottomPage", bs)
		shader.setFloatUniform("resolution", w, h)
		shader.setFloatUniform(
			"pageRect",
			topPageRect.left,
			topPageRect.top,
			topPageRect.right,
			topPageRect.bottom,
		)
		shader.setFloatUniform("progress", curlProgress.coerceIn(0f, 1f))
		shader.setFloatUniform("tiltRad", smoothedTilt)
		shader.setIntUniform("mode", curlMode.ordinal)
		shader.setColorUniform("paperColor", Color.valueOf(paperColor))
		shader.setFloatUniform("isDark", if (topPageIsDark) 1f else 0f)

		shaderPaint.shader = shader
		canvas.drawRect(0f, 0f, w, h, shaderPaint)
	}

	/** Clean curved-feel Canvas fallback for Android 8–12 (API 26–32), clipped to the real page rect. */
	private fun drawHorizontalFallback(canvas: Canvas, top: Bitmap, bottom: Bitmap) {
		val t = curlProgress.coerceIn(0f, 1f)
		val sinT = sin(t * PI).toFloat()
		val paperBack = resolvePaperBackfaceColor()
		val left = topPageRect.left
		val topY = topPageRect.top
		val right = topPageRect.right
		val bottomY = topPageRect.bottom
		val pageW = (right - left).coerceAtLeast(1f)

		canvas.drawColor(readerBackgroundColor)

		if (curlMode == CurlMode.LTR) {
			val foldX = right - pageW * t
			val flapW = min(foldX - left, (right - foldX) * 0.92f).coerceAtLeast(0f)
			val castW = (pageW * 0.14f * sinT).coerceAtLeast(1f)

			canvas.withClip(foldX, 0f, width.toFloat(), height.toFloat()) {
				drawBitmap(bottom, 0f, 0f, fallbackPaint)
			}

			shadowPaint.shader = LinearGradient(
				foldX, 0f, foldX + castW, 0f,
				intArrayOf(Color.argb((125 * sinT).toInt(), 0, 0, 0), Color.TRANSPARENT),
				null, Shader.TileMode.CLAMP,
			)
			canvas.drawRect(foldX, topY, min(width.toFloat(), foldX + castW), bottomY, shadowPaint)

			canvas.withClip(left, topY, foldX, bottomY) {
				drawBitmap(top, 0f, 0f, fallbackPaint)
			}

			if (flapW > 1f) {
				val flapLeft = (foldX - flapW).coerceAtLeast(left)
				val flapShadowW = (pageW * 0.06f * sinT).coerceAtLeast(1f)
				shadowPaint.shader = LinearGradient(
					flapLeft - flapShadowW, 0f, flapLeft, 0f,
					intArrayOf(Color.TRANSPARENT, Color.argb((75 * sinT).toInt(), 0, 0, 0)),
					null, Shader.TileMode.CLAMP,
				)
				canvas.drawRect((flapLeft - flapShadowW).coerceAtLeast(left), topY, flapLeft, bottomY, shadowPaint)

				canvas.withSave {
					clipRect(flapLeft, topY, foldX, bottomY)
					fallbackMatrix.reset()
					fallbackMatrix.setScale(-1f, 1f)
					fallbackMatrix.postTranslate(foldX * 2f, 0f)
					drawBitmap(top, fallbackMatrix, fallbackPaint)
					tintPaint.color = ColorUtils.setAlphaComponent(paperBack, 196)
					drawRect(flapLeft, topY, foldX, bottomY, tintPaint)
					shadowPaint.shader = LinearGradient(
						flapLeft, 0f, foldX, 0f,
						intArrayOf(
							Color.argb((38 * sinT).toInt(), 0, 0, 0),
							Color.argb((32 * sinT).toInt(), 255, 255, 255),
							Color.argb((68 * sinT).toInt(), 0, 0, 0),
						),
						floatArrayOf(0f, 0.72f, 1f),
						Shader.TileMode.CLAMP,
					)
					drawRect(flapLeft, topY, foldX, bottomY, shadowPaint)
				}
			}
		} else {
			val foldX = left + pageW * t
			val flapW = min(right - foldX, (foldX - left) * 0.92f).coerceAtLeast(0f)
			val castW = (pageW * 0.14f * sinT).coerceAtLeast(1f)

			canvas.withClip(0f, 0f, foldX, height.toFloat()) {
				drawBitmap(bottom, 0f, 0f, fallbackPaint)
			}

			shadowPaint.shader = LinearGradient(
				foldX - castW, 0f, foldX, 0f,
				intArrayOf(Color.TRANSPARENT, Color.argb((125 * sinT).toInt(), 0, 0, 0)),
				null, Shader.TileMode.CLAMP,
			)
			canvas.drawRect((foldX - castW).coerceAtLeast(0f), topY, foldX, bottomY, shadowPaint)

			canvas.withClip(foldX, topY, right, bottomY) {
				drawBitmap(top, 0f, 0f, fallbackPaint)
			}

			if (flapW > 1f) {
				val flapRight = min(right, foldX + flapW)
				val flapShadowW = (pageW * 0.06f * sinT).coerceAtLeast(1f)
				shadowPaint.shader = LinearGradient(
					flapRight, 0f, flapRight + flapShadowW, 0f,
					intArrayOf(Color.argb((75 * sinT).toInt(), 0, 0, 0), Color.TRANSPARENT),
					null, Shader.TileMode.CLAMP,
				)
				canvas.drawRect(flapRight, topY, min(right, flapRight + flapShadowW), bottomY, shadowPaint)

				canvas.withSave {
					clipRect(foldX, topY, flapRight, bottomY)
					fallbackMatrix.reset()
					fallbackMatrix.setScale(-1f, 1f)
					fallbackMatrix.postTranslate(foldX * 2f, 0f)
					drawBitmap(top, fallbackMatrix, fallbackPaint)
					tintPaint.color = ColorUtils.setAlphaComponent(paperBack, 196)
					drawRect(foldX, topY, flapRight, bottomY, tintPaint)
					shadowPaint.shader = LinearGradient(
						foldX, 0f, flapRight, 0f,
						intArrayOf(
							Color.argb((68 * sinT).toInt(), 0, 0, 0),
							Color.argb((32 * sinT).toInt(), 255, 255, 255),
							Color.argb((38 * sinT).toInt(), 0, 0, 0),
						),
						floatArrayOf(0f, 0.28f, 1f),
						Shader.TileMode.CLAMP,
					)
					drawRect(foldX, topY, flapRight, bottomY, shadowPaint)
				}
			}
		}
	}

	private fun resolvePaperBackfaceColor(): Int {
		return if (topPageIsDark) {
			ColorUtils.blendARGB(readerBackgroundColor, Color.WHITE, 0.16f)
		} else {
			0xFFF4F1EA.toInt()
		}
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

		topBitmap?.let {
			topPageIsDark = estimatePageIsDark(it, topPageRect)
			topShader = BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
		}
		bottomBitmap?.let { bottomShader = BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }

		capturedTopPos = topPos
		capturedBottomPos = bottomPos
		return true
	}

	/**
	 * Samples a 3x3 grid inside [rect] to tell whether the page artwork itself is dark or light,
	 * so white manga pages get natural off-white paper backface even on a black reader background.
	 */
	private fun estimatePageIsDark(bitmap: Bitmap, rect: RectF): Boolean {
		val w = bitmap.width
		val h = bitmap.height
		if (w <= 0 || h <= 0) return !isReaderBackgroundLight
		var lumSum = 0.0
		var count = 0
		val fracs = floatArrayOf(0.2f, 0.5f, 0.8f)
		for (fy in fracs) {
			val py = (rect.top + rect.height() * fy).toInt().coerceIn(0, h - 1)
			for (fx in fracs) {
				val px = (rect.left + rect.width() * fx).toInt().coerceIn(0, w - 1)
				lumSum += ColorUtils.calculateLuminance(bitmap.getPixel(px, py))
				count++
			}
		}
		return if (count > 0) (lumSum / count) < 0.38 else !isReaderBackgroundLight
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
					ox += v.left
					oy += v.top
					v = v.parent as? View
				}
				val left = (ox + origin.x).coerceIn(0f, width.toFloat())
				val top = (oy + origin.y).coerceIn(0f, height.toFloat())
				val right = (ox + origin.x + shownW).coerceIn(0f, width.toFloat())
				val bottom = (oy + origin.y + shownH).coerceIn(0f, height.toFloat())
				if (right - left > 4f && bottom - top > 4f) {
					out.set(left, top, right, bottom)
					return
				}
			}
		}
		out.set(0f, 0f, width.toFloat(), height.toFloat())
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
		curlProgress = 0f
		capturedTopPos = -1
		capturedBottomPos = -1
		if (wasCurling) invalidate()
	}

	private fun releaseBitmaps() {
		shaderPaint.shader = null
		shadowPaint.shader = null
		curlShader = null
		topShader = null
		bottomShader = null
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
		const val SWIPE_FRICTION_DP = 28
		const val PAN_EDGE_SLOP_PX = 2f
		const val HORIZONTAL_DRAG_SPAN_FACTOR = 0.85f
		const val VERTICAL_DRAG_SPAN_FACTOR = 0.78f
		const val COMMIT_PROGRESS_THRESHOLD = 0.30f
		const val FLING_VELOCITY_DP = 420f
		const val CANCEL_VELOCITY_DP = 360f
		const val MAX_TILT_RAD = 0.22f
		const val TILT_SMOOTHING = 0.18f

		// Silky Apple Books settle curve: responsive launch, smooth deceleration into a soft settle.
		val APPLE_CURL_INTERPOLATOR = PathInterpolator(0.18f, 0.74f, 0.28f, 1.0f)

		/**
		 * Analytical cylindrical page curl AGSL shader (API 33+) for horizontal reading (LTR / RTL).
		 *
		 * Canonical coordinate space curls right-to-left along +X; RTL mirrors X.
		 * Bounds checks run strictly against the real rendered image rectangle ([pageRect]) so
		 * empty top/bottom or side margins never bend, reflect, or cast phantom shadows.
		 */
		val CURL_AGSL = """
			uniform shader topPage;
			uniform shader bottomPage;
			uniform float2 resolution;
			uniform float4 pageRect;
			uniform float progress;
			uniform float tiltRad;
			uniform int mode;
			layout(color) uniform half4 paperColor;
			uniform float isDark;

			const float PI = 3.14159265359;

			float2 toCanonical(float2 p, float2 res, int m) {
				if (m == 1) return float2(res.x - p.x, p.y); // RTL
				return p;
			}

			float2 fromCanonical(float2 c, float2 res, int m) {
				if (m == 1) return float2(res.x - c.x, c.y);
				return c;
			}

			float4 toCanonicalRect(float4 r, float2 res, int m) {
				if (m == 1) return float4(res.x - r.z, r.y, res.x - r.x, r.w);
				return r;
			}

			float rectEdgeDist(float2 q, float4 r) {
				float dx = min(q.x - r.x, r.z - q.x);
				float dy = min(q.y - r.y, r.w - q.y);
				return min(dx, dy);
			}

			bool insideRect(float2 q, float4 r) {
				return q.x >= r.x && q.x <= r.z && q.y >= r.y && q.y <= r.w;
			}

			float edgeCoverage(float2 q, float4 r) {
				return smoothstep(-1.0, 1.0, rectEdgeDist(q, r));
			}

			half4 sampleBackface(float2 q, float4 r, float2 res, int m, float shade) {
				half4 ink = topPage.eval(fromCanonical(q, res, m));
				// Natural printed-paper bleed-through: subtle ghost of the front artwork on off-white/slate paper
				float bleed = mix(0.22, 0.28, isDark);
				half3 col = mix(paperColor.rgb, ink.rgb, half(bleed));
				col *= half(shade);
				// Crisp subtle paper-edge highlight along the page perimeter
				float rimDist = rectEdgeDist(q, r);
				float rim = (1.0 - smoothstep(0.0, 2.0, rimDist)) * mix(0.10, 0.08, isDark);
				col = clamp(col + half3(rim), half3(0.0), half3(1.0));
				return half4(col, 1.0);
			}

			half4 main(float2 fragCoord) {
				float t = clamp(progress, 0.0, 1.0);
				if (t <= 0.0002) return topPage.eval(fragCoord);
				if (t >= 0.9998) return bottomPage.eval(fragCoord);

				float4 rect = toCanonicalRect(pageRect, resolution, mode);
				float pageW = max(rect.z - rect.x, 1.0);
				float2 P = toCanonical(fragCoord, resolution, mode);

				float sinT = sin(t * PI);
				// Subtle graceful tilt toward touch corner, zeroing smoothly at both flat ends.
				float tilt = clamp(tiltRad, -0.24, 0.24) * sinT;
				float2 n = float2(cos(tilt), sin(tilt));

				// Firm, consistent paper stiffness (~7-11% of page width): curls cleanly from the first touch.
				float R = pageW * (0.068 + 0.042 * sinT);

				float c0 = dot(float2(rect.x, rect.y), n);
				float c1 = dot(float2(rect.z, rect.y), n);
				float c2 = dot(float2(rect.x, rect.w), n);
				float c3 = dot(float2(rect.z, rect.w), n);
				float dMin = min(min(c0, c1), min(c2, c3));
				float dMax = max(max(c0, c1), max(c2, c3));

				float d0 = mix(dMax + 2.0, dMin - R - 2.0, t);
				float d = dot(P, n) - d0;

				half4 bottomCol = bottomPage.eval(fragCoord);
				half4 topColFlat = topPage.eval(fragCoord);

				float crossMargin = min(P.y - rect.y, rect.w - P.y);
				float shadowSpanMask = smoothstep(-R * 0.35, R * 0.15, crossMargin);

				// Region 1: Exposed underlying page past the cylinder crest (d > R)
				if (d > R) {
					float dist = d - R;
					float sw = max(R * 1.15 * pow(max(sinT, 0.0001), 0.48), 1.0);
					float contact = mix(0.30, 0.42, isDark) * exp(-5.6 * dist / sw);
					float ambient = mix(0.18, 0.26, isDark) * exp(-2.0 * dist / sw);
					float sh = clamp(contact + ambient, 0.0, 0.68) * shadowSpanMask;
					return half4(bottomCol.rgb * half(1.0 - sh), 1.0);
				}

				// Region 2: Over the curved cylinder (0 <= d <= R)
				if (d >= 0.0) {
					float ratio = clamp(d / R, 0.0, 1.0);
					float theta = asin(ratio);
					float sBack = R * (PI - theta);
					float2 qBack = P + (sBack - d) * n;

					float sFront = R * theta;
					float2 qFront = P + (sFront - d) * n;

					half4 underCol;
					if (insideRect(qFront, rect)) {
						half4 frontSample = topPage.eval(fromCanonical(qFront, resolution, mode));
						float curveShade = 1.0 - 0.16 * pow(max(ratio, 0.0001), 1.45);
						underCol = half4(frontSample.rgb * half(curveShade), 1.0);
					} else if (crossMargin < 0.0) {
						float reveal = smoothstep(0.0, 1.0, ratio);
						underCol = mix(topColFlat, bottomCol, half(reveal));
					} else {
						float sh = mix(0.42, 0.56, isDark) * pow(max(sinT, 0.0001), 0.48) * shadowSpanMask;
						underCol = half4(bottomCol.rgb * half(1.0 - sh), 1.0);
					}

					float backCov = edgeCoverage(qBack, rect);
					if (backCov > 0.001) {
						float shade = 0.96 - 0.19 * pow(max(ratio, 0.0001), 1.35);
						float sheenU = (ratio - 0.34) / 0.19;
						float sheen = (1.0 - isDark * 0.55) * 0.075 * exp(-(sheenU * sheenU)) * smoothstep(0.0, 0.18, ratio);
						half4 backCol = sampleBackface(qBack, rect, resolution, mode, shade);
						backCol.rgb = clamp(backCol.rgb + half3(sheen), half3(0.0), half3(1.0));
						return mix(underCol, backCol, half(backCov));
					}
					return underCol;
				}

				// Region 3: Flat side of fold line (d < 0) — uncurled front page possibly covered by flipped flap
				float2 qFlap = P + (PI * R - 2.0 * d) * n;
				half4 frontCol = topColFlat;

				float flapEdgeDist = rectEdgeDist(qFlap, rect);
				if (flapEdgeDist < 0.0) {
					float shadowDist = -flapEdgeDist;
					float sw = max(R * 0.50 * pow(max(sinT, 0.0001), 0.5), 1.0);
					// Mask strictly to the front page so light/sepia empty margins never darken.
					float sh = mix(0.24, 0.34, isDark) * exp(-3.2 * shadowDist / sw) * edgeCoverage(P, rect);
					frontCol.rgb *= half(1.0 - sh);
				}

				float flapCov = edgeCoverage(qFlap, rect);
				if (flapCov > 0.001) {
					float fromSpine = clamp(-d / max(pageW * 0.45, 1.0), 0.0, 1.0);
					float shade = 0.96 - 0.07 * fromSpine;
					half4 flapCol = sampleBackface(qFlap, rect, resolution, mode, shade);
					return mix(frontCol, flapCol, half(flapCov));
				}

				return frontCol;
			}
		""".trimIndent()
	}
}
