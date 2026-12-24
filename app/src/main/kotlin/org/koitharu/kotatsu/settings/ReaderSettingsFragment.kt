package org.koitharu.kotatsu.settings

import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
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
import org.koitharu.kotatsu.core.prefs.SwipeSensitivity
import org.koitharu.kotatsu.parsers.util.names
import org.koitharu.kotatsu.settings.reader.ReaderBarSettingsFragment
import org.koitharu.kotatsu.settings.compose.ActionSettingsItem
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import org.koitharu.kotatsu.settings.compose.ListSettingsItem
import org.koitharu.kotatsu.settings.compose.NavigationSettingsItem
import org.koitharu.kotatsu.settings.compose.MultiSelectSettingsItem
import org.koitharu.kotatsu.settings.compose.SegmentedRow
import org.koitharu.kotatsu.settings.compose.PreviewChoiceSettingsItem
import org.koitharu.kotatsu.settings.compose.readerModePreviewOptions
import org.koitharu.kotatsu.settings.compose.SegmentedSettingsItem
import org.koitharu.kotatsu.settings.compose.SettingsGroup
import org.koitharu.kotatsu.settings.compose.SettingsScaffold
import org.koitharu.kotatsu.settings.compose.SliderSettingsItem
import org.koitharu.kotatsu.settings.compose.SwitchSettingsItem
import org.koitharu.kotatsu.settings.compose.rememberBooleanPref
import org.koitharu.kotatsu.settings.compose.rememberIntPref
import org.koitharu.kotatsu.settings.compose.rememberPercentPref
import org.koitharu.kotatsu.settings.compose.rememberStringPref
import org.koitharu.kotatsu.settings.compose.rememberStringSetPref

@AndroidEntryPoint
class ReaderSettingsFragment : BaseComposeSettingsFragment(R.string.reader_settings) {

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = ComposeView(requireContext()).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		setContent {
			DropSauceTheme {
				ReaderScreen(
					onTapActions = router::openReaderTapGridSettings,
					onOpenCategories = router::openFavoriteCategories,
					onReaderBar = {
						(activity as? SettingsActivity)?.openFragment(
							ReaderBarSettingsFragment::class.java,
							null,
							isFromRoot = false,
						)
					},
				)
			}
		}
	}

}

