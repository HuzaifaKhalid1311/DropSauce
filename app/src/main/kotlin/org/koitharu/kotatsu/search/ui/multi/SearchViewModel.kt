package org.koitharu.kotatsu.search.ui.multi

import androidx.collection.ArraySet
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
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
	val failedSources: List<MangaSource> = emptyList(),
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

	/** Manga vs novel sources. Picked from the scope button group and remembered for next time. */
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

	private val _mangaCache = MutableStateFlow(ScopeCache())
	private val _novelCache = MutableStateFlow(ScopeCache())

	val mangaState: StateFlow<SearchScopeState> = combine(
		_mangaCache,
		_pinnedOnly,
		_localOnly,
	) { cache, pinned, local ->
		cache.toUiState(pinnedOnly = pinned, localOnly = local)
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, SearchScopeState())

	val novelState: StateFlow<SearchScopeState> = combine(
		_novelCache,
		_pinnedOnly,
		_localOnly,
	) { cache, pinned, local ->
		cache.toUiState(pinnedOnly = pinned, localOnly = local)
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, SearchScopeState())

	private var mangaParentJob: Job = SupervisorJob(viewModelScope.coroutineContext[Job])
	private var novelParentJob: Job = SupervisorJob(viewModelScope.coroutineContext[Job])
	private var mangaSemaphore = Semaphore(MAX_PARALLELISM)
	private var novelSemaphore = Semaphore(MAX_PARALLELISM)
	private var mangaLocalDone = CompletableDeferred<Unit>()
	private var novelLocalDone = CompletableDeferred<Unit>()
	@Volatile
	private var mangaGeneration = 0
	@Volatile
	private var novelGeneration = 0

	init {
		ensureScopeSearched(isNovel = _novelScope.value)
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
		collectFrom(mangaState.value.exactSections)
		collectFrom(mangaState.value.fallbackSections)
		collectFrom(novelState.value.exactSections)
		collectFrom(novelState.value.fallbackSections)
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
		ensureScopeSearched(isNovel)
	}

	fun setPinnedOnly(value: Boolean) {
		if (_pinnedOnly.value != value) {
			settings.isSearchPinnedOnly = value
			_pinnedOnly.value = value
			// Filter cached results immediately and only fetch sources not searched yet.
			ensureScopeSearched(isNovel = _novelScope.value)
		}
	}

	fun setLocalOnly(value: Boolean) {
		if (_localOnly.value != value) {
			settings.isSearchLocalOnly = value
			_localOnly.value = value
			// Filter cached results immediately and only fetch remote sources if turning off local-only.
			ensureScopeSearched(isNovel = _novelScope.value)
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
			ensureScopeSearched(isNovel = _novelScope.value)
		}
	}

	fun retryActiveScope() {
		val isNovel = _novelScope.value
		resetScope(isNovel)
		ensureScopeSearched(isNovel)
	}

	private fun restartAllScopes() {
		resetScope(isNovel = false)
		resetScope(isNovel = true)
		ensureScopeSearched(isNovel = _novelScope.value)
	}

	private fun resetScope(isNovel: Boolean) {
		if (isNovel) {
			novelGeneration++
			novelParentJob.cancel()
			novelParentJob = SupervisorJob(viewModelScope.coroutineContext[Job])
			novelSemaphore = Semaphore(MAX_PARALLELISM)
			novelLocalDone = CompletableDeferred()
			_novelCache.value = ScopeCache()
		} else {
			mangaGeneration++
			mangaParentJob.cancel()
			mangaParentJob = SupervisorJob(viewModelScope.coroutineContext[Job])
			mangaSemaphore = Semaphore(MAX_PARALLELISM)
			mangaLocalDone = CompletableDeferred()
			_mangaCache.value = ScopeCache()
		}
	}

	private fun scopeCacheFlow(isNovel: Boolean): MutableStateFlow<ScopeCache> =
		if (isNovel) _novelCache else _mangaCache

	private fun ensureScopeSearched(isNovel: Boolean) {
		val currentQuery = query
		val currentKind = _kind.value
		val isPinned = _pinnedOnly.value
		val isLocal = _localOnly.value
		val cacheFlow = scopeCacheFlow(isNovel)
		val parentJob = if (isNovel) novelParentJob else mangaParentJob
		val semaphore = if (isNovel) novelSemaphore else mangaSemaphore
		val localDone = if (isNovel) novelLocalDone else mangaLocalDone
		val generation = if (isNovel) novelGeneration else mangaGeneration

		fun isCurrentGeneration(): Boolean =
			if (isNovel) generation == novelGeneration else generation == mangaGeneration

		launchLoadingJob(Dispatchers.Default + parentJob) {
			if (!isCurrentGeneration()) return@launchLoadingJob

			val sources = sourcesRepository.getEnabledSources()
			val enabledForScope = sources.filter { it.isNovelSource == isNovel }
			val pinnedForScope = sourcesRepository.getPinnedSources()
				.filter { it.isNovelSource == isNovel }
				.mapTo(HashSet()) { it.name }

			val requiredSources = when {
				isLocal -> emptyList()
				isPinned -> enabledForScope.filter { it.name in pinnedForScope }
				else -> enabledForScope
			}

			var needLocal = false
			var missingRemote: List<MangaSource> = emptyList()
			cacheFlow.update { current ->
				if (!isCurrentGeneration()) {
					needLocal = false
					missingRemote = emptyList()
					return@update current
				}
				val startLocal = !current.localDone && !current.localSearching
				val toFetch = requiredSources.filter {
					it.name !in current.completedRemoteSources && it.name !in current.inflightRemoteSources
				}
				needLocal = startLocal
				missingRemote = toFetch
				current.copy(
					hasStarted = true,
					localSearching = current.localSearching || startLocal,
					enabledSources = enabledForScope,
					pinnedSourceNames = pinnedForScope,
					inflightRemoteSources = current.inflightRemoteSources + toFetch.map { it.name },
				)
			}

			if (!isCurrentGeneration() || (!needLocal && missingRemote.isEmpty())) {
				return@launchLoadingJob
			}

			val remoteJobs = missingRemote.map { source ->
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
								recordRemoteResult(cacheFlow, source, result)
							}
						} else if (isCurrentGeneration()) {
							cacheFlow.update { it.copy(inflightRemoteSources = it.inflightRemoteSources - source.name) }
						}
					}
				}
			}

			if (needLocal) {
				try {
					val favorites = searchFavorites(currentQuery, currentKind, isNovel)
					if (isCurrentGeneration() && favorites != null && favorites.list.isNotEmpty()) {
						cacheFlow.update { it.copy(localSections = it.localSections + favorites) }
					}
					val history = searchHistory(currentQuery, currentKind, isNovel)
					if (isCurrentGeneration() && history != null && history.list.isNotEmpty()) {
						cacheFlow.update { it.copy(localSections = it.localSections + history) }
					}
					val local = searchLocal(currentQuery, currentKind, isNovel)
					if (isCurrentGeneration() && local != null && local.list.isNotEmpty()) {
						cacheFlow.update { it.copy(localSections = it.localSections + local) }
					}
				} finally {
					if (isCurrentGeneration()) {
						cacheFlow.update { it.copy(localDone = true, localSearching = false) }
					}
					localDone.complete(Unit)
				}
			}

			remoteJobs.joinAll()
		}
	}

	private fun recordRemoteResult(
		cacheFlow: MutableStateFlow<ScopeCache>,
		source: MangaSource,
		item: SearchResultsListModel?,
	) {
		val sourceName = source.name
		cacheFlow.update { current ->
			val nextCompleted = current.completedRemoteSources + sourceName
			val nextInflight = current.inflightRemoteSources - sourceName
			when {
				item?.error != null -> current.copy(
					failedRemoteSources = current.failedRemoteSources + (sourceName to source),
					completedRemoteSources = nextCompleted,
					inflightRemoteSources = nextInflight,
				)

				item == null || item.list.isEmpty() -> current.copy(
					failedRemoteSources = current.failedRemoteSources - sourceName,
					completedRemoteSources = nextCompleted,
					inflightRemoteSources = nextInflight,
				)

				item.isGenreFallback -> current.copy(
					remoteFallbackBySource = current.remoteFallbackBySource + (sourceName to item),
					failedRemoteSources = current.failedRemoteSources - sourceName,
					completedRemoteSources = nextCompleted,
					inflightRemoteSources = nextInflight,
				)

				else -> current.copy(
					remoteExactBySource = current.remoteExactBySource + (sourceName to item),
					failedRemoteSources = current.failedRemoteSources - sourceName,
					completedRemoteSources = nextCompleted,
					inflightRemoteSources = nextInflight,
				)
			}
		}
	}

	private data class ScopeCache(
		val hasStarted: Boolean = false,
		val localDone: Boolean = false,
		val localSearching: Boolean = false,
		val localSections: List<SearchResultsListModel> = emptyList(),
		val remoteExactBySource: Map<String, SearchResultsListModel> = emptyMap(),
		val remoteFallbackBySource: Map<String, SearchResultsListModel> = emptyMap(),
		val failedRemoteSources: Map<String, MangaSource> = emptyMap(),
		val completedRemoteSources: Set<String> = emptySet(),
		val inflightRemoteSources: Set<String> = emptySet(),
		val enabledSources: List<MangaSource> = emptyList(),
		val pinnedSourceNames: Set<String> = emptySet(),
	) {

		fun toUiState(pinnedOnly: Boolean, localOnly: Boolean): SearchScopeState {
			if (!hasStarted) return SearchScopeState()

			val allowedRemoteNames: Set<String>? = when {
				localOnly -> emptySet()
				pinnedOnly -> pinnedSourceNames
				else -> null
			}

			val visibleExact = buildList {
				addAll(localSections)
				when {
					allowedRemoteNames == null -> addAll(remoteExactBySource.values)
					allowedRemoteNames.isNotEmpty() -> {
						for ((name, section) in remoteExactBySource) {
							if (name in allowedRemoteNames) add(section)
						}
					}
				}
			}

			val visibleFallback = when {
				allowedRemoteNames == null -> remoteFallbackBySource.values.toList()
				allowedRemoteNames.isEmpty() -> emptyList()
				else -> remoteFallbackBySource.entries
					.filter { it.key in allowedRemoteNames }
					.map { it.value }
			}

			val relevantRemoteSources = when {
				localOnly -> emptyList()
				pinnedOnly -> enabledSources.filter { it.name in pinnedSourceNames }
				else -> enabledSources
			}
			val total = relevantRemoteSources.size
			val completed = relevantRemoteSources.count { it.name in completedRemoteSources }
			val anyRelevantInflight = relevantRemoteSources.any { it.name in inflightRemoteSources }
			val visibleFailed = relevantRemoteSources.filter { it.name in failedRemoteSources }

			return SearchScopeState(
				exactSections = visibleExact,
				fallbackSections = visibleFallback,
				failedSources = visibleFailed,
				isSearching = localSearching || anyRelevantInflight,
				hasSearched = true,
				completedSources = completed,
				totalSources = total,
			)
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
			} catch (e: CancellationException) {
				throw e
			} catch (e: Throwable) {
				resultDeferred.complete(SearchResultsListModel(0, source, null, null, emptyList(), e))
			}
		}
		var timedOut = false
		val result = try {
			withTimeoutOrNull(SOURCE_SEARCH_TIMEOUT_MS) {
				resultDeferred.await()
			} ?: run {
				timedOut = !resultDeferred.isCompleted
				null
			}
		} finally {
			if (!resultDeferred.isCompleted) {
				worker.cancel()
			}
		}
		return if (timedOut) {
			SearchResultsListModel(0, source, null, null, emptyList(), RuntimeException("Timed out"))
		} else {
			result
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
