package org.koitharu.kotatsu.settings.sources

import android.content.pm.PackageManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.BuildConfig
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.explore.data.MangaSourcesRepository
import org.koitharu.kotatsu.explore.data.ExtensionLayout
import org.koitharu.kotatsu.explore.data.SourcesSortOrder
import org.koitharu.kotatsu.extensions.install.ShizukuExtensionInstaller
import org.koitharu.kotatsu.parsers.util.names
import org.koitharu.kotatsu.settings.SettingsActivity
import org.koitharu.kotatsu.settings.compose.ActionSettingsItem
import org.koitharu.kotatsu.settings.compose.CategoryPalette
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import org.koitharu.kotatsu.settings.compose.PlainInfoSettingsItem
import org.koitharu.kotatsu.settings.compose.ListSettingsItem
import org.koitharu.kotatsu.settings.compose.SegmentedSettingsItem
import org.koitharu.kotatsu.settings.compose.SettingsGroup
import org.koitharu.kotatsu.settings.compose.SettingsScaffold
import org.koitharu.kotatsu.settings.compose.SwitchSettingsItem
import org.koitharu.kotatsu.settings.compose.rememberBooleanPref
import org.koitharu.kotatsu.settings.compose.rememberIntPref
import org.koitharu.kotatsu.settings.compose.rememberStringPref
import org.koitharu.kotatsu.parsers.model.SortOrder
import org.koitharu.kotatsu.settings.sources.migration.BrokenSourcesMigrationFragment
import rikka.shizuku.Shizuku
import javax.inject.Inject
import org.koitharu.kotatsu.core.model.ContentWarning

@AndroidEntryPoint
class ExtensionsSettingsFragment : BaseComposeSettingsFragment(R.string.extensions) {

	@Inject
	lateinit var settings: AppSettings

	@Inject
	lateinit var shizukuInstaller: ShizukuExtensionInstaller

	@Inject
	lateinit var sourcesRepository: MangaSourcesRepository

	private val shizukuPermissionListener = object : Shizuku.OnRequestPermissionResultListener {
		override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
			if (requestCode != SHIZUKU_PERMISSION_REQUEST_CODE) return
			runCatching { Shizuku.removeRequestPermissionResultListener(this) }
			if (grantResult == PackageManager.PERMISSION_GRANTED) {
				settings.isShizukuInstallerEnabled = true
			} else {
				settings.isShizukuInstallerEnabled = false
				Toast.makeText(requireContext(), R.string.shizuku_permission_denied, Toast.LENGTH_LONG).show()
			}
		}
	}

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = ComposeView(requireContext()).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		setContent {
			DropSauceTheme {
				ExtensionsScreen(
					onOpenCatalog = { router.openSourcesCatalog() },
					onOpenStores = router::openExtensionStores,
					onOpenBrokenSourcesMigration = {
						(requireActivity() as SettingsActivity).openFragment(
							BrokenSourcesMigrationFragment::class.java,
							args = null,
							isFromRoot = false,
						)
					},
					onShizukuChanged = ::setShizukuEnabled,
					onSandboxEnabled = ::onSandboxEnabled,
					browseSortOrder = settings.defaultBrowseSortOrder,
					onBrowseSortOrderChanged = ::setDefaultBrowseSortOrder,
					contentFilter = settings.contentFilter,
				)
			}
		}
	}

	override fun onDestroy() {
		runCatching { Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener) }
		super.onDestroy()
	}

	override fun onResume() {
		super.onResume()
		if (!settings.isShizukuInstallerEnabled) return
		if (!shizukuInstaller.isInstalled) {
			settings.isShizukuInstallerEnabled = false
			return
		}
		val binderReady = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
		if (
			binderReady &&
			runCatching {
				Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED
			}.getOrDefault(true)
		) {
			settings.isShizukuInstallerEnabled = false
		}
	}

	/** Rewrites every installed extension's stored sort — off the main thread, it touches many files. */
	private fun setDefaultBrowseSortOrder(order: SortOrder) {
		viewLifecycleOwner.lifecycleScope.launch(Dispatchers.Default) {
			sourcesRepository.setDefaultBrowseSortOrder(order)
		}
	}

	private fun onSandboxEnabled() {
		router.openSourcesCatalog(autoMigrate = true)
	}

	private fun setShizukuEnabled(enabled: Boolean) {
		if (!enabled) {
			settings.isShizukuInstallerEnabled = false
			return
		}
		when {
			!shizukuInstaller.isInstalled -> {
				Toast.makeText(requireContext(), R.string.shizuku_not_installed, Toast.LENGTH_LONG).show()
			}
			!runCatching { Shizuku.pingBinder() }.getOrDefault(false) -> {
				Toast.makeText(requireContext(), R.string.shizuku_not_running, Toast.LENGTH_LONG).show()
			}
			runCatching {
				Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
			}.getOrDefault(false) -> {
				settings.isShizukuInstallerEnabled = true
			}
			else -> runCatching {
				Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
				Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
			}.onFailure {
				Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
				Toast.makeText(requireContext(), R.string.shizuku_permission_denied, Toast.LENGTH_LONG).show()
			}
		}
	}

	private companion object {
		const val SHIZUKU_PERMISSION_REQUEST_CODE = 14045
	}
}

