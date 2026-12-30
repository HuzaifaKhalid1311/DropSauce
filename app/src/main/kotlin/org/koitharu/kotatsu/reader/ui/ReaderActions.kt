package org.koitharu.kotatsu.reader.ui

import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.ReaderControl
import org.koitharu.kotatsu.core.ui.util.ExpressiveSprings.FAST_SPATIAL_DAMPING
import org.koitharu.kotatsu.core.ui.util.ExpressiveSprings.FAST_SPATIAL_STIFFNESS
import org.koitharu.kotatsu.details.ui.pager.ChaptersPagesSheet.Companion.TAB_BOOKMARKS
import org.koitharu.kotatsu.details.ui.pager.ChaptersPagesSheet.Companion.TAB_PAGES

/** The floating bar at the bottom of the reader. Its settings page shows it too. */
@Composable
fun ReaderDock(state: ReaderActionsState, modifier: Modifier = Modifier) {
	Box(
		modifier
			.background(MaterialTheme.colorScheme.surfaceContainer, CircleShape)
			// Taps between the buttons stay off the page behind
			.pointerInput(Unit) {}
			.padding(8.dp),
	) {
		ReaderActions(
			state = state,
			isInTopBar = false,
			modifier = Modifier
				.heightIn(min = 64.dp)
				.padding(horizontal = 8.dp, vertical = 2.dp),
		)
	}
}

/** The reader's buttons and page slider in the user's order, on their own: tablets have them in the top bar. */
@Composable
fun ReaderActions(state: ReaderActionsState, isInTopBar: Boolean, modifier: Modifier = Modifier) {
	DisposableEffect(state) {
		state.connect()
		onDispose { state.disconnect() }
	}
	val windowInfo = LocalWindowInfo.current
	LaunchedEffect(state, windowInfo) {
		snapshotFlow { windowInfo.isWindowFocused }.collect { if (!it) state.onWindowFocusLost() }
	}
	val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
	val prevMargin = dimensionResource(R.dimen.reader_actions_options_margin_end)
	val controls = state.controls
	Layout(
		modifier = modifier,
		content = {
			for (control in controls) {
				key(control) {
					if (control == ReaderControl.SLIDER) {
						PageSlider(state, isInTopBar)
					} else {
						ControlButton(state, control, isInTopBar)
					}
				}
			}
			// Always last. In portrait it's in the top bar.
			if (isLandscape) {
				ActionButton(
					icon = R.drawable.ic_more_vert,
					label = R.string.options,
					isInTopBar = isInTopBar,
					onLongClick = state::openReaderSettings,
					onClick = state::onOptionsClick,
				)
			}
		},
	) { measurables, constraints ->
		val hasSlider = ReaderControl.SLIDER in controls
		val margin = prevMargin.roundToPx()
		val margins = if (ReaderControl.PREV_CHAPTER in controls) margin else 0
		val slots = measurables.size - if (hasSlider) 1 else 0
		val maxSlot = 48.dp.roundToPx()
		// The toolbar and its settings preview share the same target width. Reserve
		// space for scrubbing even with every button enabled.
		val desired = maxOf(400.dp.roundToPx(), slots * maxSlot + margins + if (hasSlider) 112.dp.roundToPx() else 0)
		val width = constraints.constrainWidth(desired)
		val slot = when {
			slots == 0 -> 0
			hasSlider -> ((width - margins - 88.dp.roundToPx()) / slots).coerceIn(24.dp.roundToPx(), maxSlot)
			else -> ((width - margins) / slots).coerceAtLeast(0)
		}
		val sliderWidth = (width - margins - slots * slot).coerceAtLeast(0)
		// Past the user's controls there's only the options button
		fun isSlider(index: Int) = controls.getOrNull(index) == ReaderControl.SLIDER
		val placeables = measurables.mapIndexed { i, measurable ->
			measurable.measure(Constraints.fixed(if (isSlider(i)) sliderWidth else minOf(slot, maxSlot), maxSlot))
		}
		val height = constraints.constrainHeight(maxSlot)
		layout(width, height) {
			var x = 0
			placeables.forEachIndexed { i, placeable ->
				val cell = if (isSlider(i)) sliderWidth else slot
				placeable.placeRelative(x + (cell - placeable.width) / 2, (height - maxSlot) / 2)
				x += cell + if (controls.getOrNull(i) == ReaderControl.PREV_CHAPTER) margin else 0
			}
		}
	}
}

