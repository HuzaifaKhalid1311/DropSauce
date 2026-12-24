package org.koitharu.kotatsu.remotelist.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.kanade.tachiyomi.network.HttpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.MangaSource
import org.koitharu.kotatsu.core.model.distinctById
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.core.util.ext.MutableEventFlow
import org.koitharu.kotatsu.core.util.ext.call
import org.koitharu.kotatsu.core.util.ext.getCauseUrl
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.explore.data.MangaSourcesRepository
import org.koitharu.kotatsu.explore.domain.ExploreRepository
import org.koitharu.kotatsu.favourites.ui.list.FavouritesPageState
import org.koitharu.kotatsu.favourites.ui.list.toPageState
import org.koitharu.kotatsu.filter.ui.FilterCoordinator
import org.koitharu.kotatsu.filter.ui.FilterHeaderProducer
import org.koitharu.kotatsu.list.domain.MangaListMapper
import org.koitharu.kotatsu.list.ui.MangaListViewModel
import org.koitharu.kotatsu.list.ui.model.ButtonFooter
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingFooter
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.list.ui.model.QuickFilter
import org.koitharu.kotatsu.list.ui.model.TipModel
import org.koitharu.kotatsu.list.ui.model.toErrorFooter
import org.koitharu.kotatsu.list.ui.model.toErrorState
import org.koitharu.kotatsu.local.data.LocalStorageChanges
import org.koitharu.kotatsu.local.domain.model.LocalManga
import org.koitharu.kotatsu.mihon.MihonExtensionManager
import org.koitharu.kotatsu.mihon.MihonFilterMapper
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.settings.sources.catalog.ExtensionStoreManager
import org.koitharu.kotatsu.parsers.util.sizeOrZero
import org.jsoup.HttpStatusException
import java.net.HttpURLConnection
import javax.inject.Inject

private const val FILTER_MIN_INTERVAL = 250L

/** Stays above the list for as long as the source's extension has an update waiting. */
private val EXTENSION_UPDATE_TIP = TipModel(
	key = "extension_update",
	title = R.string.extension_update_available,
	text = R.string.extension_update_available_summary,
	icon = R.drawable.ic_extension_update,
	primaryButtonText = R.string.update,
	secondaryButtonText = 0,
)

