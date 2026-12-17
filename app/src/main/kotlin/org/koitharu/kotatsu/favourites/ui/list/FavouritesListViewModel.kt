package org.koitharu.kotatsu.favourites.ui.list

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.core.prefs.observeAsStateFlow
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.core.ui.util.ReversibleAction
import org.koitharu.kotatsu.core.util.ext.MutableEventFlow
import org.koitharu.kotatsu.core.util.ext.call
import org.koitharu.kotatsu.favourites.ui.list.FavouritesListFragment.Companion.NO_ID
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.list.domain.QuickFilterListener
import org.koitharu.kotatsu.parsers.model.Manga
import javax.inject.Inject

@HiltViewModel
class FavouritesListViewModel @Inject constructor(
	savedStateHandle: SavedStateHandle,
	private val settings: AppSettings,
	controllerFactory: FavouritesPageController.Factory,
) : BaseViewModel(), QuickFilterListener {

	val categoryId: Long = savedStateHandle[AppRouter.KEY_ID] ?: NO_ID
	val onActionDone = MutableEventFlow<ReversibleAction>()

	private val controller = controllerFactory.create(
		categoryId = categoryId,
		parentScope = viewModelScope,
		callbacks = object : FavouritesPageController.Callbacks {
			override fun onActionDone(action: ReversibleAction) = onActionDone.call(action)
			override fun onError(error: Throwable) = errorEvent.call(error)
		},
	)

	val state: StateFlow<FavouritesPageState>
		get() = controller.state

	val listMode: StateFlow<ListMode>
		get() = controller.listMode

	val sortOrder: StateFlow<ListSortOrder?>
		get() = controller.sortOrder

	val pinnedIds: StateFlow<List<Long>>
		get() = controller.pinnedIds

	val gridScale: StateFlow<Float> = settings.observeAsStateFlow(
		scope = viewModelScope + Dispatchers.Default,
		key = AppSettings.KEY_GRID_SIZE,
		valueProducer = { gridSize / 100f },
	)

	val isTitleTapToReadEnabled: StateFlow<Boolean> = settings.observeAsStateFlow(
		scope = viewModelScope + Dispatchers.Default,
		key = AppSettings.KEY_TITLE_TAP_TO_READ,
		valueProducer = { isTitleTapToReadEnabled },
	)

	fun setSortOrder(value: ListSortOrder) = controller.setSortOrder(value)

	override fun setFilterOption(option: ListFilterOption, isApplied: Boolean) =
		controller.setFilterOption(option, isApplied)

	override fun toggleFilterOption(option: ListFilterOption) =
		controller.toggleFilterOption(option)

	override fun clearFilter() = controller.clearFilter()

	fun clearFilterOptions(options: Collection<ListFilterOption>) =
		controller.clearFilterOptions(options)


	fun markAsRead(items: Set<Manga>, isRead: Boolean) = controller.markAsRead(items, isRead)

	fun removeFromFavourites(ids: Set<Long>) = controller.removeFromFavourites(ids)

	fun setPinned(ids: Set<Long>, isPinned: Boolean) = controller.setPinned(ids, isPinned)

	fun togglePinnedCollapsed() = controller.togglePinnedCollapsed()

	fun onVisible(first: Int, last: Int) = controller.onVisible(first, last)

	fun retainSelection(ids: Set<Long>) = controller.retainSelection(ids)

	fun requestAllItems() = controller.requestAllItems()

	fun allLoadedMangaIds(): List<Long> = controller.allLoadedMangaIds()

	fun getLoadedManga(ids: Collection<Long>): Set<Manga> = controller.getLoadedManga(ids)
}
