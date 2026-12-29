package org.koitharu.kotatsu.scrobbling.common.ui.selector

import org.koitharu.kotatsu.scrobbling.bulk.BulkTrackItem
import org.koitharu.kotatsu.scrobbling.bulk.BulkTrackPicker
import org.koitharu.kotatsu.scrobbling.bulk.BulkTrackStore
import org.koitharu.kotatsu.scrobbling.bulk.toCandidate
import org.koitharu.kotatsu.scrobbling.common.domain.isTitleMatch
import org.koitharu.kotatsu.scrobbling.common.domain.withoutBracketNotes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.isNovelSource
import org.koitharu.kotatsu.core.model.parcelable.ParcelableManga
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.core.util.ext.MutableEventFlow
import org.koitharu.kotatsu.core.util.ext.call
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.require
import org.koitharu.kotatsu.core.util.ext.requireValue
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingFooter
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.list.ui.model.toErrorFooter
import org.koitharu.kotatsu.list.ui.model.toErrorState
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.scrobbling.common.domain.LinkScrobblerUseCase
import org.koitharu.kotatsu.scrobbling.common.domain.Scrobbler
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerManga
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerMangaType
import javax.inject.Inject

@HiltViewModel
class ScrobblingSelectorViewModel @Inject constructor(
	savedStateHandle: SavedStateHandle,
	scrobblers: Set<@JvmSuppressWildcards Scrobbler>,
	private val linkScrobblerUseCase: LinkScrobblerUseCase,
	private val bulkStore: BulkTrackStore,
	private val bulkPicker: BulkTrackPicker,
) : BaseViewModel() {

	val manga = savedStateHandle.require<ParcelableManga>(AppRouter.KEY_MANGA).manga

	/** Opened from Link your library: one tracker, its saved results, and the pick goes back to that list. */
	val isBulkPick = savedStateHandle.get<Boolean>(AppRouter.KEY_BULK_PICK) == true
	private val requestedService = savedStateHandle.get<Int>(AppRouter.KEY_ID)

	val availableScrobblers = scrobblers.filter {
		it.isEnabled && (!isBulkPick || it.scrobblerService.id == requestedService)
	}

	val selectedScrobblerIndex = MutableStateFlow(
		availableScrobblers.indexOfFirst { it.scrobblerService.id == requestedService }.coerceAtLeast(0),
	)

	/** Linking a novel should not open on a page of comics, so the source decides the initial tab. */
	private val initialTypeIndex =
		if (manga.source.isNovelSource) ScrobblerMangaType.NOVEL.ordinal else ScrobblerMangaType.MANGA.ordinal
	val selectedTypeIndex = MutableStateFlow(initialTypeIndex)

	private val scrobblerMangaList = MutableStateFlow<List<ScrobblerManga>>(emptyList())
	private val hasNextPage = MutableStateFlow(true)
	private val listError = MutableStateFlow<Throwable?>(null)
	private var loadingJob: Job? = null
	private var doneJob: Job? = null
	private var initJob: Job? = null

	private val currentScrobbler: Scrobbler
		get() = availableScrobblers[selectedScrobblerIndex.requireValue()]

	private val currentType: ScrobblerMangaType
		get() = ScrobblerMangaType.entries[selectedTypeIndex.requireValue()]

	val content: StateFlow<List<ListModel>> = combine(
		scrobblerMangaList,
		listError,
		hasNextPage,
	) { list, error, isHasNextPage ->
		if (list.isNotEmpty()) {
			when {
				error != null -> list + error.toErrorFooter()
				isHasNextPage -> list + LoadingFooter()
				else -> list
			}
		} else {
			listOf(
				when {
					error != null -> error.toErrorState()
					isHasNextPage -> LoadingState
					else -> EmptyState(
						icon = R.drawable.ic_search,
						textPrimary = R.string.nothing_found,
						textSecondary = R.string.text_search_holder_secondary,
						actionStringRes = R.string.search,
					)
				},
			)
		}
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, listOf(LoadingState))

	/** The entry picked here or already linked. Kept apart from the list, since a new search replaces the list. */
	val selectedManga = MutableStateFlow<ScrobblerManga?>(null)
	val onClose = MutableEventFlow<Unit>()

	/** What the results are for. */
	@Volatile
	var searchQuery: String = manga.title
		private set

	val isEmpty: Boolean
		get() = scrobblerMangaList.value.isEmpty()

	init {
		initialize()
	}

	fun search(query: String) {
		searchQuery = query
		clearList()
		loadList(append = false)
	}

	fun selectItem(item: ScrobblerManga) {
		if (doneJob?.isActive != true) {
			selectedManga.value = item
		}
	}

	fun loadNextPage() {
		if (scrobblerMangaList.value.isNotEmpty() && hasNextPage.value) {
			loadList(append = true)
		}
	}

	fun retry() {
		hasNextPage.value = true
		loadList(append = !isEmpty)
	}

	private fun clearList() {
		loadingJob?.cancel()
		hasNextPage.value = true
		listError.value = null
		scrobblerMangaList.value = emptyList()
	}

	private fun loadList(append: Boolean) {
		if (loadingJob?.isActive == true) {
			return
		}
		loadingJob = launchJob(Dispatchers.Default) {
			listError.value = null
			val offset = if (append) scrobblerMangaList.value.size else 0
			runCatchingCancellable {
				// Never let results of the tracker or query just left land in the new list
				currentScrobbler.findManga(searchQuery, offset, currentType).also { ensureActive() }
			}.onSuccess { list ->
				val newList = (if (append) {
					scrobblerMangaList.value + list
				} else {
					// Keep exact primary title matches at the top above loose synonym/search hits
					list.sortedByDescending { it.isBestMatch }
				}).distinctBy { x -> x.id }
				val changed = newList != scrobblerMangaList.value
				scrobblerMangaList.value = newList
				hasNextPage.value = changed && newList.isNotEmpty()
			}.onFailure { error ->
				error.printStackTraceDebug()
				// The error goes first, or "nothing found" shows for a moment
				listError.value = error
				hasNextPage.value = false
			}
		}
	}

	fun onDoneClick() {
		if (doneJob?.isActive == true) {
			return
		}
		val selected = selectedManga.value ?: return
		doneJob = launchLoadingJob(Dispatchers.Default) {
			if (isBulkPick) {
				// An already linked entry knows less about itself than the same one in the results
				val chosen = scrobblerMangaList.value.find { it.id == selected.id } ?: selected
				bulkPicker.pick(manga.id, chosen.toCandidate())
			} else {
				linkScrobblerUseCase(currentScrobbler, manga, selected.id)
			}
			onClose.call(Unit)
		}
	}

	fun setScrobblerIndex(index: Int) {
		if (index == selectedScrobblerIndex.value || index !in availableScrobblers.indices) return
		selectedScrobblerIndex.value = index
		// Another tracker's id means nothing here, or worse, some other title
		selectedManga.value = null
		initialize()
	}

	fun setTypeIndex(index: Int) {
		if (index == selectedTypeIndex.value || index !in ScrobblerMangaType.entries.indices) return
		selectedTypeIndex.value = index
		initialize()
	}

	private fun initialize() {
		initJob?.cancel()
		clearList()
		initJob = launchJob(Dispatchers.Default) {
			if (showSavedResults()) return@launchJob
			try {
				// Switching between manga and novels keeps what was picked
				if (selectedManga.value == null) {
					currentScrobbler.getScrobblingInfoOrNull(manga.id)?.let { info ->
						ensureActive()
						selectedManga.compareAndSet(
							null,
							ScrobblerManga(
								id = info.targetId,
								name = info.title,
								altName = null,
								cover = info.coverUrl,
								url = info.externalUrl,
								isBestMatch = false,
								chapters = info.totalChapters.takeIf { it > 0 },
							),
						)
					}
				}
			} finally {
				if (isActive) loadList(append = false)
			}
		}
	}

	/**
	 * Link your library already searched this title, so its results show at once without asking the
	 * tracker again. Scrolling to the end still loads more from the tracker.
	 */
	private suspend fun showSavedResults(): Boolean {
		if (!isBulkPick || selectedTypeIndex.value != initialTypeIndex || searchQuery != manga.title) return false
		bulkStore.load()
		val saved = bulkStore.state.value.items.find { it.mangaId == manga.id }
		if (saved == null || saved.candidates.isEmpty()) return false
		val cleanTitle = manga.title.withoutBracketNotes()
		val mapped = saved.candidates.distinctBy { it.id }.map {
			ScrobblerManga(
				id = it.id,
				name = it.name,
				altName = null,
				cover = it.cover,
				url = it.url,
				isBestMatch = it.isBestMatch || isTitleMatch(cleanTitle, listOf(it.name)),
				kind = it.kind,
				year = it.year,
				chapters = it.chapters,
			)
		}
		val isPickedOrLinked = saved.isChecked || saved.link == BulkTrackItem.LinkState.LINKED
		if (isPickedOrLinked) {
			// Before the list, which opens on the picked entry
			selectedManga.compareAndSet(null, mapped.first())
		}
		scrobblerMangaList.value = if (isPickedOrLinked) {
			mapped
		} else {
			mapped.sortedByDescending { it.isBestMatch }
		}
		hasNextPage.value = true
		return true
	}
}
