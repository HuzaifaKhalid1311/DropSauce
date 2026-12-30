package org.koitharu.kotatsu.reader.ui

import android.content.res.ColorStateList
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconButtonShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.coordinatorlayout.widget.CoordinatorLayout
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.util.magnifyWhilePressed
import org.koitharu.kotatsu.core.ui.widgets.ZoomControlListener
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.resolveDp
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import com.google.android.material.R as materialR

/** The pill with two faces: auto scroll, and reading aloud. */
@Stable
class PlayerPillState(host: View) : ReaderPillState(host) {

	var isTts by mutableStateOf(false)
	var isScrolling by mutableStateOf(false)
	var isContinuous by mutableStateOf(false)
	var isPlaying by mutableStateOf(false)
	var isPicking by mutableStateOf(false)
	var canSkip by mutableStateOf(false)
}

@Composable
fun PlayerPill(
	state: PlayerPillState,
	onPlayClick: () -> Unit,
	onSkipClick: (Int) -> Unit,
	onPickClick: () -> Unit,
	onSpeedClick: () -> Unit,
) = ReaderPill(state, if (state.isTts) R.drawable.ic_voice_over else R.drawable.ic_timer) {
	if (state.isTts) {
		PillButton(
			pill = state,
			icon = R.drawable.ic_skip_previous,
			label = stringResource(R.string.tts_previous_sentence),
			onClick = { onSkipClick(-1) },
			enabled = state.canSkip,
		)
	}
	PillButton(
		pill = state,
		icon = if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
		label = stringResource(if (state.isPlaying) R.string.pause else R.string.resume),
		onClick = onPlayClick,
	)
	if (state.isTts) {
		PillButton(
			pill = state,
			icon = R.drawable.ic_skip_next,
			label = stringResource(R.string.tts_next_sentence),
			onClick = { onSkipClick(1) },
			enabled = state.canSkip,
		)
		val colors = MaterialTheme.colorScheme
		PillButton(
			pill = state,
			icon = R.drawable.ic_tts_pick,
			label = stringResource(R.string.tts_pick_position),
			onClick = onPickClick,
			containerColor = if (state.isPicking) colors.secondaryContainer else Color.Transparent,
			contentColor = if (state.isPicking) colors.onSecondaryContainer else colors.onSurfaceVariant,
		)
	}
	if (state.isScrolling) {
		PillButton(
			pill = state,
			icon = R.drawable.ic_scroll_speed,
			label = stringResource(if (state.isContinuous) R.string.speed else R.string.interval),
			onClick = onSpeedClick,
		)
	}
}

/** The guided reading pill: previous, whole page and counter, next. */
@Stable
class GuidedPillState(host: View) : ReaderPillState(host) {

	var position by mutableStateOf("")
	var isReady by mutableStateOf(false)

	/** Right-to-left pages move forward with the left arrow. */
	var isReversed by mutableStateOf(false)
	var onMove: ((Int) -> Unit)? = null
	var onOverview: (() -> Unit)? = null
}

@Composable
fun GuidedPill(state: GuidedPillState) = ReaderPill(state, R.drawable.ic_guided_reading) {
	PillButton(
		pill = state,
		icon = R.drawable.ic_skip_previous,
		label = stringResource(if (state.isReversed) R.string.guided_next else R.string.guided_previous),
		onClick = { state.onMove?.invoke(if (state.isReversed) 1 else -1) },
		enabled = state.isReady,
	)
	GuidedPosition(state)
	PillButton(
		pill = state,
		icon = R.drawable.ic_skip_next,
		label = stringResource(if (state.isReversed) R.string.guided_previous else R.string.guided_next),
		onClick = { state.onMove?.invoke(if (state.isReversed) -1 else 1) },
		enabled = state.isReady,
	)
}

