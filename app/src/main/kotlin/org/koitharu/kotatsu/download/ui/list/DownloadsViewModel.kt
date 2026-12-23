package org.koitharu.kotatsu.download.ui.list

import androidx.collection.ArrayMap
import androidx.collection.LongSet
import androidx.collection.LongSparseArray
import androidx.collection.set
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.core.ui.model.DateTimeAgo
import org.koitharu.kotatsu.core.ui.util.ReversibleAction
import org.koitharu.kotatsu.core.util.ext.MutableEventFlow
import org.koitharu.kotatsu.core.util.ext.calculateTimeAgo
import org.koitharu.kotatsu.core.util.ext.call
import org.koitharu.kotatsu.core.util.ext.isEmpty
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.download.domain.DownloadState
import org.koitharu.kotatsu.download.ui.list.chapters.DownloadChapter
import org.koitharu.kotatsu.download.ui.worker.DownloadTask
import org.koitharu.kotatsu.download.ui.worker.DownloadWorker
import org.koitharu.kotatsu.download.ui.worker.DownloadWorker.Scheduler.WorkData
import org.koitharu.kotatsu.download.ui.worker.QueuedDownload
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ListHeader
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.local.data.LocalMangaRepository
import org.koitharu.kotatsu.local.data.LocalStorageChanges
import org.koitharu.kotatsu.local.domain.model.LocalManga
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.util.mapToSet
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import java.time.Instant
import java.util.UUID
import javax.inject.Inject

data class DownloadsUiState(
	val isLoading: Boolean = true,
	val activeItems: List<ListModel> = emptyList(),
	val historyItems: List<ListModel> = emptyList(),
)

