package org.koitharu.kotatsu.explore.ui

import android.graphics.Rect
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.view.ActionMode
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.recyclerview.widget.RecyclerView
import androidx.viewbinding.ViewBinding
import coil3.ImageLoader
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
import org.koitharu.kotatsu.core.ui.BaseFragment
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.dialog.DialogAction
import org.koitharu.kotatsu.core.ui.dialog.showActionChoiceDialog
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.dialog.showComposeDialog
import org.koitharu.kotatsu.core.ui.dialog.showMultiChoiceDialog
import org.koitharu.kotatsu.core.ui.list.ListSelectionController
import org.koitharu.kotatsu.core.ui.list.decor.AbstractSelectionItemDecoration
import org.koitharu.kotatsu.core.ui.menu.MenuPopup
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.ui.util.anchorAboveNav
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.addMenuProvider
import org.koitharu.kotatsu.core.util.ext.consumeAll
import org.koitharu.kotatsu.core.util.ext.findAppCompatDelegate
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.systemBarsInsets
import org.koitharu.kotatsu.core.util.ext.toSet
import org.koitharu.kotatsu.explore.ui.model.MangaSourceItem
import org.koitharu.kotatsu.list.ui.model.TipModel
import org.koitharu.kotatsu.main.ui.BottomBlurFactorProvider
import org.koitharu.kotatsu.main.ui.blurFactorForContentBottom
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.settings.compose.ChoiceDialogCard
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import javax.inject.Inject

class ExploreHostBinding(
	val host: MovingContainerComposeHost,
) : ViewBinding {
	override fun getRoot(): View = host
}

