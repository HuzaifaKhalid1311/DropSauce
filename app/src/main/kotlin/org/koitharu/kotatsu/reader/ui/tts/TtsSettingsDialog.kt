package org.koitharu.kotatsu.reader.ui.tts

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.dialog.DialogCornerAction
import org.koitharu.kotatsu.core.ui.dialog.ExpressiveDialogCard
import org.koitharu.kotatsu.core.ui.dialog.showComposeDialog
import org.koitharu.kotatsu.core.ui.util.syncedSliderState

internal fun showTtsSettingsDialog(context: Context, tts: ReaderTts, settings: AppSettings) {
	tts.warmUp()
	showComposeDialog(context) { dismiss ->
		val ready by tts.isEngineReady.collectAsState()
		val timer by tts.sleepTimer.collectAsState()
		var selected by remember { mutableIntStateOf(tts.selectedVoiceIndex()) }
		ExpressiveDialogCard(
			icon = painterResource(R.drawable.ic_voice_over),
			title = stringResource(R.string.text_to_speech),
			cornerAction = DialogCornerAction(painterResource(R.drawable.ic_close), stringResource(R.string.close), onClick = dismiss),
			footer = {
				FilledTonalButton(
					onClick = { showTtsSleepTimerDialog(context, tts) },
					modifier = Modifier.fillMaxWidth(),
				) {
					Icon(painterResource(R.drawable.ic_sleep_timer), null)
					Spacer(Modifier.width(8.dp))
					val remaining = when (val state = timer) {
						ReaderTts.SleepTimer.Off -> null
						ReaderTts.SleepTimer.EndOfChapter -> stringResource(R.string.tts_sleep_timer_eoc)
						is ReaderTts.SleepTimer.Countdown -> DateUtils.formatElapsedTime(state.remainingSeconds)
					}
					Text(if (remaining == null) stringResource(R.string.tts_sleep_timer)
						else stringResource(R.string.tts_sleep_timer_remaining, remaining))
				}
			},
		) {
			if (ready == null) {
				LinearProgressIndicator(Modifier.fillMaxWidth())
			} else if (remember(ready) { ready == true && tts.availableVoices().isNotEmpty() }) {
				Row(verticalAlignment = Alignment.CenterVertically) {
					Text(stringResource(R.string.tts_voice), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
					IconButton(onClick = {
						showTtsVoicesDialog(context, tts) { selected = tts.selectedVoiceIndex() }
					}) {
						Icon(painterResource(R.drawable.ic_voice_settings), stringResource(R.string.tts_customize_voices))
					}
				}
				Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
					repeat(VOICE_SLOTS) { index ->
						SlotButton(index + 1, selected == index) {
							if (selected != index) tts.selectVoice(index)
							selected = index
						}
					}
				}
			} else {
				Text(stringResource(R.string.tts_unavailable))
			}
			Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
				Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
					TuningSlider(stringResource(R.string.speed), settings.epubTtsSpeed, 2.5f, tts) {
						settings.epubTtsSpeed = it
					}
					TuningSlider(stringResource(R.string.tts_pitch), settings.epubTtsPitch, 2f, tts) {
						settings.epubTtsPitch = it
					}
				}
			}
		}
	}
}

@Composable
private fun TuningSlider(label: String, initial: Float, max: Float, tts: ReaderTts, save: (Float) -> Unit) {
	var value by remember { mutableFloatStateOf(initial.coerceIn(0.5f, max)) }
	Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
		Text(label, style = MaterialTheme.typography.titleSmall)
		Text(stringResource(R.string.tts_speed_value, value), color = MaterialTheme.colorScheme.primary)
	}
	Slider(
		state = syncedSliderState(value, 0.5f..max, steps = ((max - 0.5f) * 20).toInt() - 1),
		onValueChange = { value = it },
		onValueChangeFinished = {
			save(value)
			tts.applyTuning()
		},
		modifier = Modifier.semantics { contentDescription = label },
	)
}
