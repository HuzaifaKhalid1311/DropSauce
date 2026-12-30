package org.koitharu.kotatsu.explore.ui

import android.graphics.Rect
import android.os.Bundle
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.model.LocalMangaSource
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.model.homeUrl
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.compose.ComposePageFragment
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.dialog.DialogAction
import org.koitharu.kotatsu.core.ui.dialog.showActionChoiceDialog
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.dialog.showComposeDialog
import org.koitharu.kotatsu.core.ui.dialog.showMultiChoiceDialog
import org.koitharu.kotatsu.core.ui.list.SelectionController
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.ui.menu.showMenu
import org.koitharu.kotatsu.core.ui.topbar.addTopBarActions
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.ui.util.anchorAboveNav
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.explore.ui.model.MangaSourceItem
import org.koitharu.kotatsu.list.ui.model.TipModel
import org.koitharu.kotatsu.main.ui.BottomBlurFactorProvider
import org.koitharu.kotatsu.main.ui.blurFactorForContentBottom
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.settings.compose.ChoiceDialogCard

@AndroidEntryPoint
class ExploreFragment :
	ComposePageFragment(),
	ExploreActions,
	BottomBlurFactorProvider {

	private val viewModel by viewModels<ExploreViewModel>()
	private var scrollState: ScrollState? = null
	private var contentHeightPx: Int = 0

	override fun getBottomBlurFactor(screenBottomInContainer: Float, barOverlap: Float): Float {
		val state = scrollState ?: return 0f
		val height = contentHeightPx
		if (height <= 0) return 0f
		return blurFactorForContentBottom(
			contentBottomInContainer = (height - state.value).toFloat(),
			screenBottomInContainer = screenBottomInContainer,
			barOverlap = barOverlap,
		)
	}

	override fun onPageCreated(host: MovingContainerComposeHost, savedInstanceState: Bundle?) {
		super.onPageCreated(host, savedInstanceState)
		setPageContent {
			val suggestions by viewModel.suggestions.collectAsStateWithLifecycle()
			val sources by viewModel.sources.collectAsStateWithLifecycle()
			val layout by viewModel.layout.collectAsStateWithLifecycle()
			val gridColumns by viewModel.gridColumns.collectAsStateWithLifecycle()
			val isNovelFirst by viewModel.novelTabFirst.collectAsStateWithLifecycle()
			val isSingleKind by viewModel.singleKind.collectAsStateWithLifecycle()
			val hasUpdates by viewModel.hasExtensionUpdates.collectAsStateWithLifecycle()
			val insets = pageInsets()
			ExploreScreen(
				host = host,
				scrollState = rememberScrollState().also { scrollState = it },
				suggestions = suggestions,
				sources = sources,
				layout = layout,
				gridColumns = gridColumns,
				isNovelFirst = isNovelFirst,
				isSingleKind = isSingleKind,
				hasExtensionUpdates = hasUpdates,
				selectedIds = selectedIds.value,
				startInset = insets.start,
				endInset = insets.end,
				bottomInset = insets.bottom,
				imageLoader = coil,
				actions = this,
				onContentHeightChanged = { height ->
					if (contentHeightPx != height) {
						contentHeightPx = height
						pageHost?.invalidate()
					}
				},
			)
		}
		addTopBarActions {
			listOf(
				MenuAction(getString(R.string.filter_by_language), R.drawable.ic_language_filter) { showLanguageFilterDialog() },
				MenuAction(getString(R.string.extension_settings), R.drawable.ic_extension_settings) {
					router.openExtensionsSettings()
				},
			)
		}
		var seenIds = emptySet<Long>()
		viewModel.sources.observe(viewLifecycleOwner, Lifecycle.State.STARTED) { content ->
			val validIds = buildSet {
				for (item in content.manga) if (item is MangaSourceItem) add(item.id)
				for (item in content.novel) if (item is MangaSourceItem) add(item.id)
			}
			// Only drops extensions that were listed and went away: a selection restored after the app was
			// closed in the background can arrive before the extensions finish loading.
			val controller = selectionController ?: return@observe
			controller.retainAll(validIds + controller.snapshot().filterNot { it in seenIds })
			controller.invalidate()
			seenIds = seenIds + validIds
		}
		viewModel.onError.observeEvent(viewLifecycleOwner, SnackbarErrorObserver(host.composeView, this))
		viewModel.onActionDone.observeEvent(viewLifecycleOwner, ReversibleActionObserver(host.composeView))
		viewModel.onShowSuggestionsTip.observeEvent(viewLifecycleOwner) { showSuggestionsTip() }
		viewModel.onShowAutoUpdateTip.observeEvent(viewLifecycleOwner) { showAutoUpdateTip() }
	}

	override fun scrollContentToTop(scope: CoroutineScope, smooth: Boolean) {
		val state = scrollState ?: return
		scope.launch {
			if (smooth) state.animateScrollTo(0) else state.scrollTo(0)
		}
	}

	override fun onDestroyView() {
		scrollState = null
		super.onDestroyView()
	}

	// region ExploreActions

	override fun onLocalClick() {
		router.openList(LocalMangaSource, null, null)
	}

	override fun onBookmarksClick() {
		router.openBookmarks()
	}

	override fun onDownloadsClick() {
		router.openDownloads()
	}

	override fun onSuggestionsMoreClick() {
		router.openSuggestions()
	}

	override fun onMangaClick(manga: Manga) {
		router.openDetails(manga)
	}

	override fun onMangaLongClick(manga: Manga, anchorBounds: Rect) {
		val hostView = pageHost?.composeView ?: return
		hostView.hapticFeedback(HapticEffect.LONG_PRESS)
		showMenu(hostView, anchorBounds) {
			listOf(
				MenuAction(getString(R.string.dont_suggest_again), R.drawable.ic_dont_suggest) {
					viewModel.hideSuggestion(manga)
				},
			)
		}
	}

	override fun onManageClick() {
		selectionBar.finish()
		router.openSourcesCatalog()
	}

	override fun onCycleLayoutClick() {
		view?.hapticFeedback(HapticEffect.LIGHT_CLICK)
		viewModel.cycleLayout()
	}

	override fun onSourceClick(item: MangaSourceItem) {
		if (!toggleSelection(item.id)) router.openList(item.source, null, null)
	}

	override fun onSourceLongClick(item: MangaSourceItem) = startSelection(item.id)

	override fun onSourceSettingsClick(item: MangaSourceItem) {
		if ((selectionController?.count ?: 0) > 0) {
			onSourceClick(item)
			return
		}
		router.openSourceSettings(item.source)
	}

	override fun onSourceWebsiteClick(item: MangaSourceItem) {
		if ((selectionController?.count ?: 0) > 0) {
			onSourceClick(item)
			return
		}
		val url = item.source.homeUrl
		if (url == null) {
			Snackbar.make(checkNotNull(pageHost).composeView, R.string.operation_not_supported, Snackbar.LENGTH_SHORT).anchorAboveNav().show()
			return
		}
		router.openBrowser(url = url, source = item.source, title = item.source.getTitle(requireContext()))
	}

	override fun onTipClose(tip: TipModel) {
		viewModel.dismissLanguageTip()
	}

	/**
	 * Holding the Manga / Novels switch picks which kind leads (and so opens first), or shows just one.
	 * Both pages already exist, so this only swaps which list each page shows.
	 */
	override fun onKindLongClick() {
		view?.hapticFeedback(HapticEffect.LONG_PRESS)
		showComposeDialog(requireContext()) { dismiss ->
			ChoiceDialogCard(
				title = stringResource(R.string.explore_tabs),
				entries = listOf(
					stringResource(R.string.manga_first),
					stringResource(R.string.novels_first),
					stringResource(R.string.manga_only),
					stringResource(R.string.novels_only),
				),
				selectedIndex = (if (viewModel.isNovelTabFirst) 1 else 0) + (if (viewModel.isSingleKind) 2 else 0),
				onSelect = { index ->
					viewModel.isNovelTabFirst = index % 2 == 1
					viewModel.isSingleKind = index >= 2
				},
				onDismiss = dismiss,
				icon = R.drawable.ic_swap,
			)
		}
	}

	// endregion

	/**
	 * Multi-select of the languages spoken by the installed sources. Unchecking one hides every
	 * source in that language from Explore; the set is stored globally, so it survives installs.
	 */
	private fun showLanguageFilterDialog() {
		val languages = viewModel.sourceLanguages()
		if (languages.isEmpty()) {
			Snackbar.make(checkNotNull(pageHost).composeView, R.string.no_extensions_installed, Snackbar.LENGTH_SHORT).anchorAboveNav().show()
			return
		}
		// The same tick-box picker as "merge scanlators"; the count is the number of sources in that language
		showMultiChoiceDialog(
			context = requireContext(),
			icon = R.drawable.ic_language_filter,
			title = getString(R.string.filter_by_language),
			options = languages.map { it.displayName },
			counts = languages.map { it.sourceCount.toString() },
			selectedIndices = languages.indices.filterTo(HashSet()) { languages[it].isEnabled },
			confirmLabel = getString(android.R.string.ok),
			onConfirm = { selected ->
				viewModel.setHiddenLanguages(
					languages.filterIndexed { index, _ -> index !in selected }
						.mapTo(HashSet()) { it.code },
				)
			},
		)
	}

	// region Selection

	override fun selectionActions(controller: SelectionController): List<MenuAction> {
		val selectedSources = viewModel.sourcesSnapshot(controller.peekCheckedIds())
		fun action(@StringRes title: Int, @DrawableRes icon: Int, onPick: (List<MangaSource>) -> Unit) =
			MenuAction(getString(title), icon) {
				val sources = viewModel.sourcesSnapshot(controller.peekCheckedIds())
				if (sources.isNotEmpty()) {
					onPick(sources)
					controller.clear()
				}
			}
		return buildList {
			if (selectedSources.all { !it.isPinned }) {
				add(action(R.string.pin, R.drawable.ic_pin) { viewModel.setSourcesPinned(it, isPinned = true) })
			}
			if (selectedSources.all { it.isPinned }) {
				add(action(R.string.unpin, R.drawable.ic_unpin) { viewModel.setSourcesPinned(it, isPinned = false) })
			}
			if (selectedSources.size == 1) {
				add(action(R.string.settings, R.drawable.ic_extension_settings) { it.singleOrNull()?.let(router::openSourceSettings) })
			}
			add(action(R.string.hide, R.drawable.ic_eye_off, viewModel::hideSources))
			if (selectedSources.size == 1) {
				add(action(R.string.create_shortcut, R.drawable.ic_shortcut) { it.singleOrNull()?.let(viewModel::requestPinShortcut) })
			}
		}
	}

	// endregion

	private fun showAutoUpdateTip() {
		showConfirmDialog(
			context = requireContext(),
			icon = R.drawable.ic_extension_update,
			title = getString(R.string.ext_auto_update_title),
			message = getString(R.string.ext_auto_update_summary),
			confirmLabel = getString(R.string.enable),
			secondaryLabel = getString(R.string.no_thanks),
			onConfirm = viewModel::enableExtensionAutoUpdate,
		)
	}

	private fun showSuggestionsTip() {
		val context = requireContext()
		showActionChoiceDialog(
			context = context,
			icon = R.drawable.ic_suggestion,
			title = context.getString(R.string.suggestions),
			message = context.getString(R.string.suggestions_enable_prompt),
			actions = listOf(
				DialogAction(context.getString(R.string.enable)) {
					viewModel.respondSuggestionTip(true)
				},
				DialogAction(context.getString(R.string.no_thanks)) {
					viewModel.respondSuggestionTip(false)
				},
			),
			dismissLabel = context.getString(R.string.close),
		)
	}
}
