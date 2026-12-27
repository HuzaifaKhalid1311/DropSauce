package org.koitharu.kotatsu.favourites.ui.list

import androidx.compose.runtime.Immutable
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.core.ui.util.ReversibleAction
import org.koitharu.kotatsu.core.util.ext.flattenLatest
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.favourites.data.FavouriteIndexRow
import org.koitharu.kotatsu.list.domain.MangaWindowLoader
import org.koitharu.kotatsu.favourites.domain.FavoritesListQuickFilter
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.favourites.ui.list.FavouritesListFragment.Companion.NO_ID
import org.koitharu.kotatsu.history.domain.MarkAsReadUseCase
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.list.domain.MangaListMapper
import org.koitharu.kotatsu.list.domain.QuickFilterListener
import org.koitharu.kotatsu.list.ui.model.ButtonFooter
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ErrorFooter
import org.koitharu.kotatsu.list.ui.model.ErrorState
import org.koitharu.kotatsu.list.ui.model.ListHeader
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingFooter
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.list.ui.model.MangaCompactListModel
import org.koitharu.kotatsu.list.ui.model.MangaDetailedListModel
import org.koitharu.kotatsu.list.ui.model.MangaGridModel
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.list.ui.model.QuickFilter
import org.koitharu.kotatsu.list.ui.model.TipModel
import org.koitharu.kotatsu.list.ui.model.toErrorState
import org.koitharu.kotatsu.local.data.LocalStorageChanges
import org.koitharu.kotatsu.local.domain.model.LocalManga
import org.koitharu.kotatsu.mihon.MihonExtensionManager
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.tracker.domain.TrackingRepository


@Immutable
data class FavouritesPageState(
	val isLoading: Boolean = true,
	val error: ErrorState? = null,
	val quickFilter: QuickFilter? = null,
	val pinnedItems: List<MangaListModel> = emptyList(),
	val isPinnedCollapsed: Boolean = false,
	val items: List<MangaListModel> = emptyList(),
	val emptyState: EmptyState? = null,
	val pins: List<FavouriteIndexRow> = emptyList(),
	val regular: List<FavouriteIndexRow> = emptyList(),
	val tip: TipModel? = null,
	/** Titled groups inside [regular], by the index each one starts at. */
	val headers: Map<Int, ListHeader> = emptyMap(),
	/** What follows the last title: the next page loading, its error or a button. */
	val footer: ListModel? = null,
) {
	val canLoadMore: Boolean get() = pins.size + regular.size > pinnedItems.size + items.size

	val hasManga: Boolean
		get() = pins.isNotEmpty() || regular.isNotEmpty()

	fun validIds(): Set<Long> = pins.mapTo(HashSet()) { it.id }.also { ids -> regular.mapTo(ids) { it.id } }

	fun allMangaModels(): List<MangaListModel> = when {
		pinnedItems.isEmpty() -> items
		items.isEmpty() -> pinnedItems
		else -> pinnedItems + items
	}
}

/** Rows of any title list in the shape of the Favourites page, which draws those lists too. */
fun List<ListModel>.toPageState(): FavouritesPageState {
	val items = ArrayList<MangaListModel>(size)
	val headers = LinkedHashMap<Int, ListHeader>()
	for (row in this) {
		when (row) {
			is MangaListModel -> items += row
			is ListHeader -> headers[items.size] = row
			else -> Unit
		}
	}
	return FavouritesPageState(
		isLoading = any { it is LoadingState },
		error = firstNotNullOfOrNull { it as? ErrorState },
		quickFilter = firstNotNullOfOrNull { it as? QuickFilter },
		items = items,
		emptyState = firstNotNullOfOrNull { it as? EmptyState },
		regular = items.map { FavouriteIndexRow(it.id, it.title.take(1)) },
		tip = firstNotNullOfOrNull { it as? TipModel },
		headers = headers,
		footer = lastOrNull()?.takeIf { it is LoadingFooter || it is ErrorFooter || it is ButtonFooter },
	)
}

private data class FavoritesSlice(
	val pins: List<FavouriteIndexRow>,
	val regular: List<FavouriteIndexRow>,
	val appliedFilters: Set<ListFilterOption>,
	val effectiveFilters: Set<ListFilterOption>,
)

/**
 * Reusable per-category state controller shared by [org.koitharu.kotatsu.favourites.ui.container.FavouritesContainerViewModel]
 * (one per visible tab) and [FavouritesListViewModel] (standalone [org.koitharu.kotatsu.favourites.ui.FavouritesActivity]).
 */
