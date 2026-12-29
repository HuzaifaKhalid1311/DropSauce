package org.koitharu.kotatsu.settings

import android.content.pm.ActivityInfo
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.ZoomMode
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ReaderAnimation
import org.koitharu.kotatsu.core.prefs.ReaderBackground
import org.koitharu.kotatsu.core.prefs.ReaderMode
import org.koitharu.kotatsu.parsers.util.names
import org.koitharu.kotatsu.settings.compose.ActionSettingsItem
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.MultiSelectSettingsItem
import org.koitharu.kotatsu.settings.compose.NavigationSettingsItem
import org.koitharu.kotatsu.settings.compose.PreviewChoiceSettingsItem
import org.koitharu.kotatsu.settings.compose.SegmentedRow
import org.koitharu.kotatsu.settings.compose.SegmentedSettingsItem
import org.koitharu.kotatsu.settings.compose.SettingsGroup
import org.koitharu.kotatsu.settings.compose.SettingsScaffold
import org.koitharu.kotatsu.settings.compose.SliderSettingsItem
import org.koitharu.kotatsu.settings.compose.SwitchSettingsItem
import org.koitharu.kotatsu.settings.compose.readerModePreviewOptions
import org.koitharu.kotatsu.settings.compose.rememberBooleanPref
import org.koitharu.kotatsu.settings.compose.rememberIntPref
import org.koitharu.kotatsu.settings.compose.rememberPercentPref
import org.koitharu.kotatsu.settings.compose.rememberStringPref
import org.koitharu.kotatsu.settings.compose.rememberStringSetPref
import org.koitharu.kotatsu.settings.reader.ReaderBarSettingsFragment

private val orientationValues = listOf(
	ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
	ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR,
	ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT,
	ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE,
).map { it.toString() }

@AndroidEntryPoint
class ReaderSettingsFragment : BaseComposeSettingsFragment(R.string.reader_settings) {

	@Composable
	override fun Content() = ReaderScreen(
		onTapActions = router::openReaderTapGridSettings,
		onOpenCategories = router::openFavoriteCategories,
		onReaderBar = { openPage(ReaderBarSettingsFragment::class.java) },
	)
}

