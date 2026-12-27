package org.koitharu.kotatsu.history.ui

import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.view.ActionMode
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.getValue
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.compose.ComposeHostBinding
import org.koitharu.kotatsu.core.ui.compose.ComposePageFragment
import org.koitharu.kotatsu.core.ui.compose.scrollToTop
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.list.ListCheckpoint
import org.koitharu.kotatsu.core.ui.list.ListSelectionController
import org.koitharu.kotatsu.core.ui.util.MenuInvalidator
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.addMenuProvider
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.list.ui.model.rowId
import org.koitharu.kotatsu.list.ui.onMangaActionClicked
import org.koitharu.kotatsu.main.ui.BottomBlurFactorProvider
import org.koitharu.kotatsu.main.ui.bottomBlurFactor
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner
import org.koitharu.kotatsu.main.ui.owners.ListCheckpointOwner
import org.koitharu.kotatsu.parsers.model.Manga
import javax.inject.Inject

@AndroidEntryPoint
class HistoryListFragment :
	ComposePageFragment(),
	HistoryPageActions,
	BottomBlurFactorProvider {

	@Inject
	lateinit var settings: AppSettings

	private val viewModel by viewModels<HistoryListViewModel>()
	override val selectionMenu = R.menu.mode_history

	private var checkpoint: ListCheckpoint? = null
	private var lazyGridState: LazyGridState? = null

	/** A section picked before all of it was loaded; the rest gets picked as it arrives. */
	private var pendingSection: String? = null

	/** Its entries picked so far, so one the user unticks meanwhile isn't picked again. */
	private var pendingSectionIds: Set<Long> = emptySet()

	/** Suppresses hiding the checkpoint pill on the automatic scroll-to-top when opening the tab. */
	private var ignoreResetToTopScroll: Boolean = false

	private val selectedItems: Set<Manga>
		get() = collectSelectedItems()

	override fun getBottomBlurFactor(screenBottomInContainer: Float, barOverlap: Float): Float {
		val items = viewModel.content.value
		if (items.none { it is MangaListModel || it is HistorySection }) return 0f
		return lazyGridState?.bottomBlurFactor(screenBottomInContainer, barOverlap) ?: 0f
	}

	override fun onViewBindingCreated(binding: ComposeHostBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		checkpoint = ListCheckpoint(CHECKPOINT_SCOPE, settings).also {
			it.attach(
				gridState = { lazyGridState },
				items = { viewModel.content.value },
				hapticView = { viewBinding?.host },
				button = (activity as? ListCheckpointOwner)?.listCheckpointButton,
				onDisableRequested = ::confirmDisableCheckpoint,
				onRevealHidden = ::revealCheckpointRow,
			)
		}

		setPageContent {
			val items by viewModel.content.collectAsStateWithLifecycle()
			val listMode by viewModel.listMode.collectAsStateWithLifecycle()
			val gridScale by viewModel.gridScale.collectAsStateWithLifecycle()
			val titleTapToRead by viewModel.isTitleTapToReadEnabled.collectAsStateWithLifecycle()
			val insets = pageInsets()
			HistoryScreen(
				host = binding.host,
				gridState = rememberLazyGridState().also { lazyGridState = it },
				items = items,
				settingsListMode = listMode,
				gridScale = gridScale,
				isTitleTapToReadEnabled = titleTapToRead,
				selectedIds = selectedIds.value,
				startInset = insets.start,
				endInset = insets.end,
				bottomInset = insets.bottom,
				imageLoader = coil,
				actions = this,
			)
		}

		addMenuProvider(HistoryListMenuProvider(binding.root.context, router, settings, viewModel))
		viewModel.isStatsEnabled.observe(viewLifecycleOwner, Lifecycle.State.STARTED, MenuInvalidator(requireActivity()))

		viewModel.content.observe(viewLifecycleOwner, Lifecycle.State.STARTED) { list ->
			val controller = selectionController
			if (controller != null && controller.count > 0 && list.none { it is LoadingState }) {
				controller.retainAll(list.allIds())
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
		lazyGridState = null
		super.onDestroyView()
	}

	/** Back to the top of History (and re-expands a hidden top bar), for tab switches and reselecting its nav item. */
	fun scrollToTop(smooth: Boolean) {
		(activity as? AppBarOwner)?.appBar?.setExpanded(true, smooth)
		val state = lazyGridState ?: return
		val scope = composeScope ?: return
		if (!smooth) {
			ignoreResetToTopScroll = state.firstVisibleItemIndex != 0 || state.firstVisibleItemScrollOffset != 0
		}
		scope.launch { state.scrollToTop(smooth) }
	}

	/** Every title in the list, including unloaded and folded ones. */
	private fun List<ListModel>.allIds(): Set<Long> = flatMapTo(HashSet()) { row ->
		if (row is HistorySection) row.allIds else listOfNotNull(row.rowId)
	}

	private fun onHistoryChanged(list: List<ListModel>) {
		val key = pendingSection ?: return
		val section = list.firstNotNullOfOrNull { (it as? HistorySection)?.takeIf { s -> s.key == key } }
		if (section == null) {
			viewModel.retainSelection(selectedIds.value)
			pendingSection = null
			pendingSectionIds = emptySet()
			return
		}
		selectionController?.addAll(section.itemIds - pendingSectionIds)
		pendingSectionIds = pendingSectionIds + section.itemIds
		if (section.isFullyLoaded) {
			pendingSection = null
			pendingSectionIds = emptySet()
			viewModel.retainSelection(selectedIds.value)
		}
	}

	private fun selectSection(section: HistorySection) {
		selectionController?.addAll(section.itemIds)
		if (!section.isFullyLoaded) {
			pendingSection = section.key
			pendingSectionIds = section.itemIds.toSet()
			viewModel.retainSelection(selectedIds.value, section)
		}
	}

	/** The jump-back target may sit in a folded section: open it up. */
	private fun revealCheckpointRow(mangaId: Long): Boolean {
		val section = viewModel.content.value.firstNotNullOfOrNull { item ->
			(item as? HistorySection)?.takeIf { it.isCollapsed && mangaId in it.allIds }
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
		if (!toggleSelection(item.id)) router.openDetails(item.toMangaWithOverride())
	}

	override fun onItemLongClick(item: MangaListModel) = startSelection(item.id)

	override fun onReadClick(manga: Manga) {
		if (!toggleSelection(manga.id)) router.openReader(manga)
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

	override fun onVisible(first: Int, last: Int) = viewModel.onVisible(first, last)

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
		super.onSelectionChanged(controller, count)
		if (pendingSection == null || count == 0) viewModel.retainSelection(selectedIds.value)
		if (count == 0) {
			pendingSection = null
			pendingSectionIds = emptySet()
		}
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
		if (item.itemId != R.id.action_remove) {
			return onMangaActionClicked(mode, item, selectedItemsIds, selectedItems, viewModel::markAsRead)
		}
		viewModel.removeFromHistory(selectedItemsIds)
		mode?.finish()
		return true
	}

	// endregion

	private companion object {

		const val CHECKPOINT_SCOPE = "history"
	}
}
