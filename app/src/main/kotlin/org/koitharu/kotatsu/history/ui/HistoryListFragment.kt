package org.koitharu.kotatsu.history.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.view.ActionMode
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.recyclerview.widget.RecyclerView
import androidx.viewbinding.ViewBinding
import coil3.ImageLoader
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.alternatives.ui.AutoFixService
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.BaseFragment
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.list.ListCheckpoint
import org.koitharu.kotatsu.core.ui.list.ListSelectionController
import org.koitharu.kotatsu.core.ui.list.decor.AbstractSelectionItemDecoration
import org.koitharu.kotatsu.core.ui.util.MenuInvalidator
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.util.ShareHelper
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.addMenuProvider
import org.koitharu.kotatsu.core.util.ext.consumeAll
import org.koitharu.kotatsu.core.util.ext.findAppCompatDelegate
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.systemBarsInsets
import org.koitharu.kotatsu.core.util.ext.toSet
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.main.ui.BottomBlurFactorProvider
import org.koitharu.kotatsu.main.ui.bottomBlurFactor
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner
import org.koitharu.kotatsu.main.ui.owners.ListCheckpointOwner
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import javax.inject.Inject

class HistoryHostBinding(
	val host: MovingContainerComposeHost,
) : ViewBinding {
	override fun getRoot(): View = host
}