@AndroidEntryPoint
class ExploreFragment :
	BaseFragment<ExploreHostBinding>(),
	ExploreActions,
	ListSelectionController.Callback,
	BottomBlurFactorProvider {

	@Inject
	lateinit var imageLoader: ImageLoader

	private val viewModel by viewModels<ExploreViewModel>()
	private var selectionController: ListSelectionController? = null
	private var scrollState: ScrollState? = null
	private var composeScope: CoroutineScope? = null
	private var contentHeightPx: Int = 0

	private val selectedIds = mutableStateOf(emptySet<Long>())
	private val leftInsetPx = mutableIntStateOf(0)
	private val rightInsetPx = mutableIntStateOf(0)
	private val bottomInsetPx = mutableIntStateOf(0)

	override fun onCreateViewBinding(inflater: LayoutInflater, container: ViewGroup?): ExploreHostBinding {
		return ExploreHostBinding(MovingContainerComposeHost(inflater.context))
	}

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

	override fun onViewBindingCreated(binding: ExploreHostBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		selectionController = ListSelectionController(
			appCompatDelegate = checkNotNull(findAppCompatDelegate()),
			// Only holds the checked ids: the Compose items draw their own selected look
			decoration = object : AbstractSelectionItemDecoration() {
				override fun getItemId(parent: RecyclerView, child: View) = RecyclerView.NO_ID
			},
			registryOwner = this,
			callback = this,
		)
		binding.host.composeView.setContent {
			val suggestions by viewModel.suggestions.collectAsStateWithLifecycle()
			val sources by viewModel.sources.collectAsStateWithLifecycle()
			val layout by viewModel.layout.collectAsStateWithLifecycle()
			val gridColumns by viewModel.gridColumns.collectAsStateWithLifecycle()
			val isNovelFirst by viewModel.novelTabFirst.collectAsStateWithLifecycle()
			val isSingleKind by viewModel.singleKind.collectAsStateWithLifecycle()
			val hasUpdates by viewModel.hasExtensionUpdates.collectAsStateWithLifecycle()
			val state = rememberScrollState().also { scrollState = it }
			val scope = rememberCoroutineScope().also { composeScope = it }
			DisposableEffect(scope) {
				onDispose {
					if (composeScope === scope) composeScope = null
				}
			}

			val density = LocalDensity.current
			val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
			val leftDp = with(density) { leftInsetPx.intValue.toDp() }
			val rightDp = with(density) { rightInsetPx.intValue.toDp() }
			val bottomDp = with(density) { bottomInsetPx.intValue.toDp() }

			DropSauceTheme {
				ExploreScreen(
					host = binding.host,
					scrollState = state,
					suggestions = suggestions,
					sources = sources,
					layout = layout,
					gridColumns = gridColumns,
					isNovelFirst = isNovelFirst,
					isSingleKind = isSingleKind,
					hasExtensionUpdates = hasUpdates,
					selectedIds = selectedIds.value,
					startInset = if (isRtl) rightDp else leftDp,
					endInset = if (isRtl) leftDp else rightDp,
					bottomInset = bottomDp,
					imageLoader = imageLoader,
					actions = this,
					onContentHeightChanged = { height ->
						if (contentHeightPx != height) {
							contentHeightPx = height
							viewBinding?.host?.invalidate()
						}
					},
				)
			}
		}
		addMenuProvider(ExploreMenuProvider(router, ::showLanguageFilterDialog))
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
			seenIds = seenIds + validIds
		}
		viewModel.onError.observeEvent(viewLifecycleOwner, SnackbarErrorObserver(binding.host.composeView, this))
		viewModel.onActionDone.observeEvent(viewLifecycleOwner, ReversibleActionObserver(binding.host.composeView))
		viewModel.onShowSuggestionsTip.observeEvent(viewLifecycleOwner) { showSuggestionsTip() }
		viewModel.onShowAutoUpdateTip.observeEvent(viewLifecycleOwner) { showAutoUpdateTip() }
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val bars = insets.systemBarsInsets
		val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
		leftInsetPx.intValue = maxOf(bars.left, cutout.left)
		rightInsetPx.intValue = maxOf(bars.right, cutout.right)
		bottomInsetPx.intValue = bars.bottom
		return insets.consumeAll(
			WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
		)
	}

	/** Back to the top of Explore (and re-expands a hidden top bar), for tab switches and reselecting its nav item. */
	fun scrollToTop(smooth: Boolean) {
		(activity as? AppBarOwner)?.appBar?.setExpanded(true, smooth)
		val state = scrollState ?: return
		val scope = composeScope ?: return
		scope.launch {
			if (smooth) state.animateScrollTo(0) else state.scrollTo(0)
		}
	}

	override fun onDestroyView() {
		selectionController = null
		scrollState = null
		composeScope = null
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
		val hostView = viewBinding?.host?.composeView ?: return
		hostView.hapticFeedback(HapticEffect.LONG_PRESS)
		val popup = MenuPopup(hostView, anchorBounds)
		popup.menu.add(R.string.dont_suggest_again).setIcon(R.drawable.ic_dont_suggest)
		popup.setForceShowIcon(true)
		popup.setOnMenuItemClickListener {
			viewModel.hideSuggestion(manga)
			true
		}
		popup.show()
	}

	override fun onManageClick() {
		actionModeDelegate.finishActionMode()
		router.openSourcesCatalog()
	}

	override fun onCycleLayoutClick() {
		view?.hapticFeedback(HapticEffect.LIGHT_CLICK)
		viewModel.cycleLayout()
	}

	override fun onSourceClick(item: MangaSourceItem) {
		val controller = selectionController ?: return
		if (controller.onItemClick(null, item.id)) {
			val isChecked = item.id in controller.peekCheckedIds()
			view?.hapticFeedback(if (isChecked) HapticEffect.LIGHT_CLICK else HapticEffect.DESELECT)
		} else {
			router.openList(item.source, null, null)
		}
	}

	override fun onSourceLongClick(item: MangaSourceItem) {
		if (selectionController?.onItemLongClick(null, item.id) == true) {
			view?.hapticFeedback(HapticEffect.LONG_PRESS)
		}
	}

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
			Snackbar.make(requireViewBinding().host.composeView, R.string.operation_not_supported, Snackbar.LENGTH_SHORT).anchorAboveNav().show()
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
			Snackbar.make(requireViewBinding().host.composeView, R.string.no_extensions_installed, Snackbar.LENGTH_SHORT).anchorAboveNav().show()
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

	override fun onSelectionChanged(controller: ListSelectionController, count: Int) {
		selectedIds.value = controller.peekCheckedIds().toSet()
	}

	override fun onCreateActionMode(
		controller: ListSelectionController,
		menuInflater: MenuInflater,
		menu: Menu,
	): Boolean {
		menuInflater.inflate(R.menu.mode_source, menu)
		return true
	}

	override fun onPrepareActionMode(controller: ListSelectionController, mode: ActionMode?, menu: Menu): Boolean {
		val selectedSources = viewModel.sourcesSnapshot(controller.peekCheckedIds())
		val isSingleSelection = selectedSources.size == 1
		menu.findItem(R.id.action_settings)?.isVisible = isSingleSelection
		menu.findItem(R.id.action_shortcut)?.isVisible = isSingleSelection
		menu.findItem(R.id.action_pin)?.isVisible = selectedSources.all { !it.isPinned }
		menu.findItem(R.id.action_unpin)?.isVisible = selectedSources.all { it.isPinned }
		menu.findItem(R.id.action_disable)?.isVisible = false
		menu.findItem(R.id.action_delete)?.isVisible = false
		return super.onPrepareActionMode(controller, mode, menu)
	}

	override fun onActionItemClicked(controller: ListSelectionController, mode: ActionMode?, item: MenuItem): Boolean {
		val selectedSources = viewModel.sourcesSnapshot(controller.peekCheckedIds())
		if (selectedSources.isEmpty()) {
			return false
		}
		when (item.itemId) {
			R.id.action_settings -> {
				val source = selectedSources.singleOrNull() ?: return false
				router.openSourceSettings(source)
				mode?.finish()
			}

			R.id.action_shortcut -> {
				val source = selectedSources.singleOrNull() ?: return false
				viewModel.requestPinShortcut(source)
				mode?.finish()
			}

			R.id.action_pin -> {
				viewModel.setSourcesPinned(selectedSources, isPinned = true)
				mode?.finish()
			}

			R.id.action_unpin -> {
				viewModel.setSourcesPinned(selectedSources, isPinned = false)
				mode?.finish()
			}

			R.id.action_hide -> {
				viewModel.hideSources(selectedSources)
				mode?.finish()
			}

			else -> return false
		}
		return true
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