@Composable
private fun ReaderScreen(
	onTapActions: () -> Unit,
	onReaderBar: () -> Unit,
	onOpenCategories: () -> Unit,
) {
	val ctx = LocalContext.current

	// Enum-backed entry/value arrays
	val readerModeEntries = remember { ctx.resources.getStringArray(R.array.reader_modes).toList() }
	val readerModeValues = remember { ReaderMode.entries.names().toList() }
	val zoomModeEntries = remember { ctx.resources.getStringArray(R.array.zoom_modes).toList() }
	val zoomModeValues = remember { ZoomMode.entries.names().toList() }
	val readerAnimationEntries = remember { ctx.resources.getStringArray(R.array.reader_animation).toList() }
	val readerAnimationValues = remember { ReaderAnimation.entries.names().toList() }
	val swipeSensitivityEntries = remember { ctx.resources.getStringArray(R.array.swipe_sensitivity).toList() }
	val swipeSensitivityValues = remember { SwipeSensitivity.entries.names().toList() }
	val readerBackgroundEntries = remember { ctx.resources.getStringArray(R.array.reader_backgrounds).toList() }
	val readerBackgroundValues = remember { ReaderBackground.entries.names().toList() }
	val readerCropEntries = remember { ctx.resources.getStringArray(R.array.reader_crop).toList() }
	val readerCropValues = remember { ctx.resources.getStringArray(R.array.values_reader_crop).toList() }
	val orientationEntries = remember { ctx.resources.getStringArray(R.array.screen_orientations).toList() }
	val orientationValues = remember {
		listOf(
			ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED.toString(),
			ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR.toString(),
			ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT.toString(),
			ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE.toString(),
		)
	}

	var readerMode by rememberStringPref(AppSettings.KEY_READER_MODE, ReaderMode.STANDARD.name)
	var readerModeDetect by rememberBooleanPref(AppSettings.KEY_READER_MODE_DETECT, true)
	var zoomMode by rememberStringPref(AppSettings.KEY_ZOOM_MODE, ZoomMode.FIT_CENTER.name)
	var readerZoomButtons by rememberBooleanPref(AppSettings.KEY_READER_ZOOM_BUTTONS, false)
	var doubleTapFill by rememberBooleanPref(AppSettings.KEY_READER_DOUBLE_TAP_FILL, false)
	var bubbleZoom by rememberBooleanPref(AppSettings.KEY_SPEECH_BUBBLE_ZOOM, true)
	var bubbleSize by rememberIntPref(AppSettings.KEY_SPEECH_BUBBLE_SIZE, 1)
	val guidedReading by rememberBooleanPref(AppSettings.KEY_GUIDED_READING, false)
	var webtoonZoom by rememberBooleanPref(AppSettings.KEY_WEBTOON_ZOOM, true)
	var webtoonZoomOut by rememberIntPref(AppSettings.KEY_WEBTOON_ZOOM_OUT, 0)
	var webtoonGaps by rememberBooleanPref(AppSettings.KEY_WEBTOON_GAPS, false)
	var doublePages by rememberBooleanPref(AppSettings.KEY_READER_DOUBLE_PAGES, true)
	var doublePagesFoldable by rememberBooleanPref(AppSettings.KEY_READER_DOUBLE_FOLDABLE, true)
	var doublePagesSensitivity by rememberPercentPref(AppSettings.KEY_READER_DOUBLE_PAGES_SENSITIVITY, 0.5f)
	var readerTapsLtr by rememberBooleanPref(AppSettings.KEY_READER_CONTROL_LTR, false)
	var readerVolumeButtons by rememberBooleanPref(AppSettings.KEY_READER_VOLUME_BUTTONS, false)
	var readerNavigationInverted by rememberBooleanPref(AppSettings.KEY_READER_NAVIGATION_INVERTED, false)
	var readerAnimation by rememberStringPref(AppSettings.KEY_READER_ANIMATION, ReaderAnimation.DEFAULT.name)
	var swipeSensitivity by rememberStringPref(AppSettings.KEY_READER_SWIPE_SENSITIVITY, SwipeSensitivity.DEFAULT.name)
	var webtoonPullGesture by rememberBooleanPref(AppSettings.KEY_WEBTOON_PULL_GESTURE, false)
	var enhancedColors by rememberBooleanPref(AppSettings.KEY_32BIT_COLOR, false)
	var readerOptimize by rememberBooleanPref(AppSettings.KEY_READER_OPTIMIZE, false)
	var readerUpscale by rememberBooleanPref(AppSettings.KEY_READER_UPSCALE, false)
	var readerCrop by rememberStringSetPref(AppSettings.KEY_READER_CROP, emptySet())
	var readerRotateWide by rememberBooleanPref(AppSettings.KEY_READER_ROTATE_WIDE, true)
	var readerRotateWideInvert by rememberBooleanPref(AppSettings.KEY_READER_ROTATE_WIDE_INVERT, false)
	var readerWideSplit by rememberBooleanPref(AppSettings.KEY_READER_WIDE_SPLIT, true)
	var readerWideSplitManual by rememberBooleanPref(AppSettings.KEY_READER_WIDE_SPLIT_MANUAL, true)
	var readerFullscreen by rememberBooleanPref(AppSettings.KEY_READER_FULLSCREEN, true)
	var readerOrientation by rememberStringPref(
		AppSettings.KEY_READER_ORIENTATION,
		ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED.toString(),
	)
	var readerScreenOn by rememberBooleanPref(AppSettings.KEY_READER_SCREEN_ON, true)
	var readerMultitask by rememberBooleanPref(AppSettings.KEY_READER_MULTITASK, false)
	var readerBar by rememberBooleanPref(AppSettings.KEY_READER_BAR, true)
	var chapterJumpDialog by rememberBooleanPref(AppSettings.KEY_CHAPTER_JUMP_DIALOG, true)
	var chapterBlankPage by rememberBooleanPref(AppSettings.KEY_READER_CHAPTER_BLANK_PAGE, false)
	var readerBackground by rememberStringPref(
		AppSettings.KEY_READER_BACKGROUND,
		ReaderBackground.DEFAULT.name,
	)
	var pagesNumbers by rememberBooleanPref(AppSettings.KEY_PAGES_NUMBERS, false)
	var titleTapToRead by rememberBooleanPref(AppSettings.KEY_TITLE_TAP_TO_READ, false)
	var checkDuplicates by rememberBooleanPref(AppSettings.KEY_CHECK_DUPLICATES, true)

	val isWebtoonMode = readerMode == ReaderMode.WEBTOON.name

	SettingsScaffold {
		item {
			SettingsGroup(title = "Mode") {
				item { pos ->
					PreviewChoiceSettingsItem(
						title = stringResource(R.string.default_mode),
						options = readerModePreviewOptions(readerModeEntries),
						selectedIndex = readerModeValues.indexOf(readerMode),
						onSelected = { readerMode = readerModeValues[it] },
						icon = R.drawable.ic_book_page,
						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.detect_reader_mode),
						subtitle = stringResource(R.string.detect_reader_mode_summary),
						checked = readerModeDetect,
						onCheckedChange = { readerModeDetect = it },
						icon = R.drawable.ic_auto_detect,

						shape = pos.shape,
						enabled = !isWebtoonMode,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.title_tap_to_read),
						subtitle = stringResource(R.string.title_tap_to_read_summary),
						checked = titleTapToRead,
						onCheckedChange = { titleTapToRead = it },
						icon = R.drawable.ic_read,

						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.duplicates_check),
						subtitle = stringResource(R.string.duplicates_check_summary),
						checked = checkDuplicates,
						onCheckedChange = { checkDuplicates = it },
						icon = R.drawable.ic_duplicate,

						shape = pos.shape,
					)
				}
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
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			SettingsGroup(title = "Zoom") {
				item { pos ->
					ListSettingsItem(
						title = stringResource(R.string.scale_mode),
						entries = zoomModeEntries,
						entryValues = zoomModeValues,
						selectedValue = zoomMode,
						onValueChange = { zoomMode = it },
						icon = R.drawable.ic_zoom_in,

						shape = pos.shape,
					)
				}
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
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.reader_zoom_buttons),
						subtitle = stringResource(R.string.reader_zoom_buttons_summary),
						checked = readerZoomButtons,
						onCheckedChange = { readerZoomButtons = it },
						icon = R.drawable.ic_add,
						
						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.webtoon_zoom),
						subtitle = stringResource(R.string.webtoon_zoom_summary),
						checked = webtoonZoom,
						onCheckedChange = { webtoonZoom = it },
						icon = R.drawable.ic_pinch,
						
						shape = pos.shape,
					)
				}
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
						enabled = webtoonZoom,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.webtoon_gaps),
						subtitle = stringResource(R.string.webtoon_gaps_summary),
						checked = webtoonGaps,
						onCheckedChange = { webtoonGaps = it },
						icon = R.drawable.ic_move_horizontal,

						shape = pos.shape,
					)
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			SettingsGroup {
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.speech_bubble_zoom),
						subtitle = stringResource(R.string.bubble_zoom_summary),
						checked = bubbleZoom,
						onCheckedChange = { bubbleZoom = it },
						icon = R.drawable.ic_speech_bubble,
						shape = pos.shape,
					)
				}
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
						enabled = bubbleZoom || guidedReading,
					)
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			SettingsGroup(title = "Two pages") {
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.use_two_pages_landscape),
						checked = doublePages,
						onCheckedChange = { doublePages = it },
						icon = R.drawable.ic_split_horizontal,
						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.auto_double_foldable),
						checked = doublePagesFoldable,
						onCheckedChange = { doublePagesFoldable = it },
						icon = R.drawable.ic_devices_fold,
						shape = pos.shape,
					)
				}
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
						enabled = doublePages || doublePagesFoldable,
					)
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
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
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.reader_control_ltr),
						subtitle = stringResource(R.string.reader_control_ltr_summary),
						checked = readerTapsLtr,
						onCheckedChange = { readerTapsLtr = it },
						icon = R.drawable.ic_reader_ltr,
						
						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.switch_pages_volume_buttons),
						subtitle = stringResource(R.string.switch_pages_volume_buttons_summary),
						checked = readerVolumeButtons,
						onCheckedChange = { readerVolumeButtons = it },
						icon = R.drawable.ic_action_skip,
						
						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.reader_navigation_inverted),
						subtitle = stringResource(R.string.reader_navigation_inverted_summary),
						checked = readerNavigationInverted,
						onCheckedChange = { readerNavigationInverted = it },
						icon = R.drawable.ic_revert,
						
						shape = pos.shape,
					)
				}
				item { pos ->
					ListSettingsItem(
						title = stringResource(R.string.single_page_scroll_sensitivity),
						entries = swipeSensitivityEntries,
						entryValues = swipeSensitivityValues,
						selectedValue = swipeSensitivity,
						onValueChange = { swipeSensitivity = it },
						icon = R.drawable.ic_swipe_left,
						shape = pos.shape,
					)
				}
				item { pos ->
					ListSettingsItem(
						title = stringResource(R.string.pages_animation),
						entries = readerAnimationEntries,
						entryValues = readerAnimationValues,
						selectedValue = readerAnimation,
						onValueChange = { readerAnimation = it },
						icon = R.drawable.ic_play,
						
						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.enable_pull_gesture_title),
						subtitle = stringResource(R.string.enable_pull_gesture_summary),
						checked = webtoonPullGesture,
						onCheckedChange = { webtoonPullGesture = it },
						icon = R.drawable.ic_gesture_vertical,
						
						shape = pos.shape,
					)
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			SettingsGroup(title = "Image") {
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.enhanced_colors),
						subtitle = stringResource(R.string.enhanced_colors_summary),
						checked = enhancedColors,
						onCheckedChange = { enhancedColors = it },
						icon = R.drawable.ic_images,
						
						shape = pos.shape,
					)
				}
				if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
					item { pos ->
						SwitchSettingsItem(
							title = stringResource(R.string.reader_upscale),
							subtitle = stringResource(R.string.reader_upscale_summary),
							checked = readerUpscale,
							onCheckedChange = { readerUpscale = it },
							icon = R.drawable.ic_sparkles,

							shape = pos.shape,
						)
					}
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.reader_optimize),
						subtitle = stringResource(R.string.reader_optimize_summary),
						checked = readerOptimize,
						onCheckedChange = { readerOptimize = it },
						icon = R.drawable.ic_filter_funnel,

						shape = pos.shape,
					)
				}
				item { pos ->
					MultiSelectSettingsItem(
						title = stringResource(R.string.crop_pages),
						entries = readerCropEntries,
						entryValues = readerCropValues,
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
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			SettingsGroup(title = "Display") {
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.fullscreen_mode),
						subtitle = stringResource(R.string.reader_fullscreen_summary),
						checked = readerFullscreen,
						onCheckedChange = { readerFullscreen = it },
						icon = R.drawable.ic_expand,
						
						shape = pos.shape,
					)
				}
				item { pos ->
					ListSettingsItem(
						title = stringResource(R.string.screen_orientation),
						entries = orientationEntries,
						entryValues = orientationValues,
						selectedValue = readerOrientation,
						onValueChange = { readerOrientation = it },
						icon = R.drawable.ic_screen_rotation,
						
						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.keep_screen_on),
						subtitle = stringResource(R.string.keep_screen_on_summary),
						checked = readerScreenOn,
						onCheckedChange = { readerScreenOn = it },
						icon = R.drawable.ic_eye,
						
						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.reader_multitask),
						subtitle = stringResource(R.string.reader_multitask_summary),
						checked = readerMultitask,
						onCheckedChange = { readerMultitask = it },
						icon = R.drawable.ic_drawer_menu_open,
						
						shape = pos.shape,
					)
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			SettingsGroup(title = "Reading info") {
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.reader_info_bar),
						subtitle = stringResource(R.string.reader_info_bar_summary),
						checked = readerBar,
						onCheckedChange = { readerBar = it },
						icon = R.drawable.ic_info_outline,
						
						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.chapter_jump_setting_title),
						subtitle = stringResource(R.string.chapter_jump_setting_summary),
						checked = chapterJumpDialog,
						onCheckedChange = { chapterJumpDialog = it },
						icon = R.drawable.ic_eye,

						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.chapter_blank_page_title),
						subtitle = stringResource(R.string.chapter_blank_page_summary),
						checked = chapterBlankPage,
						onCheckedChange = { chapterBlankPage = it },
						icon = R.drawable.ic_chapter_break,
						shape = pos.shape,
					)
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			SettingsGroup(title = "Background") {
				item { pos ->
					ListSettingsItem(
						title = stringResource(R.string.background),
						entries = readerBackgroundEntries,
						entryValues = readerBackgroundValues,
						selectedValue = readerBackground,
						onValueChange = { readerBackground = it },
						icon = R.drawable.ic_appearance,
						
						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.show_pages_numbers),
						subtitle = stringResource(R.string.show_pages_numbers_summary),
						checked = pagesNumbers,
						onCheckedChange = { pagesNumbers = it },
						icon = R.drawable.ic_title,
						
						shape = pos.shape,
					)
				}
			}
		}
		item { Spacer(Modifier.height(24.dp).fillMaxWidth()) }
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
