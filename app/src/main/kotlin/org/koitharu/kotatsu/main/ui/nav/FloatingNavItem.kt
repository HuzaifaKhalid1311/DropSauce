package org.koitharu.kotatsu.main.ui.nav

import android.graphics.PorterDuff
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.koitharu.kotatsu.R

private val LabelMorphEasing = CubicBezierEasing(0.16f, 0f, 0.12f, 1f)
private val SmoothFadeInEasing = CubicBezierEasing(0.12f, 0f, 0.2f, 1f)
private val SmoothFadeOutEasing = CubicBezierEasing(0.28f, 0f, 0.6f, 1f)

// Expand and shrink use the exact same duration and S-curve so outgoing and incoming labels
// trade width 1:1 on every frame without making the outer bar jerk wider or narrower.
private val LabelExpandSizeSpec: FiniteAnimationSpec<IntSize> =
	tween(durationMillis = 330, easing = LabelMorphEasing)

private val LabelShrinkSizeSpec: FiniteAnimationSpec<IntSize> =
	tween(durationMillis = 330, easing = LabelMorphEasing)

private val LabelFadeInSpec: FiniteAnimationSpec<Float> =
	tween(durationMillis = 210, easing = SmoothFadeInEasing)

private val LabelFadeOutSpec: FiniteAnimationSpec<Float> =
	tween(durationMillis = 220, easing = SmoothFadeOutEasing)

private const val MAG_CONTENT_SCALE = 0.13f

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun FloatingContinueButton(
	colors: FloatingNavBarColors,
	onClick: () -> Unit,
	onLongClick: () -> Unit,
) {
	val container by animateColorAsState(
		targetValue = Color(colors.selectedContainer),
		animationSpec = MotionColorSpec,
		label = "continueContainer",
	)
	val content by animateColorAsState(
		targetValue = Color(colors.selectedContent),
		animationSpec = MotionColorSpec,
		label = "continueContent",
	)
	val label = stringResource(R.string.continue_reading)
	val tooltipState = rememberTooltipState()
	TooltipBox(
		positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
		tooltip = { PlainTooltip { Text(label) } },
		state = tooltipState,
	) {
		Surface(
			// Same corner as the nav rail's continue FAB (the theme's large corner) on a 56dp container
			shape = RoundedCornerShape(dimensionResource(R.dimen.corner_large)),
			color = container,
			contentColor = content,
			border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
			modifier = Modifier
				.size(56.dp)
				.semantics { contentDescription = label },
		) {
			Box(
				contentAlignment = Alignment.Center,
				modifier = Modifier.combinedClickable(
					onClick = onClick,
					onLongClick = onLongClick,
				),
			) {
				Icon(
					painter = painterResource(R.drawable.ic_read),
					contentDescription = null,
					tint = content,
					modifier = Modifier.size(24.dp),
				)
			}
		}
	}
}