@Composable
private fun ControlButton(state: ReaderActionsState, control: ReaderControl, isInTopBar: Boolean) {
	var icon = control.iconResId
	var label = control.titleResId
	var isEnabled = true
	var isAccented = true
	when (control) {
		ReaderControl.PREV_CHAPTER -> {
			isEnabled = if (state.isReversed) state.isNextEnabled else state.isPrevEnabled
			label = if (state.isReversed) R.string.next_chapter else R.string.prev_chapter
		}

		ReaderControl.NEXT_CHAPTER -> {
			isEnabled = if (state.isReversed) state.isPrevEnabled else state.isNextEnabled
			label = if (state.isReversed) R.string.prev_chapter else R.string.next_chapter
		}

		ReaderControl.PAGES_SHEET -> when (state.pagesTab) {
			TAB_PAGES -> {
				icon = R.drawable.ic_grid
				label = R.string.pages
			}

			TAB_BOOKMARKS -> {
				icon = R.drawable.ic_bookmark
				label = R.string.bookmarks
			}

			else -> {
				icon = R.drawable.ic_list
				label = R.string.chapters
			}
		}

		ReaderControl.SCREEN_ROTATION -> if (state.isAutoRotationEnabled) {
			icon = R.drawable.ic_screen_rotation_lock
			label = R.string.lock_screen_rotation
		} else {
			icon = R.drawable.ic_screen_rotation
			label = R.string.rotate_screen
		}

		ReaderControl.BOOKMARK -> when {
			state.isHighlightMode -> {
				icon = if (state.isHighlightPicking) R.drawable.ic_ink_highlighter_filled else R.drawable.ic_ink_highlighter
				label = R.string.highlight
			}

			state.isBookmarkAdded -> {
				icon = R.drawable.ic_bookmark_added
				label = R.string.bookmark_remove
			}
		}

		ReaderControl.TIMER -> isAccented = state.isTimerAccented
		ReaderControl.OPEN_IN_BROWSER -> isEnabled = state.isBrowserEnabled
		ReaderControl.SHARE_PAGE -> isEnabled = state.isPageToolsEnabled
		ReaderControl.CROP_PAGES -> {
			isEnabled = state.isPageToolsEnabled
			isAccented = state.isCropActive
		}

		ReaderControl.SAVE_PAGE, ReaderControl.SLIDER -> Unit
	}
	ActionButton(
		icon = icon,
		label = label,
		isInTopBar = isInTopBar,
		isEnabled = isEnabled,
		isAccented = isAccented,
		onLongClick = if (control == ReaderControl.BOOKMARK) state::openBookmarks else null,
		onClick = { state.onClick(control) },
	)
}

/** Holding it shows its name, unless [onLongClick] does something else. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ActionButton(
	@DrawableRes icon: Int,
	@StringRes label: Int,
	isInTopBar: Boolean,
	isEnabled: Boolean = true,
	isAccented: Boolean = true,
	onLongClick: (() -> Unit)? = null,
	onClick: () -> Unit,
) {
	val text = stringResource(label)
	val colors = MaterialTheme.colorScheme
	val scope = rememberCoroutineScope()
	val tooltip = rememberTooltipState()
	val interactionSource = remember { MutableInteractionSource() }
	val isHovered by interactionSource.collectIsHoveredAsState()
	LaunchedEffect(isHovered) {
		if (isHovered) {
			delay(500)
			tooltip.show(MutatePriority.UserInput)
		} else {
			tooltip.dismiss()
		}
	}
	TooltipBox(
		positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
			if (isInTopBar) TooltipAnchorPosition.Below else TooltipAnchorPosition.Above,
		),
		tooltip = { PlainTooltip { Text(text) } },
		state = tooltip,
		enableUserInput = false,
	) {
		Box(
			contentAlignment = Alignment.Center,
			modifier = Modifier
				.fillMaxSize()
				.clipToBounds()
				.combinedClickable(
					interactionSource = interactionSource,
					indication = null,
					enabled = isEnabled,
					role = Role.Button,
					onLongClick = {
						if (onLongClick != null) onLongClick() else scope.launch { tooltip.show() }
					},
					onClick = onClick,
				)
				// Holding a dimmed button isn't holding the bar behind it
				.then(
					if (isEnabled) {
						Modifier
					} else {
						Modifier.pointerInput(Unit) { awaitEachGesture { awaitFirstDown().consume() } }
					},
				),
		) {
			// The press highlight squares off while held, like the other Material buttons
			val isPressed by interactionSource.collectIsPressedAsState()
			val corner = animateDpAsState(
				targetValue = if (isPressed) 8.dp else 20.dp,
				animationSpec = spring(FAST_SPATIAL_DAMPING, FAST_SPATIAL_STIFFNESS),
				label = "actionButtonCorner",
			)
			Box(
				Modifier
					.requiredSize(40.dp)
					.graphicsLayer {
						shape = RoundedCornerShape(corner.value.coerceAtLeast(0.dp))
						clip = true
					}
					.indication(interactionSource, ripple(color = colors.onSurfaceVariant)),
			)
			Icon(
				painter = painterResource(icon),
				contentDescription = text,
				tint = when {
					!isEnabled -> colors.onSurface.copy(alpha = 0.38f)
					isAccented -> colors.primary
					else -> colors.onSurfaceVariant
				},
				modifier = Modifier.size(24.dp),
			)
		}
	}
}
