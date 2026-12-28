package org.koitharu.kotatsu.settings

import android.animation.ValueAnimator
import android.view.animation.DecelerateInterpolator
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.doOnPreDraw
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.motion.MotionUtils
import org.koitharu.kotatsu.core.ui.widgets.FitTitleCollapsingToolbarLayout
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import kotlin.math.roundToInt
import com.google.android.material.R as materialR

/**
 * All settings pages share one app bar. Going from one to another, its title glides to where it belongs on
 * the next page, taking the page along. Its text changes right as it sets off, so the new title is seen moving.
 */
internal class SettingsHeaderTransition(
	private val appBar: AppBarLayout,
	private val titleLayout: FitTitleCollapsingToolbarLayout,
) {

	// Those of the pages' own MaterialSharedAxis
	private val duration = MotionUtils.resolveThemeDuration(appBar.context, materialR.attr.motionDurationLong1, 450)
	private val interpolator = MotionUtils.resolveThemeInterpolator(
		appBar.context,
		materialR.attr.motionEasingEmphasizedInterpolator,
		DecelerateInterpolator(),
	)
	private val behavior = (appBar.layoutParams as CoordinatorLayout.LayoutParams).behavior as AppBarLayout.Behavior
	private var animator: ValueAnimator? = null
	private var fraction = 1f

	/** Whether the title is in the top bar, or on its way there. */
	var isCollapsed = false
		get() = if (animator?.isRunning == true) field else -appBar.top > appBar.totalScrollRange / 2
		private set

	/** Call it before the title changes. */
	fun start() {
		animator?.cancel()
		titleLayout.previousTitle = titleLayout.title?.toString()
		setFraction(0f)
	}

	/** Follows the back gesture. */
	fun setFraction(value: Float) {
		fraction = value
		titleLayout.titleProgress = value
	}

	fun finish(isCollapsed: Boolean) {
		if (fraction > 0f) {
			glide(isCollapsed)
		} else {
			// On the very frame the pages set off
			appBar.doOnPreDraw { glide(isCollapsed) }
		}
	}

	/** The back gesture was called off. */
	fun cancel() = setFraction(1f)

	private fun glide(isCollapsed: Boolean) {
		animator?.cancel()
		if (!appBar.context.isAnimationsEnabled) {
			setFraction(1f)
			appBar.setExpanded(!isCollapsed, false)
			return
		}
		val startFraction = fraction
		val startOffset = behavior.topAndBottomOffset
		val endOffset = if (isCollapsed) -appBar.totalScrollRange else 0
		var offset = startOffset
		animator = ValueAnimator.ofFloat(0f, 1f).also {
			it.duration = duration.toLong()
			it.interpolator = null // only the move has one
			it.addUpdateListener { _ ->
				setFraction(startFraction + (1f - startFraction) * it.animatedFraction)
				// Unless the page has been scrolled in the meantime
				if (behavior.topAndBottomOffset == offset) {
					offset = (startOffset + (endOffset - startOffset) * interpolator.getInterpolation(it.animatedFraction)).roundToInt()
					behavior.topAndBottomOffset = offset
					appBar.requestLayout() // tells the title and the page
				}
			}
			it.start()
		}
		this.isCollapsed = isCollapsed
	}
}
