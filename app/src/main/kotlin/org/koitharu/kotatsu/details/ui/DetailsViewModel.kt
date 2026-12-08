package org.koitharu.kotatsu.details.ui

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import coil3.ImageLoader
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.bookmarks.domain.BookmarksRepository
import androidx.core.net.toUri
import org.koitharu.kotatsu.core.model.LocalMangaSource
import org.koitharu.kotatsu.core.model.getPreferredBranch
import org.koitharu.kotatsu.local.data.isEpubFile
import org.koitharu.kotatsu.local.data.isPdf
import org.koitharu.kotatsu.local.data.output.PdfToEpubConverter
import java.io.File
import org.koitharu.kotatsu.core.nav.MangaIntent
import org.koitharu.kotatsu.core.os.AppShortcutManager
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.core.prefs.TriStateOption
import org.koitharu.kotatsu.core.ui.util.ReversibleAction
import org.koitharu.kotatsu.core.util.ext.MutableEventFlow
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.core.util.ext.call
import org.koitharu.kotatsu.core.util.ext.computeSize
import org.koitharu.kotatsu.core.util.ext.saveCover
import org.koitharu.kotatsu.details.data.MangaDetails
import org.koitharu.kotatsu.details.domain.BranchComparator
import org.koitharu.kotatsu.details.domain.DetailsInteractor
import org.koitharu.kotatsu.details.domain.DetailsLoadUseCase
import org.koitharu.kotatsu.details.domain.ProgressUpdateUseCase
import org.koitharu.kotatsu.details.domain.ReadingTimeUseCase
import org.koitharu.kotatsu.details.domain.RelatedMangaUseCase
import org.koitharu.kotatsu.details.ui.model.HistoryInfo
import org.koitharu.kotatsu.details.ui.model.MangaBranch
import org.koitharu.kotatsu.details.ui.pager.ChaptersPagesViewModel
import org.koitharu.kotatsu.download.ui.worker.DownloadWorker
import org.koitharu.kotatsu.history.data.HistoryRepository
import org.koitharu.kotatsu.list.domain.MangaListMapper
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.local.data.LocalStorageChanges
import org.koitharu.kotatsu.local.domain.DeleteLocalMangaUseCase
import org.koitharu.kotatsu.local.domain.model.LocalManga
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.findById
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.reader.ui.ReaderState
import org.koitharu.kotatsu.scrobbling.common.domain.Scrobbler
import org.koitharu.kotatsu.scrobbling.common.domain.SyncProgressFromScrobblersUseCase
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingInfo
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus
import org.koitharu.kotatsu.stats.data.StatsRepository
import javax.inject.Inject