class FavouritesPageController @AssistedInject constructor(
	@Assisted val categoryId: Long,
	@Assisted parentScope: CoroutineScope,
	@Assisted private val callbacks: Callbacks,
	private val repository: FavouritesRepository,
	private val loader: MangaWindowLoader,
	private val markAsReadUseCase: MarkAsReadUseCase,
	quickFilterFactory: FavoritesListQuickFilter.Factory,
	private val settings: AppSettings,
	private val mihonExtensionManager: MihonExtensionManager,
	private val mangaDataRepository: MangaDataRepository,
	private val trackingRepository: TrackingRepository,
	@param:LocalStorageChanges private val localStorageChanges: SharedFlow<LocalManga?>,
) : QuickFilterListener {

	interface Callbacks {
		fun onActionDone(action: ReversibleAction)
		fun onError(error: Throwable)
	}

	private val scope = CoroutineScope(
		parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]),
	)
	private val errorHandler = CoroutineExceptionHandler { _, throwable ->
		throwable.printStackTraceDebug()
		if (throwable !is CancellationException) {
			callbacks.onError(throwable)
		}
	}

	private val quickFilter = quickFilterFactory.create(categoryId).also { it.remember("favourites_$categoryId", scope) }
	private val refreshTrigger = MutableStateFlow(Any())

	val listMode: StateFlow<ListMode> = settings.observeAsFlow(AppSettings.KEY_LIST_MODE_FAVORITES) { favoritesListMode }
		.stateIn(scope + Dispatchers.Default, SharingStarted.Eagerly, settings.favoritesListMode)

	val sortOrder: StateFlow<ListSortOrder?> = if (categoryId == NO_ID) {
		settings.observeAsFlow(AppSettings.KEY_FAVORITES_ORDER) {
			allFavoritesSortOrder
		}
	} else {
		repository.observeCategory(categoryId)
			.catch { e ->
				e.printStackTraceDebug()
				callbacks.onError(e)
			}
			.map { it?.order }
	}.stateIn(scope + Dispatchers.Default, SharingStarted.Eagerly, null)

	val pinnedIds: StateFlow<List<Long>> = settings.observeAsFlow(
		AppSettings.KEY_FAVORITES_PINNED + categoryId,
	) {
		getPinnedFavourites(categoryId)
	}.stateIn(
		scope + Dispatchers.Default,
		SharingStarted.Eagerly,
		settings.getPinnedFavourites(categoryId),
	)

	private val pinnedCollapsedKey = categoryId.toString()

	private val isPinnedCollapsedFlow = settings.observeAsFlow(AppSettings.KEY_FAVORITES_PINNED_COLLAPSED) {
		pinnedCollapsedKey in favouritesCollapsedPinnedCategories
	}

	val state: StateFlow<FavouritesPageState> = combine(
		combine(observeFavorites(), observeListModeWithTriggers()) { slice, mode ->
			slice to loader.Page(mode, slice.effectiveFilters, MangaListMapper.NO_FAVORITE)
		},
		isPinnedCollapsedFlow.distinctUntilChanged(),
		loader.window,
	) { (slice, page), collapsed, window ->
		val filter = quickFilter.filterItem(slice.appliedFilters)
		val pins = slice.pins
		val regular = slice.regular
		if (pins.isEmpty() && regular.isEmpty()) {
			return@combine FavouritesPageState(
				isLoading = false,
				quickFilter = filter.takeIf { slice.appliedFilters.isNotEmpty() },
				emptyState = getEmptyState(slice.appliedFilters.isNotEmpty()),
			)
		}
		val prefix = if (filter == null) 0 else 1
		val visiblePins = if (collapsed) 0 else pins.size
		val start = if (pins.isEmpty()) prefix else prefix + visiblePins + 2
		val ids = linkedSetOf<Long>()
		pins.take(4).mapTo(ids) { it.id }
		for (position in window.range) {
			val pin = position - prefix - 1
			val row = if (pin in 0 until visiblePins) pins[pin] else regular.getOrNull(position - start)
			if (row != null) ids += row.id
		}
		if (window.retained.isNotEmpty()) {
			for (row in pins) if (row.id in window.retained) ids += row.id
			for (row in regular) if (row.id in window.retained) ids += row.id
		}
		val mapped = page.load(ids)
		val (pinnedModels, regularModels) = partitionPinnedFavourites(mapped, pins.map { it.id })
		FavouritesPageState(
			isLoading = false, quickFilter = filter, isPinnedCollapsed = collapsed,
			pins = pins, regular = regular, pinnedItems = pinnedModels, items = regularModels,
		)
	}.distinctUntilChanged().catch {
		emit(FavouritesPageState(isLoading = false, error = it.toErrorState(canRetry = false)))
	}.stateIn(scope + Dispatchers.Default, SharingStarted.WhileSubscribed(60_000L), FavouritesPageState(isLoading = true))

	fun onRefresh() {
		refreshTrigger.value = Any()
	}

	/** A real category keeps its own sort in the database, the "All" tab uses the setting. */
	fun setSortOrder(value: ListSortOrder) {
		if (categoryId == NO_ID) {
			settings.allFavoritesSortOrder = value
		} else {
			scope.launch(Dispatchers.Default + errorHandler) {
				repository.setCategoryOrder(categoryId, value)
			}
		}
	}

	override fun setFilterOption(option: ListFilterOption, isApplied: Boolean) {
		quickFilter.setFilterOption(option, isApplied)
	}

	override fun toggleFilterOption(option: ListFilterOption) {
		quickFilter.toggleFilterOption(option)
	}

	override fun clearFilter() {
		quickFilter.clearFilter()
	}

	fun clearFilterOptions(options: Collection<ListFilterOption>) {
		for (option in options) {
			quickFilter.setFilterOption(option, isApplied = false)
		}
	}

	fun markAsRead(items: Set<Manga>, isRead: Boolean) {
		if (items.isEmpty()) return
		scope.launch(Dispatchers.Default + errorHandler) {
			markAsReadUseCase(items, isRead)
			onRefresh()
		}
	}

	fun removeFromFavourites(ids: Set<Long>) {
		if (ids.isEmpty()) return
		scope.launch(Dispatchers.Default + errorHandler) {
			val handle = if (categoryId == NO_ID) {
				repository.removeFromFavourites(ids)
			} else {
				repository.removeFromCategory(categoryId, ids)
			}
			callbacks.onActionDone(ReversibleAction(R.string.removed_from_favourites, handle))
		}
	}

	fun setPinned(ids: Set<Long>, isPinned: Boolean) {
		if (ids.isEmpty()) return
		val current = settings.getPinnedFavourites(categoryId)
		val updated = if (isPinned) {
			current + (ids - current.toSet()) // append new pins, keep pin order
		} else {
			current - ids
		}
		settings.setPinnedFavourites(categoryId, updated)
	}

	fun togglePinnedCollapsed() {
		val current = settings.favouritesCollapsedPinnedCategories
		settings.favouritesCollapsedPinnedCategories = if (pinnedCollapsedKey in current) {
			current - pinnedCollapsedKey
		} else {
			current + pinnedCollapsedKey
		}
	}

	fun onVisible(first: Int, last: Int) = loader.move(first, last)

	fun retainSelection(ids: Set<Long>) = loader.retain(ids)

	fun requestAllItems() {
		val page = state.value
		loader.retain(page.validIds())
	}

	fun allLoadedMangaIds(): List<Long> = state.value.allMangaModels().map { it.id }

	fun getLoadedManga(ids: Collection<Long>): Set<Manga> {
		if (ids.isEmpty()) return emptySet()
		val idSet = if (ids is Set<Long>) ids else ids.toHashSet()
		val result = LinkedHashSet<Manga>(idSet.size)
		for (model in state.value.allMangaModels()) {
			if (model.id in idSet) {
				result.add(model.manga)
			}
		}
		return result
	}

	fun currentEffectiveFilters(): Set<ListFilterOption> {
		val applied = quickFilter.appliedOptions.value
		val global = settings.effectiveContentFilterOptions(settings.contentFilter, settings.mixedSourceNames)
		return if (global.isEmpty()) applied else applied + global
	}

	fun close() {
		scope.cancel()
	}

	private fun observeListModeWithTriggers(): Flow<ListMode> = combine(
		listMode,
		merge(
			mangaDataRepository.observeOverridesTrigger(emitInitialState = true),
			mangaDataRepository.observeFavoritesTrigger(emitInitialState = true),
			trackingRepository.observeTracksChanged().distinctUntilChanged(),
			localStorageChanges.onStart { emit(null) },
		),
		settings.observeChanges().filter { key ->
			key == AppSettings.KEY_PROGRESS_INDICATORS ||
				key == AppSettings.KEY_TRACKER_ENABLED ||
				key == AppSettings.KEY_QUICK_FILTER ||
				key == AppSettings.KEY_MANGA_LIST_BADGES ||
				key == AppSettings.KEY_TITLE_OVER_COVER ||
				key == AppSettings.KEY_GRID_SPACING_INCREASED
		}.onStart { emit("") },
	) { mode, _, _ ->
		mode
	}

	private fun observeFilterPair(): Flow<Pair<Set<ListFilterOption>, Set<ListFilterOption>>> = combine(
		quickFilter.appliedOptions,
		settings.observeAsFlow(AppSettings.KEY_CONTENT_FILTER) { contentFilter },
		settings.observeAsFlow(AppSettings.KEY_MIXED_SOURCE_NAMES) { mixedSourceNames },
	) { applied, contentFilter, mixedSources ->
		val global = settings.effectiveContentFilterOptions(contentFilter, mixedSources)
		applied to if (global.isEmpty()) applied else applied + global
	}

	// Queried again once extensions are loaded (entries read before that carry an unresolved source)
	// and when refreshTrigger fires (e.g. Mark as read/unread affecting Completed filter or Progress sort).
	private fun observeFavorites(): Flow<FavoritesSlice> = combine(
		sortOrder.filterNotNull(),
		observeFilterPair(),
		pinnedIds,
		mihonExtensionManager.isReady,
		refreshTrigger,
	) { order, (applied, effective), pinned, _, _ ->
		val pins = pinned.takeIfDefaultState(effective)
		loader.prepare(effective)
		repository.observeIndex(categoryId, order, effective, pins).map { rows ->
			val pinned = pins.toHashSet()
			val split = rows.indexOfFirst { it.id !in pinned }.let { if (it < 0) rows.size else it }
			FavoritesSlice(rows.subList(0, split), rows.subList(split, rows.size), applied, effective)
		}
	}.flattenLatest()

	// Pins apply only in the default (unfiltered) state; the global SFW options are settings, not user filters.
	private fun List<Long>.takeIfDefaultState(filters: Set<ListFilterOption>): List<Long> =
		if (filters.all { it == ListFilterOption.SFW || it is ListFilterOption.ExcludeSources }) this else emptyList()

	private fun getEmptyState(hasFilters: Boolean) = if (hasFilters) {
		EmptyState(
			icon = R.drawable.ic_empty_favourites,
			textPrimary = R.string.nothing_found,
			textSecondary = R.string.text_empty_holder_secondary_filtered,
			actionStringRes = R.string.reset_filter,
		)
	} else {
		EmptyState(
			icon = R.drawable.ic_empty_favourites,
			textPrimary = R.string.text_empty_holder_primary,
			textSecondary = if (categoryId == NO_ID) {
				R.string.you_have_not_favourites_yet
			} else {
				R.string.favourites_category_empty
			},
			actionStringRes = 0,
		)
	}

	@AssistedFactory
	interface Factory {
		fun create(
			categoryId: Long,
			parentScope: CoroutineScope,
			callbacks: Callbacks,
		): FavouritesPageController
	}
}

