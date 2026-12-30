package org.koitharu.kotatsu.core.ui.sheet

import android.animation.ValueAnimator
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetBehavior.BottomSheetCallback
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.reader.ui.ReaderTooltip
import kotlin.math.abs
import kotlin.math.roundToInt
import com.google.android.material.R as materialR

private const val FLING_VELOCITY = 1000f // pixels per second
private const val LOCKED_DRAG_HALF_RATIO = 0.5f

internal val DragHandleThickness = 4.dp

/** For sheets that start with their own titled group. */
internal val CompactHandlePadding = PaddingValues(top = 16.dp)

/**
 * Material's drag handle: a tap opens the sheet further or takes it a step down, a double tap closes it.
 * [collapse] is how far it has melted away, from 0 to 1.
 */
@Composable
internal fun SheetDragHandle(
	behavior: BottomSheetBehavior<*>,
	sheet: View,
	padding: PaddingValues,
	height: Dp,
	collapse: () -> Float,
) {
	var state by remember { mutableIntStateOf(behavior.state) }
	// From half open, a tap goes on in the direction the sheet was last moving.
	var isGoingUp by remember { mutableStateOf(behavior.state == BottomSheetBehavior.STATE_COLLAPSED) }
	DisposableEffect(behavior) {
		val callback = object : BottomSheetCallback() {
			override fun onStateChanged(bottomSheet: View, newState: Int) {
				when (newState) {
					BottomSheetBehavior.STATE_COLLAPSED -> isGoingUp = true
					BottomSheetBehavior.STATE_EXPANDED -> isGoingUp = false
					BottomSheetBehavior.STATE_DRAGGING, BottomSheetBehavior.STATE_SETTLING -> return
				}
				state = newState
			}

			override fun onSlide(bottomSheet: View, slideOffset: Float) = Unit
		}
		behavior.addBottomSheetCallback(callback)
		onDispose { behavior.removeBottomSheetCallback(callback) }
	}

	val resources = LocalResources.current
	val label = stringResource(materialR.string.bottomsheet_drag_handle_content_description)
	val color = MaterialTheme.colorScheme.onSurfaceVariant
	val viewConfiguration = LocalViewConfiguration.current
	CompositionLocalProvider(
		// Taps beside the handle aren't for it, least of all once it is gone.
		LocalViewConfiguration provides remember(viewConfiguration) {
			object : ViewConfiguration by viewConfiguration {
				override val minimumTouchTargetSize = DpSize.Zero
			}
		},
	) {
		ReaderTooltip(label) {
			Box(
				Modifier
					.layout { measurable, constraints ->
						val shownHeight = (height.roundToPx() * (1f - collapse())).roundToInt()
						val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth, shownHeight))
						layout(placeable.width, shownHeight) { placeable.place(0, 0) }
					}
					.graphicsLayer {
						alpha = 1f - collapse()
						clip = true
					}
					.drawBehind {
						val pill = Size(32.dp.toPx(), DragHandleThickness.toPx())
						val offset = (padding.calculateTopPadding() - padding.calculateBottomPadding()).toPx()
						drawRoundRect(
							color = color,
							topLeft = Offset((size.width - pill.width) / 2f, (size.height + offset - pill.height) / 2f),
							size = pill,
							cornerRadius = CornerRadius(pill.height / 2f),
						)
					}
					.dragLockedSheet(behavior, sheet)
					.combinedClickable(
						interactionSource = null,
						indication = null,
						onClickLabel = when (behavior.stateAfterTap(state, isGoingUp)) {
							BottomSheetBehavior.STATE_EXPANDED -> materialR.string.bottomsheet_action_expand_description
							BottomSheetBehavior.STATE_COLLAPSED -> materialR.string.bottomsheet_action_collapse_description
							BottomSheetBehavior.STATE_HALF_EXPANDED ->
								materialR.string.bottomsheet_action_half_expand_description

							else -> null
						}?.let { stringResource(it) },
						onDoubleClick = {
							if (behavior.isHideable) behavior.state = BottomSheetBehavior.STATE_HIDDEN
						},
						onClick = { behavior.stateAfterTap(behavior.state, isGoingUp)?.let { behavior.state = it } },
					)
					.semantics {
						val stateName = when (state) {
							BottomSheetBehavior.STATE_EXPANDED -> materialR.string.bottomsheet_state_expanded
							BottomSheetBehavior.STATE_COLLAPSED -> materialR.string.bottomsheet_state_collapsed
							BottomSheetBehavior.STATE_HALF_EXPANDED -> materialR.string.bottomsheet_state_half_expanded
							else -> null
						}
						contentDescription = if (stateName == null) label else resources.getString(stateName) + ". " + label
						fun action(@StringRes title: Int, target: Int) =
							CustomAccessibilityAction(resources.getString(title)) {
								behavior.state = target
								true
							}
						customActions = buildList {
							if (!behavior.isFitToContents && state != BottomSheetBehavior.STATE_HALF_EXPANDED) {
								add(
									action(
										materialR.string.bottomsheet_action_expand_halfway,
										BottomSheetBehavior.STATE_HALF_EXPANDED,
									),
								)
							}
							if (state != BottomSheetBehavior.STATE_COLLAPSED && behavior.canCollapse()) {
								add(action(materialR.string.bottomsheet_action_collapse, BottomSheetBehavior.STATE_COLLAPSED))
							}
							if (state != BottomSheetBehavior.STATE_EXPANDED) {
								add(action(materialR.string.bottomsheet_action_expand, BottomSheetBehavior.STATE_EXPANDED))
							}
						}
						if (behavior.isHideable) {
							dismiss {
								behavior.state = BottomSheetBehavior.STATE_HIDDEN
								true
							}
						}
					},
			)
		}
	}
}

