package org.koitharu.kotatsu.settings

import android.content.SharedPreferences
import android.os.Bundle
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.isSafe
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.dialog.DialogCornerAction
import org.koitharu.kotatsu.core.ui.dialog.ExpressiveDialogCard
import org.koitharu.kotatsu.explore.data.MangaSourcesRepository
import org.koitharu.kotatsu.settings.compose.ActionSettingsItem
import org.koitharu.kotatsu.settings.compose.AutoCompleteTextField
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.PlainInfoSettingsItem
import org.koitharu.kotatsu.settings.compose.SettingsGroup
import org.koitharu.kotatsu.settings.compose.SettingsScaffold
import org.koitharu.kotatsu.settings.compose.SwitchSettingsItem
import org.koitharu.kotatsu.settings.compose.rememberBooleanPref
import org.koitharu.kotatsu.settings.compose.rememberStringPref
import org.koitharu.kotatsu.settings.utils.AutoCompleteProvider
import org.koitharu.kotatsu.settings.utils.TagsAutoCompleteProvider
import org.koitharu.kotatsu.suggestions.ui.SuggestionsWorker
import javax.inject.Inject

@AndroidEntryPoint
class SuggestionsSettingsFragment :
	BaseComposeSettingsFragment(R.string.suggestions),
	SharedPreferences.OnSharedPreferenceChangeListener {

	@Inject
	lateinit var tagsCompletionProvider: TagsAutoCompleteProvider

	@Inject
	lateinit var suggestionsScheduler: SuggestionsWorker.Scheduler

	@Inject
	lateinit var settings: AppSettings

	@Inject
	lateinit var sourcesRepository: MangaSourcesRepository

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		settings.subscribe(this)
	}

	@Composable
	override fun Content() = SuggestionsScreen(
		tagsProvider = tagsCompletionProvider,
		sourcesRepository = sourcesRepository,
	)

	override fun onDestroy() {
		super.onDestroy()
		settings.unsubscribe(this)
	}

	override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
		if (settings.isSuggestionsEnabled && (key == AppSettings.KEY_SUGGESTIONS
				|| key == AppSettings.KEY_SUGGESTIONS_EXCLUDE_TAGS
				|| key == AppSettings.KEY_SUGGESTIONS_EXCLUDE_NSFW
				|| key == AppSettings.KEY_SUGGESTIONS_EXCLUDE_NOVELS)
		) {
			updateSuggestions()
		}
	}

	private fun updateSuggestions() {
		lifecycleScope.launch(Dispatchers.Default) {
			suggestionsScheduler.startNow()
		}
	}
}

@Composable
private fun SuggestionsScreen(
	tagsProvider: TagsAutoCompleteProvider,
	sourcesRepository: MangaSourcesRepository,
) {
	val enabled = rememberBooleanPref(AppSettings.KEY_SUGGESTIONS, false)
	val wifiOnly = rememberBooleanPref(AppSettings.KEY_SUGGESTIONS_WIFI_ONLY, false)
	val notifications = rememberBooleanPref(AppSettings.KEY_SUGGESTIONS_NOTIFICATIONS, false)
	var excludeTags by rememberStringPref(AppSettings.KEY_SUGGESTIONS_EXCLUDE_TAGS, "")
	var excludeNsfw by rememberBooleanPref(AppSettings.KEY_SUGGESTIONS_EXCLUDE_NSFW, false)
	val excludeNovels = rememberBooleanPref(AppSettings.KEY_SUGGESTIONS_EXCLUDE_NOVELS, true)
	val hasSafeSources by remember {
		sourcesRepository.observeEnabledSources().map { sources -> sources.any { it.isSafe() } }
	}.collectAsState(initial = true)

	var showTagsDialog by remember { mutableStateOf(false) }

	SettingsScaffold {
		item {
			SettingsGroup {
				switchItem(enabled, R.string.suggestions_enable, R.drawable.ic_suggestion, main = true)
			}
		}
		gap()
		item {
			SettingsGroup {
				switchItem(wifiOnly, R.string.only_using_wifi, R.drawable.ic_network_cellular, R.string.suggestions_wifi_only_summary, enabled.value)
				switchItem(notifications, R.string.notifications_enable, R.drawable.ic_notification, R.string.suggestions_notifications_summary, enabled.value)
				item { pos ->
					ActionSettingsItem(
						title = stringResource(R.string.suggestions_excluded_genres),
						subtitle = excludeTags.trimEnd(' ', ',').ifBlank {
							stringResource(R.string.suggestions_excluded_genres_summary)
						},
						icon = R.drawable.ic_tag,
						shape = pos.shape,
						enabled = enabled.value,
						onClick = { showTagsDialog = true },
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.exclude_nsfw_from_suggestions),
						subtitle = stringResource(
							if (hasSafeSources) {
								R.string.exclude_nsfw_from_suggestions_summary
							} else {
								R.string.exclude_nsfw_from_suggestions_unavailable
							},
						),
						checked = excludeNsfw && hasSafeSources,
						onCheckedChange = { excludeNsfw = it },
						icon = R.drawable.ic_nsfw,
						shape = pos.shape,
						enabled = enabled.value && hasSafeSources,
					)
				}
				switchItem(excludeNovels, R.string.exclude_novels_from_suggestions, R.drawable.ic_auto_stories, R.string.exclude_novels_from_suggestions_summary, enabled.value)
			}
		}
		item {
			PlainInfoSettingsItem(
				text = stringResource(R.string.suggestions_info),
				icon = R.drawable.ic_info_outline,
			)
		}
		gap(24.dp)
	}

	if (showTagsDialog) {
		TagsInputDialog(
			initialValue = excludeTags,
			provider = tagsProvider,
			onConfirm = { excludeTags = it },
			onDismiss = { showTagsDialog = false },
		)
	}
}

@Composable
private fun TagsInputDialog(
	initialValue: String,
	provider: AutoCompleteProvider,
	onConfirm: (String) -> Unit,
	onDismiss: () -> Unit,
) {
	var value by remember { mutableStateOf(TextFieldValue(initialValue, TextRange(initialValue.length))) }
	Dialog(
		onDismissRequest = onDismiss,
		properties = DialogProperties(usePlatformDefaultWidth = false),
	) {
		ExpressiveDialogCard(
			icon = painterResource(R.drawable.ic_tag),
			title = stringResource(R.string.suggestions_excluded_genres),
			cornerAction = DialogCornerAction(
				icon = painterResource(R.drawable.ic_check),
				label = stringResource(android.R.string.ok),
				onClick = {
					onConfirm(value.text.lines().joinToString(","))
					onDismiss()
				},
			),
		) {
			AutoCompleteTextField(
				value = value,
				onValueChange = { value = it },
				provider = provider,
				modifier = Modifier.fillMaxWidth(),
			)
		}
	}
}
