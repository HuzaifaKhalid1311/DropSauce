package org.koitharu.kotatsu.settings.userdata.storage

import android.os.Bundle
import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.viewModels
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.StateFlow
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.util.FileSize
import org.koitharu.kotatsu.core.util.ext.getQuantityStringSafe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.local.data.CacheDir
import org.koitharu.kotatsu.local.ui.info.getDeletedChaptersText
import org.koitharu.kotatsu.settings.compose.ActionSettingsItem
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.SegmentedSettingsItem
import org.koitharu.kotatsu.settings.compose.SettingsGroup
import org.koitharu.kotatsu.settings.compose.SettingsGroupScope
import org.koitharu.kotatsu.settings.compose.SettingsScaffold
import org.koitharu.kotatsu.settings.compose.rememberBooleanPref
import org.koitharu.kotatsu.settings.compose.rememberIntPref

@AndroidEntryPoint
class DataCleanupSettingsFragment : BaseComposeSettingsFragment(R.string.data_removal) {

	private val viewModel by viewModels<DataCleanupSettingsViewModel>()

	@Composable
	override fun Content() = DataCleanupScreen(
		searchHistoryCount = viewModel.searchHistoryCount,
		feedItemsCount = viewModel.feedItemsCount,
		httpCacheSize = viewModel.httpCacheSize,
		thumbsCacheSize = checkNotNull(viewModel.cacheSizes[CacheDir.THUMBS]),
		pagesCacheSize = checkNotNull(viewModel.cacheSizes[CacheDir.PAGES]),
		loadingKeys = viewModel.loadingKeys,
		isBrowserCleanupEnabled = viewModel.isBrowserDataCleanupEnabled,
		onAction = ::onAction,
	)

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		viewModel.onError.observeEvent(viewLifecycleOwner, SnackbarErrorObserver(view, this))
		viewModel.onActionDone.observeEvent(viewLifecycleOwner, ReversibleActionObserver(view))
		viewModel.onChaptersCleanedUp.observeEvent(viewLifecycleOwner, ::onChaptersCleanedUp)
	}

	private fun onAction(key: String) {
		when (key) {
			AppSettings.KEY_COOKIES_CLEAR -> clearCookies()
			AppSettings.KEY_SEARCH_HISTORY_CLEAR -> clearSearchHistory()
			AppSettings.KEY_PAGES_CACHE_CLEAR -> viewModel.clearCache(key, CacheDir.PAGES)
			AppSettings.KEY_THUMBS_CACHE_CLEAR -> viewModel.clearCache(key, CacheDir.THUMBS, CacheDir.FAVICONS)
			AppSettings.KEY_HTTP_CACHE_CLEAR -> viewModel.clearHttpCache()
			AppSettings.KEY_CHAPTERS_CLEAR -> cleanupChapters()
			AppSettings.KEY_WEBVIEW_CLEAR -> viewModel.clearBrowserData()
			AppSettings.KEY_CLEAR_MANGA_DATA -> viewModel.clearMangaData()
			AppSettings.KEY_UPDATES_FEED_CLEAR -> viewModel.clearUpdatesFeed()
		}
	}

	private fun onChaptersCleanedUp(result: Pair<Int, Long>) {
		val c = context ?: return
		Snackbar.make(requireView(), c.getDeletedChaptersText(result), Snackbar.LENGTH_SHORT).show()
	}

	private fun clearSearchHistory() {
		val context = context ?: return
		showConfirmDialog(
			context = context,
			icon = R.drawable.ic_history,
			title = context.getString(R.string.clear_search_history),
			message = context.getString(R.string.text_clear_search_history_prompt),
			confirmLabel = context.getString(R.string.clear),
			destructive = true,
		) { viewModel.clearSearchHistory() }
	}

	private fun clearCookies() {
		val context = context ?: return
		showConfirmDialog(
			context = context,
			icon = R.drawable.ic_cookie,
			title = context.getString(R.string.clear_cookies),
			message = context.getString(R.string.text_clear_cookies_prompt),
			confirmLabel = context.getString(R.string.clear),
			destructive = true,
		) { viewModel.clearCookies() }
	}

	private fun cleanupChapters() {
		val context = context ?: return
		showConfirmDialog(
			context = context,
			icon = R.drawable.ic_delete,
			title = context.getString(R.string.delete_read_chapters),
			message = context.getString(R.string.delete_read_chapters_prompt),
			confirmLabel = context.getString(R.string.delete),
			destructive = true,
		) { viewModel.cleanupChapters() }
	}
}

