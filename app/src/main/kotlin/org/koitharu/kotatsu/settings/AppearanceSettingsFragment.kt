package org.koitharu.kotatsu.settings

import android.content.SharedPreferences
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatDelegate
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.MaterialTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.core.util.ext.processLifecycleScope
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import org.koitharu.kotatsu.core.os.AppIcon
import org.koitharu.kotatsu.core.os.AppIconManager
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.main.ui.nav.DrawablePainter
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.LayerDrawable
import org.koitharu.kotatsu.settings.compose.PreviewTile
import org.koitharu.kotatsu.settings.compose.SettingsItem
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.os.AppShortcutManager
import org.koitharu.kotatsu.core.prefs.AppProtectionTimeout
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ColorScheme
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.core.prefs.ScreenshotsPolicy
import org.koitharu.kotatsu.core.prefs.SearchSuggestionType
import org.koitharu.kotatsu.core.ui.util.ActivityRecreationHandle
import org.koitharu.kotatsu.core.util.LocaleComparator
import org.koitharu.kotatsu.core.ui.ThemeSwitchCoverActivity
import org.koitharu.kotatsu.core.util.ext.getLocalesConfig
import org.koitharu.kotatsu.core.util.ext.sortedWithSafe
import org.koitharu.kotatsu.core.util.ext.toList
import org.koitharu.kotatsu.parsers.util.names
import org.koitharu.kotatsu.parsers.util.toTitleCase
import org.koitharu.kotatsu.settings.appearance.PreviewSettingsFragment
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.ColorSchemePickerRow
import org.koitharu.kotatsu.settings.compose.DropSauceFonts
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import org.koitharu.kotatsu.settings.compose.ListSettingsItem
import org.koitharu.kotatsu.settings.compose.MultiSelectSettingsItem
import org.koitharu.kotatsu.settings.compose.NavigationSettingsItem
import org.koitharu.kotatsu.settings.compose.PreviewChoiceSettingsItem
import org.koitharu.kotatsu.settings.compose.ThemeModeChoice
import org.koitharu.kotatsu.settings.compose.ThemeModePickerItem
import org.koitharu.kotatsu.settings.compose.listModePreviewOptions
import org.koitharu.kotatsu.settings.compose.SettingsGroup
import org.koitharu.kotatsu.settings.compose.SettingsScaffold
import org.koitharu.kotatsu.settings.compose.SliderSettingsItem
import org.koitharu.kotatsu.settings.compose.SwitchSettingsItem
import org.koitharu.kotatsu.settings.compose.rememberBooleanPref
import org.koitharu.kotatsu.settings.compose.rememberIntPref
import org.koitharu.kotatsu.settings.compose.rememberReadingIndicatorPref
import org.koitharu.kotatsu.settings.compose.rememberStringPref
import org.koitharu.kotatsu.settings.compose.rememberStringSetPref
import org.koitharu.kotatsu.settings.nav.NavConfigFragment
import org.koitharu.kotatsu.settings.protect.showProtectMethodDialog
import javax.inject.Inject
import org.koitharu.kotatsu.list.ui.GridColumns

@AndroidEntryPoint
class AppearanceSettingsFragment : BaseComposeSettingsFragment(R.string.appearance) {

	@Inject
	lateinit var settings: AppSettings

	@Inject
	lateinit var activityRecreationHandle: ActivityRecreationHandle

	@Inject
	lateinit var appShortcutManager: AppShortcutManager

	private var pendingProtectState: Boolean? = null
	private var isHandlingThemeSwitch = false

