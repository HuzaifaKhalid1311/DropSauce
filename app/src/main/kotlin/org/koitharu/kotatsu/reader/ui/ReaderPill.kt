package org.koitharu.kotatsu.reader.ui

import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import androidx.core.animation.doOnEnd
import androidx.core.view.ViewCompat
import androidx.core.view.isInvisible
import com.google.android.material.button.MaterialButton
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import org.koitharu.kotatsu.core.util.ext.resolveDp
import kotlin.math.abs
import kotlin.math.roundToInt

class ReaderPill(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {

	private lateinit var controls: View
	private lateinit var expand: MaterialButton
	private var downX = 0f
	private var downY = 0f
	private var open = 1f
	private var motion: ValueAnimator? = null
	private var preview = false
	var onFold: (() -> Unit)? = null

	override fun onFinishInflate() {
		super.onFinishInflate()
		controls = findViewById(R.id.pill_controls)
		expand = findViewById(R.id.fold_pill)
		expand.setOnClickListener { setFolded(false) }
		ViewCompat.addAccessibilityAction(controls, context.getString(R.string.collapse)) { _, _ ->
			setFolded(true)
			true
		}
	}

	override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
		if (event.actionMasked == MotionEvent.ACTION_DOWN && preview) {
			val moving = open < 1f
			motion?.end()
			if (moving) return true
		}
		if (motion != null) return true
		when (event.actionMasked) {
			MotionEvent.ACTION_DOWN -> {
				downX = event.x
				downY = event.y
			}
			MotionEvent.ACTION_MOVE -> {
				val dx = abs(event.x - downX)
				if (open == 1f && dx > resources.resolveDp(28) && dx > abs(event.y - downY) * 1.5f) {
					setFolded(true)
					return true
				}
			}
		}
		return false
	}

	// Measure the controls at their natural width even when only the circle is visible.
	override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
		super.onMeasure(widthMeasureSpec, heightMeasureSpec)
		val circle = expand.measuredWidth + paddingLeft + paddingRight
		setMeasuredDimension(circle + ((measuredWidth - circle) * open).roundToInt(), measuredHeight)
	}

	fun resetExpanded() {
		motion?.end()
		if (open == 1f) return
		open = 1f
		controls.alpha = 1f
		controls.scaleY = 1f
		controls.isInvisible = false
		expand.isInvisible = true
		requestLayout()
	}

	fun previewFold() {
		if (!context.isAnimationsEnabled || motion != null || open != 1f) return
		animateFold(false, demo = true)
	}

	private fun setFolded(fold: Boolean) {
		if (preview) motion?.end()
		if (motion != null) return
		if (fold) onFold?.invoke()
		hapticFeedback(HapticEffect.BUBBLE_POP)
		animateFold(fold, demo = false)
	}

	private fun animateFold(fold: Boolean, demo: Boolean) {
		preview = demo
		controls.isInvisible = false
		expand.isInvisible = false
		val spring = OvershootInterpolator(1.8f)
		val animator = if (demo) ValueAnimator.ofFloat(1f, 1f, 0f, 0f, 1f, 1f)
			else ValueAnimator.ofFloat(open, if (fold) 0f else 1f)
		motion = animator
		animator.apply {
			duration = when {
				!context.isAnimationsEnabled -> 0L
				demo -> 2000L
				else -> 300L
			}
			addUpdateListener {
				open = it.animatedValue as Float
				controls.alpha = (2f * open - 1f).coerceAtLeast(0f)
				controls.scaleY = 0.6f + 0.4f * open
				expand.alpha = (1f - 2f * open).coerceAtLeast(0f)
				val scale = spring.getInterpolation(expand.alpha)
				expand.scaleX = scale
				expand.scaleY = scale
				expand.rotation = 45f * (1f - scale)
				requestLayout()
			}
			doOnEnd {
				controls.isInvisible = fold
				expand.isInvisible = !fold
				preview = false
				motion = null
			}
			start()
		}
	}
}
