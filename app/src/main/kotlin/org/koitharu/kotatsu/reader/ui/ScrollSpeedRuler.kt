package org.koitharu.kotatsu.reader.ui

import android.view.View
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.roundToInt

/** The auto scroll speed: percent while scrolling, seconds per page otherwise. */
@Stable
class ScrollSpeedState(
	private val host: View,
	private val settings: AppSettings,
	private val timer: ScrollTimer,
) {

	var isContinuous by mutableStateOf(false)
		private set
	var value by mutableIntStateOf(MIN)
		private set
	var isTracking by mutableStateOf(false)
		private set
	private val percent = NumberFormat.getPercentInstance()

	val max: Int
		get() = if (isContinuous) 100 else 10

	val label: String
		get() = if (isContinuous) percent.format(value / 100.0) else host.resources.getString(R.string.seconds_short, value)

	fun bind(continuous: Boolean) {
		if (isTracking) return
		isContinuous = continuous
		val saved = if (continuous) (settings.readerAutoscrollSpeed * 100).roundToInt() else settings.readerAutoscrollPageDelay
		value = saved.coerceIn(MIN, max)
	}

	/** A change made by the user. While dragging it is only previewed. */
	fun update(target: Float): Boolean {
		val newValue = target.roundToInt().coerceIn(MIN, max)
		if (newValue == value) return false
		value = newValue
		timer.previewSpeed(isContinuous, newValue)
		if (!isTracking) save()
		if (!isContinuous || newValue % 10 == 0) host.hapticFeedback(HapticEffect.LIGHT_TICK)
		return true
	}

	fun startTracking() {
		isTracking = true
	}

	fun stopTracking() {
		isTracking = false
		save()
	}

	private fun save() {
		if (isContinuous) settings.readerAutoscrollSpeed = value / 100f else settings.readerAutoscrollPageDelay = value
	}

	companion object {

		const val MIN = 1
	}
}

@Composable
fun ScrollSpeedPanel(state: ScrollSpeedState) {
	Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
		ScrollSpeedRuler(state, Modifier.weight(1f).fillMaxHeight())
		Text(
			text = state.label,
			modifier = Modifier
				.widthIn(min = 72.dp)
				.padding(end = 12.dp),
			color = MaterialTheme.colorScheme.onSurfaceVariant,
			textAlign = TextAlign.Center,
			maxLines = 1,
			style = MaterialTheme.typography.titleMedium,
		)
	}
}

@Composable
private fun ScrollSpeedRuler(state: ScrollSpeedState, modifier: Modifier) {
	val ink = MaterialTheme.colorScheme.primary
	val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
	val description = stringResource(if (state.isContinuous) R.string.speed else R.string.interval)
	Spacer(
		modifier
			.semantics {
				contentDescription = description
				stateDescription = state.label
				// Without steps TalkBack moves by a twentieth, which is 5% but no whole second.
				progressBarRangeInfo = ProgressBarRangeInfo(
					current = state.value.toFloat(),
					range = ScrollSpeedState.MIN.toFloat()..state.max.toFloat(),
					steps = if (state.isContinuous) 0 else state.max - ScrollSpeedState.MIN - 1,
				)
				setProgress { state.update(it) }
			}
			.onKeyEvent { event ->
				val direction = when (event.key) {
					Key.DirectionLeft, Key.Minus -> -1
					Key.DirectionRight, Key.Plus, Key.Equals -> 1
					else -> return@onKeyEvent false
				}
				if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
				val step = if (state.isContinuous) 5 else 1
				state.update((state.value + direction * step * if (isRtl) -1 else 1).toFloat())
			}
			.focusable()
			.pointerInput(state, isRtl) {
				val padding = 14.dp.toPx()
				fun seek(x: Float) {
					val fraction = ((x - padding) / (size.width - 2 * padding)).coerceIn(0f, 1f)
					state.update(
						ScrollSpeedState.MIN + (if (isRtl) 1f - fraction else fraction) * (state.max - ScrollSpeedState.MIN),
					)
				}
				awaitEachGesture {
					val down = awaitFirstDown()
					down.consume()
					try {
						while (true) {
							val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
							// A cancelled touch ends as a consumed one.
							if (change.isConsumed) break
							val isMoved = abs(change.position.x - down.position.x) > viewConfiguration.touchSlop
							// Letting go without a drag jumps to that place.
							if (!state.isTracking && (isMoved || !change.pressed)) state.startTracking()
							if (state.isTracking) seek(change.position.x)
							change.consume()
							if (!change.pressed) break
						}
					} finally {
						if (state.isTracking) state.stopTracking()
					}
				}
			}
			.drawBehind {
				val padding = 14.dp.toPx()
				val center = size.height / 2f
				val span = size.width - 2 * padding
				val fraction = (state.value - ScrollSpeedState.MIN).toFloat() / (state.max - ScrollSpeedState.MIN)
				val ticks = if (state.isContinuous) 30 else 9
				val marker = padding + fraction * span
				fun line(x: Float, half: Float, width: Float, alpha: Float) = drawLine(
					color = ink,
					start = Offset(x, center - half * density),
					end = Offset(x, center + half * density),
					strokeWidth = width * density,
					cap = StrokeCap.Round,
					alpha = alpha,
				)
				scale(scaleX = if (isRtl) -1f else 1f, scaleY = 1f) {
					for (i in 0..ticks) {
						val x = padding + span * i / ticks
						val distance = abs(x - marker) / density
						if (distance < 5f) continue
						val half = (if (i % 5 == 0) 8f else 4f) + (6f - distance / 3f).coerceAtLeast(0f)
						line(x, half, 3f, (if (x < marker) 220 else 65) / 255f)
					}
					line(marker, if (state.isTracking) 15f else 12f, 5f, 1f)
				}
			},
	)
}
