package org.koitharu.kotatsu.reader.ui

import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.PathEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import org.koitharu.kotatsu.core.ui.util.ExpressiveSprings.FAST_SPATIAL_DAMPING
import org.koitharu.kotatsu.core.ui.util.ExpressiveSprings.FAST_SPATIAL_STIFFNESS
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import org.koitharu.kotatsu.parsers.util.format
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import com.google.android.material.R as materialR

// The sizes of Material's extra small slider (m3_comp_slider_* and mtrl_slider_* in material-components)
private val TrackSidePadding = 22.dp
private val TrackHeight = 16.dp
private val TrackCorner = 8.dp
private val TrackInnerCorner = 2.dp
private val ThumbWidth = 4.dp
private val ThumbHeight = 44.dp
private val ThumbGap = 6.dp
private val TickRadius = 2.dp
private val TickSpacing = 8.dp

/** The reader's page slider. Its thumb moves freely and settles on a page once it's let go. */
@Composable
internal fun PageSlider(state: ReaderActionsState, isInTopBar: Boolean) {
	val isRtl = state.isReversed != (LocalLayoutDirection.current == LayoutDirection.Rtl)
	val isEnabled = state.isSliderEnabled
	val colors = MaterialTheme.colorScheme
	val interactionSource = remember { MutableInteractionSource() }
	val isFocused by interactionSource.collectIsFocusedAsState()
	val isAnimated = LocalView.current.context.isAnimationsEnabled
	// The whole slider swells a little while it's held
	val swell = animateFloatAsState(
		targetValue = if (state.isSliderTracking && isAnimated) 1.12f else 1f,
		animationSpec = spring(FAST_SPATIAL_DAMPING, FAST_SPATIAL_STIFFNESS, 0.002f),
		label = "sliderSwell",
	)
	val path = remember { Path() }
	val trackPadding = with(LocalDensity.current) { 2 * TrackSidePadding.toPx() }
	Box(
		Modifier
			.systemGestureExclusion()
			.onSizeChanged { state.trackWidth = it.width - trackPadding }
			.pageSliderSemantics(state, stringResource(materialR.string.material_slider_value))
			.pageSliderDrag(state, isEnabled, isRtl)
			.onKeyEvent { isEnabled && state.onSliderKey(it.nativeKeyEvent, isRtl) }
			.focusable(isEnabled, interactionSource),
	) {
		Canvas(
			Modifier
				.fillMaxSize()
				.graphicsLayer { scaleY = swell.value },
		) {
			drawPageSlider(state, isRtl, isThin = state.isSliderPressed || isFocused, path, colors)
		}
		ThumbLabel(
			state = state,
			isShown = isEnabled && (state.isSliderPressed || isFocused) &&
				!state.isSliderSmooth && !state.isScrubPreviewEnabled,
			isRtl = isRtl,
			isBelow = isInTopBar,
		)
		PageScrubPreview(state, isRtl, isBelow = isInTopBar)
	}
}

private fun Modifier.pageSliderDrag(state: ReaderActionsState, isEnabled: Boolean, isRtl: Boolean) =
	if (!isEnabled) this else pointerInput(state, isRtl) {
		val sidePadding = TrackSidePadding.toPx()
		fun valueAt(x: Float): Float {
			val fraction = ((x - sidePadding) / (size.width - 2 * sidePadding).coerceAtLeast(1f)).coerceIn(0f, 1f)
			return (if (isRtl) 1f - fraction else fraction) * state.sliderMax
		}
		awaitEachGesture {
			val down = awaitFirstDown()
			down.consume()
			val valueAtDown = state.sliderValue
			state.isSliderPressed = true
			try {
				state.onSliderDragStart()
				state.onSliderMoved(valueAt(down.position.x))
				while (true) {
					val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
					if (!change.pressed) {
						// A cancelled touch arrives already consumed: the thumb goes back to where it was
						state.onSliderMoved(if (change.isConsumed) valueAtDown else valueAt(change.position.x))
						change.consume()
						break
					}
					state.onSliderMoved(valueAt(change.position.x))
					change.consume()
				}
				state.onSliderDragEnd()
			} finally {
				state.isSliderPressed = false
			}
		}
	}

private fun ReaderActionsState.onSliderKey(event: KeyEvent, isRtl: Boolean): Boolean {
	// A held key takes bigger steps through a long chapter
	val step = if (event.repeatCount > 0 && sliderMax > 20) (sliderMax / 20).roundToInt() else 1
	val delta = when (event.keyCode) {
		KeyEvent.KEYCODE_DPAD_LEFT -> if (isRtl) step else -step
		KeyEvent.KEYCODE_DPAD_RIGHT -> if (isRtl) -step else step
		KeyEvent.KEYCODE_MINUS -> -step
		KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_PLUS -> step
		else -> return false
	}
	if (event.action == KeyEvent.ACTION_DOWN) {
		onSliderMoved((sliderValue + delta).coerceIn(0f, sliderMax))
	}
	return true
}