@Composable
private fun ReaderScreen(
	onTapActions: () -> Unit,
	onReaderBar: () -> Unit,
	onOpenCategories: () -> Unit,
) {
	var readerMode by rememberStringPref(AppSettings.KEY_READER_MODE, ReaderMode.STANDARD.name)
	val readerModeDetect = rememberBooleanPref(AppSettings.KEY_READER_MODE_DETECT, true)
	val zoomMode = rememberStringPref(AppSettings.KEY_ZOOM_MODE, ZoomMode.FIT_CENTER.name)
	val readerZoomButtons = rememberBooleanPref(AppSettings.KEY_READER_ZOOM_BUTTONS, false)
	var doubleTapFill by rememberBooleanPref(AppSettings.KEY_READER_DOUBLE_TAP_FILL, false)
	val bubbleZoom = rememberBooleanPref(AppSettings.KEY_SPEECH_BUBBLE_ZOOM, true)
	var bubbleSize by rememberIntPref(AppSettings.KEY_SPEECH_BUBBLE_SIZE, 1)
	val guidedReading by rememberBooleanPref(AppSettings.KEY_GUIDED_READING, false)
	val webtoonZoom = rememberBooleanPref(AppSettings.KEY_WEBTOON_ZOOM, true)
	var webtoonZoomOut by rememberIntPref(AppSettings.KEY_WEBTOON_ZOOM_OUT, 0)
	val webtoonGaps = rememberBooleanPref(AppSettings.KEY_WEBTOON_GAPS, false)
	val doublePages = rememberBooleanPref(AppSettings.KEY_READER_DOUBLE_PAGES, true)
	val doublePagesFoldable = rememberBooleanPref(AppSettings.KEY_READER_DOUBLE_FOLDABLE, true)
	var doublePagesSensitivity by rememberPercentPref(AppSettings.KEY_READER_DOUBLE_PAGES_SENSITIVITY, 0.5f)
	val readerTapsLtr = rememberBooleanPref(AppSettings.KEY_READER_CONTROL_LTR, false)
	val readerVolumeButtons = rememberBooleanPref(AppSettings.KEY_READER_VOLUME_BUTTONS, false)
	val readerNavigationInverted = rememberBooleanPref(AppSettings.KEY_READER_NAVIGATION_INVERTED, false)
	val readerAnimation = rememberStringPref(AppSettings.KEY_READER_ANIMATION, ReaderAnimation.DEFAULT.name)
	var swipeFriction by rememberIntPref(AppSettings.KEY_READER_SWIPE_FRICTION, 0)
	val webtoonPullGesture = rememberBooleanPref(AppSettings.KEY_WEBTOON_PULL_GESTURE, false)
	val enhancedColors = rememberBooleanPref(AppSettings.KEY_32BIT_COLOR, false)
	val readerOptimize = rememberBooleanPref(AppSettings.KEY_READER_OPTIMIZE, false)
	val readerUpscale = rememberBooleanPref(AppSettings.KEY_READER_UPSCALE, false)
	var readerCrop by rememberStringSetPref(AppSettings.KEY_READER_CROP, emptySet())
	var readerRotateWide by rememberBooleanPref(AppSettings.KEY_READER_ROTATE_WIDE, true)
	var readerRotateWideInvert by rememberBooleanPref(AppSettings.KEY_READER_ROTATE_WIDE_INVERT, false)
	var readerWideSplit by rememberBooleanPref(AppSettings.KEY_READER_WIDE_SPLIT, true)
	var readerWideSplitManual by rememberBooleanPref(AppSettings.KEY_READER_WIDE_SPLIT_MANUAL, true)
	val readerFullscreen = rememberBooleanPref(AppSettings.KEY_READER_FULLSCREEN, true)
	val readerOrientation = rememberStringPref(AppSettings.KEY_READER_ORIENTATION, orientationValues.first())
	val readerScreenOn = rememberBooleanPref(AppSettings.KEY_READER_SCREEN_ON, true)
	val readerMultitask = rememberBooleanPref(AppSettings.KEY_READER_MULTITASK, false)
	val readerBar = rememberBooleanPref(AppSettings.KEY_READER_BAR, true)
	val chapterJumpDialog = rememberBooleanPref(AppSettings.KEY_CHAPTER_JUMP_DIALOG, true)
	val chapterBlankPage = rememberBooleanPref(AppSettings.KEY_READER_CHAPTER_BLANK_PAGE, false)
	val readerBackground = rememberStringPref(AppSettings.KEY_READER_BACKGROUND, ReaderBackground.DEFAULT.name)
	val pagesNumbers = rememberBooleanPref(AppSettings.KEY_PAGES_NUMBERS, false)
	val titleTapToRead = rememberBooleanPref(AppSettings.KEY_TITLE_TAP_TO_READ, false)
	val checkDuplicates = rememberBooleanPref(AppSettings.KEY_CHECK_DUPLICATES, true)

	val isWebtoonMode = readerMode == ReaderMode.WEBTOON.name

	SettingsScaffold {
		item {
			SettingsGroup(title = "Mode") {
				item { pos ->
					PreviewChoiceSettingsItem(
						title = stringResource(R.string.default_mode),
						options = readerModePreviewOptions(stringArrayResource(R.array.reader_modes).toList()),
						selectedIndex = ReaderMode.entries.indexOfFirst { it.name == readerMode },
						onSelected = { readerMode = ReaderMode.entries[it].name },
						icon = R.drawable.ic_book_page,
						shape = pos.shape,
					)
				}
				switchItem(readerModeDetect, R.string.detect_reader_mode, R.drawable.ic_auto_detect, R.string.detect_reader_mode_summary, enabled = !isWebtoonMode)
				switchItem(titleTapToRead, R.string.title_tap_to_read, R.drawable.ic_read, R.string.title_tap_to_read_summary)
				switchItem(checkDuplicates, R.string.duplicates_check, R.drawable.ic_duplicate, R.string.duplicates_check_summary)
				item { pos ->
					NavigationSettingsItem(
						title = stringResource(R.string.manage_categories),
						icon = R.drawable.ic_label,
						shape = pos.shape,
						onClick = onOpenCategories,
					)
				}
			}
		}
		gap()
		item {
			SettingsGroup(title = "Zoom") {
				listItem(zoomMode, R.string.scale_mode, R.drawable.ic_zoom_in, R.array.zoom_modes, ZoomMode.entries.names().toList())
				item { pos ->
					SegmentedSettingsItem(
						title = stringResource(R.string.double_tap_zoom),
						subtitle = stringResource(R.string.double_tap_zoom_summary),
						labels = listOf(
							stringResource(R.string.double_tap_zoom_standard),
							stringResource(R.string.double_tap_zoom_fill),
						),
						selectedIndex = if (doubleTapFill) 1 else 0,
						onSelected = { doubleTapFill = it == 1 },
						icon = R.drawable.ic_fit_screen,
						shape = pos.shape,
						enabled = !isWebtoonMode,
					)
				}
				switchItem(readerZoomButtons, R.string.reader_zoom_buttons, R.drawable.ic_add, R.string.reader_zoom_buttons_summary)
				switchItem(webtoonZoom, R.string.webtoon_zoom, R.drawable.ic_pinch, R.string.webtoon_zoom_summary)
				item { pos ->
					SliderSettingsItem(
						title = stringResource(R.string.default_webtoon_zoom_out),
						value = webtoonZoomOut,
						valueFrom = 0,
						valueTo = 50,
						stepSize = 10,
						unitSuffix = "%",
						onValueChange = { webtoonZoomOut = it },
						icon = R.drawable.ic_zoom_out,
						shape = pos.shape,
						enabled = webtoonZoom.value,
					)
				}
				switchItem(webtoonGaps, R.string.webtoon_gaps, R.drawable.ic_move_horizontal, R.string.webtoon_gaps_summary)
			}
		}
		gap()
		item {
			SettingsGroup {
				switchItem(bubbleZoom, R.string.speech_bubble_zoom, R.drawable.ic_speech_bubble, R.string.bubble_zoom_summary)
				item { pos ->
					val sizes = stringArrayResource(R.array.speech_bubble_sizes)
					SliderSettingsItem(
						title = stringResource(R.string.speech_bubble_size),
						value = bubbleSize.coerceIn(sizes.indices),
						valueFrom = 0,
						valueTo = sizes.lastIndex,
						stepSize = 1,
						valueLabel = { sizes[it] },
						onValueChange = { bubbleSize = it },
						icon = R.drawable.ic_zoom_out_map,
						shape = pos.shape,
						enabled = bubbleZoom.value || guidedReading,
					)
				}
			}
		}
		gap()
		item {
			SettingsGroup(title = "Two pages") {
				switchItem(doublePages, R.string.use_two_pages_landscape, R.drawable.ic_split_horizontal)
				switchItem(doublePagesFoldable, R.string.auto_double_foldable, R.drawable.ic_devices_fold)
				item { pos ->
					SliderSettingsItem(
						title = stringResource(R.string.two_page_scroll_sensitivity),
						value = doublePagesSensitivity,
						valueFrom = 0,
						valueTo = 100,
						stepSize = 5,
						unitSuffix = "%",
						onValueChange = { doublePagesSensitivity = it },
						icon = R.drawable.ic_swipe,
						shape = pos.shape,
						// Only read by the two-page reader, so it has nothing to do while both are off.
						enabled = doublePages.value || doublePagesFoldable.value,
					)
				}
			}
		}
		gap()
		item {
			SettingsGroup(title = "Controls") {
				item { pos ->
					NavigationSettingsItem(
						title = stringResource(R.string.reader_controls_in_bottom_bar),
						subtitle = stringResource(R.string.reader_controls_in_bottom_bar_summary),
						icon = R.drawable.ic_tap,
						shape = pos.shape,
						onClick = onReaderBar,
					)
				}
				item { pos ->
					ActionSettingsItem(
						title = stringResource(R.string.reader_actions),
						subtitle = stringResource(R.string.reader_actions_summary),
						icon = R.drawable.ic_tap_reorder,
						shape = pos.shape,
						onClick = onTapActions,
					)
				}
				switchItem(readerTapsLtr, R.string.reader_control_ltr, R.drawable.ic_reader_ltr, R.string.reader_control_ltr_summary)
				switchItem(readerVolumeButtons, R.string.switch_pages_volume_buttons, R.drawable.ic_action_skip, R.string.switch_pages_volume_buttons_summary)
				switchItem(readerNavigationInverted, R.string.reader_navigation_inverted, R.drawable.ic_revert, R.string.reader_navigation_inverted_summary)
				item { pos ->
					val levels = stringArrayResource(R.array.swipe_friction)
					SliderSettingsItem(
						title = stringResource(R.string.swipe_friction),
						value = swipeFriction.coerceIn(levels.indices),
						valueFrom = 0,
						valueTo = levels.lastIndex,
						stepSize = 1,
						valueLabel = { levels[it] },
						onValueChange = { swipeFriction = it },
						icon = R.drawable.ic_swipe_left,
						shape = pos.shape,
					)
				}
				listItem(readerAnimation, R.string.pages_animation, R.drawable.ic_play, R.array.reader_animation, ReaderAnimation.entries.names().toList())
				switchItem(webtoonPullGesture, R.string.enable_pull_gesture_title, R.drawable.ic_gesture_vertical, R.string.enable_pull_gesture_summary)
			}
		}
		gap()
		item {
			SettingsGroup(title = "Image") {
				switchItem(enhancedColors, R.string.enhanced_colors, R.drawable.ic_images, R.string.enhanced_colors_summary)
				if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
					switchItem(readerUpscale, R.string.reader_upscale, R.drawable.ic_sparkles, R.string.reader_upscale_summary)
				}
				switchItem(readerOptimize, R.string.reader_optimize, R.drawable.ic_filter_funnel, R.string.reader_optimize_summary)
				item { pos ->
					MultiSelectSettingsItem(
						title = stringResource(R.string.crop_pages),
						entries = stringArrayResource(R.array.reader_crop).toList(),
						entryValues = stringArrayResource(R.array.values_reader_crop).toList(),
						selectedValues = readerCrop,
						onValuesChange = { readerCrop = it },
						icon = R.drawable.ic_crop,
						shape = pos.shape,
					)
				}
				item { pos ->
					FitWidePagesItem(
						enabled = readerRotateWide,
						onEnabledChange = { readerRotateWide = it },
						split = readerWideSplit,
						onSplitChange = { readerWideSplit = it },
						splitManual = readerWideSplitManual,
						onSplitManualChange = { readerWideSplitManual = it },
						counterClockwise = readerRotateWideInvert,
						onCounterClockwiseChange = { readerRotateWideInvert = it },
						shape = pos.shape,
					)
				}
			}
		}
		gap()
		item {
			SettingsGroup(title = "Display") {
				switchItem(readerFullscreen, R.string.fullscreen_mode, R.drawable.ic_expand, R.string.reader_fullscreen_summary)
				listItem(readerOrientation, R.string.screen_orientation, R.drawable.ic_screen_rotation, R.array.screen_orientations, orientationValues)
				switchItem(readerScreenOn, R.string.keep_screen_on, R.drawable.ic_eye, R.string.keep_screen_on_summary)
				switchItem(readerMultitask, R.string.reader_multitask, R.drawable.ic_drawer_menu_open, R.string.reader_multitask_summary)
			}
		}
		gap()
		item {
			SettingsGroup(title = "Reading info") {
				switchItem(readerBar, R.string.reader_info_bar, R.drawable.ic_info_outline, R.string.reader_info_bar_summary)
				switchItem(chapterJumpDialog, R.string.chapter_jump_setting_title, R.drawable.ic_eye, R.string.chapter_jump_setting_summary)
				switchItem(chapterBlankPage, R.string.chapter_blank_page_title, R.drawable.ic_chapter_break, R.string.chapter_blank_page_summary)
			}
		}
		gap()
		item {
			SettingsGroup(title = "Background") {
				listItem(readerBackground, R.string.background, R.drawable.ic_appearance, R.array.reader_backgrounds, ReaderBackground.entries.names().toList())
				switchItem(pagesNumbers, R.string.show_pages_numbers, R.drawable.ic_title, R.string.show_pages_numbers_summary)
			}
		}
		gap(24.dp)
	}
}

