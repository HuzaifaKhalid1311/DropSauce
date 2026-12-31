package org.koitharu.kotatsu.main.ui.nav

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Parcelable
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewPropertyAnimator
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.doOnNextLayout
import androidx.interpolator.view.animation.FastOutLinearInInterpolator
import androidx.interpolator.view.animation.LinearOutSlowInInterpolator
import org.koitharu.kotatsu.core.util.ext.applySystemAnimatorScale
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.core.util.ext.measureHeight
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import com.google.android.material.R as materialR

private const val STATE_DOWN = 1
private const val STATE_UP = 2

private const val SLIDE_UP_ANIMATION_DURATION = 225L
private const val SLIDE_DOWN_ANIMATION_DURATION = 175L

private const val KEY_STATE = "state"
private const val KEY_TRANSLATION = "translation"

private const val LEGACY_ELEVATION_DP = 3f

/**
 * Place of the phone's navigation bar at the bottom of the main screen: the floating pill or, with
 * [isFloating] off, the legacy full-width bar. It slides away while scrolling, selecting and searching.
 */
class BottomNavView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
) : AbstractComposeView(context, attrs), CoordinatorLayout.AttachedBehavior {

	/** Set before the view is attached. */
	lateinit var state: NavBarState

	private val behavior = HideBottomNavigationOnScrollBehavior()
	private var currentAnimator: ViewPropertyAnimator? = null
	private var currentState = STATE_UP

	// The theme's own active indicator (colorSecondaryContainer) is nearly the same tone as the
	// bar itself, so the selected item barely reads as selected. The primary container pair is
	// the strongest on-theme option and carries its own guaranteed-contrast content colour.
	private val floatingColors = FloatingNavBarColors(
		container = context.getThemeColor(materialR.attr.colorSurfaceContainer),
		selectedContainer = context.getThemeColor(materialR.attr.colorPrimaryContainer),
		selectedContent = context.getThemeColor(materialR.attr.colorOnPrimaryContainer),
		unselectedContent = context.getThemeColor(materialR.attr.colorOnSurfaceVariant),
	)

	private var isFloatingState by mutableStateOf(true)
	private val legacyRadiusPx = 24f * resources.displayMetrics.density
	private val legacyOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		style = Paint.Style.STROKE
		strokeWidth = 1f * resources.displayMetrics.density
		color = context.getThemeColor(materialR.attr.colorOutlineVariant)
	}
	private val legacyOutlinePath = Path()
	private val legacyCornerRect = RectF()

	var isFloating: Boolean
		get() = isFloatingState
		set(value) {
			if (isFloatingState == value) return
			isFloatingState = value
			if (value) {
				background = null
				elevation = 0f
			} else {
				// Keep stroke unset so GradientDrawable reports no padding and never wipes the
				// system navigation-bar bottom inset applied by MainActivity. The matching 1dp
				// outlineVariant border along the rounded top edge is drawn in dispatchDraw.
				background = GradientDrawable().apply {
					shape = GradientDrawable.RECTANGLE
					setColor(floatingColors.container)
					cornerRadii = floatArrayOf(
						legacyRadiusPx, legacyRadiusPx,
						legacyRadiusPx, legacyRadiusPx,
						0f, 0f, 0f, 0f,
					)
				}
				elevation = LEGACY_ELEVATION_DP * resources.displayMetrics.density
			}
			invalidate()
		}

	var isPinned: Boolean
		get() = behavior.isPinned
		set(value) {
			behavior.isPinned = value
			if (value) {
				translationX = 0f
			}
		}

	init {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
	}

	override fun getBehavior(): CoordinatorLayout.Behavior<*> = behavior

	override fun dispatchDraw(canvas: Canvas) {
		super.dispatchDraw(canvas)
		if (!isFloatingState && width > 0 && height > 0) {
			val half = legacyOutlinePaint.strokeWidth * 0.5f
			val r = (legacyRadiusPx - half).coerceAtMost(width * 0.5f - half).coerceAtMost(height - half).coerceAtLeast(0f)
			val w = width.toFloat()
			val h = height.toFloat()
			legacyOutlinePath.reset()
			legacyOutlinePath.moveTo(half, h)
			legacyOutlinePath.lineTo(half, half + r)
			legacyCornerRect.set(half, half, half + 2f * r, half + 2f * r)
			legacyOutlinePath.arcTo(legacyCornerRect, 180f, 90f, false)
			legacyOutlinePath.lineTo(w - half - r, half)
			legacyCornerRect.set(w - half - 2f * r, half, w - half, half + 2f * r)
			legacyOutlinePath.arcTo(legacyCornerRect, 270f, 90f, false)
			legacyOutlinePath.lineTo(w - half, h)
			canvas.drawPath(legacyOutlinePath, legacyOutlinePaint)
		}
	}

	@Composable
	override fun Content() = DropSauceTheme {
		if (isFloatingState) {
			Box(
				modifier = Modifier
					.fillMaxWidth()
					.padding(horizontal = 12.dp, vertical = 8.dp),
				contentAlignment = Alignment.Center,
			) {
				FloatingNavBar(
					items = state.items,
					selectedId = state.selectedId,
					showLabels = state.isLabeled,
					colors = floatingColors,
					onItemSelected = { state.onItemClick(it) },
					onItemReselected = { state.onItemReselected(it) },
					modifier = Modifier.wrapContentWidth(),
					showContinue = state.isContinueVisible,
					onContinueClick = { state.onContinueClick() },
					onContinueLongClick = { state.onContinueLongClick() },
				)
			}
		} else {
			LegacyNavBar(state)
		}
	}

	@SuppressLint("ClickableViewAccessibility")
	override fun onTouchEvent(event: MotionEvent): Boolean {
		super.onTouchEvent(event)
		// Consume all events to avoid views under the bar from receiving touch events.
		return true
	}

	override fun onSaveInstanceState(): Parcelable {
		super.onSaveInstanceState()
		return Bundle(2).apply {
			putInt(KEY_STATE, currentState)
			putFloat(KEY_TRANSLATION, translationY)
		}
	}

	override fun onRestoreInstanceState(state: Parcelable?) {
		super.onRestoreInstanceState(null)
		if (state is Bundle) {
			super.setTranslationY(state.getFloat(KEY_TRANSLATION))
			currentState = state.getInt(KEY_STATE, STATE_UP)
		}
	}

	override fun setTranslationY(translationY: Float) {
		// Disallow translation change when state down
		if (currentState != STATE_DOWN) {
			super.setTranslationY(translationY)
		}
	}

	fun show() {
		if (currentState == STATE_UP) {
			return
		}
		currentAnimator?.cancel()
		clearAnimation()

		currentState = STATE_UP
		animateTranslation(
			0F,
			SLIDE_UP_ANIMATION_DURATION,
			LinearOutSlowInInterpolator(),
		)
	}

	fun hide() {
		if (currentState == STATE_DOWN) {
			return
		}
		currentAnimator?.cancel()
		clearAnimation()

		currentState = STATE_DOWN
		if (height != 0) {
			hideInternal(SLIDE_DOWN_ANIMATION_DURATION)
		} else {
			// Not laid out yet: force-measuring here would measure a detached compose view
			// and crash. Happens when the search view restores its state on activity re-creation.
			doOnNextLayout { hideInternal(duration = 0L) }
		}
	}

	private fun hideInternal(duration: Long) {
		if (currentState != STATE_DOWN) {
			return
		}
		val target = measureHeight()
		if (target == 0) {
			return
		}
		animateTranslation(
			target.toFloat(),
			duration,
			FastOutLinearInInterpolator(),
		)
	}

	fun showOrHide(show: Boolean) {
		if (show) {
			show()
		} else {
			hide()
		}
	}

	private fun animateTranslation(targetY: Float, duration: Long, interpolator: TimeInterpolator) {
		currentAnimator = animate()
			.translationY(targetY)
			.setInterpolator(interpolator)
			.setDuration(duration)
			.applySystemAnimatorScale(context)
			.setListener(
				object : AnimatorListenerAdapter() {
					override fun onAnimationEnd(animation: Animator) {
						currentAnimator = null
						postInvalidate()
					}
				},
			)
	}
}