@HiltViewModel
class DetailsViewModel @Inject constructor(
	private val historyRepository: HistoryRepository,
	bookmarksRepository: BookmarksRepository,
	settings: AppSettings,
	private val scrobblers: Set<@JvmSuppressWildcards Scrobbler>,
	@LocalStorageChanges localStorageChanges: SharedFlow<LocalManga?>,
	downloadScheduler: DownloadWorker.Scheduler,
	interactor: DetailsInteractor,
	savedStateHandle: SavedStateHandle,
	deleteLocalMangaUseCase: DeleteLocalMangaUseCase,
	private val relatedMangaUseCase: RelatedMangaUseCase,
	private val mangaListMapper: MangaListMapper,
	private val detailsLoadUseCase: DetailsLoadUseCase,
	private val progressUpdateUseCase: ProgressUpdateUseCase,
	private val syncProgressFromScrobblersUseCase: SyncProgressFromScrobblersUseCase,
	private val readingTimeUseCase: ReadingTimeUseCase,
	statsRepository: StatsRepository,
	private val database: MangaDatabase,
	private val mangaDataRepository: MangaDataRepository,
	mangaRepositoryFactory: MangaRepository.Factory,
	private val coil: ImageLoader,
	@ApplicationContext private val context: Context,
	private val shortcutManager: AppShortcutManager,
	private val favouritesRepository: FavouritesRepository,
	private val pdfToEpubConverter: PdfToEpubConverter,
) : ChaptersPagesViewModel(
	settings = settings,
	interactor = interactor,
	bookmarksRepository = bookmarksRepository,
	historyRepository = historyRepository,
	downloadScheduler = downloadScheduler,
	deleteLocalMangaUseCase = deleteLocalMangaUseCase,
	localStorageChanges = localStorageChanges,
	mangaDataRepository = mangaDataRepository,
	mangaRepositoryFactory = mangaRepositoryFactory,
) {

	private val intent = MangaIntent(savedStateHandle)
	private var loadingJob: Job
	val mangaId = intent.mangaId
	val onTrackingProgressSynced = MutableEventFlow<Int>()

	/** Counts covers downloaded again by a pull-to-refresh, so the page shows the new image at once. */
	val coverRefreshes = MutableStateFlow(0)

	init {
		mangaDetails.value = intent.manga?.let { MangaDetails(it) }
	}

	val history = historyRepository.observeOne(mangaId)
		.onEach { h ->
			readingState.value = h?.let(::ReaderState)
		}.withErrorHandling()
		.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, null)

	val favouriteCategories = interactor.observeFavourite(mangaId)
		.withErrorHandling()
		.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, emptySet())

	val isStatsAvailable = statsRepository.observeHasStats(mangaId)
		.withErrorHandling()
		.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, false)

	val remoteManga = MutableStateFlow<Manga?>(null)

	val historyInfo: StateFlow<HistoryInfo> = combine(
		mangaDetails,
		selectedBranch,
		history,
		interactor.observeIncognitoMode(manga),
	) { m, b, h, im ->
		val estimatedTime = readingTimeUseCase.invoke(m, b, h)
		HistoryInfo(m, b, h, im == TriStateOption.ENABLED, estimatedTime)
	}.withErrorHandling()
		.stateIn(
			scope = viewModelScope + Dispatchers.Default,
			started = SharingStarted.Eagerly,
			initialValue = HistoryInfo(null, null, null, false, null),
		)

	val localSize = mangaDetails
		.map { it?.local }
		.distinctUntilChanged()
		.combine(localStorageChanges.onStart { emit(null) }) { x, _ -> x }
		.map { local ->
			if (local != null) {
				runCatchingCancellable {
					local.file.computeSize()
				}.getOrDefault(0L)
			} else {
				0L
			}
		}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.WhileSubscribed(5000), 0L)

	val cachedSourceTitle = mangaDetails
		.mapLatest { details ->
			if (details == null) null else database.getMangaDao().findSourceTitle(mangaId)
		}
		.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, null)

	val isScrobblingAvailable: Boolean
		get() = scrobblers.any { it.isEnabled }

	val scrobblingInfo: StateFlow<List<ScrobblingInfo>> = interactor.observeScrobblingInfo(mangaId)
		.withErrorHandling()
		.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, emptyList())

	// Waits for the loaded details. Started from the list item, it raced the details request against
	// the same source (and its rate limit), and searched without the tags only details carry.
	val relatedManga: StateFlow<List<MangaListModel>> = mangaDetails
		.filter { it?.isLoaded == true }
		.map { it?.toManga() }
		.distinctUntilChangedBy { it?.id }
		.mapLatest {
			if (it != null && settings.isRelatedMangaEnabled) {
				mangaListMapper.toListModelList(
					manga = relatedMangaUseCase(it).orEmpty(),
					mode = ListMode.GRID,
				)
			} else {
				emptyList()
			}
		}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Lazily, emptyList())

	val tags = manga.mapLatest {
		mangaListMapper.mapTags(it?.tags.orEmpty())
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, emptyList())

	val branches: StateFlow<List<MangaBranch>> = combine(
		mangaDetails,
		selectedBranch,
		history,
	) { m, b, h ->
		val c = m?.chapters
		if (c.isNullOrEmpty()) {
			return@combine emptyList()
		}
		val currentBranch = h?.let { m.allChapters.findById(it.chapterId) }?.branch
		c.map { x ->
			MangaBranch(
				name = x.key,
				count = x.value.size,
				isSelected = x.key == b,
				isCurrent = h != null && x.key == currentBranch,
			)
		}.sortedWith(BranchComparator())
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, emptyList())

	val selectedBranchValue: String?
		get() = selectedBranch.value

	init {
		loadingJob = doLoad(force = false)
		launchJob(Dispatchers.Default + SkipErrors) {
			val manga = mangaDetails.firstOrNull { !it?.chapters.isNullOrEmpty() } ?: return@launchJob
			val h = history.firstOrNull()
			if (h != null) {
				progressUpdateUseCase(manga.toManga())
			}
		}
		launchJob(Dispatchers.Default) {
			val manga = mangaDetails.firstOrNull { it != null && it.isLocal } ?: return@launchJob
			remoteManga.value = interactor.findRemote(manga.toManga())
		}
		// Re-apply the override as soon as it changes in the DB so edits from the override editor
		// are reflected instantly, without waiting for a manual reload or re-entering the screen.
		mangaDataRepository.observeOverridesTrigger(emitInitialState = false)
			.onEach {
				val current = mangaDetails.value ?: return@onEach
				mangaDetails.value = current.withOverride(mangaDataRepository.getOverride(mangaId))
			}
			.withErrorHandling()
			.launchIn(viewModelScope + Dispatchers.Default)
	}

	override fun reload() {
		loadingJob.cancel()
		loadingJob = doLoad(force = true)
	}

	/** The local PDF book this entry reads from, with its chapters; null for anything else. */
	fun getLocalPdfManga(): Manga? = (mangaDetails.value?.local?.manga ?: getMangaOrNull())
		?.takeIf { it.source == LocalMangaSource && it.isPdf && !it.chapters.isNullOrEmpty() }

	/** Emits the new book, or null when the PDF had no text to take. */
	val onPdfConverted = MutableEventFlow<Manga?>()

	fun convertPdfToEpub() {
		val manga = getLocalPdfManga() ?: return
		launchLoadingJob(Dispatchers.Default) {
			onPdfConverted.call(pdfToEpubConverter.convert(manga)?.manga)
		}
	}

	/**
	 * The EPUB backing this entry, or null when there is nothing to export. A downloaded novel already
	 * *is* an epub, so exporting is a copy rather than a rebuild — and like LNReader, only downloaded
	 * chapters can be exported.
	 */
	fun getLocalEpubFile(): File? {
		mangaDetails.value?.local?.file?.takeIf { it.isEpubFile }?.let { return it }
		// A book opened straight from local storage has no separate "local" copy to look up.
		val manga = getMangaOrNull() ?: return null
		if (manga.source != LocalMangaSource) return null
		return runCatching { File(manga.url.toUri().schemeSpecificPart) }
			.getOrNull()
			?.takeIf { it.isEpubFile }
	}

	fun updateScrobbling(index: Int, rating: Float, status: ScrobblingStatus?) {
		val scrobbler = getScrobbler(index) ?: return
		launchJob(Dispatchers.Default) {
			scrobbler.updateScrobblingInfo(
				mangaId = mangaId,
				rating = rating,
				status = status,
				comment = null,
			)
		}
	}

	fun unregisterScrobbling(index: Int, removeFromList: Boolean) {
		val scrobbler = getScrobbler(index) ?: return
		launchJob(Dispatchers.Default) {
			scrobbler.unregisterScrobbling(
				mangaId = mangaId,
				removeFromList = removeFromList,
			)
		}
	}

	/** The quick button can't add yet: true = a default category has to be picked, false = there are none. */
	val onQuickFavouriteBlocked = MutableEventFlow<Boolean>()

	/** The small half of the favourites button: straight into the default category. */
	fun quickFavourite() {
		launchJob(Dispatchers.Default) {
			val manga = getMangaOrNull() ?: return@launchJob
			val categories = favouritesRepository.observeCategories().first()
			if (categories.none { it.id == favouritesRepository.defaultCategoryId }) {
				onQuickFavouriteBlocked.call(categories.isNotEmpty())
			} else {
				// shortcut: skips the duplicates check the full dialog runs first; route through it if that matters
				favouritesRepository.addToCategory(favouritesRepository.defaultCategoryId, setOf(manga))
			}
		}
	}

	fun removeFromHistory() {
		launchJob(Dispatchers.Default) {
			val handle = historyRepository.delete(setOf(mangaId))
			onActionDone.call(ReversibleAction(R.string.removed_from_history, handle))
		}
	}

	private fun doLoad(force: Boolean) = launchLoadingJob(Dispatchers.Default) {
		var isRefreshed = false
		detailsLoadUseCase.invoke(intent, force)
			.withErrorHandling()
			.collect {
				val current = mangaDetails.value
				// Once useful content is on screen, incomplete refresh emissions must not replace
				// it. They can otherwise temporarily change tags, chapter counts, and other fields
				// while local/source enrichment is still running. An emission that adds the
				// downloaded copy is exempt: it is strictly richer, and dropping it hid the
				// "on device" markers until the source finished loading.
				if (!it.isLoaded && current.hasRenderableSnapshot() && !(it.local != null && current?.local == null)) {
					return@collect
				}
				if (it.allChapters.isNotEmpty()) {
					val manga = it.toManga()
					val hist = historyRepository.getOne(manga)
					val preferredBranch = manga.getPreferredBranch(hist)
					val resolvedBranch = resolveSelectedBranch(
						selectedBranch = selectedBranch.value,
						availableBranches = it.chapters.keys,
						preferredBranch = preferredBranch,
					)
					if (resolvedBranch != selectedBranch.value) {
						selectedBranch.value = resolvedBranch
					}
				}
				mangaDetails.value = it
				if (force && it.isLoaded && !isRefreshed) {
					isRefreshed = true
					launchJob(Dispatchers.Default + SkipErrors) {
						// Like Mihon: the cover is downloaded again even under the same url, for sites
						// that replace the image behind it.
						if (coil.saveCover(context, settings, it.sourceManga, refresh = true)) {
							coverRefreshes.value++
							shortcutManager.onCoverRefreshed(it.sourceManga.copy(chapters = null))
						}
					}
					launchJob(Dispatchers.Default + SkipErrors) {
						syncProgressFromScrobblersUseCase(it.toManga(), selectedBranch.value)?.let { chapter ->
							onTrackingProgressSynced.call(chapter)
						}
					}
				}
			}
	}

	suspend fun isSourceRecommended(sourceName: String): Boolean {
		if (!sourceName.startsWith("MIHON_")) return false
		val recommended = runCatching {
			database.getMangaDao().findExternalSourcesInLibrary()
		}.getOrDefault(emptyList())
		return sourceName in recommended
	}

	private fun getScrobbler(index: Int): Scrobbler? {
		val info = scrobblingInfo.value.getOrNull(index)
		val scrobbler = if (info != null) {
			scrobblers.find { it.scrobblerService == info.scrobbler && it.isEnabled }
		} else {
			null
		}
		if (scrobbler == null) {
			errorEvent.call(IllegalStateException("Scrobbler [$index] is not available"))
		}
		return scrobbler
	}
}

private fun MangaDetails?.hasRenderableSnapshot(): Boolean {
	return this != null && (isLoaded || description != null || allChapters.isNotEmpty())
}

internal fun resolveSelectedBranch(
	selectedBranch: String?,
	availableBranches: Set<String?>,
	preferredBranch: String?,
): String? {
	if (availableBranches.isEmpty()) {
		return null
	}
	return when {
		selectedBranch in availableBranches -> selectedBranch
		preferredBranch in availableBranches -> preferredBranch
		else -> availableBranches.first()
	}
}