@AndroidEntryPoint
class HistoryListFragment :
	BaseFragment<HistoryHostBinding>(),
	HistoryPageActions,
	ListSelectionController.Callback,
	BottomBlurFactorProvider {

	@Inject
	lateinit var coil: ImageLoader

	@Inject
	lateinit var settings: AppSettings

	private val viewModel by viewModels<HistoryListViewModel>()

	private var selectionController: ListSelectionController? = null
	private var checkpoint: ListCheckpoint? = null
	private var lazyGridState: LazyGridState? = null
	private var composeScope: CoroutineScope? = null

	private val selectedIds = mutableStateOf(emptySet<Long>())
	private val leftInsetPx = mutableIntStateOf(0)
	private val rightInsetPx = mutableIntStateOf(0)
	private val bottomInsetPx = mutableIntStateOf(0)

	/** A section picked before all of it was loaded; the rest gets picked as it arrives. */
	private var pendingSection: String? = null

	/** Its entries picked so far, so one the user unticks meanwhile isn't picked again. */
	private var pendingSectionIds: Set<Long> = emptySet()

	/** Suppresses hiding the checkpoint pill on the automatic scroll-to-top when opening the tab. */
	private var ignoreResetToTopScroll: Boolean = false

	private val selectedItemsIds: Set<Long>
		get() = selectionController?.snapshot().orEmpty()

	private val selectedItems: Set<Manga>
		get() = collectSelectedItems()

	override fun onCreateViewBinding(
		inflater: LayoutInflater,
		container: ViewGroup?,
	): HistoryHostBinding = HistoryHostBinding(MovingContainerComposeHost(inflater.context))

	override fun getBottomBlurFactor(screenBottomInContainer: Float, barOverlap: Float): Float {
		val items = viewModel.content.value
		if (items.none { it is MangaListModel || it is HistorySection }) return 0f
		if (viewModel.canLoadMore.value) return 1f
		return lazyGridState?.bottomBlurFactor(screenBottomInContainer, barOverlap) ?: 0f
	}

	override fun onViewBindingCreated(binding: HistoryHostBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		selectionController = ListSelectionController(
			appCompatDelegate = checkNotNull(findAppCompatDelegate()),
			decoration = object : AbstractSelectionItemDecoration() {
				override fun getItemId(parent: RecyclerView, child: View) = RecyclerView.NO_ID
			},
			registryOwner = this,
			callback = this,
		)

		checkpoint = ListCheckpoint(CHECKPOINT_SCOPE, settings).also {
			it.attach(
				gridState = { lazyGridState },
				items = { viewModel.content.value },
				hapticView = { viewBinding?.host },
				button = (activity as? ListCheckpointOwner)?.listCheckpointButton,
				onLoadMore = viewModel::requestMoreItems,
				onDisableRequested = ::confirmDisableCheckpoint,
				onRevealHidden = ::revealCheckpointRow,
			)
		}

		binding.host.composeView.setContent {
			val items by viewModel.content.collectAsStateWithLifecycle()
			val listMode by viewModel.listMode.collectAsStateWithLifecycle()
			val gridScale by viewModel.gridScale.collectAsStateWithLifecycle()
			val titleTapToRead by viewModel.isTitleTapToReadEnabled.collectAsStateWithLifecycle()
			val canLoadMore by viewModel.canLoadMore.collectAsStateWithLifecycle()
			val gridState = rememberLazyGridState().also { lazyGridState = it }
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
				HistoryScreen(
					host = binding.host,
					gridState = gridState,
					items = items,
					settingsListMode = listMode,
					gridScale = gridScale,
					isTitleTapToReadEnabled = titleTapToRead,
					canLoadMore = canLoadMore,
					selectedIds = selectedIds.value,
					startInset = if (isRtl) rightDp else leftDp,
					endInset = if (isRtl) leftDp else rightDp,
					bottomInset = bottomDp,
					imageLoader = coil,
					actions = this,
				)
			}
		}

		addMenuProvider(HistoryListMenuProvider(binding.root.context, router, settings, viewModel))
		viewModel.isStatsEnabled.observe(viewLifecycleOwner, Lifecycle.State.STARTED, MenuInvalidator(requireActivity()))

		var seenIds = emptySet<Long>()
		viewModel.content.observe(viewLifecycleOwner, Lifecycle.State.STARTED) { list ->
			if (list.none { it is LoadingState }) {
				val validIds = viewModel.allLoadedMangaIds().toSet()
				val controller = selectionController
				if (controller != null && controller.count > 0) {
					controller.retainAll(validIds + controller.snapshot().filterNot { it in seenIds })
				}
				seenIds = seenIds + validIds
			}
			onHistoryChanged(list)
			checkpoint?.onContentChanged()
		}
		viewModel.onError.observeEvent(viewLifecycleOwner, SnackbarErrorObserver(binding.host.composeView, this))
		viewModel.onActionDone.observeEvent(viewLifecycleOwner, ReversibleActionObserver(binding.host.composeView))
	}

	override fun onResume() {
		super.onResume()
		checkpoint?.onResume()
	}

	override fun onPause() {
		ignoreResetToTopScroll = false
		checkpoint?.onPause()
		super.onPause()
	}

	override fun onDestroyView() {
		checkpoint?.detach()
		checkpoint = null
		selectionController = null
		lazyGridState = null
		composeScope = null
		super.onDestroyView()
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

	/** Back to the top of History (and re-expands a hidden top bar), for tab switches and reselecting its nav item. */
	fun scrollToTop(smooth: Boolean) {
		(activity as? AppBarOwner)?.appBar?.setExpanded(true, smooth)
		val state = lazyGridState ?: return
		val scope = composeScope ?: return
		if (!smooth) {
			ignoreResetToTopScroll = state.firstVisibleItemIndex != 0 || state.firstVisibleItemScrollOffset != 0
		}
		scope.launch {
			if (smooth) {
				if (state.firstVisibleItemIndex > 24) {
					state.scrollToItem(24)
				}
				state.animateScrollToItem(0)
			} else {
				state.scrollToItem(0)
			}
		}
	}

	private fun onHistoryChanged(list: List<ListModel>) {
		val key = pendingSection ?: return
		val section = list.firstNotNullOfOrNull { (it as? HistorySection)?.takeIf { s -> s.key == key } }
		if (section == null || selectedIds.value.isEmpty()) {
			pendingSection = null
			pendingSectionIds = emptySet()
			return
		}
		selectionController?.addAll(section.itemIds - pendingSectionIds)
		pendingSectionIds = pendingSectionIds + section.itemIds
		if (section.isFullyLoaded) {
			pendingSection = null
			pendingSectionIds = emptySet()
		} else {
			viewModel.requestRestOf(section) // its size may be unknown (e.g. On device), so page by page
		}
	}

	private fun selectSection(section: HistorySection) {
		selectionController?.addAll(section.itemIds)
		if (!section.isFullyLoaded) {
			pendingSection = section.key
			pendingSectionIds = section.itemIds.toSet()
			viewModel.requestRestOf(section)
		}
	}

	/** The jump-back target may sit in a folded section: open it up. */
	private fun revealCheckpointRow(mangaId: Long): Boolean {
		val section = viewModel.content.value.firstNotNullOfOrNull { item ->
			(item as? HistorySection)?.takeIf { it.isCollapsed && mangaId in it.itemIds }
		} ?: return false
		viewModel.setSectionCollapsed(section.key, false)
		return true
	}

	private fun confirmDisableCheckpoint() {
		checkpoint?.hide()
		val ctx = context ?: return
		showConfirmDialog(
			context = ctx,
			icon = R.drawable.ic_jump_back,
			title = ctx.getString(R.string.list_checkpoint),
			message = ctx.getString(R.string.list_checkpoint_disable_prompt),
			confirmLabel = ctx.getString(R.string.disable),
		) {
			settings.isListCheckpointEnabled = false
		}
	}

	private fun toggleSectionSelection(section: HistorySection) {
		val controller = selectionController ?: return
		// A folded section opens up, so whatever gets picked is also on screen for the actions.
		viewModel.setSectionCollapsed(section.key, false)
		val checked = controller.snapshot()
		val isAllPicked = section.isFullyLoaded || pendingSection == section.key
		if (isAllPicked && section.itemIds.isNotEmpty() && checked.containsAll(section.itemIds)) {
			if (pendingSection == section.key) {
				pendingSection = null
				pendingSectionIds = emptySet()
			}
			controller.retainAll(checked - section.itemIds.toSet())
			view?.hapticFeedback(HapticEffect.DESELECT)
		} else {
			selectSection(section)
			view?.hapticFeedback(HapticEffect.CLICK)
		}
	}

	private fun collectSelectedItems(): Set<Manga> {
		val checkedIds = selectionController?.peekCheckedIds() ?: return emptySet()
		val fromHistory = viewModel.getLoadedManga(checkedIds)
		if (fromHistory.isNotEmpty()) return fromHistory
		val result = LinkedHashSet<Manga>(checkedIds.size)
		for (item in viewModel.content.value) {
			if (item is MangaListModel && item.id in checkedIds) {
				result.add(item.manga)
			}
		}
		return result
	}

	// region HistoryPageActions

	override fun onItemClick(item: MangaListModel) {
		val controller = selectionController ?: return
		if (controller.onItemClick(null, item.id)) {
			val isChecked = item.id in controller.peekCheckedIds()
			view?.hapticFeedback(if (isChecked) HapticEffect.LIGHT_CLICK else HapticEffect.DESELECT)
		} else {
			router.openDetails(item.toMangaWithOverride())
		}
	}

	override fun onItemLongClick(item: MangaListModel) {
		if (selectionController?.onItemLongClick(null, item.id) == true) {
			view?.hapticFeedback(HapticEffect.LONG_PRESS)
		}
	}

	override fun onReadClick(manga: Manga) {
		val controller = selectionController ?: return
		if (controller.onItemClick(null, manga.id)) {
			val isChecked = manga.id in controller.peekCheckedIds()
			view?.hapticFeedback(if (isChecked) HapticEffect.LIGHT_CLICK else HapticEffect.DESELECT)
		} else {
			router.openReader(manga)
		}
	}

	/** Folds the section, or while selecting, picks (or drops) every entry in it. */
	override fun onSectionClick(section: HistorySection) {
		if (selectedIds.value.isEmpty()) {
			viewModel.setSectionCollapsed(section.key, !section.isCollapsed)
			view?.hapticFeedback(HapticEffect.LIGHT_CLICK)
		} else {
			toggleSectionSelection(section)
		}
	}

	/** Holding a section starts selecting with all of it already picked. */
	override fun onSectionLongClick(section: HistorySection) {
		if (selectedIds.value.isEmpty()) {
			viewModel.setSectionCollapsed(section.key, false)
			selectSection(section)
			view?.hapticFeedback(HapticEffect.LONG_PRESS)
		} else {
			toggleSectionSelection(section)
		}
	}

	override fun onFilterOptionClick(option: ListFilterOption) {
		selectionController?.clear()
		viewModel.toggleFilterOption(option)
	}

	override fun onClearFiltersClick() = viewModel.clearFilter()


	override fun onRequestMoreItems() = viewModel.requestMoreItems()

	override fun onRequestAllItems() = viewModel.requestAllItems()

	override fun onListScrolled(isUserDragging: Boolean) {
		if (!isUserDragging && ignoreResetToTopScroll) {
			val state = lazyGridState
			if (state != null && state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0) {
				ignoreResetToTopScroll = false
				return
			}
			ignoreResetToTopScroll = false
		}
		checkpoint?.onScroll(isUserDragging)
	}

	// endregion

	// region Selection

	override fun onSelectionChanged(controller: ListSelectionController, count: Int) {
		if (count > 0) {
			checkpoint?.hide()
		}
		selectedIds.value = if (count == 0) emptySet() else controller.peekCheckedIds().toSet()
		if (count == 0) {
			pendingSection = null
			pendingSectionIds = emptySet()
		}
	}

	override fun onCreateActionMode(
		controller: ListSelectionController,
		menuInflater: MenuInflater,
		menu: Menu,
	): Boolean {
		menuInflater.inflate(R.menu.mode_history, menu)
		return menu.hasVisibleItems()
	}

	override fun onPrepareActionMode(controller: ListSelectionController, mode: ActionMode?, menu: Menu): Boolean {
		val hasNoLocal = selectedItems.none { it.isLocal }
		val isSingleSelection = controller.count == 1
		menu.findItem(R.id.action_save)?.isVisible = hasNoLocal
		menu.findItem(R.id.action_fix)?.isVisible = hasNoLocal
		menu.findItem(R.id.action_edit_override)?.isVisible = isSingleSelection
		return super.onPrepareActionMode(controller, mode, menu)
	}

	override fun onActionItemClicked(controller: ListSelectionController, mode: ActionMode?, item: MenuItem): Boolean {
		return when (item.itemId) {
			R.id.action_select_all -> {
				selectionController?.addAll(viewModel.allLoadedMangaIds())
				true
			}

			R.id.action_remove -> {
				viewModel.removeFromHistory(selectedItemsIds)
				mode?.finish()
				true
			}

			R.id.action_share -> {
				ShareHelper(requireContext()).shareMangaLinks(selectedItems)
				mode?.finish()
				true
			}

			R.id.action_favourite -> {
				router.showFavoriteDialog(selectedItems)
				mode?.finish()
				true
			}

			R.id.action_save -> {
				router.showDownloadDialog(selectedItems, viewBinding?.host)
				mode?.finish()
				true
			}

			R.id.action_edit_override -> {
				router.openMangaOverrideConfig(selectedItems.singleOrNull() ?: return false)
				mode?.finish()
				true
			}

			R.id.action_fix -> {
				val itemsSnapshot = selectedItemsIds
				val ctx = context ?: return false
				showConfirmDialog(
					context = ctx,
					icon = R.drawable.ic_auto_fix,
					title = item.title?.toString().orEmpty(),
					message = ctx.getString(R.string.manga_fix_prompt),
					confirmLabel = ctx.getString(R.string.fix),
				) {
					AutoFixService.start(ctx, itemsSnapshot)
					mode?.finish()
				}
				true
			}

			R.id.action_mark_read, R.id.action_mark_unread -> {
				val isRead = item.itemId == R.id.action_mark_read
				val itemsSnapshot = selectedItems
				val ctx = context ?: return false
				showConfirmDialog(
					context = ctx,
					icon = if (isRead) R.drawable.ic_eye_check else R.drawable.ic_mark_unread,
					title = ctx.getString(if (isRead) R.string.mark_as_read else R.string.mark_as_unread),
					message = ctx.getString(if (isRead) R.string.mark_as_completed_prompt else R.string.mark_as_unread_prompt),
				) {
					viewModel.markAsRead(itemsSnapshot, isRead)
					mode?.finish()
				}
				true
			}

			else -> false
		}
	}

	// endregion

	private companion object {

		const val CHECKPOINT_SCOPE = "history"
	}
}
