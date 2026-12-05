package org.koitharu.kotatsu.search.ui.multi

import androidx.collection.ArraySet
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.LocalMangaSource
import org.koitharu.kotatsu.core.model.UnknownMangaSource
import org.koitharu.kotatsu.core.model.isNovelSource
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.core.prefs.observeAsStateFlow
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.explore.data.MangaSourcesRepository
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.history.data.HistoryRepository
import org.koitharu.kotatsu.list.domain.MangaListMapper
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.search.domain.SearchKind
import org.koitharu.kotatsu.search.domain.SearchV2Helper
import javax.inject.Inject

private const val MAX_PARALLELISM = 4
private const val SOURCE_SEARCH_TIMEOUT_MS = 15_000L

data class SearchScopeState(
	val exactSections: List<SearchResultsListModel> = emptyList(),
	val fallbackSections: List<SearchResultsListModel> = emptyList(),
	val isSearching: Boolean = false,
	val hasSearched: Boolean = false,
	val completedSources: Int = 0,
	val totalSources: Int = 0,
) {

	val isEmpty: Boolean
		get() = exactSections.isEmpty() && fallbackSections.isEmpty()

	val totalResultCount: Int
		get() = exactSections.sumOf { it.list.size } + fallbackSections.sumOf { it.list.size }
}