	// Mirror the legacy fragment behavior: color / AMOLED toggles must trigger an activity
	// recreation so the new color scheme takes effect immediately.
	private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
		when (key) {
			AppSettings.KEY_APP_ICON -> activity?.takeUnless {
				// e.g. Default in dark mode -> Static: the same launcher entry, so nothing to close for
				AppIconManager.isApplied(it, settings)
			}?.let { activity ->
				// Android closes a task opened from the icon being switched off anyway, so close it ourselves
				// first instead of letting it fall apart screen by screen.
				val context = activity.applicationContext
				activity.finishAffinity()
				activity.finishAndRemoveTask()
				processLifecycleScope.launch(Dispatchers.Default) {
					AppIconManager.apply(context, settings)
				}
			}
			AppSettings.KEY_THEME_AMOLED -> {
				if (!isHandlingThemeSwitch) {
					activityRecreationHandle.recreateAll()
				}
			}
			AppSettings.KEY_COLOR_THEME,
			AppSettings.KEY_UI_SCALE -> {
				activityRecreationHandle.recreateAll()
			}
			AppSettings.KEY_USE_SYSTEM_FONT -> {
				DropSauceFonts.useSystemFont = settings.isSystemFontEnabled
				activityRecreationHandle.recreateAll()
			}
			AppSettings.KEY_APP_LOCALE -> {
				AppCompatDelegate.setApplicationLocales(settings.appLocales)
			}
		}
	}

	private fun onThemeChoiceSelected(choice: ThemeModeChoice) {
		val targetMode = when (choice) {
			ThemeModeChoice.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
			ThemeModeChoice.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
			ThemeModeChoice.DARK, ThemeModeChoice.BLACK -> AppCompatDelegate.MODE_NIGHT_YES
		}
		val targetAmoled = choice == ThemeModeChoice.BLACK
		val modeChanged = settings.theme != targetMode
		val amoledChanged = settings.isAmoledTheme != targetAmoled
		if (!modeChanged && !amoledChanged) return
		val applyPrefs = {
			isHandlingThemeSwitch = true
			try {
				if (amoledChanged) settings.setAmoledTheme(targetAmoled)
				if (modeChanged) settings.setTheme(targetMode)
			} finally {
				isHandlingThemeSwitch = false
			}
		}
		val host = activity
		if (host == null) {
			applyPrefs()
			if (amoledChanged) activityRecreationHandle.recreateAll()
			return
		}
		ThemeSwitchCoverActivity.switchTheme(
			activity = host,
			mode = targetMode,
			needsRecreate = amoledChanged,
			onBeforeApply = applyPrefs,
			onRecreate = {
				activityRecreationHandle.recreateAll(immediateTarget = host, fadeIn = false)
			},
		)
	}

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = ComposeView(requireContext()).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		setContent {
			DropSauceTheme {
				AppearanceScreen(
					dynamicShortcutsAvailable = appShortcutManager.isDynamicShortcutsAvailable(),
					onThemeChoiceSelected = ::onThemeChoiceSelected,
					onOpenDetailsAppearance = {
						(activity as? SettingsActivity)?.openFragment(
							PreviewSettingsFragment::class.java,
							null,
							isFromRoot = false,
						)
					},
					onOpenNavConfig = {
						(activity as? SettingsActivity)?.openFragment(
							NavConfigFragment::class.java,
							null,
							isFromRoot = false,
						)
					},
					onProtectToggle = ::onProtectToggle,
				)
			}
		}
	}

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		settings.subscribe(prefListener)
	}

	override fun onDestroyView() {
		settings.unsubscribe(prefListener)
		if (pendingProtectState != null) {
			pendingProtectState = null
		}
		super.onDestroyView()
	}

	private fun isAuthenticationSupported(): Boolean {
		val manager = context?.let { BiometricManager.from(it) } ?: return false
		return manager.canAuthenticate(BIOMETRIC_WEAK or DEVICE_CREDENTIAL) == BIOMETRIC_SUCCESS
	}

	/**
	 * Entry point for the "Require unlock" switch. Turning it off clears any PIN and disables the
	 * lock; turning it on opens the M3E method chooser (device auth vs. custom PIN).
	 */
	private fun onProtectToggle(enable: Boolean) {
		if (!enable) {
			settings.isAppProtectionEnabled = false
			settings.clearAppPassword()
			return
		}
		showProtectMethodDialog(
			activity = requireActivity(),
			deviceAuthSupported = isAuthenticationSupported(),
			onSelectDevice = { startProtectionAuthentication(true) },
			onPinConfirmed = { pin ->
				settings.setAppPassword(pin)
				settings.isAppProtectionEnabled = true
			},
		)
	}

	private fun startProtectionAuthentication(requestedState: Boolean): Boolean {
		if (!isAuthenticationSupported() || !isAdded) return false
		val executor = context?.let { ContextCompat.getMainExecutor(it) } ?: return false
		pendingProtectState = requestedState
		val prompt = BiometricPrompt(this, executor, object : BiometricPrompt.AuthenticationCallback() {
			override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
				val state = pendingProtectState ?: return
				// Device/biometric mode — make sure no stale PIN keeps this in PIN mode.
				settings.clearAppPassword()
				settings.isAppProtectionEnabled = state
				pendingProtectState = null
			}

			override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
				// keep current state on failure — read-back triggers Compose re-render via
				// the SharedPreferences listener.
				pendingProtectState = null
			}
		})
		val promptInfo = BiometricPrompt.PromptInfo.Builder()
			.setTitle(getString(R.string.app_name))
			.setSubtitle(getString(R.string.require_unlock))
			.setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)
			.setConfirmationRequired(false)
			.build()
		prompt.authenticate(promptInfo)
		return true
	}
}

