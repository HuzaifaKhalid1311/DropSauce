package org.koitharu.kotatsu.scrobbling.bulk

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.util.ext.MutableEventFlow
import org.koitharu.kotatsu.core.util.ext.call
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.scrobbling.bulk.BulkTrackItem.LinkState
import org.koitharu.kotatsu.scrobbling.bulk.BulkTrackState.Phase
import org.koitharu.kotatsu.scrobbling.common.domain.Scrobbler
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import javax.inject.Inject

@HiltViewModel
class BulkTrackViewModel @Inject constructor(
	private val store: BulkTrackStore,
	private val picker: BulkTrackPicker,
	private val db: MangaDatabase,
	private val mangaDataRepository: MangaDataRepository,
	private val workManager: WorkManager,
	private val scrobblers: Set<@JvmSuppressWildcards Scrobbler>,
) : ViewModel() {

	private val selectedCategories = MutableStateFlow<Set<Long>?>(null)
	private val selectedService = MutableStateFlow<ScrobblerService?>(null)

	/** Bumped on resume, since signing in finishes outside this screen. */
	private val signInChanges = MutableStateFlow(0)

	val isInfoVisible = MutableStateFlow(false)

	val onOpenSheet = MutableEventFlow<Pair<Manga, ScrobblerService>>()
	val onError = MutableEventFlow<Throwable>()
	val onClose = MutableEventFlow<Unit>()

	private val dbChanges = db.invalidationTracker.createFlow("scrobblings", "favourites", "favourite_categories")
		.onStart { emit(emptySet()) }

	val state: StateFlow<BulkTrackUiState> = combine(
		combine(dbChanges, signInChanges, ::Pair),
		store.state,
		BulkTrackWorker.observeIsActive(workManager),
		combine(selectedCategories, selectedService, ::Pair),
	) { _, session, isActive, (chosenCategories, chosenService) ->
		val categories = db.getFavouriteCategoriesDao().findAll().map {
			BulkTrackCategory(
				id = it.categoryId.toLong(),
				title = it.title,
				count = db.getFavouritesDao().findMangaIdsInCategories(listOf(it.categoryId.toLong())).size,
			)
		}
		val categoryIds = chosenCategories ?: categories.mapTo(HashSet()) { it.id }
		val library = db.getFavouritesDao().findMangaIdsInCategories(categoryIds)
		// Signing in lives in the tracking settings, right above the way in here
		val trackers = ScrobblerService.entries.filter { scrobbler(it) != null }.map { service ->
			val linked = db.getScrobblingDao().findMangaIds(service.id).toHashSet()
			BulkTrackTracker(service, library.count { it !in linked })
		}
		BulkTrackUiState(
			isLoading = false,
			categories = categories,
			selectedCategories = categoryIds,
			trackers = trackers,
			selectedService = chosenService?.takeIf { scrobbler(it) != null } ?: trackers.firstOrNull()?.service,
			session = session,
			isActive = isActive,
		)
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, BulkTrackUiState())

	init {
		viewModelScope.launch(Dispatchers.Default) {
			store.load()
			dbChanges.collect {
				runCatchingCancellable { picker.reconcile() }.onFailure { it.printStackTraceDebug() }
			}
		}
	}

	fun onResume() {
		signInChanges.value++
	}

	fun toggleCategory(id: Long) {
		val current = state.value.selectedCategories
		selectedCategories.value = if (id in current) current - id else current + id
	}

	fun toggleAllCategories() {
		val all = state.value.categories.mapTo(HashSet()) { it.id }
		selectedCategories.value = if (state.value.selectedCategories.containsAll(all)) emptySet() else all
	}

	fun selectService(service: ScrobblerService) {
		selectedService.value = service
	}

	fun toggleInfo() {
		isInfoVisible.value = !isInfoVisible.value
	}

	fun scan() = launchSafe {
		val current = state.value
		val service = current.selectedService ?: return@launchSafe
		val session = BulkTrackState(
			phase = Phase.SCANNING,
			service = service.id,
			categoryIds = current.selectedCategories,
		)
		val total = db.scanQueue(session).size
		store.update { session.copy(scanTotal = total) }
		BulkTrackWorker.start(workManager)
	}

	fun link() = launchSafe {
		store.update { it.copy(phase = Phase.LINKING) }
		BulkTrackWorker.start(workManager)
	}

	fun resume() = BulkTrackWorker.start(workManager)

	/** Stops the running step and keeps what it got through; either way the user lands on review. */
	fun cancel() = launchSafe {
		BulkTrackWorker.cancel(workManager)
		store.update { it.copy(phase = Phase.REVIEW) }
	}

	/** Stops any running work and resets the whole session back to Setup so the user can start over. */
	fun reset() = launchSafe {
		BulkTrackWorker.cancel(workManager)
		store.update { BulkTrackState() }
	}

	/** Ends the session. Leftover rows are dropped; a later scan finds anything still unlinked. */
	fun finish() = launchSafe {
		store.update { BulkTrackState() }
		onClose.call(Unit)
	}

	fun toggleItem(item: BulkTrackItem) = launchSafe {
		if (item.choice == null || item.link == LinkState.LINKED || state.value.isLinking) return@launchSafe
		store.updateItem(item.mangaId) { it.copy(isChecked = !it.isChecked) }
	}

	fun openItem(item: BulkTrackItem) = launchSafe {
		if (state.value.isLinking) return@launchSafe
		val service = state.value.sessionService ?: return@launchSafe
		checkNotNull(scrobbler(service)) { "${service.name} is not signed in" }
		val manga = checkNotNull(mangaDataRepository.findMangaById(item.mangaId, withChapters = false))
		onOpenSheet.call(manga to service)
	}

	fun unlink(item: BulkTrackItem, removeFromList: Boolean) = launchSafe {
		picker.unlink(item.mangaId, removeFromList)
	}

	private fun scrobbler(service: ScrobblerService) =
		scrobblers.find { it.scrobblerService == service && it.isEnabled }

	private fun launchSafe(block: suspend () -> Unit) = viewModelScope.launch(Dispatchers.Default) {
		runCatchingCancellable { block() }.onFailure {
			it.printStackTraceDebug()
			onError.call(it)
		}
	}
}

data class BulkTrackUiState(
	val isLoading: Boolean = true,
	val categories: List<BulkTrackCategory> = emptyList(),
	val selectedCategories: Set<Long> = emptySet(),
	val trackers: List<BulkTrackTracker> = emptyList(),
	val selectedService: ScrobblerService? = null,
	val session: BulkTrackState = BulkTrackState(),
	val isActive: Boolean = false,
) {

	val selectedTracker: BulkTrackTracker?
		get() = trackers.find { it.service == selectedService }

	/** Setup until a scan starts; the results page from then on. */
	val isSetup: Boolean
		get() = session.phase == Phase.SETUP

	val sessionService: ScrobblerService?
		get() = ScrobblerService.entries.find { it.id == session.service }

	/** Rows stay put while linking runs, so the worker never links one entry while the row shows another. */
	val isLinking: Boolean
		get() = isActive && session.phase == Phase.LINKING
}

/** A signed-in tracker and how many of the picked titles aren't linked to it yet. */
data class BulkTrackTracker(val service: ScrobblerService, val toLink: Int)

data class BulkTrackCategory(val id: Long, val title: String, val count: Int)
