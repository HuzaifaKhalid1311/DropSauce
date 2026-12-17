package org.koitharu.kotatsu.favourites.ui.container

import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.FavouriteCategory
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.core.prefs.observeAsStateFlow
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.core.ui.util.ReversibleAction
import org.koitharu.kotatsu.core.ui.util.ReversibleHandle
import org.koitharu.kotatsu.core.util.ext.MutableEventFlow
import org.koitharu.kotatsu.core.util.ext.call
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.favourites.ui.list.FavouritesListFragment.Companion.NO_ID
import org.koitharu.kotatsu.favourites.ui.list.FavouritesPageController
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.tracker.work.TrackWorker
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

@HiltViewModel
class FavouritesContainerViewModel @Inject constructor(
	private val settings: AppSettings,
	private val favouritesRepository: FavouritesRepository,
	private val pageControllerFactory: FavouritesPageController.Factory,
	private val trackScheduler: TrackWorker.Scheduler,
) : BaseViewModel() {

	val onActionDone = MutableEventFlow<ReversibleAction>()

	@Volatile
	private var lastRandomMangaId: Long? = null

	/**
	 * Picks a random title straight from [categoryId] (respecting active filters), skipping anything
	 * already >= 90% read and avoiding immediate repeats. Falls back to any title in the tab if all
	 * entries are already finished (e.g. a Completed category).
	 */
	suspend fun findRandomManga(categoryId: Long): Manga? {
		val filters = pageControllerOrNull(categoryId)?.currentEffectiveFilters()
			?: settings.effectiveContentFilterOptions(settings.contentFilter, settings.mixedSourceNames)
		val lastId = lastRandomMangaId
		val picked = favouritesRepository.findRandomManga(categoryId, filters, RANDOM_MAX_PROGRESS, lastId)
			?: favouritesRepository.findRandomManga(categoryId, filters, RANDOM_MAX_PROGRESS, null)
			?: favouritesRepository.findRandomManga(categoryId, filters, null, lastId)
			?: favouritesRepository.findRandomManga(categoryId, filters, null, null)
		if (picked != null) {
			lastRandomMangaId = picked.id
		}
		return picked
	}

	private val pageCallbacks = object : FavouritesPageController.Callbacks {
		override fun onActionDone(action: ReversibleAction) = onActionDone.call(action)
		override fun onError(error: Throwable) = errorEvent.call(error)
	}

	private val pageControllers = ConcurrentHashMap<Long, FavouritesPageController>()
	private val savedScrollPositions = ConcurrentHashMap<Long, Pair<Int, Int>>()

	private val _activeCategoryId = MutableStateFlow<Long?>(null)
	val activeCategoryId: StateFlow<Long?> = _activeCategoryId.asStateFlow()

	@Volatile
	private var lastActiveIndex: Int = 0

	private val categoriesStateFlow = favouritesRepository.observeCategoriesForLibrary()
		.withErrorHandling()
		.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.WhileSubscribed(0L), null)

	val categories: StateFlow<List<FavouriteTabModel>> = combine(
		categoriesStateFlow.filterNotNull(),
		observeAllFavouritesVisibility(),
	) { list, showAll ->
		list.toUi(showAll)
	}.onEach { tabs ->
		val validIds = tabs.mapTo(HashSet(tabs.size)) { it.id }
		if (tabs.isEmpty()) {
			_activeCategoryId.value = null
		} else {
			val current = _activeCategoryId.value
			if (current == null || current !in validIds) {
				// Stay on the neighbouring tab index when the active category is hidden or deleted.
				val fallbackIdx = lastActiveIndex.coerceIn(0, tabs.lastIndex)
				_activeCategoryId.value = tabs[fallbackIdx].id
				lastActiveIndex = fallbackIdx
			} else {
				lastActiveIndex = tabs.indexOfFirst { it.id == current }.coerceAtLeast(0)
			}
		}
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.WhileSubscribed(5_000L), emptyList())

	val isEmpty: StateFlow<Boolean> = categoriesStateFlow.map {
		it?.isEmpty() == true
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.WhileSubscribed(5_000L), false)

	val listMode: StateFlow<ListMode> = settings.observeAsStateFlow(
		scope = viewModelScope + Dispatchers.Default,
		key = AppSettings.KEY_LIST_MODE_FAVORITES,
		valueProducer = { favoritesListMode },
	)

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

	val activeSortOrder: StateFlow<ListSortOrder?> = _activeCategoryId
		.flatMapLatest { id -> if (id == null) flowOf(null) else pageController(id).sortOrder }
		.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, null)

	fun setActiveCategory(categoryId: Long) {
		val idx = categories.value.indexOfFirst { it.id == categoryId }
		if (idx >= 0) {
			lastActiveIndex = idx
		}
		_activeCategoryId.value = categoryId
	}

	fun pageController(categoryId: Long): FavouritesPageController =
		pageControllers.computeIfAbsent(categoryId) { id ->
			pageControllerFactory.create(
				categoryId = id,
				parentScope = viewModelScope,
				callbacks = pageCallbacks,
			)
		}

	fun pageControllerOrNull(categoryId: Long): FavouritesPageController? = pageControllers[categoryId]

	/**
	 * Called by the screen once it has actually drawn without these tabs. Closing pages as soon as the
	 * data changes would kill a page that is still on screen when a tab is hidden and shown again while
	 * the screen is in the background (it never redraws without the tab, so it keeps the closed page).
	 */
	fun releaseStalePages(validIds: Set<Long>) {
		val staleIds = pageControllers.keys.filter { it !in validIds }
		for (staleId in staleIds) {
			pageControllers.remove(staleId)?.close()
			savedScrollPositions.remove(staleId)
		}
	}

	fun getSavedScrollPosition(categoryId: Long): Pair<Int, Int> =
		savedScrollPositions[categoryId] ?: (0 to 0)

	fun saveScrollPosition(categoryId: Long, index: Int, offset: Int) {
		savedScrollPositions[categoryId] = index to offset
	}

	fun clearSavedScrollPositions() {
		savedScrollPositions.clear()
	}

	fun setActiveSortOrder(value: ListSortOrder) {
		val id = _activeCategoryId.value ?: return
		pageController(id).setSortOrder(value)
	}

	fun updateCategory(categoryId: Long) {
		launchJob(Dispatchers.Default) {
			if (trackScheduler.isOneShotRunning()) {
				onActionDone.call(ReversibleAction(R.string.updates_already_checking, null))
				return@launchJob
			}
			trackScheduler.startForCategory(categoryId)
			val tabTitle = categories.value.firstOrNull { it.id == categoryId }?.title
			if (tabTitle != null) {
				onActionDone.call(ReversibleAction(R.string.checking_category_updates, listOf(tabTitle), null))
			} else {
				onActionDone.call(ReversibleAction(R.string.checking_for_updates, null))
			}
		}
	}

	fun hide(categoryId: Long) {
		launchJob(Dispatchers.Default) {
			if (categoryId == NO_ID) {
				settings.isAllFavouritesVisible = false
			} else {
				favouritesRepository.updateCategory(categoryId, isVisibleInLibrary = false)
				val reverse = ReversibleHandle {
					favouritesRepository.updateCategory(categoryId, isVisibleInLibrary = true)
				}
				onActionDone.call(ReversibleAction(R.string.category_hidden_done, reverse))
			}
		}
	}

	fun deleteCategory(categoryId: Long) {
		launchJob(Dispatchers.Default) {
			favouritesRepository.removeCategories(setOf(categoryId))
		}
	}

	/**
	 * Moves [mangas] from [fromCategoryId] to [targetTab] (or adds them when dragged from "All favorites"),
	 * invoking [onComplete] on the main thread with whether any change was actually committed.
	 */
	fun moveToCategory(
		fromCategoryId: Long,
		targetTab: FavouriteTabModel,
		mangas: Set<Manga>,
		onComplete: (moved: Boolean) -> Unit,
	) {
		val targetTitle = targetTab.title
		if (targetTitle == null || targetTab.id == NO_ID || targetTab.id == fromCategoryId || mangas.isEmpty()) {
			onComplete(false)
			return
		}
		launchJob(Dispatchers.Default) {
			val handle = favouritesRepository.moveToCategory(
				fromCategoryId = fromCategoryId,
				toCategoryId = targetTab.id,
				mangas = mangas,
			)
			if (handle != null) {
				val msgRes = if (fromCategoryId == NO_ID) {
					R.string.added_to_category
				} else {
					R.string.moved_to_category
				}
				onActionDone.call(ReversibleAction(msgRes, listOf(targetTitle), handle))
			} else {
				onActionDone.call(ReversibleAction(R.string.already_in_category, listOf(targetTitle), null))
			}
			withContext(Dispatchers.Main.immediate) {
				onComplete(handle != null)
			}
		}
	}

	private fun List<FavouriteCategory>.toUi(
		showAll: Boolean,
	): List<FavouriteTabModel> {
		if (isEmpty()) {
			return emptyList()
		}
		val result = ArrayList<FavouriteTabModel>(if (showAll) size + 1 else size)
		if (showAll) {
			result.add(FavouriteTabModel(NO_ID, null))
		}
		mapTo(result) { FavouriteTabModel(it.id, it.title) }
		return result
	}

	private fun observeAllFavouritesVisibility() = settings.observeAsFlow(
		key = AppSettings.KEY_ALL_FAVOURITES_VISIBLE,
		valueProducer = { isAllFavouritesVisible },
	)

	private companion object {
		const val RANDOM_MAX_PROGRESS = 0.9f
	}
}