private fun Modifier.pageSliderSemantics(state: ReaderActionsState, label: String) = semantics {
	val max = state.sliderMax
	contentDescription = "$label, ${pageLabel(state.sliderValue)}"
	// Without steps TalkBack moves by a twentieth of the range, which is less than a page in short chapters
	val steps = if (max <= 20f) (max.toInt() - 1).coerceAtLeast(0) else 0
	progressBarRangeInfo = ProgressBarRangeInfo(state.sliderValue, 0f..max, steps)
	if (state.isSliderEnabled) {
		setProgress {
			state.onSliderMoved(it.roundToInt().toFloat())
			true
		}
	} else {
		disabled()
	}
}

private fun pageLabel(value: Float) = (value + 1).format(0)

/** Where the thumb is, in a slider [width] pixels wide. */
private fun thumbX(value: Float, max: Float, isRtl: Boolean, width: Float, sidePadding: Float): Float {
	val fraction = if (max > 0f) value / max else 0f
	return sidePadding + (width - 2 * sidePadding) * if (isRtl) 1f - fraction else fraction
}

private fun DrawScope.drawPageSlider(
	state: ReaderActionsState,
	isRtl: Boolean,
	isThin: Boolean,
	path: Path,
	colors: ColorScheme,
) {
	val start = TrackSidePadding.toPx()
	val end = start + (size.width - 2 * start) // written like in thumbX, so both ends match exactly
	if (end <= start) return
	val isEnabled = state.isSliderEnabled
	val value = state.sliderValue
	val max = state.sliderMax
	val x = thumbX(value, max, isRtl, size.width, start)
	val thumbWidth = if (isEnabled) ThumbWidth.toPx() else 0f
	// A held thumb is half as wide, and the track keeps its distance to it
	val gap = ThumbGap.toPx() - if (state.isSliderPressed) ThumbWidth.toPx() / 4 else 0f

	val active = if (isEnabled) colors.primary else colors.onSurface.copy(alpha = 0.38f)
	val inactive = if (isEnabled) colors.secondaryContainer else colors.onSurface.copy(alpha = 0.12f)
	val corner = TrackCorner.toPx()
	val innerCorner = TrackInnerCorner.toPx()
	if (x > start) {
		val outer = (x - start).coerceIn(innerCorner, corner)
		drawTrack(path, start - corner, x - gap, outer, innerCorner, isLeft = true, if (isRtl) inactive else active)
	}
	if (x < end) {
		val outer = (end - x).coerceIn(innerCorner, corner)
		drawTrack(path, x + gap, end + corner, outer, innerCorner, isLeft = false, if (isRtl) active else inactive)
	}

	val activeTick = if (isEnabled) colors.onPrimary else colors.inverseOnSurface
	val inactiveTick = if (isEnabled) colors.onSecondaryContainer else colors.onSurface
	fun drawTick(tickX: Float, color: Color) {
		if (abs(tickX - x) > gap + thumbWidth / 2) {
			drawCircle(color, TickRadius.toPx(), Offset(tickX, center.y))
		}
	}
	// A stop for every page, if there's room
	val ticks = if (state.isSliderSmooth) 0 else {
		minOf(max.toInt() + 1, ((end - start) / TickSpacing.toPx()).toInt() + 1)
	}
	if (ticks > 1) {
		val position = (x - start) / (end - start) * (ticks - 1)
		for (i in 0 until ticks) {
			val isActive = if (isRtl) i >= ceil(position) else i <= floor(position)
			drawTick(start + i * (end - start) / (ticks - 1), if (isActive) activeTick else inactiveTick)
		}
	}
	if (value < max) drawTick(if (isRtl) start else end, inactiveTick)

	if (isEnabled) {
		val width = if (isThin) thumbWidth / 2 else thumbWidth
		val height = ThumbHeight.toPx()
		drawRoundRect(
			color = colors.primary,
			topLeft = Offset(start + floor(x - start) - width / 2, center.y - height / 2),
			size = Size(width, height),
			cornerRadius = CornerRadius(width / 2),
		)
	}
}

