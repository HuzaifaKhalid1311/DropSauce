package org.koitharu.kotatsu.search.ui.suggestion

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.core.parser.MangaLinkResolver
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.core.prefs.NavItem
import org.koitharu.kotatsu.core.prefs.SearchSuggestionType
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.history.data.HistoryRepository
import org.koitharu.kotatsu.list.domain.MangaListMapper
import org.koitharu.kotatsu.list.ui.model.MangaDetailedListModel
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.search.domain.MangaSearchRepository
import org.koitharu.kotatsu.search.domain.SearchKind
import javax.inject.Inject

private const val DEBOUNCE_TIMEOUT = 220L
private const val MAX_MANGA_ITEMS = 12
private const val MAX_QUERY_ITEMS = 16
private const val MAX_HINTS_ITEMS = 3
private const val MAX_AUTHORS_ITEMS = 2
private const val MAX_SOURCES_ITEMS = 6
private const val MAX_SOURCES_TIPS_ITEMS = 2
private const val KEY_SUGGESTION_QUERY = "search_suggestion_query"
private const val KEY_SELECTED_TAGS = "search_selected_tags"

data class SearchOverlayUiState(
	val query: String = "",
	val showQuickTags: Boolean = false,
	val quickTags: List<String> = emptyList(),
	val selectedTags: List<String> = emptyList(),
	val manga: List<Manga> = emptyList(),
	val recentQueries: List<String> = emptyList(),
	val queryHints: List<String> = emptyList(),
	val matchingSources: List<MangaSource> = emptyList(),
	val recentSources: List<MangaSource> = emptyList(),
	val authors: List<String> = emptyList(),
	val errors: List<Throwable> = emptyList(),
)

/** [manga] is null if [link] couldn't be opened. */
data class SearchLinkResult(val link: String, val manga: MangaDetailedListModel?)