/** Holding the number goes back to the whole page; a stray tap does nothing. */
@Composable
private fun GuidedPosition(state: GuidedPillState) {
	val label = stringResource(R.string.guided_overview)
	val interactionSource = remember { MutableInteractionSource() }
	val isPressed by interactionSource.collectIsPressedAsState()
	// The same press shape as the icon buttons next to it.
	val corner by animateDpAsState(if (isPressed) 8.dp else 20.dp, MaterialTheme.motionScheme.defaultEffectsSpec())
	Box(
		contentAlignment = Alignment.Center,
		modifier = Modifier
			.graphicsLayer(alpha = if (state.isReady) 1f else 0.55f)
			.padding(4.dp)
			.defaultMinSize(40.dp, 40.dp)
			.clip(RoundedCornerShape(corner))
			.combinedClickable(
				interactionSource = interactionSource,
				indication = ripple(),
				onLongClick = {
					state.host.hapticFeedback(HapticEffect.BUBBLE_POP)
					state.onOverview?.invoke()
				},
				onClick = {},
			)
			.collapseAction(state)
			.semantics {
				contentDescription = label
				liveRegion = LiveRegionMode.Polite
			}
			.padding(8.dp),
	) {
		Text(
			text = state.position,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
			maxLines = 1,
			style = MaterialTheme.typography.labelLarge,
		)
	}
}

@Composable
fun ZoomControl(listener: ZoomControlListener) = Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
	FloatingButton(R.drawable.ic_zoom_in, stringResource(R.string.zoom_in), listener::onZoomIn)
	FloatingButton(R.drawable.ic_zoom_out, stringResource(R.string.zoom_out), listener::onZoomOut)
}

/** Shown on a split wide page: shows the whole page until it's left. */
@Composable
fun SpreadButton(host: View, isWhole: Boolean, onClick: () -> Unit) = FloatingButton(
	icon = if (isWhole) R.drawable.ic_spread_split else R.drawable.ic_spread_whole,
	label = stringResource(if (isWhole) R.string.split_page_again else R.string.show_whole_page),
	onClick = onClick,
	modifier = Modifier.magnifyWhilePressed(host),
	shapes = IconButtonDefaults.shapes(CircleShape, CircleShape),
)

@Composable
private fun FloatingButton(
	@DrawableRes icon: Int,
	label: String,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
	shapes: IconButtonShapes = IconButtonDefaults.shapes(),
) {
	val colors = MaterialTheme.colorScheme
	ReaderTooltip(label) {
		OutlinedIconButton(
			onClick = onClick,
			shapes = shapes,
			modifier = modifier,
			colors = IconButtonDefaults.outlinedIconButtonColors(
				containerColor = colors.surfaceBright.copy(alpha = 0.6f),
				contentColor = colors.onSurfaceVariant,
			),
			border = BorderStroke(1.dp, colors.outlineVariant),
		) {
			Icon(painterResource(icon), label)
		}
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderTooltip(label: String, enabled: Boolean = true, content: @Composable () -> Unit) {
	val view = LocalView.current
	TooltipBox(
		positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
		tooltip = {
			// The system's own tooltips buzz when a long press opens them.
			LaunchedEffect(Unit) {
				if (view.isInTouchMode) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
			}
			PlainTooltip { Text(label) }
		},
		state = rememberTooltipState(),
		enableUserInput = enabled,
		content = content,
	)
}

/** One-time caption right above a [pill]: it can be swiped into a circle. */
fun readerPillHint(pill: View): View = ComposeView(pill.context).apply {
	setBackgroundResource(R.drawable.bg_reader_panel)
	backgroundTintList = ColorStateList.valueOf(context.getThemeColor(materialR.attr.colorPrimaryContainer))
	elevation = resources.resolveDp(6f)
	translationY = resources.resolveDp(-8f)
	layoutParams = CoordinatorLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
		anchorId = pill.id
		anchorGravity = Gravity.TOP or Gravity.END
		gravity = Gravity.TOP or Gravity.START
		marginStart = resources.resolveDp(12)
		marginEnd = marginStart
	}
	setContent {
		DropSauceTheme {
			val color = MaterialTheme.colorScheme.onPrimaryContainer
			Row(
				modifier = Modifier
					.widthIn(max = 300.dp)
					.padding(horizontal = 16.dp, vertical = 10.dp),
				horizontalArrangement = Arrangement.spacedBy(8.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Icon(painterResource(R.drawable.ic_swipe), contentDescription = null, tint = color)
				Text(
					text = stringResource(R.string.reader_pill_hint),
					modifier = Modifier
						.weight(1f, fill = false)
						.semantics { liveRegion = LiveRegionMode.Polite },
					color = color,
					style = MaterialTheme.typography.labelLarge,
				)
			}
		}
	}
}