/**
 * Splits mapped favourites into the dedicated pinned section (ordered by [pinnedIds]) and the rest.
 */
internal fun partitionPinnedFavourites(
	models: List<MangaListModel>,
	pinnedIds: List<Long>,
): Pair<List<MangaListModel>, List<MangaListModel>> {
	if (pinnedIds.isEmpty() || models.isEmpty()) {
		return emptyList<MangaListModel>() to models
	}
	val pinnedSet = pinnedIds.toHashSet()
	val pinnedById = HashMap<Long, MangaListModel>(pinnedSet.size)
	val regular = ArrayList<MangaListModel>(models.size)
	for (model in models) {
		if (model.manga.id in pinnedSet) {
			pinnedById[model.manga.id] = model.withPinned(true)
		} else {
			regular.add(model)
		}
	}
	if (pinnedById.isEmpty()) {
		return emptyList<MangaListModel>() to models
	}
	val orderedPinned = ArrayList<MangaListModel>(pinnedById.size)
	for (id in pinnedIds) {
		// Remove on lookup so duplicate ids in persisted prefs never emit duplicate LazyGrid keys.
		pinnedById.remove(id)?.let(orderedPinned::add)
	}
	return orderedPinned to regular
}

private fun MangaListModel.withPinned(isPinned: Boolean): MangaListModel = when (this) {
	is MangaGridModel -> copy(isPinned = isPinned)
	is MangaDetailedListModel -> copy(isPinned = isPinned)
	is MangaCompactListModel -> copy(isPinned = isPinned)
}