@HiltViewModel
open class RemoteListViewModel @Inject constructor(
	savedStateHandle: SavedStateHandle,
	mangaRepositoryFactory: MangaRepository.Factory,
	final override val filterCoordinator: FilterCoordinator,
	settings: AppSettings,
	protected val mangaListMapper: MangaListMapper,
	private val exploreRepository: ExploreRepository,
	sourcesRepository: MangaSourcesRepository,
	mangaDataRepository: MangaDataRepository,
	private val extensionStoreManager: ExtensionStoreManager,
	filterHeaderProducer: FilterHeaderProducer,
	@LocalStorageChanges localStorageChanges: SharedFlow<LocalManga?>
) : MangaListViewModel(settings, mangaDataRepository, localStorageChanges), FilterCoordinator.Owner {

	val source = MangaSource(savedStateHandle[RemoteListFragment.ARG_SOURCE])

	/**
	 * The package of the extension backing this source while it has an update waiting, else null.
	 * Novel plugins are left out on purpose: they are files we own and the background worker
	 * refreshes them unconditionally, so there is never an update for the user to act on.
	 */
	val extensionUpdatePackage: StateFlow<String?> = MihonExtensionManager.getByName(source.name)
		?.pkgName
		?.let { pkgName ->
			extensionStoreManager.hasUpdateFor(pkgName).map { if (it) pkgName else null }
		}
		?.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Lazily, null)
		?: MutableStateFlow(null)
	val onBrokenSortFallback = MutableEventFlow<Unit>()

	protected val repository = mangaRepositoryFactory.create(source)
	private val mangaList = MutableStateFlow<List<Manga>?>(null)
	private val hasNextPage = MutableStateFlow(false)
	private val listError = MutableStateFlow<Throwable?>(null)
	// a pull-to-refresh shows only its own spinner, not the full-screen loading state
	protected val isRefreshing = MutableStateFlow(false)
	private var loadingJob: Job? = null

	override val content = combine(
		mangaList.map { it?.skipNsfwIfNeeded() },
		observeListModeWithTriggers(),
		listError,
		hasNextPage,
		isRefreshing,
	) { list, mode, error, hasNext, refreshing ->
		buildList(list?.size?.plus(2) ?: 2) {
			when {
				list.isNullOrEmpty() && error != null -> add(
					error.toErrorState(
						canRetry = true,
						secondaryAction = if (error.getCauseUrl().isNullOrEmpty()) 0 else R.string.open_in_browser,
					),
				)

				list == null -> if (!refreshing) add(LoadingState)
				list.isEmpty() -> add(createEmptyState(canResetFilter = filterCoordinator.isFilterApplied))
				else -> {
					mapMangaList(this, list, mode)
					when {
						error != null -> add(error.toErrorFooter())
						hasNext -> add(LoadingFooter())
						else -> getFooter()?.let(::add)
					}
				}
			}
			onBuildList(this)
		}
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Lazily, listOf(LoadingState))

	override val state: StateFlow<FavouritesPageState> by lazy {
		combine(
			content,
			filterHeaderProducer.observeHeader(filterCoordinator),
			extensionUpdatePackage,
		) { rows, header, updatePackage ->
			rows.toPageState().copy(
				quickFilter = header.chips.takeIf { it.isNotEmpty() }?.let(::QuickFilter),
				tip = updatePackage?.let { EXTENSION_UPDATE_TIP },
			)
		}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Lazily, FavouritesPageState())
	}

	init {
		// Only filter/sort changes need coalescing: debouncing the first value too held back every
		// source's first page by the full interval. A filter preset by the opener lands right after
		// the first value, so that case keeps the wait rather than loading an unfiltered page first.
		var loadFirstValueNow = savedStateHandle.get<Boolean>(RemoteListFragment.ARG_PRESET_FILTER) != true
		filterCoordinator.observe()
			.debounce {
				if (loadFirstValueNow) {
					loadFirstValueNow = false
					0L
				} else {
					FILTER_MIN_INTERVAL
				}
			}
			.onEach { filterState ->
				loadingJob?.cancelAndJoin()
				isRefreshing.value = false
				mangaList.value = null
				loadList(filterState, false)
			}.catch { error ->
				listError.value = error
			}.launchIn(viewModelScope)

		if (MihonExtensionManager.getByName(source.name) != null) {
			// Store catalogs are otherwise only loaded by the extension manager screen, so without
			// this the update notice would never appear until the user went there first.
			launchJob(Dispatchers.Default) {
				extensionStoreManager.initialize()
			}
		}

		launchJob(Dispatchers.Default) {
			sourcesRepository.trackUsage(source)
		}

	}

	/** Like reopening the source with the same search and filters: the shown list goes and loading starts over. */
	override fun onRefresh() {
		loadingJob?.cancel() // a page still loading would otherwise swallow the refresh
		isRefreshing.value = true
		mangaList.value = null
		listError.value = null
		hasNextPage.value = false
		loadList(filterCoordinator.snapshot(), append = false)
	}

	override suspend fun awaitRefresh() {
		isRefreshing.first { !it }
	}

	override fun onRetry() {
		loadList(filterCoordinator.snapshot(), append = !mangaList.value.isNullOrEmpty())
	}

	fun loadNextPage() {
		if (hasNextPage.value && listError.value == null) {
			loadList(filterCoordinator.snapshot(), append = true)
		}
	}

	protected fun loadList(filterState: FilterCoordinator.Snapshot, append: Boolean): Job {
		loadingJob?.let {
			if (it.isActive) return it
		}
		return launchLoadingJob(Dispatchers.Default) {
			try {
				listError.value = null
				val list = repository.getList(
					offset = if (append) mangaList.value.sizeOrZero() else 0,
					order = filterState.sortOrder,
					filter = filterState.listFilter,
				)
				val prevList = mangaList.value.orEmpty()
				if (!append) {
					mangaList.value = list.distinctById()
				} else if (list.isNotEmpty()) {
					mangaList.value = (prevList + list).distinctById()
				}
				hasNextPage.value = if (append) {
					prevList != mangaList.value
				} else {
					list.size > prevList.size || hasNextPage.value
				}
				isRefreshing.value = false
			} catch (e: CancellationException) {
				throw e
			} catch (e: Throwable) {
				e.printStackTraceDebug()
				if (filterState.hasSourceSort() && e.isNotFound()) {
					filterCoordinator.resetSourceSort()
					onBrokenSortFallback.call(Unit)
					hasNextPage.value = false
					return@launchLoadingJob
				}
				listError.value = e
				isRefreshing.value = false
				if (!mangaList.value.isNullOrEmpty()) {
					errorEvent.call(e)
				}
				hasNextPage.value = false
			}
		}.also { loadingJob = it }
	}

	protected open fun createEmptyState(canResetFilter: Boolean) = EmptyState(
		icon = R.drawable.ic_empty_common,
		textPrimary = R.string.nothing_found,
		textSecondary = 0,
		actionStringRes = if (canResetFilter) R.string.reset_filter else 0,
	)

	protected open suspend fun onBuildList(list: MutableList<ListModel>) = Unit

	protected open suspend fun mapMangaList(
		destination: MutableCollection<in ListModel>,
		manga: Collection<Manga>,
		mode: ListMode
	) = mangaListMapper.toListModelList(destination, manga, mode, MangaListMapper.NO_UNREAD)

	protected open fun getFooter(): ButtonFooter? {
		val filter = filterCoordinator.snapshot().listFilter
		val hasQuery = !filter.query.isNullOrEmpty()
		val hasAuthor = !filter.author.isNullOrEmpty()
		val isOneTag = filter.tags.size == 1
		return if ((hasQuery xor isOneTag xor hasAuthor) && !(hasQuery && isOneTag && hasAuthor)) {
			ButtonFooter(R.string.global_search)
		} else {
			null
		}
	}

	suspend fun findRandomManga(): Manga = exploreRepository.findRandomManga(source)

	private fun FilterCoordinator.Snapshot.hasSourceSort(): Boolean =
		listFilter.tags.any { it.key.startsWith(MihonFilterMapper.SORT_KEY_PREFIX) }

	private fun Throwable.isNotFound(): Boolean = when (this) {
		is HttpException -> code == HttpURLConnection.HTTP_NOT_FOUND
		is HttpStatusException -> statusCode == HttpURLConnection.HTTP_NOT_FOUND
		else -> cause?.isNotFound() == true
	}
}
