package org.koitharu.kotatsu.favourites.ui.list

import android.graphics.Rect
import androidx.annotation.CallSuper
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.compose.ComposePageFragment
import org.koitharu.kotatsu.core.ui.list.SelectionController
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.ui.editAction
import org.koitharu.kotatsu.list.ui.fixAction
import org.koitharu.kotatsu.list.ui.markAsAction
import org.koitharu.kotatsu.list.ui.model.ExtensionFilter
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.list.ui.saveAction
import org.koitharu.kotatsu.list.ui.shareAction
import org.koitharu.kotatsu.parsers.model.Manga

/** What the Favourites tab and a category opened on its own share: taps, filters and the selection. */
abstract class BaseFavouritesFragment : ComposePageFragment() {

	/** The category the selection belongs to. */
	protected abstract val selectionPage: FavouritesPageController?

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
	override fun onSelectionChanged(controller: SelectionController, count: Int) {
		super.onSelectionChanged(controller, count)
		if (!isSelectAllPending || count == 0) selectionPage?.retainSelection(selectedIds.value)
		if (count == 0) {
			isSelectAllPending = false
			selectAllSeenIds = emptySet()
		}
	}

	override fun selectionActions(controller: SelectionController): List<MenuAction> {
		val page = selectionPage ?: return emptyList()
		val pinned = page.pinnedIds.value
		val ids = selectedItemsIds
		val hasNoLocal = selectedItems.none { it.isLocal }
		return listOfNotNull(
			selectionAction(R.string.categories, R.drawable.ic_heart) { router.showFavoriteDialog(selectedItems) },
			selectionAction(R.string.pin, R.drawable.ic_pin) { page.setPinned(selectedItemsIds, true) }
				.takeIf { ids.isNotEmpty() && ids.none { it in pinned } },
			selectionAction(R.string.unpin, R.drawable.ic_unpin) { page.setPinned(selectedItemsIds, false) }
				.takeIf { ids.isNotEmpty() && ids.all { it in pinned } },
			selectionAction(R.string.remove, R.drawable.ic_delete) { page.removeFromFavourites(selectedItemsIds) },
			MenuAction(getString(android.R.string.selectAll), R.drawable.ic_select_group) { selectAll(controller, page) }
				.takeIf {
					!isSelectAllPending && (page.state.value.canLoadMore || controller.count < page.allLoadedMangaIds().size)
				},
			saveAction(::selectedItems).takeIf { hasNoLocal },
			markAsAction(controller, ::selectedItems, page::markAsRead),
			fixAction(controller).takeIf { hasNoLocal },
			editAction(controller, ::selectedItems),
			shareAction(::selectedItems),
		)
	}

	private fun selectAll(controller: SelectionController, page: FavouritesPageController) {
		val loaded = page.allLoadedMangaIds()
		isSelectAllPending = page.state.value.canLoadMore
		controller.addAll(loaded)
		if (isSelectAllPending) {
			selectAllSeenIds = loaded.toSet()
			page.requestAllItems()
		}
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
				anchorView = pageHost?.composeView ?: return,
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