@HiltViewModel
class SearchSuggestionViewModel @Inject constructor(
	private val savedStateHandle: SavedStateHandle,
	private val repository: MangaSearchRepository,
	private val settings: AppSettings,
	private val favouritesRepository: FavouritesRepository,
	private val historyRepository: HistoryRepository,
	private val mangaListMapper: MangaListMapper,
	private val linkResolver: MangaLinkResolver,
) : BaseViewModel() {

	private val _query = MutableStateFlow(savedStateHandle.get<String>(KEY_SUGGESTION_QUERY).orEmpty())
	val query: StateFlow<String> = _query.asStateFlow()

	private val invalidationTrigger = MutableStateFlow(0)

	/** Genres ticked in the chip row, searched together with the floating search button. */
	val selectedTags = MutableStateFlow<List<String>>(
		savedStateHandle.get<ArrayList<String>>(KEY_SELECTED_TAGS).orEmpty(),
	)

	private val baseEmptyUiStateFlow: Flow<SearchOverlayUiState> = combine(
		settings.observeAsFlow(AppSettings.KEY_SEARCH_SUGGESTION_TYPES) { searchSuggestionTypes },
		settings.observeAsFlow(AppSettings.KEY_QUICK_FILTER) { isQuickFilterEnabled },
		invalidationTrigger,
	) { types, isQuickFilterEnabled, _ ->
		SearchSuggestionRequest("", types, isQuickFilterEnabled)
	}.mapLatest { request ->
		buildSearchSuggestion(request)
	}.distinctUntilChanged()
		.withErrorHandling()
		.flowOn(Dispatchers.Default)

	private val emptyUiStateFlow: Flow<SearchOverlayUiState> = combine(
		baseEmptyUiStateFlow,
		selectedTags,
	) { state, selected ->
		if (state.selectedTags == selected) state else state.copy(selectedTags = selected)
	}.distinctUntilChanged()

	private val typingUiStateFlow: Flow<SearchOverlayUiState> = combine(
		_query.debounce { if (it.isBlank()) 0L else DEBOUNCE_TIMEOUT },
		settings.observeAsFlow(AppSettings.KEY_SEARCH_SUGGESTION_TYPES) { searchSuggestionTypes },
		settings.observeAsFlow(AppSettings.KEY_QUICK_FILTER) { isQuickFilterEnabled },
		invalidationTrigger,
	) { searchQuery, types, isQuickFilterEnabled, _ ->
		SearchSuggestionRequest(searchQuery.trim(), types, isQuickFilterEnabled)
	}.mapLatest { request ->
		if (request.query.isEmpty()) {
			SearchOverlayUiState()
		} else {
			buildSearchSuggestion(request)
		}
	}.distinctUntilChanged()
		.withErrorHandling()
		.flowOn(Dispatchers.Default)

	/** Always-warm empty-state suggestions so opening search or clearing text never flashes or shifts. */
	val emptyOverlayState: StateFlow<SearchOverlayUiState> = emptyUiStateFlow.stateIn(
		scope = viewModelScope + Dispatchers.Default,
		started = SharingStarted.WhileSubscribed(5000),
		initialValue = SearchOverlayUiState(selectedTags = selectedTags.value),
	)

	/** Debounced live typing suggestions kept separate from the empty state. */
	val typingOverlayState: StateFlow<SearchOverlayUiState> = typingUiStateFlow.stateIn(
		scope = viewModelScope + Dispatchers.Default,
		started = SharingStarted.WhileSubscribed(5000),
		initialValue = SearchOverlayUiState(query = _query.value.trim()),
	)

	/** Tab the search is limited to (Favourites or History); null searches everywhere. */
	val scope = MutableStateFlow<NavItem?>(null)

	/** Matches inside [scope]; null until there's a query to look for. */
	val scopedResults: StateFlow<List<MangaListModel>?> = combine(
		_query.debounce { if (it.isBlank()) 0L else DEBOUNCE_TIMEOUT },
		scope,
	) { q, s -> q.trim() to s }
		.distinctUntilChanged()
		.mapLatest { (q, s) ->
			if (s == null || q.isEmpty()) return@mapLatest null
			val manga = runCatchingCancellable {
				if (s == NavItem.FAVORITES) {
					favouritesRepository.search(q, SearchKind.SIMPLE, Int.MAX_VALUE)
				} else {
					historyRepository.search(q, SearchKind.SIMPLE, Int.MAX_VALUE)
				}
			}.onFailure { it.printStackTraceDebug() }.getOrDefault(emptyList())
			mangaListMapper.toListModelList(manga.distinctBy { it.id }, ListMode.LIST)
		}
		.flowOn(Dispatchers.Default)
		.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.WhileSubscribed(5000), null)

	/** What the link in the query leads to; null while that is loading or without a link. Kept while the screen is away. */
	val linkResult: StateFlow<SearchLinkResult?> = combine(_query, scope) { q, s ->
		if (s == null) MangaLinkResolver.findLink(q) else null
	}.distinctUntilChanged()
		.mapLatest { link ->
			if (link == null) return@mapLatest null
			delay(DEBOUNCE_TIMEOUT)
			val manga = runCatchingCancellable {
				mangaListMapper.toListModel(linkResolver.resolve(link, null), ListMode.DETAILED_LIST)
			}.onFailure { it.printStackTraceDebug() }.getOrNull()
			SearchLinkResult(link, manga as? MangaDetailedListModel)
		}
		.flowOn(Dispatchers.Default)
		.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Lazily, null)

	fun onQueryChanged(newQuery: String) {
		_query.value = newQuery
		savedStateHandle[KEY_SUGGESTION_QUERY] = newQuery
		if (newQuery.isNotEmpty()) {
			clearTags() // typing switches back to text search
		}
	}

	fun toggleTag(tag: String) {
		selectedTags.update { current ->
			val next = if (tag in current) current - tag else current + tag
			savedStateHandle[KEY_SELECTED_TAGS] = ArrayList(next)
			next
		}
	}

	fun clearTags() {
		if (selectedTags.value.isNotEmpty()) {
			selectedTags.value = emptyList()
			savedStateHandle[KEY_SELECTED_TAGS] = ArrayList<String>()
		}
	}

	fun addQuickTag(tag: String) {
		val title = tag.trim()
		val tags = settings.searchQuickTags
		if (title.isNotEmpty() && tags.none { it.equals(title, ignoreCase = true) }) {
			settings.searchQuickTags = tags + title
			invalidationTrigger.value++
		}
	}

	fun removeQuickTag(tag: String) {
		settings.searchQuickTags -= tag
		selectedTags.update { current ->
			val next = current - tag
			savedStateHandle[KEY_SELECTED_TAGS] = ArrayList(next)
			next
		}
		invalidationTrigger.value++
	}

	fun hideSourceSuggestion(source: MangaSource) {
		launchJob(Dispatchers.Default) {
			repository.hideSourceSuggestion(source)
			invalidationTrigger.value++
		}
	}

	fun saveQuery(query: String) {
		if (!settings.isIncognitoModeEnabled) {
			repository.saveSearchQuery(query)
			invalidationTrigger.value++
		}
	}

	fun clearSearchHistory() {
		launchJob(Dispatchers.Default) {
			repository.clearSearchHistory()
			invalidationTrigger.value++
		}
	}

	fun deleteQuery(query: String) {
		launchJob(Dispatchers.Default) {
			repository.deleteSearchQuery(query)
			invalidationTrigger.value++
		}
	}

	private suspend fun buildSearchSuggestion(
		request: SearchSuggestionRequest,
	): SearchOverlayUiState = coroutineScope {
		val errors = ArrayList<Throwable>()

		val showQuickTags = request.query.isEmpty() &&
			request.isQuickFilterEnabled &&
			SearchSuggestionType.GENRES in request.types
		val quickTags = if (showQuickTags) {
			settings.searchQuickTags.sortedBy { it.lowercase() }
		} else {
			emptyList()
		}

		val mangaDeferred = if (SearchSuggestionType.MANGA in request.types) {
			async {
				runCatchingCancellable {
					repository.getMangaSuggestion(request.query, MAX_MANGA_ITEMS, null)
				}
			}
		} else {
			null
		}
		val recentQueriesDeferred = if (SearchSuggestionType.QUERIES_RECENT in request.types) {
			async {
				runCatchingCancellable {
					repository.getQuerySuggestion(request.query, MAX_QUERY_ITEMS)
				}
			}
		} else {
			null
		}
		val hintsDeferred = if (SearchSuggestionType.QUERIES_SUGGEST in request.types && request.query.isNotEmpty()) {
			async {
				runCatchingCancellable {
					repository.getQueryHintSuggestion(request.query, MAX_HINTS_ITEMS)
				}
			}
		} else {
			null
		}
		val sourcesDeferred = if (SearchSuggestionType.SOURCES in request.types && request.query.isNotEmpty()) {
			async {
				runCatchingCancellable {
					repository.getSourcesSuggestion(request.query, MAX_SOURCES_ITEMS)
				}
			}
		} else {
			null
		}
		val recentSourcesDeferred = if (SearchSuggestionType.RECENT_SOURCES in request.types && request.query.isEmpty()) {
			async {
				runCatchingCancellable {
					repository.getSourcesSuggestion(MAX_SOURCES_TIPS_ITEMS)
				}
			}
		} else {
			null
		}
		val authorsDeferred = if (SearchSuggestionType.AUTHORS in request.types && request.query.isNotEmpty()) {
			async {
				runCatchingCancellable {
					repository.getAuthorsSuggestion(request.query, MAX_AUTHORS_ITEMS)
				}
			}
		} else {
			null
		}

		fun <T> Result<List<T>>?.collectOrRecord(): List<T> {
			if (this == null) return emptyList()
			return getOrElse { e ->
				e.printStackTraceDebug()
				errors += e
				emptyList()
			}
		}

		val manga = mangaDeferred?.await().collectOrRecord().distinctBy { it.id }
		val recentQueries = recentQueriesDeferred?.await().collectOrRecord().distinct()
		val hints = hintsDeferred?.await().collectOrRecord().distinctBy { it.lowercase() }
		val sources = sourcesDeferred?.await().collectOrRecord().distinctBy { it.name }
		val recentSources = recentSourcesDeferred?.await().collectOrRecord().distinctBy { it.name }
		val authors = authorsDeferred?.await().collectOrRecord().distinct()

		SearchOverlayUiState(
			query = request.query,
			showQuickTags = showQuickTags,
			quickTags = quickTags,
			manga = manga,
			recentQueries = recentQueries,
			queryHints = hints,
			matchingSources = sources,
			recentSources = recentSources,
			authors = authors,
			errors = errors,
		)
	}

	private data class SearchSuggestionRequest(
		val query: String,
		val types: Set<SearchSuggestionType>,
		val isQuickFilterEnabled: Boolean,
	)
}