@Composable
private fun ExtensionsScreen(
	onOpenCatalog: () -> Unit,
	onOpenStores: () -> Unit,
	onOpenBrokenSourcesMigration: () -> Unit,
	onShizukuChanged: (Boolean) -> Unit,
	onSandboxEnabled: () -> Unit,
	browseSortOrder: SortOrder,
	onBrowseSortOrderChanged: (SortOrder) -> Unit,
	contentFilter: ContentWarning,
) {
	val ctx = LocalContext.current
	val colors = CategoryPalette.forKey("extensions")
	val sortEntries = remember {
		SourcesSortOrder.entries.map { ctx.getString(it.titleResId) }
	}
	val sortValues = remember { SourcesSortOrder.entries.names().toList() }
	val incognitoEntries = remember {
		ctx.resources.getStringArray(R.array.incognito_nsfw_options).toList()
	}
	val incognitoValues = remember {
		ctx.resources.getStringArray(R.array.incognito_nsfw_values).toList()
	}

	var sortOrder by rememberStringPref(AppSettings.KEY_SOURCES_ORDER, SourcesSortOrder.ALPHABETIC.name)
	var layoutName by rememberStringPref(AppSettings.KEY_SOURCES_LAYOUT, ExtensionLayout.CHIPS.name)
	val layouts = remember { ExtensionLayout.entries }
	val layoutLabels = listOf(stringResource(R.string.chips), stringResource(R.string.grid), stringResource(R.string.list))
	var gridColumns by rememberIntPref(AppSettings.KEY_SOURCES_GRID_COLUMNS, 4)
	val gridColumnOptions = remember { listOf(3, 4, 5) }
	// Most permissive first, the same order the store's filter chip cycles through
	val contentFilterLevels = remember { ContentWarning.entries.reversed() }
	val contentFilterLabels = contentFilterLevels.map { stringResource(it.filterTitleResId) }
	// Seeded from AppSettings so the old "Disable NSFW" choice shows until this is first changed.
	var contentFilterName by rememberStringPref(AppSettings.KEY_CONTENT_FILTER, contentFilter.name)
	var incognitoNsfw by rememberStringPref(AppSettings.KEY_INCOGNITO_NSFW, "ASK")
	val shizukuEnabled by rememberBooleanPref(AppSettings.KEY_SHIZUKU_INSTALLER, false)
	var privateEnabled by rememberBooleanPref(AppSettings.KEY_PRIVATE_INSTALLER, false)
	// F-Droid only allows updates that install by themselves when the user turns them on; elsewhere they always do.
	val isFdroid = BuildConfig.FLAVOR == "fdroid"
	var autoUpdateExtensions by rememberBooleanPref(AppSettings.KEY_AUTO_UPDATE_EXTENSIONS, false)
	var browseSort by remember { mutableStateOf(browseSortOrder) }
	val browseSortOptions = remember { listOf(SortOrder.POPULARITY, SortOrder.UPDATED) }
	// "Latest" rather than titleRes' "Updated": it is the name the extensions' own browse tab uses.
	val browseSortLabels = listOf(stringResource(R.string.popular), stringResource(R.string.latest))
	var updateNotifications by rememberBooleanPref(AppSettings.KEY_EXTENSION_UPDATE_NOTIFICATIONS, true)

	SettingsScaffold {
		item {
			SettingsGroup(title = "Catalog") {
				item { pos ->
					ActionSettingsItem(
						title = stringResource(R.string.manage_extensions),
						subtitle = stringResource(R.string.manage_extensions_summary),
						icon = R.drawable.ic_download,
						
						shape = pos.shape,
						onClick = onOpenCatalog,
					)
				}
				item { pos ->
					ActionSettingsItem(
						title = stringResource(R.string.extension_stores),
						subtitle = stringResource(R.string.manage_stores_summary),
						icon = R.drawable.ic_storefront,
						shape = pos.shape,
						onClick = onOpenStores,
					)
				}
				item { pos ->
					ActionSettingsItem(
						title = stringResource(R.string.migrate_extensions),
						subtitle = stringResource(R.string.migrate_extensions_summary),
						icon = R.drawable.ic_migrate,
						shape = pos.shape,
						onClick = onOpenBrokenSourcesMigration,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.private_extensions),
						subtitle = stringResource(R.string.private_extensions_summary),
						checked = privateEnabled,
						onCheckedChange = {
							privateEnabled = it
							if (it) onSandboxEnabled()
						},
						icon = R.drawable.ic_shield,
						shape = pos.shape,
					)
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			SettingsGroup(title = stringResource(R.string.appearance)) {
				item { pos ->
					ListSettingsItem(
						title = stringResource(R.string.sort_order),
						entries = sortEntries,
						entryValues = sortValues,
						// The removed "Manual" order may still be saved; it now reads as by name.
						selectedValue = sortOrder.takeIf { it in sortValues } ?: SourcesSortOrder.ALPHABETIC.name,
						onValueChange = { sortOrder = it },
						icon = R.drawable.ic_sort_asc,
						
						shape = pos.shape,
					)
				}
				item { pos ->
					SegmentedSettingsItem(
						title = stringResource(R.string.extension_layout),
						labels = layoutLabels,
						selectedIndex = layouts.indexOfFirst { it.name == layoutName }.coerceAtLeast(0),
						onSelected = { layoutName = layouts[it].name },
						icon = R.drawable.ic_extension_layout,
						shape = pos.shape,
					)
				}
				item { pos ->
					SegmentedSettingsItem(
						title = stringResource(R.string.extensions_per_row),
						labels = gridColumnOptions.map { it.toString() },
						selectedIndex = gridColumnOptions.indexOf(gridColumns).coerceAtLeast(0),
						onSelected = { gridColumns = gridColumnOptions[it] },
						icon = R.drawable.ic_extensions_per_row,
						enabled = layoutName == ExtensionLayout.GRID.name,
						shape = pos.shape,
					)
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			SettingsGroup(title = stringResource(R.string.filter)) {
				item { pos ->
					SegmentedSettingsItem(
						title = stringResource(R.string.extensions_default_sort),
						subtitle = stringResource(R.string.extensions_default_sort_summary),
						labels = browseSortLabels,
						selectedIndex = browseSortOptions.indexOf(browseSort).coerceAtLeast(0),
						onSelected = { index ->
							browseSort = browseSortOptions[index]
							onBrowseSortOrderChanged(browseSort)
						},
						icon = R.drawable.ic_sort_popular,
						shape = pos.shape,
					)
				}
				item { pos ->
					ListSettingsItem(
						title = stringResource(R.string.show_extensions),
						entries = contentFilterLabels,
						entryValues = remember { contentFilterLevels.map { it.name } },
						selectedValue = contentFilterName,
						onValueChange = { contentFilterName = it },
						icon = R.drawable.ic_nsfw,
						shape = pos.shape,
					)
				}
				item { pos ->
					ListSettingsItem(
						title = stringResource(R.string.incognito_for_nsfw),
						entries = incognitoEntries,
						entryValues = incognitoValues,
						selectedValue = incognitoNsfw,
						onValueChange = { incognitoNsfw = it },
						icon = R.drawable.ic_incognito,
						
						shape = pos.shape,
					)
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			SettingsGroup(title = stringResource(R.string.auto_update)) {
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.shizuku_title),
						subtitle = stringResource(R.string.shizuku_summary),
						checked = shizukuEnabled,
						onCheckedChange = onShizukuChanged,
						icon = R.drawable.ic_auth_key_large,
						shape = pos.shape,
						enabled = !privateEnabled,
					)
				}
				if (isFdroid) item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.ext_auto_update_title),
						subtitle = stringResource(R.string.ext_auto_update_summary),
						checked = autoUpdateExtensions,
						onCheckedChange = { autoUpdateExtensions = it },
						icon = R.drawable.ic_updated,
						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.ext_update_notifications_title),
						subtitle = stringResource(R.string.ext_update_notifications_summary),
						checked = updateNotifications,
						onCheckedChange = { updateNotifications = it },
						icon = R.drawable.ic_updated,
						shape = pos.shape,
						enabled = !privateEnabled || isFdroid,
					)
				}
			}
		}
		if (privateEnabled && !isFdroid) {
			item {
				PlainInfoSettingsItem(
					text = stringResource(R.string.private_mode_auto_update_note),
					icon = R.drawable.ic_info_outline,
				)
			}
		}
		item { Spacer(Modifier.height(24.dp).fillMaxWidth()) }
	}
}
