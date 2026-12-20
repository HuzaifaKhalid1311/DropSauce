package org.koitharu.kotatsu.reader.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.content.Context
import android.util.AttributeSet
import android.view.ViewPropertyAnimator
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import androidx.annotation.StringRes
import androidx.core.view.isGone
import androidx.core.view.isVisible
import com.google.android.material.textview.MaterialTextView
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.util.ext.getAnimationDuration
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled

class ReaderToastView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
	defStyleAttr: Int = 0,
) : MaterialTextView(context, attrs, defStyleAttr) {

	private var currentAnimator: ViewPropertyAnimator? = null
	private var isTemporary = false

	val isShowingTemporary: Boolean
		get() = isTemporary && isVisible

	private var hideRunnable = Runnable {
		isTemporary = false
		hideImpl()
	}

	fun show(message: CharSequence) {
		removeCallbacks(hideRunnable)
		isTemporary = false
		text = message
		showImpl()
	}

	fun show(@StringRes messageId: Int) {
		show(context.getString(messageId))
	}

	fun showTemporary(message: CharSequence, duration: Long) {
		removeCallbacks(hideRunnable)
		isTemporary = true
		text = message
		showImpl()
		postDelayed(hideRunnable, duration)
	}

	fun hide() {
		removeCallbacks(hideRunnable)
		isTemporary = false
		hideImpl()
	}

	/** Hides only persistent status messages (e.g. "Loading…"), leaving an active chapter popup intact. */
	fun hidePersistent() {
		if (!isTemporary) {
			hide()
		}
	}

	override fun onDetachedFromWindow() {
		removeCallbacks(hideRunnable)
		isTemporary = false
		super.onDetachedFromWindow()
	}

	private fun showImpl() {
		currentAnimator?.cancel()
		clearAnimation()
		if (!context.isAnimationsEnabled) {
			currentAnimator = null
			alpha = 1f
			translationY = 0f
			isVisible = true
			return
		}
		val wasHidden = !isVisible || alpha < 0.05f
		if (wasHidden) {
			alpha = 0f
			translationY = resources.displayMetrics.density * 8f
		}
		isVisible = true
		currentAnimator = animate()
			.alpha(1f)
			.translationY(0f)
			.setInterpolator(DecelerateInterpolator())
			.setDuration(context.getAnimationDuration(R.integer.config_shorterAnimTime))
			.setListener(null)
	}

	private fun hideImpl() {
		currentAnimator?.cancel()
		clearAnimation()
		if (!context.isAnimationsEnabled) {
			currentAnimator = null
			translationY = 0f
			isGone = true
			return
		}
		currentAnimator = animate()
			.alpha(0f)
			.translationY(resources.displayMetrics.density * 4f)
			.setInterpolator(AccelerateInterpolator())
			.setDuration(context.getAnimationDuration(R.integer.config_shorterAnimTime))
			.setListener(
				object : AnimatorListenerAdapter() {
					override fun onAnimationEnd(animation: Animator) {
						translationY = 0f
						isGone = true
					}
				},
			)
	}
}