/** One side of the track, with its [inner] corners at the thumb. The [outer] ones shrink as the thumb gets close. */
private fun DrawScope.drawTrack(
	path: Path,
	from: Float,
	to: Float,
	outer: Float,
	inner: Float,
	isLeft: Boolean,
	color: Color,
) {
	val height = TrackHeight.toPx()
	val top = center.y - height / 2
	val left = CornerRadius(if (isLeft) outer else inner)
	val right = CornerRadius(if (isLeft) inner else outer)
	path.rewind()
	if (to - from >= outer + inner) {
		path.addRoundRect(RoundRect(from, top, to, top + height, left, right, right, left))
		drawPath(path, color)
	} else {
		path.addRoundRect(RoundRect(from, top, to, top + height, CornerRadius(inner)))
		clipPath(path) {
			drawRoundRect(
				color = color,
				topLeft = Offset(if (isLeft) from else to - 2 * outer, top),
				size = Size(2 * outer, height),
				cornerRadius = CornerRadius(outer),
			)
		}
	}
}

/** The page number above the thumb ([isBelow]: under it), for chapters without page pictures. */
@Composable
private fun ThumbLabel(state: ReaderActionsState, isShown: Boolean, isRtl: Boolean, isBelow: Boolean) {
	val reveal = animateFloatAsState(
		targetValue = if (isShown) 1f else 0f,
		animationSpec = if (isShown) tween(400, easing = Emphasized) else tween(150, easing = EmphasizedAccelerate),
		label = "thumbLabel",
	)
	val isGone by remember { derivedStateOf { reveal.value == 0f } }
	if (!isShown && isGone) return
	// It grows out of a point at the thumb: the padding leaves room for that
	ThumbPopup({ state.sliderValue }, state, isRtl, isBelow, gap = 2.dp - 8.dp, margin = 2.dp) {
		Box(
			contentAlignment = Alignment.Center,
			modifier = Modifier
				.padding(top = if (isBelow) 8.dp else 0.dp, bottom = if (isBelow) 0.dp else 8.dp)
				.graphicsLayer {
					transformOrigin = TransformOrigin(0.5f, if (isBelow) -0.2f else 1.2f)
					scaleX = reveal.value
					scaleY = reveal.value
				}
				.background(MaterialTheme.colorScheme.inverseSurface, CircleShape)
				.defaultMinSize(minWidth = 28.dp, minHeight = 32.dp)
				.padding(horizontal = 4.dp),
		) {
			val text by remember { derivedStateOf { pageLabel(state.sliderValue) } }
			Text(
				text = text,
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.inverseOnSurface,
				modifier = Modifier.graphicsLayer { alpha = ((reveal.value - 0.19f) / 0.81f).coerceIn(0f, 1f) },
			)
		}
	}
}

/** Floats [gap] above the slider ([isBelow]: under it), centered on [value] and inside the window. Never takes touches. */
@Composable
internal fun ThumbPopup(
	value: () -> Float,
	state: ReaderActionsState,
	isRtl: Boolean,
	isBelow: Boolean,
	gap: Dp,
	margin: Dp = 0.dp,
	content: @Composable () -> Unit,
) {
	val density = LocalDensity.current
	val root = LocalView.current.rootView
	val position = remember(density, root, isRtl, isBelow) {
		with(density) {
			ThumbPosition(root, gap.roundToPx(), margin.roundToPx(), isBelow) { width ->
				thumbX(value(), state.sliderMax, isRtl, width.toFloat(), TrackSidePadding.toPx())
			}
		}
	}
	Popup(popupPositionProvider = position, properties = ThumbPopupProperties, content = content)
}

private class ThumbPosition(
	private val root: View,
	private val gap: Int,
	private val margin: Int,
	private val isBelow: Boolean,
	private val thumbX: (sliderWidth: Int) -> Float,
) : PopupPositionProvider {

	// The window is edge-to-edge, so its own width counts, not the given one without the system bars
	override fun calculatePosition(
		anchorBounds: IntRect,
		windowSize: IntSize,
		layoutDirection: LayoutDirection,
		popupContentSize: IntSize,
	) = IntOffset(
		x = (anchorBounds.left + thumbX(anchorBounds.width) - popupContentSize.width / 2f).roundToInt()
			.coerceIn(margin, maxOf(margin, root.width - popupContentSize.width - margin)),
		y = if (isBelow) anchorBounds.bottom + gap else anchorBounds.top - popupContentSize.height - gap,
	)
}

private val ThumbPopupProperties = PopupProperties(
	flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
		WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
		WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
	dismissOnBackPress = false,
	dismissOnClickOutside = false,
	excludeFromSystemGesture = false,
)

// motionEasingEmphasizedInterpolator and motionEasingEmphasizedAccelerateInterpolator
private val Emphasized = PathEasing(
	Path().apply {
		moveTo(0f, 0f)
		cubicTo(0.05f, 0f, 0.133333f, 0.06f, 0.166666f, 0.4f)
		cubicTo(0.208333f, 0.82f, 0.25f, 1f, 1f, 1f)
	},
)
private val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