@Composable
internal fun FloatingNavItem(
	item: FloatingNavBarItem,
	selected: Boolean,
	iconChecked: Boolean,
	showLabel: Boolean,
	contentColor: () -> Color,
	magnification: () -> Float,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val title = stringResource(item.titleRes)
	val interactionSource = remember { MutableInteractionSource() }

	Box(
		modifier = modifier
			.height(48.dp)
			.clickable(
				interactionSource = interactionSource,
				indication = null,
				onClick = onClick,
			)
			.semantics {
				this.selected = selected
				role = Role.Tab
				contentDescription = title
			},
		contentAlignment = Alignment.Center,
	) {
		Row(
			modifier = Modifier
				.graphicsLayer {
					val magnification = magnification()
					if (magnification > 0.001f) {
						val s = 1f + MAG_CONTENT_SCALE * magnification
						scaleX = s
						scaleY = s
					} else {
						scaleX = 1f
						scaleY = 1f
					}
				}
				.padding(horizontal = 14.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.Center,
		) {
			BadgedBox(
				badge = {
					if (item.badgeCount > 0) {
						Badge { Text(text = if (item.badgeCount > 99) "99+" else item.badgeCount.toString()) }
					} else if (item.badgeCount < 0) {
						Badge()
					}
				},
			) {
				// Use a real ImageView so the AnimatedStateListDrawable's enter/leave morphs
				// (avd_*_enter / avd_*_leave) actually tick. Painting an AVD onto Compose's
				// canvas via a custom Painter doesn't reliably drive the platform animator —
				// ImageView does.
				NavIcon(
					resId = item.icon,
					selected = iconChecked,
					tint = contentColor,
					modifier = Modifier.size(24.dp),
				)
			}
			AnimatedVisibility(
				visible = showLabel,
				enter = expandHorizontally(
					animationSpec = LabelExpandSizeSpec,
					expandFrom = Alignment.Start,
				) + fadeIn(animationSpec = LabelFadeInSpec),
				exit = shrinkHorizontally(
					animationSpec = LabelShrinkSizeSpec,
					shrinkTowards = Alignment.Start,
				) + fadeOut(animationSpec = LabelFadeOutSpec),
			) {
				// BasicText's color lambda is read at draw time, so the label recolors without recomposing.
				BasicText(
					text = title,
					color = { contentColor() },
					style = LocalTextStyle.current.merge(fontSize = 14.sp, lineHeight = 20.sp),
					maxLines = 1,
					modifier = Modifier.padding(start = 8.dp),
				)
			}
		}
	}
}

private val SELECTOR_STATE_CHECKED = intArrayOf(android.R.attr.state_checked)
private val SELECTOR_STATE_UNCHECKED = intArrayOf(-android.R.attr.state_checked)

/**
 * Renders a selector drawable (state-list with `<animated-selector>` transitions) inside
 * Compose by hosting a real [ImageView]. We use ImageView rather than a custom [Painter]
 * because `AnimatedVectorDrawable`'s animator pipeline doesn't reliably tick when painted
 * onto Compose's generic canvas.
 *
 * The [selected] flag drives the drawable state via [ImageView.setImageState], which is
 * what triggers the `<transition>` AVD between the normal and checked items.
 *
 * With [isFullyAnimated] (legacy bar and side bar) the explore icon morphs too, and nothing moves on first show.
 */
@Composable
internal fun NavIcon(
	@DrawableRes resId: Int,
	selected: Boolean,
	tint: () -> Color,
	modifier: Modifier = Modifier,
	isFullyAnimated: Boolean = false,
) {
	val lastTint = remember { intArrayOf(0) }
	AndroidView(
		modifier = modifier,
		factory = { ctx ->
			ImageView(ctx).apply {
				scaleType = ImageView.ScaleType.FIT_CENTER
				setImageResource(resId)
				// Prime initial state without a transition. Setting state twice (empty,
				// then the real state) suppresses the first-paint morph that would
				// otherwise fire on inflate.
				setImageState(IntArray(0), false)
				jumpDrawablesToCurrentState()
			}
		},
		update = { iv ->
			val targetResId = when {
				isFullyAnimated -> resId
				resId == R.drawable.ic_explore_selector && selected -> R.drawable.ic_explore_checked
				resId == R.drawable.ic_explore_selector -> R.drawable.ic_explore_normal
				else -> resId
			}
			val resourceChanged = iv.tag != targetResId
			if (resourceChanged) {
				iv.setImageResource(targetResId)
				iv.tag = targetResId
			}
			val targetState = if (selected) SELECTOR_STATE_CHECKED else SELECTOR_STATE_UNCHECKED
			if (resourceChanged || iv.isSelected != selected) {
				iv.isSelected = selected
				iv.isActivated = selected
				iv.setImageState(targetState, false)
				if (resourceChanged && isFullyAnimated) iv.jumpDrawablesToCurrentState()
			}
			// update re-runs on its own whenever tint() changes (AndroidView observes its reads).
			// The color filter overrides any drawable tint, so it alone decides the icon color.
			val tintColor = tint().toArgb()
			if (resourceChanged || lastTint[0] != tintColor || iv.colorFilter == null) {
				lastTint[0] = tintColor
				iv.setColorFilter(tintColor, PorterDuff.Mode.SRC_IN)
			}
		},
	)
}