/** "Fit wide pages" switch with its method and rotation direction kept in the same card, dimmed while unused. */
@Composable
private fun FitWidePagesItem(
	enabled: Boolean,
	onEnabledChange: (Boolean) -> Unit,
	split: Boolean,
	onSplitChange: (Boolean) -> Unit,
	splitManual: Boolean,
	onSplitManualChange: (Boolean) -> Unit,
	counterClockwise: Boolean,
	onCounterClockwiseChange: (Boolean) -> Unit,
	shape: Shape,
) {
	Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainer) {
		Column {
			SwitchSettingsItem(
				title = stringResource(R.string.rotate_wide_pages),
				subtitle = stringResource(R.string.rotate_wide_pages_summary),
				checked = enabled,
				onCheckedChange = onEnabledChange,
				icon = when {
					split -> R.drawable.ic_two_pager
					counterClockwise -> R.drawable.ic_rotate_90_degrees_ccw
					else -> R.drawable.ic_rotate_90_degrees_cw
				},
				shape = RectangleShape,
			)
			Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 14.dp)) {
				FitWidePagesLabel(stringResource(R.string.wide_pages_method), enabled)
				SegmentedRow(
					labels = listOf(stringResource(R.string.wide_pages_rotate), stringResource(R.string.wide_pages_split)),
					selectedIndex = if (split) 1 else 0,
					onSelected = { onSplitChange(it == 1) },
					enabled = enabled,
				)
				Spacer(Modifier.height(12.dp))
				if (split) {
					FitWidePagesLabel(stringResource(R.string.wide_pages_split_mode), enabled)
					SegmentedRow(
						labels = listOf(stringResource(R.string.wide_pages_split_auto), stringResource(R.string.wide_pages_split_manual)),
						selectedIndex = if (splitManual) 1 else 0,
						onSelected = { onSplitManualChange(it == 1) },
						enabled = enabled,
					)
				} else {
					FitWidePagesLabel(stringResource(R.string.rotate_wide_pages_direction), enabled)
					SegmentedRow(
						labels = listOf(stringResource(R.string.rotation_clockwise), stringResource(R.string.rotation_counter_clockwise)),
						selectedIndex = if (counterClockwise) 1 else 0,
						onSelected = { onCounterClockwiseChange(it == 1) },
						enabled = enabled,
					)
				}
			}
		}
	}
}

@Composable
private fun FitWidePagesLabel(text: String, enabled: Boolean) {
	Text(
		text = text,
		style = MaterialTheme.typography.labelLarge,
		color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.38f),
		modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
	)
}
