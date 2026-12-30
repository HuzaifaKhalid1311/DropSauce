package org.koitharu.kotatsu.reader.ui

import android.animation.ValueAnimator
import android.view.View
import android.view.animation.OvershootInterpolator
import androidx.annotation.DrawableRes
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.animation.doOnEnd
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import kotlin.math.abs
import kotlin.math.roundToInt

/** Folding of a floating pill: a sideways swipe turns it into a circle, a tap on the circle brings it back. */
@Stable
open class ReaderPillState(val host: View) {

	/** 1 is the whole pill, 0 only the circle. */
	var open by mutableFloatStateOf(1f)
		private set
	private var motion: ValueAnimator? = null
	private var preview = false
	var onFold: (() -> Unit)? = null

	fun resetExpanded() {
		motion?.end()
		open = 1f
	}

	fun previewFold() {
		if (!host.context.isAnimationsEnabled || motion != null || open != 1f) return
		animateFold(false, demo = true)
	}

	fun setFolded(fold: Boolean) {
		if (preview) motion?.end()
		if (motion != null) return
		if (fold) onFold?.invoke()
		host.hapticFeedback(HapticEffect.BUBBLE_POP)
		animateFold(fold, demo = false)
	}

	/** Whether the pill keeps the touch that just began from its buttons. */
	fun onTouchDown(): Boolean {
		if (preview) {
			val moving = open < 1f
			motion?.end()
			if (moving) return true
		}
		return motion != null
	}

	/** Same for a touch that moved by [offset]: [distance] sideways folds the pill, wherever it started. */
	fun onTouchMove(offset: Offset, distance: Float): Boolean {
		if (motion != null) return true
		if (open != 1f || abs(offset.x) <= distance || abs(offset.x) <= abs(offset.y) * 1.5f) return false
		setFolded(true)
		return true
	}

	private fun animateFold(fold: Boolean, demo: Boolean) {
		preview = demo
		val animator = if (demo) ValueAnimator.ofFloat(1f, 1f, 0f, 0f, 1f, 1f)
			else ValueAnimator.ofFloat(open, if (fold) 0f else 1f)
		motion = animator
		animator.apply {
			duration = when {
				!host.context.isAnimationsEnabled -> 0L
				demo -> 2000L
				else -> 300L
			}
			addUpdateListener { open = it.animatedValue as Float }
			doOnEnd {
				preview = false
				motion = null
			}
			start()
		}
	}
}

private val CircleSpring = OvershootInterpolator(1.8f)

/** The pill's insides. Its colour, shape and shadow belong to the host view, which grows and shrinks with it. */
@Composable
fun ReaderPill(state: ReaderPillState, @DrawableRes foldedIcon: Int, controls: @Composable RowScope.() -> Unit) {
	Layout(
		content = {
			Row(verticalAlignment = Alignment.CenterVertically, content = controls)
			IconButton(
				onClick = { state.setFolded(false) },
				shapes = IconButtonDefaults.shapes(),
				colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
			) {
				Icon(painterResource(foldedIcon), stringResource(R.string.expand))
			}
		},
		modifier = Modifier
			.pointerInput(state) {
				val distance = 28.dp.toPx()
				awaitEachGesture {
					// The first pass comes before the buttons: what is consumed here never reaches them.
					val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
					var isTaken = state.onTouchDown()
					if (isTaken) down.consume()
					do {
						val changes = awaitPointerEvent(PointerEventPass.Initial).changes
						val finger = changes.firstOrNull { it.id == down.id && it.pressed }
						if (!isTaken && finger != null) {
							isTaken = state.onTouchMove(finger.position - down.position, distance)
						}
						if (isTaken) changes.forEach { it.consume() }
					} while (changes.any { it.pressed })
				}
			}
			.padding(4.dp)
			.clipToBounds(),
	) { measurables, constraints ->
		// The controls keep their natural width even when only the circle is visible.
		val (row, circle) = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
		val width = circle.width + ((row.width - circle.width) * state.open).roundToInt()
		val height = maxOf(row.height, circle.height)
		layout(width, height) {
			val open = state.open
			if (open > 0f) {
				row.placeRelativeWithLayer(width - row.width, (height - row.height) / 2) {
					alpha = (2f * open - 1f).coerceAtLeast(0f)
					scaleY = 0.6f + 0.4f * open
				}
			}
			if (open < 1f) {
				circle.placeRelativeWithLayer(width - circle.width, (height - circle.height) / 2) {
					alpha = (1f - 2f * open).coerceAtLeast(0f)
					val scale = CircleSpring.getInterpolation(alpha)
					scaleX = scale
					scaleY = scale
					rotationZ = 45f * (1f - scale)
				}
			}
		}
	}
}

@Composable
fun PillButton(
	pill: ReaderPillState,
	@DrawableRes icon: Int,
	label: String,
	onClick: () -> Unit,
	enabled: Boolean = true,
	containerColor: Color = Color.Transparent,
	contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
	ReaderTooltip(label, enabled) {
		IconButton(
			onClick = {
				pill.host.hapticFeedback(HapticEffect.BUBBLE_POP)
				onClick()
			},
			shapes = IconButtonDefaults.shapes(),
			modifier = Modifier
				.graphicsLayer(alpha = if (enabled) 1f else 0.38f)
				.collapseAction(pill),
			enabled = enabled,
			colors = IconButtonDefaults.iconButtonColors(
				containerColor = containerColor,
				contentColor = contentColor,
				disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
			),
		) {
			Icon(painterResource(icon), label)
		}
	}
}

/** Folding for TalkBack, which has no sideways swipe. On every control, because it only offers those of the focused one. */
@Composable
fun Modifier.collapseAction(pill: ReaderPillState): Modifier {
	val label = stringResource(R.string.collapse)
	return semantics {
		customActions = listOf(
			CustomAccessibilityAction(label) {
				pill.setFolded(true)
				true
			},
		)
	}
}
