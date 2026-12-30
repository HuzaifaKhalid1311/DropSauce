package org.koitharu.kotatsu.core.ui.util

import android.content.Intent
import android.view.View
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.core.view.isVisible
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import androidx.fragment.app.FragmentManager
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.util.ext.findActivity
import org.koitharu.kotatsu.main.ui.MainActivity

// Same as the popups' corner button: 1.3x on M3 Expressive's fast spatial spring.
internal const val PRESSED_SCALE = 1.3f
internal const val SPRING_DAMPING = 0.6f
internal const val SPRING_STIFFNESS = 800f

/** Just the back button's press magnify, for the round button that fills [host]. */
fun Modifier.magnifyWhilePressed(host: View) = pointerInput(host) {
	awaitEachGesture {
		val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
		host.scaleSprings.animateTo(PRESSED_SCALE)
		try {
			do {
				val finger = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id && it.pressed }
				if (finger != null) {
					val isInside = host.pointInView(finger.position.x, finger.position.y)
					host.scaleSprings.animateTo(if (isInside) PRESSED_SCALE else 1f)
				}
			} while (finger != null)
		} finally {
			host.scaleSprings.animateTo(1f)
		}
	}
}

/** Grows in from nothing and shrinks away to nothing instead of popping, on the press magnify's springs. */
fun View.setScaledVisible(isShown: Boolean) {
	if (isShown) {
		if (!isVisible) {
			scaleX = 0f
			scaleY = 0f
			isVisible = true
		}
		scaleSprings.animateTo(1f)
	} else if (isVisible) {
		scaleSprings.animateTo(0f)
	}
}

/** One pair of scale springs per view, so pressing and showing/hiding never fight over the scale. */
private class ScaleSprings(view: View) {

	private val x = view.scaleSpring(DynamicAnimation.SCALE_X)
	private val y = view.scaleSpring(DynamicAnimation.SCALE_Y)

	init {
		x.addEndListener { _, canceled, value, _ ->
			if (!canceled && value == 0f) view.isVisible = false
		}
	}

	fun animateTo(value: Float) {
		// Bouncing past nothing would mirror the view, so shrinking away doesn't overshoot.
		val damping = if (value == 0f) SpringForce.DAMPING_RATIO_NO_BOUNCY else SPRING_DAMPING
		x.spring.dampingRatio = damping
		y.spring.dampingRatio = damping
		x.animateToFinalPosition(value)
		y.animateToFinalPosition(value)
	}
}

private val View.scaleSprings: ScaleSprings
	get() = getTag(R.id.tag_scale_springs) as? ScaleSprings
		?: ScaleSprings(this).also { setTag(R.id.tag_scale_springs, it) }

private fun View.scaleSpring(property: DynamicAnimation.ViewProperty) = SpringAnimation(this, property).apply {
	spring = SpringForce(1f).setDampingRatio(SPRING_DAMPING).setStiffness(SPRING_STIFFNESS)
	minimumVisibleChange = DynamicAnimation.MIN_VISIBLE_CHANGE_SCALE
}

private fun View.pointInView(x: Float, y: Float) = x >= 0 && y >= 0 && x <= width && y <= height

/**
 * Back to the home screen. Everything stacked above it is finished; when home *is* the current
 * activity only its fragment back stack needs clearing, which `CLEAR_TOP` alone would leave behind.
 */
internal fun View.goHome() {
	val activity = context.findActivity() ?: return
	if (activity is MainActivity) {
		activity.supportFragmentManager.popBackStack(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
		return
	}
	activity.startActivity(
		AppRouter.homeIntent(activity)
			.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
	)
}
