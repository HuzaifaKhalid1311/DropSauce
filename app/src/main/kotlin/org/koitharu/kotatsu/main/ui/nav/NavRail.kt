package org.koitharu.kotatsu.main.ui.nav

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.EaseInOutSine
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import kotlin.math.max
import kotlin.math.roundToInt

internal val NavRailCollapsedWidth = 96.dp
internal val NavRailMaxWidth = 360.dp
private val NavRailMinExpandedWidth = 220.dp

/** The buttons and the pills line up here, closed or open. */
private val RailItemStart = 20.dp
private val HeaderTop = 44.dp
private val HeaderBottom = 40.dp

private const val LABEL_FADE_MS = 100
private const val LABEL_SLIDE_MS = 300
private const val RESIZE_MS = 500
private const val LABEL_SLIDE_PX = -30f

/** Overshoots a little before it settles. */
private val ResizeEasing = CubicBezierEasing(0.38f, 1.21f, 0.22f, 1f)

/** The side bar opening and closing: the old labels fade out, then it resizes while the new ones fade in. */
@Stable
internal class NavRailMotion {

	private val size = Animatable(0f)
	private val narrowLabels = Animatable(1f)
	private val wideLabels = Animatable(0f)
	private val wideLabelSlide = Animatable(1f)

	/** 0 when closed, 1 when open, slightly beyond while it overshoots. */
	val expansion: Float get() = size.value
	val narrowLabelAlpha: Float get() = narrowLabels.value
	val wideLabelAlpha: Float get() = wideLabels.value
	val wideLabelShift: Float get() = LABEL_SLIDE_PX * (1f - wideLabelSlide.value)
	val isClosed: Boolean
		get() = size.value == 0f && !size.isRunning && wideLabels.value == 0f && narrowLabels.value == 1f

	/** [onFrame] runs right after the size changed, before the layout of the same frame. */
	suspend fun animateTo(expanded: Boolean, onFrame: () -> Unit) = coroutineScope {
		val outgoing = if (expanded) narrowLabels else wideLabels
		val incoming = if (expanded) wideLabels else narrowLabels
		launch { outgoing.animateTo(0f, tween(LABEL_FADE_MS, easing = EaseInOutSine)) }
		launch { incoming.animateTo(1f, tween(LABEL_FADE_MS, delayMillis = LABEL_FADE_MS, easing = EaseInOutSine)) }
		if (expanded) {
			launch {
				wideLabelSlide.snapTo(0f)
				wideLabelSlide.animateTo(1f, tween(LABEL_SLIDE_MS, delayMillis = LABEL_FADE_MS, easing = EaseInOutSine))
			}
		}
		size.animateTo(
			targetValue = if (expanded) 1f else 0f,
			animationSpec = tween(RESIZE_MS, delayMillis = LABEL_FADE_MS, easing = ResizeEasing),
		) { onFrame() }
	}
}

/**
 * The side bar of tablets and landscape phones. [onWidthChange] gets its width in px on every frame it
 * resizes, early enough for the page beside it to be laid out in the same frame.
 */