@Composable
private fun DataCleanupScreen(
	searchHistoryCount: StateFlow<Int>,
	feedItemsCount: StateFlow<Int>,
	httpCacheSize: StateFlow<Long>,
	thumbsCacheSize: StateFlow<Long>,
	pagesCacheSize: StateFlow<Long>,
	loadingKeys: StateFlow<Set<String>>,
	isBrowserCleanupEnabled: Boolean,
	onAction: (String) -> Unit,
) {
	val ctx = LocalContext.current
	val searchCount by searchHistoryCount.collectAsState()
	val feedCount by feedItemsCount.collectAsState()
	val httpSize by httpCacheSize.collectAsState()
	val thumbsSize by thumbsCacheSize.collectAsState()
	val pagesSize by pagesCacheSize.collectAsState()
	val loading by loadingKeys.collectAsState()

	val computing = stringResource(R.string.computing_)
	val loadingStr = stringResource(R.string.loading_)

	fun sizeText(size: Long): String = if (size < 0) computing else FileSize.BYTES.format(ctx, size)
	fun countText(count: Int): String = if (count < 0) {
		loadingStr
	} else {
		ctx.resources.getQuantityStringSafe(R.plurals.items, count, count)
	}

	/** Clears what [key] stands for; greyed out while that is still running. */
	fun SettingsGroupScope.clearItem(key: String, @StringRes title: Int, subtitle: String, @DrawableRes icon: Int) = item { pos ->
		ActionSettingsItem(
			title = stringResource(title),
			subtitle = subtitle,
			icon = icon,
			shape = pos.shape,
			enabled = key !in loading,
			onClick = { onAction(key) },
		)
	}

	SettingsScaffold {
		item {
			SettingsGroup {
				clearItem(AppSettings.KEY_SEARCH_HISTORY_CLEAR, R.string.clear_search_history, countText(searchCount), R.drawable.ic_history)
				clearItem(AppSettings.KEY_UPDATES_FEED_CLEAR, R.string.clear_updates_feed, countText(feedCount), R.drawable.ic_feed)
				clearItem(AppSettings.KEY_THUMBS_CACHE_CLEAR, R.string.clear_thumbs_cache, sizeText(thumbsSize), R.drawable.ic_images)
				clearItem(AppSettings.KEY_PAGES_CACHE_CLEAR, R.string.clear_pages_cache, sizeText(pagesSize), R.drawable.ic_book_page)
				clearItem(AppSettings.KEY_HTTP_CACHE_CLEAR, R.string.clear_network_cache, sizeText(httpSize), R.drawable.ic_web)
				clearItem(AppSettings.KEY_CLEAR_MANGA_DATA, R.string.clear_database, ctx.getString(R.string.clear_database_summary), R.drawable.ic_delete_all)
				clearItem(AppSettings.KEY_COOKIES_CLEAR, R.string.clear_cookies, ctx.getString(R.string.clear_cookies_summary), R.drawable.ic_data_privacy)
				if (isBrowserCleanupEnabled) {
					clearItem(AppSettings.KEY_WEBVIEW_CLEAR, R.string.clear_browser_data, ctx.getString(R.string.clear_browser_data_summary), R.drawable.ic_open_external)
				}
			}
		}
		gap()
		item {
			// The safety margin only has any effect while the automatic cleanup is on, so it
			// lives right under that switch and greys out with it — hoisted here because the
			// SettingsGroup content lambda is not composable.
			val auto = rememberBooleanPref(AppSettings.KEY_CHAPTERS_CLEAR_AUTO, false)
			SettingsGroup(title = stringResource(R.string.delete_read_chapters)) {
				clearItem(AppSettings.KEY_CHAPTERS_CLEAR, R.string.delete_read_chapters, ctx.getString(R.string.delete_read_chapters_summary), R.drawable.ic_delete)
				switchItem(auto, R.string.delete_read_chapters_auto, R.drawable.ic_timer_run, R.string.delete_read_chapters_auto_summary)
				item { pos ->
					var keep by rememberIntPref(AppSettings.KEY_CHAPTERS_CLEAR_KEEP, 2)
					SegmentedSettingsItem(
						title = stringResource(R.string.delete_read_chapters_keep),
						subtitle = if (keep <= 0) {
							stringResource(R.string.delete_read_chapters_keep_immediate)
						} else {
							pluralStringResource(R.plurals.delete_read_chapters_keep_summary, keep, keep)
						},
						labels = List(4) { it.toString() },
						selectedIndex = keep.coerceIn(0, 3),
						onSelected = { keep = it },
						icon = R.drawable.ic_chapter_stack,
						shape = pos.shape,
						enabled = auto.value,
					)
				}
			}
		}
		gap(24.dp)
	}
}
