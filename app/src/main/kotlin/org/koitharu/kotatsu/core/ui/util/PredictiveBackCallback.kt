package org.koitharu.kotatsu.core.ui.util

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.core.animation.doOnEnd
import kotlinx.coroutines.flow.Flow
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import kotlin.math.abs

/**
 * An [OnBackPressedCallback] that previews itself while the back gesture is in progress.
 *
 * Material already animates its own surfaces (bottom/side sheets, the search view, the navigation
 * drawer) and the system animates whole activities, but anything the app handles itself — leaving
 * selection mode, closing a top bar's search, returning to the first tab — used to swallow the
 * gesture and then snap. Subclassing this instead of [OnBackPressedCallback] gives those the same
 * follow-the-finger preview: the screen shrinks back and rounds off as you drag, springs back if
 * you let go early, and settles when the action actually runs.
 *
 * Below Android 14 the progress callbacks never fire, so behaviour there is unchanged.
 */
abstract class PredictiveBackCallback(enabled: Boolean) : OnBackPressedCallback(enabled) {

	/**
	 * The view that shrinks during the gesture — normally the whole screen content. Returning
	 * `null` (view already gone, host destroyed) simply skips the preview.
	 */
	protected abstract val backPreviewTarget: View?

	private var transform: PredictiveBackTransform? = null

	/** Runs when the gesture is committed, in place of [handleOnBackPressed]. */
	protected abstract fun onBackConfirmed()

	final override fun handleOnBackStarted(backEvent: BackEventCompat) {
		transform = backPreviewTarget?.startPreview(backEvent)
	}

	final override fun handleOnBackProgressed(backEvent: BackEventCompat) {
		transform?.update(backEvent)
	}

	final override fun handleOnBackCancelled() {
		transform?.settle(cancelled = true)
		transform = null
	}

	final override fun handleOnBackPressed() {
		transform?.settle(cancelled = false)
		transform = null
		onBackConfirmed()
	}
}

/** Compose supplies progress as a flow, cancelled if the user changes their mind. */
internal suspend fun View.previewBack(events: Flow<BackEventCompat>) {
	var transform: PredictiveBackTransform? = null
	var cancelled = true
	try {
		events.collect { event ->
			if (transform == null) transform = startPreview(event)
			transform?.update(event)
		}
		cancelled = false
	} finally {
		transform?.settle(cancelled)
	}
}

private fun View.startPreview(event: BackEventCompat): PredictiveBackTransform? {
	if (!isLaidOut || !context.isAnimationsEnabled) return null
	// Different Back actions can share a screen. Reuse its active preview so a second swipe
	// can pick it up mid-settle without capturing the rounded outline as its resting state.
	val preview = outlineProvider as? PredictiveBackTransform ?: PredictiveBackTransform(this)
	preview.start(event)
	return preview
}

private class PredictiveBackTransform(private val view: View) : ViewOutlineProvider() {
	private val originalOutline = view.outlineProvider
	private val originalClip = view.clipToOutline
	private val originalScaleX = view.scaleX
	private val originalScaleY = view.scaleY
	private val originalX = view.translationX
	private val originalY = view.translationY
	private val density = view.resources.displayMetrics.density
	// Shrink around the existing centre and leave clearance on both sides, even in landscape.
	private val maxX = (view.width * 0.05f - 8f * density).coerceIn(0f, 32f * density)
	private val maxY = (view.height * 0.05f - 8f * density).coerceIn(0f, 24f * density)
	private var startY = 0f
	private var carryProgress = 0f
	private var carryX = 0f
	private var carryY = 0f
	private var progress = 0f
	private var animator: ValueAnimator? = null

	override fun getOutline(v: View, outline: Outline) {
		outline.setRoundRect(0, 0, v.width, v.height, 28f * density * progress.coerceAtLeast(0f))
	}

	fun start(event: BackEventCompat) {
		stopAnimator()
		carryProgress = progress
		carryX = view.translationX - originalX
		carryY = view.translationY - originalY
		startY = event.touchY
		view.outlineProvider = this
		view.clipToOutline = true
	}

	fun update(event: BackEventCompat) {
		val amount = BACK_PROGRESS.getInterpolation(event.progress.coerceIn(0f, 1f))
		val direction = if (event.swipeEdge == BackEventCompat.EDGE_LEFT) 1f else -1f
		val dy = event.touchY - startY
		val drift = dy / (abs(dy) + view.height * 0.095f)
		// Carry any remaining spring motion into this gesture until the finger takes over.
		val carry = (1f - amount) * (1f - amount)
		apply(
			amount + carry * carryProgress,
			direction * maxX * amount + carry * carryX,
			drift * maxY * amount + carry * carryY,
		)
	}

	private fun apply(amount: Float, x: Float, y: Float) {
		progress = amount
		val scale = 1f - 0.1f * amount
		view.scaleX = originalScaleX * scale
		view.scaleY = originalScaleY * scale
		view.translationX = originalX + x
		view.translationY = originalY + y
		view.invalidateOutline()
	}

	fun settle(cancelled: Boolean) {
		stopAnimator()
		if (abs(progress) < 0.001f || !view.isAttachedToWindow || !view.context.isAnimationsEnabled) {
			release()
			return
		}
		val from = progress
		val dx = view.translationX - originalX
		val dy = view.translationY - originalY
		val settle = ValueAnimator.ofFloat(1f, 0f)
		animator = settle
		settle.duration = if (cancelled) 270L else 185L
		settle.interpolator = if (cancelled) RETURN_SPRING else COMMIT
		settle.addUpdateListener {
			val remaining = it.animatedValue as Float
			apply(from * remaining, dx * remaining, dy * remaining)
		}
		settle.doOnEnd { if (animator === it) release() }
		settle.start()
	}

	private fun stopAnimator() {
		val previous = animator
		animator = null
		previous?.cancel()
	}

	private fun release() {
		animator = null
		apply(0f, 0f, 0f)
		view.outlineProvider = originalOutline
		view.clipToOutline = originalClip
	}

	private companion object {
		val BACK_PROGRESS = PathInterpolator(0.1f, 0.1f, 0f, 1f)
		val RETURN_SPRING = PathInterpolator(0.2f, 0.65f, 0.28f, 1.15f)
		val COMMIT = PathInterpolator(0.16f, 0.48f, 0.24f, 1f)
	}
}

/**
 * The content root — everything the activity draws, system-bar padding included — so the preview
 * shrinks the whole screen rather than one fragment inside it.
 */
fun Activity.predictiveBackTarget(): View? = findViewById(android.R.id.content)