private fun BottomSheetBehavior<*>.canCollapse() = !skipCollapsed || !isHideable

private fun BottomSheetBehavior<*>.stateAfterTap(state: Int, isGoingUp: Boolean): Int? = when (state) {
	BottomSheetBehavior.STATE_COLLAPSED -> if (isFitToContents) {
		BottomSheetBehavior.STATE_EXPANDED
	} else {
		BottomSheetBehavior.STATE_HALF_EXPANDED
	}

	BottomSheetBehavior.STATE_EXPANDED -> when {
		!isFitToContents -> BottomSheetBehavior.STATE_HALF_EXPANDED
		canCollapse() -> BottomSheetBehavior.STATE_COLLAPSED
		else -> null
	}

	BottomSheetBehavior.STATE_HALF_EXPANDED -> when {
		isGoingUp -> BottomSheetBehavior.STATE_EXPANDED
		canCollapse() -> BottomSheetBehavior.STATE_COLLAPSED
		else -> null
	}

	else -> null
}

/** Lets the handle move a sheet whose own dragging is off, like while searching in it. */
private fun Modifier.dragLockedSheet(behavior: BottomSheetBehavior<*>, sheet: View) = pointerInput(behavior, sheet) {
	awaitEachGesture {
		val down = awaitFirstDown(requireUnconsumed = false)
		val parentHeight = (sheet.parent as? View)?.height ?: 0
		if (behavior.isDraggable || parentHeight == 0) return@awaitEachGesture
		val startTop = sheet.top
		// Summed up from the moves: the handle travels with the finger, so positions in it hardly change.
		var distance = 0f
		var isDragging = false
		val velocityTracker = VelocityTracker()
		velocityTracker.addPosition(down.uptimeMillis, Offset.Zero)
		while (true) {
			val change = awaitPointerEvent().changes.find { it.id == down.id } ?: break
			distance += change.positionChangeIgnoreConsumed().y
			velocityTracker.addPosition(change.uptimeMillis, Offset(0f, distance))
			if (!change.pressed) break
			isDragging = isDragging || abs(distance) > viewConfiguration.touchSlop
			if (isDragging) {
				change.consume()
				sheet.offsetTopAndBottom((startTop + distance.toInt()).coerceIn(0, parentHeight) - sheet.top)
			}
		}
		if (isDragging) {
			settleLockedSheet(behavior, sheet, parentHeight, velocityTracker.calculateVelocity().y)
		}
	}
}

private fun settleLockedSheet(behavior: BottomSheetBehavior<*>, sheet: View, parentHeight: Int, velocity: Float) {
	val halfTop = (parentHeight * (1f - LOCKED_DRAG_HALF_RATIO)).toInt()
	val newState = when {
		velocity < -FLING_VELOCITY -> BottomSheetBehavior.STATE_EXPANDED
		velocity > FLING_VELOCITY -> BottomSheetBehavior.STATE_HIDDEN
		sheet.top < halfTop / 2 -> BottomSheetBehavior.STATE_EXPANDED
		sheet.top > halfTop + (parentHeight - halfTop) / 2 -> BottomSheetBehavior.STATE_HIDDEN
		else -> BottomSheetBehavior.STATE_HALF_EXPANDED
	}
	if (behavior.state != newState) {
		behavior.state = newState
		return
	}
	// The behavior does nothing for a state it is already in, so bring the sheet back by hand.
	val targetTop = when (newState) {
		BottomSheetBehavior.STATE_EXPANDED -> behavior.expandedOffset
		BottomSheetBehavior.STATE_HALF_EXPANDED -> (parentHeight * (1f - behavior.halfExpandedRatio)).toInt()
		else -> parentHeight
	}
	ValueAnimator.ofInt(sheet.top, targetTop).apply {
		duration = 200
		interpolator = DecelerateInterpolator()
		addUpdateListener { sheet.offsetTopAndBottom(it.animatedValue as Int - sheet.top) }
		start()
	}
}

/** The mouse wheel over the header opens and closes the sheet. */
internal fun Modifier.moveSheetByWheel(behavior: AdaptiveSheetBehavior) = pointerInput(behavior) {
	awaitPointerEventScope {
		while (true) {
			val event = awaitPointerEvent()
			if (event.type != PointerEventType.Scroll) continue
			val change = event.changes.first()
			behavior.state = when {
				change.scrollDelta.y <= 0f -> AdaptiveSheetBehavior.STATE_EXPANDED
				behavior is AdaptiveSheetBehavior.Bottom && behavior.state == AdaptiveSheetBehavior.STATE_EXPANDED ->
					AdaptiveSheetBehavior.STATE_COLLAPSED

				else -> AdaptiveSheetBehavior.STATE_HIDDEN
			}
			change.consume()
		}
	}
}

/** Title and close button of a side sheet, which has no handle. */
@Composable
internal fun SideSheetHeader(title: String, onClose: () -> Unit, modifier: Modifier = Modifier) {
	Row(
		modifier = modifier
			.fillMaxWidth()
			.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Text(
			text = title,
			style = MaterialTheme.typography.bodyLarge,
			color = MaterialTheme.colorScheme.onSurface,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier.weight(1f),
		)
		val label = stringResource(R.string.close)
		ReaderTooltip(label) {
			Box(
				modifier = Modifier
					.size(56.dp)
					.clickable(
						interactionSource = null,
						indication = ripple(bounded = false),
						role = Role.Button,
						onClick = onClose,
					),
				contentAlignment = Alignment.Center,
			) {
				Icon(
					painter = painterResource(R.drawable.ic_close),
					contentDescription = label,
					tint = MaterialTheme.colorScheme.primary,
				)
			}
		}
	}
}
