package org.koitharu.kotatsu.favourites.ui.list

import android.graphics.Rect
import android.view.Menu
import android.view.MenuItem
import androidx.annotation.CallSuper
import androidx.appcompat.view.ActionMode
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.compose.ComposePageFragment
import org.koitharu.kotatsu.core.ui.list.ListSelectionController
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.ui.model.ExtensionFilter
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.list.ui.onMangaActionClicked
import org.koitharu.kotatsu.parsers.model.Manga

/** What the Favourites tab and a category opened on its own share: taps, filters and the selection. */
abstract class BaseFavouritesFragment : ComposePageFragment() {

	/** The category the selection belongs to. */
	protected abstract val selectionPage: FavouritesPageController?

	final override val selectionMenu = R.menu.mode_favourites

	/** "Select all" was picked before everything was loaded; the rest gets picked as it arrives. */
	private var isSelectAllPending = false

	/** Its entries picked so far, so one the user unticks meanwhile isn't picked again. */
	private var selectAllSeenIds: Set<Long> = emptySet()

	protected val selectedItems: Set<Manga>
		get() = selectionPage?.getLoadedManga(selectedItemsIds).orEmpty()

	protected fun onPageChanged(page: FavouritesPageController, state: FavouritesPageState) {
		if (state.isLoading || state.error != null) return
		val controller = selectionController ?: return
		if (controller.count == 0) return
		controller.retainAll(state.validIds())
		if (isSelectAllPending && selectedIds.value.isNotEmpty()) {
			val loadedIds = state.allMangaModels().mapTo(HashSet()) { it.id }
			controller.addAll(loadedIds - selectAllSeenIds)
			selectAllSeenIds = selectAllSeenIds + loadedIds
			if (!state.canLoadMore) {
				isSelectAllPending = false
				page.retainSelection(selectedIds.value)
				selectAllSeenIds = emptySet()
			}
		}
		controller.invalidate()
	}

	// region Selection

	@CallSuper
	override fun onSelectionChanged(controller: ListSelectionController, count: Int) {
		super.onSelectionChanged(controller, count)
		if (!isSelectAllPending || count == 0) selectionPage?.retainSelection(selectedIds.value)
		if (count == 0) {
			isSelectAllPending = false
			selectAllSeenIds = emptySet()
		}
	}

	override fun onPrepareActionMode(controller: ListSelectionController, mode: ActionMode?, menu: Menu): Boolean {
		val page = selectionPage
		val pinned = page?.pinnedIds?.value.orEmpty()
		val ids = selectedItemsIds
		val hasNoLocal = selectedItems.none { it.isLocal }
		menu.findItem(R.id.action_pin)?.isVisible = ids.isNotEmpty() && ids.none { it in pinned }
		menu.findItem(R.id.action_unpin)?.isVisible = ids.isNotEmpty() && ids.all { it in pinned }
		menu.findItem(R.id.action_save)?.isVisible = hasNoLocal
		menu.findItem(R.id.action_fix)?.isVisible = hasNoLocal
		menu.findItem(R.id.action_edit_override)?.isVisible = controller.count == 1
		menu.findItem(R.id.action_select_all)?.isVisible = !isSelectAllPending && page != null &&
			(page.state.value.canLoadMore || controller.count < page.allLoadedMangaIds().size)
		return super.onPrepareActionMode(controller, mode, menu)
	}

	override fun onActionItemClicked(controller: ListSelectionController, mode: ActionMode?, item: MenuItem): Boolean {
		val page = selectionPage ?: return false
		when (item.itemId) {
			R.id.action_pin -> page.setPinned(selectedItemsIds, true)
			R.id.action_unpin -> page.setPinned(selectedItemsIds, false)
			R.id.action_remove -> page.removeFromFavourites(selectedItemsIds)

			R.id.action_select_all -> {
				val loaded = page.allLoadedMangaIds()
				isSelectAllPending = page.state.value.canLoadMore
				controller.addAll(loaded)
				if (isSelectAllPending) {
					selectAllSeenIds = loaded.toSet()
					page.requestAllItems()
				}
				return true
			}

			else -> return onMangaActionClicked(mode, item, selectedItemsIds, selectedItems, page::markAsRead)
		}
		mode?.finish()
		return true
	}

	// endregion

	protected open inner class PageActions(private val page: FavouritesPageController) : FavouritesPageActions {

		override fun onItemClick(item: MangaListModel) {
			if (!toggleSelection(item.id)) router.openDetails(item.toMangaWithOverride())
		}

		override fun onItemLongClick(item: MangaListModel) = startSelection(item.id)

		override fun onReadClick(manga: Manga) {
			if (!toggleSelection(manga.id)) router.openReader(manga)
		}

		override fun onFilterOptionClick(option: ListFilterOption) {
			selectionController?.clear()
			page.toggleFilterOption(option)
		}

		override fun onExtensionFilterClick(filter: ExtensionFilter, anchorBounds: Rect) {
			showFavouritesExtensionFilterPopup(
				anchorView = viewBinding?.host?.composeView ?: return,
				anchorBounds = anchorBounds,
				initialFilter = filter,
				pageStateFlow = page.state,
				imageLoader = coil,
				onOptionChanged = { option, isApplied ->
					selectionController?.clear()
					page.setFilterOption(option, isApplied)
				},
				onReset = { options ->
					selectionController?.clear()
					page.clearFilterOptions(options)
				},
			)
		}

		override fun onClearFiltersClick() = page.clearFilter()

		override fun onTogglePinnedCollapsed() = page.togglePinnedCollapsed()

		override fun onVisible(first: Int, last: Int) = page.onVisible(first, last)
	}
}