@Composable
fun NavRail(state: NavBarState, onWidthChange: (Int) -> Unit) {
	val motion = remember { NavRailMotion() }
	val isWide by remember { derivedStateOf { state.isExpanded || !motion.isClosed } }
	val density = LocalDensity.current
	val collapsedWidth = with(density) { NavRailCollapsedWidth.roundToPx() } + state.startInset
	val expandedWidth = if (isWide) measureExpandedWidth(state) + state.startInset else collapsedWidth
	val currentWidth by rememberUpdatedState {
		lerp(collapsedWidth.toFloat(), expandedWidth.toFloat(), motion.expansion).roundToInt()
	}
	val currentOnWidthChange by rememberUpdatedState(onWidthChange)

	LaunchedEffect(state.isExpanded) {
		if (state.isExpanded || !motion.isClosed) {
			motion.animateTo(state.isExpanded) { currentOnWidthChange(currentWidth()) }
		}
	}

	Box(
		modifier = Modifier
			.layout { measurable, constraints ->
				val width = currentWidth().coerceIn(0, constraints.maxWidth)
				val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
				layout(width, placeable.height) { placeable.place(0, 0) }
			}
			.fillMaxHeight()
			.background(MaterialTheme.colorScheme.surface)
			.pointerInput(Unit) { }, // touches never reach the page behind
	) {
		Column(
			modifier = Modifier
				.verticalScroll(rememberScrollState())
				.padding(
					start = with(density) { state.startInset.toDp() },
					bottom = with(density) { state.bottomInset.toDp() },
				),
		) {
			Column(
				modifier = Modifier
					.padding(start = RailItemStart, top = HeaderTop, bottom = HeaderBottom)
					.onGloballyPositioned { state.headerCoordinates = it },
			) {
				if (state.isLabeled) {
					ExpandButton(isExpanded = state.isExpanded, onClick = { state.onExpandClick() })
				}
				if (state.isContinueVisible) {
					ContinueFab(
						enabled = state.isContinueEnabled,
						hasShadow = true,
						expansion = { motion.expansion },
						labelAlpha = { if (state.isExpanded) 1f else 0f },
						onClick = { state.onContinueClick() },
						onLongClick = { state.onContinueLongClick() },
					)
				}
			}
			Column(Modifier.selectableGroup()) {
				state.items.forEachIndexed { index, item ->
					key(item.id) {
						StackedNavItem(
							item = item,
							selected = item.id == state.selectedId,
							labeled = state.isLabeled,
							minHeight = 64.dp,
							onClick = { state.onItemClick(item.id) },
							modifier = if (index == 0) Modifier else Modifier.gapAbove(motion),
							motion = motion,
							showWideLabel = isWide,
						)
					}
				}
			}
		}
	}
}

/** 4dp between the items while closed, none when open. */
private fun Modifier.gapAbove(motion: NavRailMotion) = layout { measurable, constraints ->
	val placeable = measurable.measure(constraints)
	val gap = lerp(4.dp.roundToPx(), 0, motion.expansion).coerceAtLeast(0)
	layout(placeable.width, placeable.height + gap) { placeable.place(0, gap) }
}

/** As wide as the longest label needs, within Material's limits. */
@Composable
private fun measureExpandedWidth(state: NavBarState): Int {
	val measurer = rememberTextMeasurer()
	val density = LocalDensity.current
	val style = MaterialTheme.typography.labelLarge
	val titles = state.items.map { stringResource(it.titleRes) }
	val continueLabel = if (state.isContinueVisible) stringResource(R.string._continue) else null
	return remember(measurer, density, style, titles, continueLabel) {
		with(density) {
			val items = titles.maxOfOrNull { measurer.measure(it, style).size.width + WideItemPadding.roundToPx() } ?: 0
			val button = continueLabel?.let {
				measurer.measure(it, style).size.width + (ContinueFabPadding + RailItemStart * 2).roundToPx()
			} ?: 0
			max(items, button).coerceIn(NavRailMinExpandedWidth.roundToPx(), NavRailMaxWidth.roundToPx())
		}
	}
}

@Composable
private fun ExpandButton(isExpanded: Boolean, onClick: () -> Unit) {
	val label = stringResource(if (isExpanded) R.string.collapse else R.string.expand)
	NavTooltip(label) {
		Box(
			modifier = Modifier
				.size(56.dp)
				.clickable(
					interactionSource = null,
					indication = ripple(bounded = false),
					role = Role.Button,
					onClick = onClick,
				),
			contentAlignment = Alignment.Center,
		) {
			Icon(
				painter = painterResource(if (isExpanded) R.drawable.ic_drawer_menu_open else R.drawable.ic_drawer_menu),
				contentDescription = label,
				tint = MaterialTheme.colorScheme.onSurface,
			)
		}
	}
}