@Composable
private fun AppearanceScreen(
	dynamicShortcutsAvailable: Boolean,
	onThemeChoiceSelected: (ThemeModeChoice) -> Unit,
	onOpenDetailsAppearance: () -> Unit,
	onOpenNavConfig: () -> Unit,
	onProtectToggle: (Boolean) -> Unit,
) {
	val ctx = LocalContext.current

	// Enum-backed array sources (top section only; below-the-fold sections load lazily in their items)
	val followSystemLabel = stringResource(R.string.follow_system)
	val cachedLocales = remember { getCachedAppLocales(ctx) }
	val localeEntries = remember(followSystemLabel, cachedLocales) {
		listOf(followSystemLabel) + cachedLocales.map { it.first }
	}
	val localeValues = remember(cachedLocales) {
		listOf("") + cachedLocales.map { it.second }
	}

	// Bound preferences
	var colorScheme by rememberStringPref(AppSettings.KEY_COLOR_THEME, ColorScheme.default.name)
	val theme by rememberStringPref(AppSettings.KEY_THEME, "-1")
	val amoled by rememberBooleanPref(AppSettings.KEY_THEME_AMOLED, false)
	var appIcon by rememberStringPref(AppSettings.KEY_APP_ICON, AppIcon.STATIC.name)
	var uiScale by rememberIntPref(AppSettings.KEY_UI_SCALE, 100)
	var useSystemFont by rememberBooleanPref(AppSettings.KEY_USE_SYSTEM_FONT, false)
	var hapticFeedback by rememberBooleanPref(AppSettings.KEY_HAPTIC_FEEDBACK, true)
	var hideStatusBar by rememberBooleanPref(AppSettings.KEY_HIDE_STATUS_BAR, false)
	var locale by rememberStringPref(AppSettings.KEY_APP_LOCALE, "")
	var listMode by rememberStringPref(AppSettings.KEY_LIST_MODE, ListMode.GRID.name)
	var gridSize by rememberIntPref(AppSettings.KEY_GRID_SIZE, 100)
	var quickFilter by rememberBooleanPref(AppSettings.KEY_QUICK_FILTER, true)
	var rememberFilters by rememberBooleanPref(AppSettings.KEY_REMEMBER_FILTERS, false)
	var listCheckpoint by rememberBooleanPref(AppSettings.KEY_LIST_CHECKPOINT, true)
	var readingIndicator by rememberReadingIndicatorPref(AppSettings.KEY_PROGRESS_INDICATORS)
	var descriptionCollapse by rememberBooleanPref(AppSettings.KEY_COLLAPSE_DESCRIPTION, true)
	var pagesTab by rememberBooleanPref(AppSettings.KEY_PAGES_TAB, true)
	var detailsTab by rememberStringPref(AppSettings.KEY_DETAILS_TAB, "-1")
	var mainFab by rememberBooleanPref(AppSettings.KEY_MAIN_FAB, true)
	var navLabels by rememberBooleanPref(AppSettings.KEY_NAV_LABELS, true)
	var navPinned by rememberBooleanPref(AppSettings.KEY_NAV_PINNED, true)
	var navLegacy by rememberBooleanPref(AppSettings.KEY_NAV_LEGACY, false)
	var barBlur by rememberBooleanPref(AppSettings.KEY_BAR_BLUR, true)
	var exitConfirm by rememberBooleanPref(AppSettings.KEY_EXIT_CONFIRM, false)
	var dynamicShortcuts by rememberBooleanPref(AppSettings.KEY_SHORTCUTS, true)

	var protectApp by rememberBooleanPref(AppSettings.KEY_PROTECT_APP, false)
	var protectAppTimeout by rememberStringPref(
		AppSettings.KEY_PROTECT_APP_TIMEOUT,
		AppProtectionTimeout.INSTANT.name,
	)
	var screenshotsPolicy by rememberStringPref(
		AppSettings.KEY_SCREENSHOTS_POLICY,
		ScreenshotsPolicy.BLOCK_INCOGNITO.name,
	)

	SettingsScaffold {
		// The color scheme picker is its own inline widget (horizontal cards), rendered
		// directly here rather than via a SettingsGroup row.
		item {
			ColorSchemePickerRow(
				title = stringResource(R.string.color_theme),
				selectedValue = colorScheme,
				onValueChange = { colorScheme = it },
				shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
			)
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			val selectedThemeChoice = when (theme.toIntOrNull()) {
				AppCompatDelegate.MODE_NIGHT_NO -> ThemeModeChoice.LIGHT
				AppCompatDelegate.MODE_NIGHT_YES -> if (amoled) ThemeModeChoice.BLACK else ThemeModeChoice.DARK
				else -> ThemeModeChoice.SYSTEM
			}
			val isSystemDark = isSystemInDarkTheme()
			val isDarkActive = when (selectedThemeChoice) {
				ThemeModeChoice.DARK, ThemeModeChoice.BLACK -> true
				ThemeModeChoice.LIGHT -> false
				ThemeModeChoice.SYSTEM -> isSystemDark
			}
			SettingsGroup(title = "Theme") {
				item { pos ->
					ThemeModePickerItem(
						selected = selectedThemeChoice,
						onSelected = onThemeChoiceSelected,
						shape = pos.shape,
					)
				}
				item { pos ->
					SettingsItem(
						title = stringResource(R.string.app_icon),
						supporting = {
							Column {
								Text(
									text = stringResource(R.string.app_icon_follows_theme),
									style = MaterialTheme.typography.bodySmall,
								)
								Text(
									text = stringResource(R.string.app_icon_summary),
									style = MaterialTheme.typography.bodySmall,
									color = MaterialTheme.colorScheme.error,
								)
							}
						},
						icon = R.drawable.ic_app_icon,
						shape = pos.shape,
						below = {
							AppIconPicker(
								selected = appIcon,
								scheme = ColorScheme.entries.find { it.name == colorScheme } ?: ColorScheme.default,
								isDark = isDarkActive,
								isOled = amoled,
								onSelect = { appIcon = it },
							)
						},
					)
				}
				item { pos ->
					ListSettingsItem(
						title = stringResource(R.string.language),
						entries = localeEntries,
						entryValues = localeValues,
						selectedValue = locale,
						onValueChange = { locale = it },
						icon = R.drawable.ic_language,

						shape = pos.shape,
					)
				}
				item { pos ->
					SliderSettingsItem(
						title = stringResource(R.string.ui_scale),
						value = uiScale,
						valueFrom = 80,
						valueTo = 120,
						stepSize = 10,
						valueLabel = { v ->
							when {
								v <= 80 -> ctx.getString(R.string.ui_scale_smallest)
								v < 100 -> ctx.getString(R.string.ui_scale_smaller)
								v == 100 -> ctx.getString(R.string.ui_scale_default)
								v < 120 -> ctx.getString(R.string.ui_scale_larger)
								else -> ctx.getString(R.string.ui_scale_largest)
							}
						},
						onValueChange = { uiScale = it },
						icon = R.drawable.ic_zoom_in,
						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.haptic_feedback),
						subtitle = stringResource(R.string.haptic_feedback_summary),
						checked = hapticFeedback,
						onCheckedChange = { hapticFeedback = it },
						icon = R.drawable.ic_haptic,

						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.hide_status_bar),
						subtitle = stringResource(R.string.hide_status_bar_summary),
						checked = hideStatusBar,
						onCheckedChange = { hideStatusBar = it },
						icon = R.drawable.ic_eye_off,

						shape = pos.shape,
					)
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			// Same names as the display options sheet on the lists themselves.
			val listModeEntries = remember {
				listOf(R.string.compact, R.string.detailed_list, R.string.grid, R.string.cover_only).map(ctx::getString)
			}
			val listModeValues = remember { ListMode.entries.names().toList() }
			val gridWidth = remember { GridColumns.referenceWidth(ctx.resources) }
			val maxGridColumns = remember { GridColumns.maxColumns(ctx.resources, gridWidth) }
			val readingIndicatorEntries = remember {
				ctx.resources.getStringArray(R.array.reading_indicator_modes).toList()
			}
			val readingIndicatorValues = remember {
				ctx.resources.getStringArray(R.array.values_reading_indicator_modes).toList()
			}
			val badgeEntries = remember { ctx.resources.getStringArray(R.array.list_badges).toList() }
			val badgeValues = remember { ctx.resources.getStringArray(R.array.values_list_badges).toList() }
			val badgeDefaults = remember { ctx.resources.getStringArray(R.array.values_list_badges_default).toSet() }
			var mangaListBadges by rememberStringSetPref(AppSettings.KEY_MANGA_LIST_BADGES, badgeDefaults)
			SettingsGroup(title = stringResource(R.string.manga_list)) {
				item { pos ->
					PreviewChoiceSettingsItem(
						title = stringResource(R.string.list_mode),
						options = listModePreviewOptions(listModeEntries),
						selectedIndex = listModeValues.indexOf(listMode),
						onSelected = { listMode = listModeValues[it] },
						icon = R.drawable.ic_list,
						shape = pos.shape,
					)
				}
				item { pos ->
					// Picked as items per row, bigger covers to the right; stored as the matching size.
					val columns = GridColumns.columnsFor(ctx.resources, gridWidth, gridSize / 100f)
					SliderSettingsItem(
						title = stringResource(R.string.grid_size),
						value = maxGridColumns + 1 - columns,
						valueFrom = 1,
						valueTo = maxGridColumns,
						stepSize = 1,
						valueLabel = { position ->
							val count = maxGridColumns + 1 - position
							ctx.resources.getQuantityString(R.plurals.items_per_row, count, count)
						},
						onValueChange = { position ->
							val count = maxGridColumns + 1 - position
							if (count != columns) {
								gridSize = GridColumns.gridSizeFor(ctx.resources, gridWidth, count)
							}
						},
						icon = R.drawable.ic_grid,
						
						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.show_quick_filters),
						subtitle = stringResource(R.string.show_quick_filters_summary),
						checked = quickFilter,
						onCheckedChange = { quickFilter = it },
						icon = R.drawable.ic_filter_menu,

						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.remember_filters),
						subtitle = stringResource(R.string.remember_filters_summary),
						checked = rememberFilters,
						onCheckedChange = { rememberFilters = it },
						icon = R.drawable.ic_save_clock,
						shape = pos.shape,
						enabled = quickFilter,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.list_checkpoint_settings),
						subtitle = stringResource(R.string.list_checkpoint_settings_summary),
						checked = listCheckpoint,
						onCheckedChange = { listCheckpoint = it },
						icon = R.drawable.ic_jump_back,

						shape = pos.shape,
					)
				}
				item { pos ->
					ListSettingsItem(
						title = stringResource(R.string.show_reading_indicators),
						entries = readingIndicatorEntries,
						entryValues = readingIndicatorValues,
						selectedValue = readingIndicator,
						onValueChange = { readingIndicator = it },
						icon = R.drawable.ic_history,

						shape = pos.shape,
					)
				}
				item { pos ->
					MultiSelectSettingsItem(
						title = stringResource(R.string.badges_in_lists),
						entries = badgeEntries,
						entryValues = badgeValues,
						selectedValues = mangaListBadges,
						onValuesChange = { mangaListBadges = it },
						icon = R.drawable.ic_tag,
						
						shape = pos.shape,
					)
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			val detailsTabEntries = remember { ctx.resources.getStringArray(R.array.details_tabs).toList() }
			val detailsTabValues = remember { ctx.resources.getStringArray(R.array.details_tabs_values).toList() }
			SettingsGroup(title = stringResource(R.string.details)) {
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.collapse_long_description),
						checked = descriptionCollapse,
						onCheckedChange = { descriptionCollapse = it },
						icon = R.drawable.ic_expand,

						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.show_pages_thumbs),
						subtitle = stringResource(R.string.show_pages_thumbs_summary),
						checked = pagesTab,
						onCheckedChange = { pagesTab = it },
						icon = R.drawable.ic_images,
						
						shape = pos.shape,
					)
				}
				item { pos ->
					ListSettingsItem(
						title = stringResource(R.string.default_tab),
						entries = detailsTabEntries,
						entryValues = detailsTabValues,
						selectedValue = detailsTab,
						onValueChange = { detailsTab = it },
						icon = R.drawable.ic_list_group,
						
						shape = pos.shape,
						enabled = pagesTab,
					)
				}
				item { pos ->
					NavigationSettingsItem(
						title = stringResource(R.string.details_appearance),
						subtitle = stringResource(R.string.details_appearance_summary),
						icon = R.drawable.ic_list_detailed,
						
						shape = pos.shape,
						onClick = onOpenDetailsAppearance,
					)
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			val searchSuggestionEntries = remember {
				SearchSuggestionType.entries.map { ctx.getString(it.titleResId) }
			}
			val searchSuggestionValues = remember { SearchSuggestionType.entries.names().toList() }
			// Same default as AppSettings.searchSuggestionTypes: every type on until picked otherwise.
			var searchSuggestions by rememberStringSetPref(
				AppSettings.KEY_SEARCH_SUGGESTION_TYPES,
				searchSuggestionValues.toSet(),
			)
			SettingsGroup(title = stringResource(R.string.main_screen)) {
				item { pos ->
					MultiSelectSettingsItem(
						title = stringResource(R.string.search_suggestions),
						entries = searchSuggestionEntries,
						entryValues = searchSuggestionValues,
						selectedValues = searchSuggestions,
						onValuesChange = { searchSuggestions = it },
						icon = R.drawable.ic_suggestion,
						
						shape = pos.shape,
					)
				}
				item { pos ->
					NavigationSettingsItem(
						title = stringResource(R.string.main_screen_sections),
						icon = R.drawable.ic_drawer_menu,
						
						shape = pos.shape,
						onClick = onOpenNavConfig,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.main_screen_fab),
						subtitle = stringResource(R.string.main_screen_fab_summary),
						checked = mainFab,
						onCheckedChange = { mainFab = it },
						icon = R.drawable.ic_read,

						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.show_labels_in_navbar),
						checked = navLabels,
						onCheckedChange = { navLabels = it },
						icon = R.drawable.ic_title,
						
						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.use_legacy_navigation_bar),
						subtitle = stringResource(R.string.use_legacy_navigation_bar_summary),
						checked = navLegacy,
						onCheckedChange = { navLegacy = it },
						icon = R.drawable.ic_bottom_navigation,

						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.bar_blur),
						subtitle = stringResource(R.string.bar_blur_summary),
						checked = barBlur,
						onCheckedChange = { barBlur = it },
						icon = R.drawable.ic_blur,
						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.use_system_font),
						subtitle = stringResource(R.string.use_system_font_summary),
						checked = useSystemFont,
						onCheckedChange = { useSystemFont = it },
						icon = R.drawable.ic_system_font,
						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.pin_navigation_ui),
						subtitle = stringResource(R.string.pin_navigation_ui_summary),
						checked = navPinned,
						onCheckedChange = { navPinned = it },
						icon = R.drawable.ic_pin,
						
						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.exit_confirmation),
						subtitle = stringResource(R.string.exit_confirmation_summary),
						checked = exitConfirm,
						onCheckedChange = { exitConfirm = it },
						icon = R.drawable.ic_alert_outline,
						
						shape = pos.shape,
					)
				}
				if (dynamicShortcutsAvailable) {
					item { pos ->
						SwitchSettingsItem(
							title = stringResource(R.string.history_shortcuts),
							subtitle = stringResource(R.string.history_shortcuts_summary),
							checked = dynamicShortcuts,
							onCheckedChange = { dynamicShortcuts = it },
							icon = R.drawable.ic_shortcut,
							
							shape = pos.shape,
						)
					}
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			// PIN works without a device screen lock, so the option is always available; the method
			// chooser greys out the device-auth choice when biometric/credential auth is unsupported.
			val protectAppSummary = stringResource(R.string.require_unlock_summary)
			val protectTimeoutEntries = remember {
				AppProtectionTimeout.entries.map { ctx.getString(it.titleResId) }
			}
			val protectTimeoutValues = remember { AppProtectionTimeout.entries.names().toList() }
			val screenshotsPolicyEntries = remember {
				ctx.resources.getStringArray(R.array.screenshots_policy).toList()
			}
			val screenshotsPolicyValues = remember { ScreenshotsPolicy.entries.names().toList() }
			SettingsGroup(title = stringResource(R.string.privacy)) {
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.require_unlock),
						subtitle = protectAppSummary,
						checked = protectApp,
						onCheckedChange = { requested ->
							// The actual pref write happens in the fragment's callback after the
							// user picks a lock method (or confirms a PIN).
							onProtectToggle(requested)
						},
						icon = R.drawable.ic_lock,

						shape = pos.shape,
					)
				}
				item { pos ->
					ListSettingsItem(
						title = stringResource(R.string.require_unlock_after),
						entries = protectTimeoutEntries,
						entryValues = protectTimeoutValues,
						selectedValue = protectAppTimeout,
						onValueChange = { protectAppTimeout = it },
						icon = R.drawable.ic_timer,

						shape = pos.shape,
						enabled = protectApp,
					)
				}
				item { pos ->
					ListSettingsItem(
						title = stringResource(R.string.screenshots_policy),
						entries = screenshotsPolicyEntries,
						entryValues = screenshotsPolicyValues,
						selectedValue = screenshotsPolicy,
						onValueChange = { screenshotsPolicy = it },
						icon = R.drawable.ic_eye,
						
						shape = pos.shape,
					)
				}
			}
		}
		item { Spacer(Modifier.height(24.dp).fillMaxWidth()) }
	}
}