@HiltViewModel
class SearchViewModel @Inject constructor(
	private val savedStateHandle: SavedStateHandle,
	private val mangaListMapper: MangaListMapper,
	private val searchHelperFactory: SearchV2Helper.Factory,
	private val sourcesRepository: MangaSourcesRepository,
	private val historyRepository: HistoryRepository,
	private val favouritesRepository: FavouritesRepository,
	private val settings: AppSettings,
) : BaseViewModel() {

	val query: String = savedStateHandle.get<String>(AppRouter.KEY_QUERY).orEmpty()

	private val _kind = MutableStateFlow(savedStateHandle.get<SearchKind>(AppRouter.KEY_KIND) ?: SearchKind.SIMPLE)
	val kind: StateFlow<SearchKind> = _kind.asStateFlow()

	/** Manga vs novel sources. Picked from the gliding switcher pill and remembered for next time. */
	private val _novelScope = MutableStateFlow(settings.isGlobalSearchNovelScope)
	val novelScope: StateFlow<Boolean> = _novelScope.asStateFlow()

	private val _pinnedOnly = MutableStateFlow(settings.isSearchPinnedOnly)
	val pinnedOnly: StateFlow<Boolean> = _pinnedOnly.asStateFlow()

	private val _localOnly = MutableStateFlow(settings.isSearchLocalOnly)
	val localOnly: StateFlow<Boolean> = _localOnly.asStateFlow()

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

	private val _mangaState = MutableStateFlow(SearchScopeState())
	val mangaState: StateFlow<SearchScopeState> = _mangaState.asStateFlow()

	private val _novelState = MutableStateFlow(SearchScopeState())
	val novelState: StateFlow<SearchScopeState> = _novelState.asStateFlow()

	private var mangaJob: Job? = null
	private var novelJob: Job? = null
	@Volatile
	private var mangaGeneration = 0
	@Volatile
	private var novelGeneration = 0

	init {
		startSearchForScope(isNovel = _novelScope.value)
	}

	fun getItems(ids: Set<Long>): Set<Manga> {
		val result = ArraySet<Manga>(ids.size)
		fun collectFrom(sections: List<SearchResultsListModel>) {
			for (section in sections) {
				for (item in section.list) {
					if (item.id in ids) {
						result.add(item.manga)
					}
				}
			}
		}
		collectFrom(_mangaState.value.exactSections)
		collectFrom(_mangaState.value.fallbackSections)
		collectFrom(_novelState.value.exactSections)
		collectFrom(_novelState.value.fallbackSections)
		return result
	}

	fun setSearchKind(newKind: SearchKind) {
		if (_kind.value != newKind) {
			_kind.value = newKind
			savedStateHandle[AppRouter.KEY_KIND] = newKind
			restartAllScopes()
		}
	}

	fun setNovelScope(isNovel: Boolean) {
		if (_novelScope.value != isNovel) {
			settings.isGlobalSearchNovelScope = isNovel
			_novelScope.value = isNovel
		}
		val targetState = scopeStateFlow(isNovel).value
		if (!targetState.hasSearched && !targetState.isSearching) {
			startSearchForScope(isNovel)
		}
	}

	fun setPinnedOnly(value: Boolean) {
		if (_pinnedOnly.value != value) {
			settings.isSearchPinnedOnly = value
			_pinnedOnly.value = value
			restartAllScopes()
		}
	}

	fun setLocalOnly(value: Boolean) {
		if (_localOnly.value != value) {
			settings.isSearchLocalOnly = value
			_localOnly.value = value
			restartAllScopes()
		}
	}

	fun clearFilters() {
		var changed = false
		if (_pinnedOnly.value) {
			settings.isSearchPinnedOnly = false
			_pinnedOnly.value = false
			changed = true
		}
		if (_localOnly.value) {
			settings.isSearchLocalOnly = false
			_localOnly.value = false
			changed = true
		}
		if (changed) {
			restartAllScopes()
		}
	}

	fun retryActiveScope() {
		startSearchForScope(isNovel = _novelScope.value)
	}

	private fun restartAllScopes() {
		mangaJob?.cancel()
		novelJob?.cancel()
		mangaGeneration++
		novelGeneration++
		_mangaState.value = SearchScopeState()
		_novelState.value = SearchScopeState()
		startSearchForScope(isNovel = _novelScope.value)
	}

	private fun scopeStateFlow(isNovel: Boolean): MutableStateFlow<SearchScopeState> =
		if (isNovel) _novelState else _mangaState

	private fun startSearchForScope(isNovel: Boolean) {
		val currentQuery = query
		val currentKind = _kind.value
		val isPinned = _pinnedOnly.value
		val isLocal = _localOnly.value
		val stateFlow = scopeStateFlow(isNovel)

		val prevJob: Job?
		val generation: Int
		if (isNovel) {
			prevJob = novelJob
			generation = ++novelGeneration
		} else {
			prevJob = mangaJob
			generation = ++mangaGeneration
		}

		fun isCurrentGeneration(): Boolean =
			if (isNovel) generation == novelGeneration else generation == mangaGeneration

		stateFlow.value = SearchScopeState(
			isSearching = true,
			hasSearched = true,
		)

		val job = launchLoadingJob(Dispatchers.Default) {
			prevJob?.cancelAndJoin()
			try {
				// Source requests start right away instead of after the local phase (a full storage
				// scan with many downloads); their results still land below the local sections.
				val localDone = CompletableDeferred<Unit>()
				val remoteSources = if (isLocal) {
					emptyList()
				} else {
					val sources = if (isPinned) {
						sourcesRepository.getPinnedSources().toList()
					} else {
						sourcesRepository.getEnabledSources()
					}
					sources.filter { it.isNovelSource == isNovel }
				}

				if (isCurrentGeneration()) {
					stateFlow.update { it.copy(totalSources = remoteSources.size, completedSources = 0) }
				}

				val remoteJobs = if (remoteSources.isEmpty()) {
					emptyList()
				} else {
					val semaphore = Semaphore(MAX_PARALLELISM)
					remoteSources.map { source ->
						launch {
							var result: SearchResultsListModel? = null
							try {
								result = semaphore.withPermit {
									searchSourceWithTimeout(source, currentQuery, currentKind)
								}
							} finally {
								if (currentCoroutineContext().isActive && isCurrentGeneration()) {
									localDone.await()
									if (isCurrentGeneration()) {
										appendResult(stateFlow, result, incrementCompleted = true)
									}
								}
							}
						}
					}
				}

				val favorites = searchFavorites(currentQuery, currentKind, isNovel)
				if (isCurrentGeneration()) appendResult(stateFlow, favorites)
				val history = searchHistory(currentQuery, currentKind, isNovel)
				if (isCurrentGeneration()) appendResult(stateFlow, history)
				val local = searchLocal(currentQuery, currentKind, isNovel)
				if (isCurrentGeneration()) appendResult(stateFlow, local)
				localDone.complete(Unit)
				remoteJobs.joinAll()
			} finally {
				if (isCurrentGeneration()) {
					stateFlow.update { it.copy(isSearching = false, hasSearched = true) }
				}
			}
		}

		if (isNovel) {
			novelJob = job
		} else {
			mangaJob = job
		}
	}

	private fun appendResult(
		stateFlow: MutableStateFlow<SearchScopeState>,
		item: SearchResultsListModel?,
		incrementCompleted: Boolean = false,
	) {
		stateFlow.update { current ->
			val nextCompleted = if (incrementCompleted) {
				(current.completedSources + 1).coerceAtMost(current.totalSources.coerceAtLeast(current.completedSources + 1))
			} else {
				current.completedSources
			}
			if (item == null || item.list.isEmpty()) {
				if (nextCompleted == current.completedSources) current
				else current.copy(completedSources = nextCompleted)
			} else if (item.isGenreFallback) {
				current.copy(
					fallbackSections = current.fallbackSections + item,
					completedSources = nextCompleted,
				)
			} else {
				current.copy(
					exactSections = current.exactSections + item,
					completedSources = nextCompleted,
				)
			}
		}
	}

	/**
	 * Runs a single source search with a hard [SOURCE_SEARCH_TIMEOUT_MS] cap that doesn't wait on
	 * uninterruptible blocking OkHttp/WebView calls inside extensions, so an unavailable or slow
	 * extension is skipped cleanly instead of leaving global search stuck at `n-1 / n`.
	 */
	private suspend fun searchSourceWithTimeout(
		source: MangaSource,
		query: String,
		kind: SearchKind,
	): SearchResultsListModel? {
		val resultDeferred = CompletableDeferred<SearchResultsListModel?>()
		val worker = viewModelScope.launch(Dispatchers.IO) {
			try {
				resultDeferred.complete(searchSource(source, query, kind))
			} catch (_: Throwable) {
				resultDeferred.complete(null)
			}
		}
		return try {
			withTimeoutOrNull(SOURCE_SEARCH_TIMEOUT_MS) {
				resultDeferred.await()
			}
		} finally {
			if (!resultDeferred.isCompleted) {
				worker.cancel()
			}
		}
	}

	private suspend fun searchSource(
		source: MangaSource,
		query: String,
		kind: SearchKind,
	): SearchResultsListModel? = runCatchingCancellable {
		val searchHelper = searchHelperFactory.create(source)
		searchHelper(query, kind)
	}.fold(
		onSuccess = { result ->
			val uniqueManga = result?.manga?.distinctBy { it.id }.orEmpty()
			if (result == null || uniqueManga.isEmpty()) {
				null
			} else {
				val list = mangaListMapper.toListModelList(
					manga = uniqueManga,
					mode = ListMode.GRID,
				)
				SearchResultsListModel(
					titleResId = 0,
					source = source,
					list = list,
					error = null,
					listFilter = result.listFilter,
					sortOrder = result.sortOrder,
					isGenreFallback = result.isGenreFallback,
				)
			}
		},
		onFailure = { error ->
			error.printStackTraceDebug()
			SearchResultsListModel(0, source, null, null, emptyList(), error)
		},
	)

	private suspend fun searchHistory(
		query: String,
		kind: SearchKind,
		isNovelScope: Boolean,
	): SearchResultsListModel? = runCatchingCancellable {
		historyRepository.search(query, kind, Int.MAX_VALUE)
			.filter { it.source.isNovelSource == isNovelScope }
			.distinctBy { it.id }
	}.fold(
		onSuccess = { result ->
			if (result.isNotEmpty()) {
				SearchResultsListModel(
					titleResId = R.string.history,
					source = UnknownMangaSource,
					list = mangaListMapper.toListModelList(manga = result, mode = ListMode.GRID),
					error = null,
					listFilter = null,
					sortOrder = null,
				)
			} else {
				null
			}
		},
		onFailure = { error ->
			SearchResultsListModel(
				titleResId = R.string.history,
				source = UnknownMangaSource,
				list = emptyList(),
				error = error,
				listFilter = null,
				sortOrder = null,
			)
		},
	)

	private suspend fun searchFavorites(
		query: String,
		kind: SearchKind,
		isNovelScope: Boolean,
	): SearchResultsListModel? = runCatchingCancellable {
		favouritesRepository.search(query, kind, Int.MAX_VALUE)
			.filter { it.source.isNovelSource == isNovelScope }
			.distinctBy { it.id }
	}.fold(
		onSuccess = { result ->
			if (result.isNotEmpty()) {
				SearchResultsListModel(
					titleResId = R.string.favourites,
					source = UnknownMangaSource,
					list = mangaListMapper.toListModelList(
						manga = result,
						mode = ListMode.GRID,
						flags = MangaListMapper.NO_FAVORITE,
					),
					error = null,
					listFilter = null,
					sortOrder = null,
				)
			} else {
				null
			}
		},
		onFailure = { error ->
			SearchResultsListModel(
				titleResId = R.string.favourites,
				source = UnknownMangaSource,
				list = emptyList(),
				error = error,
				listFilter = null,
				sortOrder = null,
			)
		},
	)

	private suspend fun searchLocal(
		query: String,
		kind: SearchKind,
		isNovelScope: Boolean,
	): SearchResultsListModel? = if (isNovelScope) {
		null
	} else runCatchingCancellable {
		searchHelperFactory.create(LocalMangaSource).invoke(query, kind)
	}.fold(
		onSuccess = { result ->
			val uniqueManga = result?.manga?.distinctBy { it.id }.orEmpty()
			if (result != null && uniqueManga.isNotEmpty()) {
				SearchResultsListModel(
					titleResId = 0,
					source = LocalMangaSource,
					list = mangaListMapper.toListModelList(
						manga = uniqueManga,
						mode = ListMode.GRID,
						flags = MangaListMapper.NO_SAVED,
					),
					error = null,
					listFilter = result.listFilter,
					sortOrder = result.sortOrder,
				)
			} else {
				null
			}
		},
		onFailure = { error ->
			SearchResultsListModel(
				titleResId = 0,
				source = LocalMangaSource,
				list = emptyList(),
				error = error,
				listFilter = null,
				sortOrder = null,
			)
		},
	)
}
