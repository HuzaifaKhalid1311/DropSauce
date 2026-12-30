package org.koitharu.kotatsu.main.ui.nav

import android.animation.Animator
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Outline
import android.util.AttributeSet
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.core.animation.doOnEnd
import androidx.core.view.isVisible
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.settings.compose.DropSauceTheme

private val FabSize = 56.dp
private val FabLabelStart = 52.dp
private val FabMinExtendedWidth = 120.dp

/** What the button's label needs around it: the icon, the gaps and 20dp at the end. */
internal val ContinueFabPadding = FabLabelStart + 20.dp

private const val HIDDEN_SCALE = 0.4f
private const val SHOW_MS = 500L
private const val HIDE_FADE_MS = 150L
private const val HIDE_SCALE_MS = 250L
private const val EXTEND_MS = 400

/** "Continue reading": a square icon button at [expansion] 0, with its label at 1. */
@Composable
internal fun ContinueFab(
	enabled: Boolean,
	hasShadow: Boolean,
	expansion: () -> Float,
	labelAlpha: () -> Float,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
	onLongClick: (() -> Unit)? = null,
) {
	val colors = MaterialTheme.colorScheme
	val haptic = rememberHapticEffect()
	val shape = MaterialTheme.shapes.large
	val content = if (enabled) colors.onPrimaryContainer else colors.onSurface.copy(alpha = 0.38f)
	val label = stringResource(R.string._continue)
	Layout(
		content = {
			Icon(
				painter = painterResource(R.drawable.ic_read),
				contentDescription = label,
				tint = content,
				modifier = Modifier.size(24.dp),
			)
			Text(
				text = label,
				style = MaterialTheme.typography.labelLarge,
				fontWeight = FontWeight.Normal,
				color = content,
				maxLines = 1,
				modifier = Modifier
					.graphicsLayer { alpha = labelAlpha() }
					.clearAndSetSemantics { },
			)
		},
		modifier = modifier
			.then(if (hasShadow && enabled) Modifier.shadow(6.dp, shape) else Modifier)
			.clip(shape)
			.background(if (enabled) colors.primaryContainer else colors.onSurface.copy(alpha = 0.12f))
			.combinedClickable(
				interactionSource = null,
				indication = ripple(color = content),
				enabled = enabled,
				role = Role.Button,
				onLongClick = onLongClick,
				onClick = {
					haptic(HapticEffect.CONFIRM)
					onClick()
				},
			),
	) { (iconMeasurable, labelMeasurable), _ ->
		val icon = iconMeasurable.measure(Constraints())
		val text = labelMeasurable.measure(Constraints())
		val height = FabSize.roundToPx()
		val neededWidth = ContinueFabPadding.roundToPx() + text.width
		val extendedWidth = maxOf(neededWidth, FabMinExtendedWidth.roundToPx())
		val width = lerp(height, extendedWidth, expansion()).coerceAtLeast(0)
		layout(width, height) {
			icon.placeRelative(16.dp.roundToPx(), (height - icon.height) / 2)
			text.placeRelative(FabLabelStart.roundToPx() + (extendedWidth - neededWidth) / 2, (height - text.height) / 2)
		}
	}
}

/**
 * The legacy bar's Continue button. It stays a view of its own, so the CoordinatorLayout can keep it on
 * the bar's edge; the shadow is the view's too, a composable's would be cut off at the view's bounds.
 */
class ContinueFabView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
) : AbstractComposeView(context, attrs) {

	var onClick: () -> Unit = {}

	/** Whether the label shows. */
	var isExtended by mutableStateOf(true)

	/** False as soon as the button starts to leave. */
	var isShowing = false
		private set

	private var isActionEnabled by mutableStateOf(true)
	private var visibilityAnimator: Animator? = null

	// Nothing is composed until the button is first shown.
	override val shouldCreateCompositionOnAttachedToWindow: Boolean
		get() = false

	init {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		elevation = resources.displayMetrics.density * ELEVATION_DP
		outlineProvider = object : ViewOutlineProvider() {
			override fun getOutline(view: View, outline: Outline) {
				outline.setRoundRect(0, 0, view.width, view.height, resources.getDimension(R.dimen.corner_large))
			}
		}
	}

	@Composable
	override fun Content() = DropSauceTheme {
		val expansion = animateFloatAsState(
			targetValue = if (isExtended) 1f else 0f,
			animationSpec = tween(EXTEND_MS, easing = EmphasizedEasing),
			label = "continueFabWidth",
		)
		val labelAlpha = animateFloatAsState(
			targetValue = if (isExtended) 1f else 0f,
			animationSpec = if (isExtended) {
				tween(200, delayMillis = 100, easing = EmphasizedEasing)
			} else {
				tween(100, delayMillis = 50, easing = EmphasizedEasing)
			},
			label = "continueFabLabel",
		)
		NavTooltip(stringResource(R.string._continue), enabled = !isExtended && isActionEnabled) {
			ContinueFab(
				enabled = isActionEnabled,
				hasShadow = false,
				expansion = { expansion.value },
				labelAlpha = { labelAlpha.value },
				onClick = { onClick() },
			)
		}
	}

	override fun setEnabled(enabled: Boolean) {
		super.setEnabled(enabled)
		isActionEnabled = enabled
		elevation = if (enabled) resources.displayMetrics.density * ELEVATION_DP else 0f
	}

	fun show() {
		if (isShowing) return
		isShowing = true
		cancelAnimation()
		if (!isLaidOut) {
			isVisible = true
			return
		}
		if (!isVisible) {
			alpha = 0f
			scaleX = HIDDEN_SCALE
			scaleY = HIDDEN_SCALE
			isVisible = true
		}
		animateVisibility(1f, 1f, SHOW_MS, SHOW_MS)
	}

	fun hide() {
		if (!isShowing) return
		isShowing = false
		cancelAnimation()
		if (!isLaidOut) {
			isVisible = false
			return
		}
		animateVisibility(0f, HIDDEN_SCALE, HIDE_FADE_MS, HIDE_SCALE_MS)
	}

	private fun cancelAnimation() {
		val animator = visibilityAnimator ?: return
		visibilityAnimator = null // tells its end listener that something else took over
		animator.cancel()
	}

	private fun animateVisibility(alpha: Float, scale: Float, fadeDuration: Long, scaleDuration: Long) {
		visibilityAnimator = AnimatorSet().apply {
			playTogether(
				ObjectAnimator.ofFloat(this@ContinueFabView, View.ALPHA, alpha).setDuration(fadeDuration),
				ObjectAnimator.ofFloat(this@ContinueFabView, View.SCALE_X, scale).setDuration(scaleDuration),
				ObjectAnimator.ofFloat(this@ContinueFabView, View.SCALE_Y, scale).setDuration(scaleDuration),
			)
			interpolator = if (isShowing) EmphasizedInterpolator else HideInterpolator
			doOnEnd { if (it === visibilityAnimator && !isShowing) isVisible = false }
			start()
		}
	}

	private companion object {

		const val ELEVATION_DP = 6f
		val HideInterpolator = PathInterpolator(0.3f, 0f, 0.8f, 0.2f)
	}
}