/** The launcher icons as tiles, in the app's current look, drawn from the launcher's own icon layers. */
@Composable
private fun AppIconPicker(
	selected: String,
	scheme: ColorScheme,
	isDark: Boolean,
	isOled: Boolean,
	onSelect: (String) -> Unit,
) {
	val haptic = rememberHapticEffect()
	val context = LocalContext.current
	Row(
		modifier = Modifier.fillMaxWidth(),
		horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		AppIcon.entries.forEach { icon ->
			val labelRes = when (icon) {
				AppIcon.STATIC -> R.string.app_icon_static
				AppIcon.DEFAULT -> R.string.app_icon_default
				AppIcon.THEMED -> R.string.app_icon_themed
				AppIcon.MONO -> R.string.app_icon_mono
			}
			val res = AppIconManager.iconRes(icon, scheme, isDark, isOled)
			// Both layers edge to edge, so the tile's own rounded shape is the icon's shape.
			val painter = remember(context, res, scheme) {
				if (icon == AppIcon.THEMED && (scheme == ColorScheme.DEFAULT || scheme == ColorScheme.EXPRESSIVE)) {
					loadAppIconPainter(context, res)
				} else {
					appIconPainterCache.getOrPut(res) { loadAppIconPainter(context.applicationContext, res) }
				}
			}
			PreviewTile(
				label = stringResource(labelRes),
				selected = icon.name == selected,
				enabled = true,
				onClick = {
					haptic(HapticEffect.CONFIRM)
					onSelect(icon.name)
				},
				aspectRatio = 1f,
				modifier = Modifier
					.weight(1f, fill = false)
					.widthIn(max = 64.dp),
			) {
				Image(
					painter = painter,
					contentDescription = null,
					modifier = Modifier.matchParentSize(),
				)
			}
			if (icon == AppIcon.STATIC) {
				// Static keeps the icon fixed, so it sits apart on the left from the dynamic choices.
				VerticalDivider(modifier = Modifier.padding(top = 8.dp).height(48.dp))
			}
		}
	}
}

private var cachedAppLocales: List<Pair<String, String>>? = null

private fun getCachedAppLocales(context: android.content.Context): List<Pair<String, String>> {
	cachedAppLocales?.let { return it }
	val loaded = context.getLocalesConfig().toList().sortedWithSafe(LocaleComparator()).map {
		it.getDisplayName(it).toTitleCase(it) to it.toLanguageTag()
	}
	cachedAppLocales = loaded
	return loaded
}

private val appIconPainterCache = HashMap<Int, DrawablePainter>()

private fun loadAppIconPainter(context: android.content.Context, resId: Int): DrawablePainter {
	val adaptive = ContextCompat.getDrawable(context, resId) as AdaptiveIconDrawable
	return DrawablePainter(LayerDrawable(arrayOf(adaptive.background, adaptive.foreground)))
}