@HiltViewModel
class DownloadsViewModel @Inject constructor(
	private val savedStateHandle: SavedStateHandle,
	private val workScheduler: DownloadWorker.Scheduler,
	private val mangaDataRepository: MangaDataRepository,
	private val mangaRepositoryFactory: MangaRepository.Factory,
	@LocalStorageChanges private val localStorageChanges: MutableSharedFlow<LocalManga?>,
	private val localMangaRepository: LocalMangaRepository,
) : BaseViewModel() {

	private val mangaCache = LongSparseArray<Manga>()
	private val expanded = MutableStateFlow(emptySet<UUID>())
	private val optimisticPaused = MutableStateFlow<Map<UUID, Boolean>>(emptyMap())
	private val controlActions = Channel<suspend () -> Unit>(Channel.UNLIMITED)
	private val chaptersCache = ArrayMap<UUID, StateFlow<List<DownloadChapter>?>>()

	private val works = combine(
		workScheduler.observeWorks(),
		workScheduler.observeQueued(),
		expanded,
		optimisticPaused,
	) { list, queued, exp, optPaused ->
		toDownloadsList(list, queued, exp, optPaused)
	}.withErrorHandling()
		.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, null)

	init {
		launchJob(Dispatchers.Default) {
			for (action in controlActions) {
				runCatchingCancellable { action() }.onFailure {
					it.printStackTraceDebug()
					errorEvent.call(it)
				}
			}
		}
		launchJob(Dispatchers.Default) {
			works.filterNotNull().first()
			workScheduler.dispatchQueue()
		}
	}

	val onActionDone = MutableEventFlow<ReversibleAction>()

	val uiState = works.map {
		it?.toUiState() ?: DownloadsUiState(isLoading = true)
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, DownloadsUiState(isLoading = true))

	val hasPausedWorks = works.map {
		it?.any { x -> x.canResume } == true
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.WhileSubscribed(5000), false)

	val hasFailedWorks = works.map {
		it?.any { x -> x.canRetry } == true
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.WhileSubscribed(5000), false)

	val hasActiveWorks = works.map {
		it?.any { x -> x.canPause } == true
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.WhileSubscribed(5000), false)

	val hasCancellableWorks = works.map {
		it?.any { x -> !x.workState.isFinished } == true
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.WhileSubscribed(5000), false)

	fun cancel(id: UUID) {
		optimisticPaused.update { it - id }
		controlActions.trySend {
			workScheduler.cancel(id)
		}
	}

	fun pause(id: UUID) {
		optimisticPaused.update { it + (id to true) }
		controlActions.trySend {
			workScheduler.pause(setOf(id))
		}
	}

	fun retry(id: UUID) {
		launchJob(Dispatchers.Default) {
			workScheduler.retry(id)
		}
	}

	fun setPendingCaptchaWork(id: UUID) {
		savedStateHandle[KEY_PENDING_CAPTCHA_WORK] = id.toString()
	}

	fun onCaptchaResolved(resolved: Boolean) {
		val idStr = savedStateHandle.remove<String>(KEY_PENDING_CAPTCHA_WORK) ?: return
		if (!resolved) return
		val id = runCatching { UUID.fromString(idStr) }.getOrNull() ?: return
		launchJob(Dispatchers.Default) {
			val work = works.filterNotNull().first().firstOrNull { it.id == id } ?: return@launchJob
			when {
				work.canRetry -> workScheduler.retry(id)
				work.canResume -> workScheduler.resume(setOf(id))
			}
		}
	}

	fun resume(id: UUID) {
		optimisticPaused.update { it + (id to false) }
		controlActions.trySend {
			workScheduler.resume(setOf(id))
		}
	}

	fun retryAllFailed() {
		launchJob(Dispatchers.Default) {
			works.value?.forEach { work ->
				if (work.canRetry) {
					workScheduler.retry(work.id)
				}
			}
		}
	}

	fun cancel(ids: Set<Long>) {
		controlActions.trySend {
			val snapshot = works.value ?: return@trySend
			val cancelledIds = HashSet<UUID>(ids.size)
			for (work in snapshot) {
				if (work.id.mostSignificantBits in ids) {
					cancelledIds.add(work.id)
					workScheduler.cancel(work.id)
				}
			}
			if (cancelledIds.isNotEmpty()) {
				optimisticPaused.update { it - cancelledIds }
			}
			onActionDone.call(ReversibleAction(R.string.downloads_cancelled, null))
		}
	}

	fun cancelAll() {
		optimisticPaused.value = emptyMap()
		controlActions.trySend {
			workScheduler.cancelAll()
			onActionDone.call(ReversibleAction(R.string.downloads_cancelled, null))
		}
	}

	fun pause(ids: Set<Long>) = pauseMatching { it.id.mostSignificantBits in ids }

	fun pauseAll() = pauseMatching { true }

	private fun pauseMatching(predicate: (DownloadItemModel) -> Boolean) {
		val ids = works.value.orEmpty().filter { it.canPause && predicate(it) }.mapToSet { it.id }
		if (ids.isEmpty()) return
		optimisticPaused.update { map -> map + ids.associateWith { true } }
		controlActions.trySend {
			workScheduler.pause(ids)
			onActionDone.call(ReversibleAction(R.string.downloads_paused, null))
		}
	}

	fun resumeAll() = resumeMatching { true }

	fun resume(ids: Set<Long>) = resumeMatching { it.id.mostSignificantBits in ids }

	private fun resumeMatching(predicate: (DownloadItemModel) -> Boolean) {
		val ids = works.value.orEmpty().filter { it.canResume && predicate(it) }.mapToSet { it.id }
		if (ids.isEmpty()) return
		optimisticPaused.update { map -> map + ids.associateWith { false } }
		controlActions.trySend {
			workScheduler.resume(ids)
			onActionDone.call(ReversibleAction(R.string.downloads_resumed, null))
		}
	}

	fun remove(ids: Set<Long>) {
		launchJob(Dispatchers.Default) {
			val snapshot = works.value ?: return@launchJob
			val uuids = HashSet<UUID>(ids.size)
			for (work in snapshot) {
				if (work.id.mostSignificantBits in ids) {
					uuids.add(work.id)
				}
			}
			workScheduler.delete(uuids)
			onActionDone.call(ReversibleAction(R.string.downloads_removed, null))
		}
	}

	fun removeCompleted() {
		launchJob(Dispatchers.Default) {
			workScheduler.removeCompleted()
			onActionDone.call(ReversibleAction(R.string.downloads_removed, null))
		}
	}

	fun snapshot(ids: LongSet): Collection<DownloadItemModel> {
		return works.value?.filterTo(ArrayList(ids.size)) { x -> x.id.mostSignificantBits in ids }.orEmpty()
	}

	fun allIds(isHistoryTab: Boolean): Set<Long> = works.value?.mapNotNullTo(HashSet()) { item ->
		val isActive = item.workState == WorkInfo.State.RUNNING ||
			item.workState == WorkInfo.State.ENQUEUED ||
			item.workState == WorkInfo.State.BLOCKED
		if (isActive != isHistoryTab) item.id.mostSignificantBits else null
	} ?: emptySet()

	fun expandCollapse(item: DownloadItemModel) {
		expanded.update {
			if (item.id in it) {
				it - item.id
			} else {
				it + item.id
			}
		}
	}

	private suspend fun toDownloadsList(
		workInfos: List<WorkInfo>,
		queued: List<QueuedDownload>,
		exp: Set<UUID>,
		optPaused: Map<UUID, Boolean>,
	): List<DownloadItemModel> {
		if (workInfos.isEmpty() && queued.isEmpty()) {
			if (optPaused.isNotEmpty()) {
				optimisticPaused.value = emptyMap()
			}
			return emptyList()
		}
		val missingInputIds = workInfos.mapNotNull { info ->
			info.id.takeIf { info.outputData.isEmpty && info.progress.isEmpty }
		}
		val inputDataById = workScheduler.getInputData(missingInputIds)
		val seenIds = HashSet<UUID>(workInfos.size)
		val workDataById = HashMap<UUID, WorkData>(workInfos.size)
		val missingMangaIds = HashSet<Long>()
		for (info in workInfos) {
			seenIds.add(info.id)
			val workData = when {
				!info.outputData.isEmpty -> WorkData(info.outputData)
				!info.progress.isEmpty -> WorkData(info.progress)
				else -> inputDataById[info.id] ?: continue
			}
			val mangaId = DownloadState.getMangaId(workData.data)
			if (mangaId == 0L) continue
			workDataById[info.id] = workData
			if (mangaCache[mangaId] == null) {
				missingMangaIds.add(mangaId)
			}
		}
		for (entry in queued) {
			if (entry.id !in seenIds && mangaCache[entry.task.mangaId] == null) {
				missingMangaIds.add(entry.task.mangaId)
			}
		}
		if (missingMangaIds.isNotEmpty()) {
			for ((id, manga) in mangaDataRepository.findMangaByIds(missingMangaIds)) {
				mangaCache[id] = manga
			}
		}
		preloadVisibleChapters(workInfos, workDataById, queued, seenIds, inputDataById)
		val staleOptimistic = if (optPaused.isNotEmpty()) HashSet<UUID>() else null
		val list = ArrayList<DownloadItemModel>(workInfos.size + queued.size)
		for (info in workInfos) {
			val workData = workDataById[info.id] ?: continue
			val expectedPause = optPaused[info.id]
			if (expectedPause != null) {
				val isWaiting = info.state == WorkInfo.State.RUNNING && DownloadState.isQueued(workData.data)
				val realPaused = info.state == WorkInfo.State.RUNNING && !isWaiting && DownloadState.isPaused(workData.data)
				val hasError = DownloadState.getError(workData.data) != null
				if (info.state != WorkInfo.State.RUNNING || isWaiting || hasError || realPaused == expectedPause) {
					staleOptimistic?.add(info.id)
				}
			}
			info.toUiModel(workData, info.id in exp, expectedPause)?.let { list.add(it) }
		}
		for (entry in queued) {
			if (entry.id !in seenIds) {
				if (entry.id in optPaused) {
					staleOptimistic?.add(entry.id)
				}
				entry.toUiModel(entry.id in exp)?.let { list.add(it) }
			}
		}
		if (staleOptimistic != null) {
			for (id in optPaused.keys) {
				if (id !in seenIds) {
					staleOptimistic.add(id)
				}
			}
			if (staleOptimistic.isNotEmpty()) {
				optimisticPaused.update { current ->
					current.filter { (id, value) -> id !in staleOptimistic || value != optPaused[id] }
				}
			}
		}
		list.sortByDescending { it.timestamp }
		return list
	}

	private fun List<DownloadItemModel>.toUiState(): DownloadsUiState {
		val runningItems = ArrayList<DownloadItemModel>()
		val queuedItems = ArrayList<DownloadItemModel>()
		val history = ArrayList<ListModel>((size * 1.4).toInt())
		var hasPrevDate = false
		var prevDate: DateTimeAgo? = null
		for (item in this) {
			when (item.workState) {
				WorkInfo.State.RUNNING -> runningItems += item
				WorkInfo.State.BLOCKED,
				WorkInfo.State.ENQUEUED -> queuedItems += item

				else -> {
					val date = calculateTimeAgo(item.timestamp)
					if (!hasPrevDate || prevDate != date) {
						hasPrevDate = true
						history += if (date != null) {
							ListHeader(date)
						} else {
							ListHeader(R.string.unknown)
						}
					}
					prevDate = date
					history += item
				}
			}
		}
		val active = ArrayList<ListModel>(runningItems.size + queuedItems.size)
		if (runningItems.isNotEmpty()) {
			// Show active downloads at the very top, earliest started first.
			runningItems.sortBy { it.timestamp }
			active.addAll(runningItems)
		}
		if (queuedItems.isNotEmpty()) {
			// Show queued downloads in FIFO order right after running ones.
			queuedItems.sortBy { it.timestamp }
			active.addAll(queuedItems)
		}
		return DownloadsUiState(
			isLoading = false,
			activeItems = active.ifEmpty { emptyStateList(R.string.no_active_downloads) },
			historyItems = history.ifEmpty { emptyStateList(R.string.history_is_empty) },
		)
	}

	private fun QueuedDownload.toUiModel(isExpanded: Boolean): DownloadItemModel? {
		val manga = mangaCache[task.mangaId] ?: return null
		val chapters = synchronized(chaptersCache) {
			chaptersCache.getOrPut(id) {
				observeChapters(manga, id, task)
			}
		}
		return DownloadItemModel(
			id = id,
			workState = WorkInfo.State.ENQUEUED,
			manga = manga,
			error = null,
			isIndeterminate = false,
			isPaused = task.isPaused,
			max = 0,
			progress = 0,
			eta = -1L,
			isStuck = false,
			timestamp = Instant.ofEpochMilli(timestamp),
			chaptersDownloaded = 0,
			isExpanded = isExpanded,
			chapters = chapters,
		)
	}

	private fun WorkInfo.toUiModel(
		work: WorkData,
		isExpanded: Boolean,
		optimisticPause: Boolean?,
	): DownloadItemModel? {
		val workData = work.data
		val mangaId = DownloadState.getMangaId(workData)
		if (mangaId == 0L) return null
		val manga = mangaCache[mangaId] ?: return null
		val chapters = synchronized(chaptersCache) {
			chaptersCache.getOrPut(id) {
				observeChapters(manga, id)
			}
		}
		val isWaitingToResume = state == WorkInfo.State.RUNNING && DownloadState.isQueued(workData)
		val error = DownloadState.getError(workData).takeIf { state != WorkInfo.State.ENQUEUED }
		val rawPaused = state == WorkInfo.State.RUNNING && !isWaitingToResume && DownloadState.isPaused(workData)
		val isPaused = if (state == WorkInfo.State.RUNNING && !isWaitingToResume && error == null && optimisticPause != null) {
			optimisticPause
		} else {
			rawPaused
		}
		return DownloadItemModel(
			id = id,
			workState = if (isWaitingToResume) WorkInfo.State.ENQUEUED else state,
			manga = manga,
			// Stopped work keeps the progress of its last run, so an old error can still be there
			error = error,
			captchaUrl = DownloadState.getCaptchaUrl(workData),
			captchaUserAgent = DownloadState.getCaptchaUserAgent(workData),
			isIndeterminate = DownloadState.isIndeterminate(workData),
			isPaused = isPaused,
			max = DownloadState.getMax(workData),
			progress = DownloadState.getProgress(workData),
			eta = if (isPaused) -1L else DownloadState.getEta(workData),
			isStuck = if (isPaused) false else DownloadState.isStuck(workData),
			timestamp = work.timestamp,
			chaptersDownloaded = DownloadState.getDownloadedChapters(workData),
			isExpanded = isExpanded,
			chapters = chapters,
		)
	}

	private fun emptyStateList(textRes: Int) = listOf(
		EmptyState(
			icon = R.drawable.ic_empty_common,
			textPrimary = textRes,
			textSecondary = 0,
			actionStringRes = 0,
		),
	)

	private suspend fun preloadVisibleChapters(
		workInfos: List<WorkInfo>,
		workDataById: Map<UUID, WorkData>,
		queued: List<QueuedDownload>,
		seenIds: Set<UUID>,
		inputDataById: Map<UUID, WorkData>,
	) {
		class Candidate(
			val id: UUID,
			val manga: Manga,
			val bucket: Int,
			val timestamp: Long,
			val knownTask: DownloadTask?,
		)

		val candidates = ArrayList<Candidate>(workInfos.size + queued.size)
		for (info in workInfos) {
			val work = workDataById[info.id] ?: continue
			val workData = work.data
			val manga = mangaCache[DownloadState.getMangaId(workData)] ?: continue
			val isWaitingToResume = info.state == WorkInfo.State.RUNNING && DownloadState.isQueued(workData)
			val state = if (isWaitingToResume) WorkInfo.State.ENQUEUED else info.state
			val bucket = when (state) {
				WorkInfo.State.RUNNING -> 0
				WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> 1
				else -> 2
			}
			candidates.add(Candidate(info.id, manga, bucket, work.timestamp.toEpochMilli(), null))
		}
		for (entry in queued) {
			if (entry.id in seenIds) continue
			val manga = mangaCache[entry.task.mangaId] ?: continue
			candidates.add(Candidate(entry.id, manga, 1, entry.timestamp, entry.task))
		}
		if (candidates.isEmpty()) return

		candidates.sortWith { a, b ->
			val bucketCmp = a.bucket.compareTo(b.bucket)
			if (bucketCmp != 0) bucketCmp
			else if (a.bucket < 2) a.timestamp.compareTo(b.timestamp)
			else b.timestamp.compareTo(a.timestamp)
		}
		val topCount = minOf(candidates.size, PRELOAD_VISIBLE_COUNT)
		val toPreload = synchronized(chaptersCache) {
			candidates.subList(0, topCount).filter { !chaptersCache.containsKey(it.id) }
		}
		if (toPreload.isEmpty()) return

		val needTaskIds = toPreload.mapNotNull { c ->
			c.id.takeIf { c.knownTask == null && it !in inputDataById }
		}
		val fetchedInputData = workScheduler.getInputData(needTaskIds)
		val topMangaIds = toPreload.mapTo(HashSet(toPreload.size)) { it.manga.id }
		val cachedChaptersByManga = mangaDataRepository.findCachedChapters(topMangaIds)
		val savedByManga = coroutineScope {
			toPreload.distinctBy { it.manga.id }.associate { c ->
				c.manga.id to async {
					localMangaRepository.findSavedManga(c.manga, allowFullScan = false)?.manga
				}
			}.mapValues { (_, deferred) -> deferred.await() }
		}

		for (c in toPreload) {
			val taskData = inputDataById[c.id] ?: fetchedInputData[c.id]
			val task = c.knownTask ?: taskData?.let { DownloadTask(it.data) }
			val chapterIds = task?.chaptersIds
			val savedManga = savedByManga[c.manga.id]
			val sourceChapters = cachedChaptersByManga[c.manga.id]?.takeIf { it.isNotEmpty() }
				?: savedManga?.chapters
			val initial = sourceChapters?.takeIf { it.isNotEmpty() }?.let {
				mapChapters(it, chapterIds, savedManga)
			}
			synchronized(chaptersCache) {
				chaptersCache.getOrPut(c.id) {
					observeChapters(
						manga = c.manga,
						workId = c.id,
						knownTask = task,
						initialChapters = initial,
						preloadedChapters = sourceChapters,
					)
				}
			}
		}
	}

	private fun mapChapters(
		sourceChapters: List<MangaChapter>,
		chapterIds: LongArray?,
		savedManga: Manga?,
	): List<DownloadChapter> {
		val size = chapterIds?.size ?: sourceChapters.size
		val localChapters = savedManga?.chapters?.mapToSet { it.id }.orEmpty()
		return sourceChapters.mapNotNullTo(ArrayList(size)) {
			if (chapterIds == null || it.id in chapterIds) {
				DownloadChapter(
					id = it.id,
					number = it.numberString(),
					name = it.title.orEmpty(),
					isDownloaded = it.id in localChapters,
				)
			} else {
				null
			}
		}
	}

	private fun observeChapters(
		manga: Manga,
		workId: UUID,
		knownTask: DownloadTask? = null,
		initialChapters: List<DownloadChapter>? = null,
		preloadedChapters: List<MangaChapter>? = null,
	): StateFlow<List<DownloadChapter>?> = flow {
		val chapterIds = if (knownTask != null) knownTask.chaptersIds else workScheduler.getTask(workId)?.chaptersIds
		var chapters = preloadedChapters
		if (chapters == null) {
			val savedInitial = localMangaRepository.findSavedManga(manga, allowFullScan = false)?.manga
			chapters = manga.chapters?.takeIf { it.isNotEmpty() }
				?: mangaDataRepository.findCachedChapters(manga.id)
				?: savedInitial?.chapters
			// Emit locally cached chapters right away so the expand arrow appears immediately
			// instead of waiting on a remote network fetch.
			if (!chapters.isNullOrEmpty()) {
				emit(mapChapters(chapters, chapterIds, savedInitial))
			}
		}
		val needsRemote = chapters.isNullOrEmpty() || (
			chapterIds != null && chapterIds.any { reqId -> chapters.none { it.id == reqId } }
		)
		if (needsRemote) {
			val remoteChapters = tryLoad(manga)?.chapters
			if (!remoteChapters.isNullOrEmpty()) {
				chapters = remoteChapters
				val saved = localMangaRepository.findSavedManga(manga, allowFullScan = false)?.manga
				emit(mapChapters(remoteChapters, chapterIds, saved))
			}
		}
		val resolvedChapters = chapters ?: return@flow
		localStorageChanges.collect {
			if (it?.manga?.id == manga.id) {
				val saved = localMangaRepository.findSavedManga(manga, allowFullScan = false)?.manga
				emit(mapChapters(resolvedChapters, chapterIds, saved))
			}
		}
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Lazily, initialChapters)

	private suspend fun tryLoad(manga: Manga) = runCatchingCancellable {
		mangaRepositoryFactory.create(manga.source).getDetails(manga)
	}.getOrNull()

	private companion object {

		const val KEY_PENDING_CAPTCHA_WORK = "pending_captcha_work"
		const val PRELOAD_VISIBLE_COUNT = 10
	}
}
