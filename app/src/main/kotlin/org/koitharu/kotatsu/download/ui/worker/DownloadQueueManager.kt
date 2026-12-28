package org.koitharu.kotatsu.download.ui.worker

import android.annotation.SuppressLint
import android.content.Context
import androidx.core.content.edit
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.core.os.NetworkState
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.prefs.DownloadFormat
import org.koitharu.kotatsu.core.util.ext.awaitUpdateWork
import org.koitharu.kotatsu.core.util.ext.awaitWorkInfosByTag
import org.koitharu.kotatsu.core.util.ext.deleteWork
import org.koitharu.kotatsu.core.util.ext.deleteWorks
import org.koitharu.kotatsu.core.util.ext.getWorkInputData
import org.koitharu.kotatsu.core.util.ext.getWorkSpec
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.download.domain.DownloadState
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.find
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class QueuedDownload(
	val id: UUID,
	val sourceName: String,
	val task: DownloadTask,
	val timestamp: Long,
)

/**
 * Persists waiting downloads and only promotes them to WorkManager as slots open up:
 * at most [MAX_CONCURRENT_DOWNLOADS] active downloads in total and [MAX_CONCURRENT_PER_SOURCE]
 * titles per extension, and never two jobs for the same manga at the same time.
 */
@Singleton
class DownloadQueueManager @Inject constructor(
	@ApplicationContext private val context: Context,
	private val workManager: WorkManager,
	private val mangaDataRepository: MangaDataRepository,
	private val networkState: NetworkState,
) {

	private class WaitingResume(
		val id: UUID,
		val sourceName: String,
		val gate: CompletableDeferred<Boolean>,
	)

	private class ActiveSnapshot(
		var activeTotal: Int,
		var liveWorkCount: Int,
		val activeCountBySource: HashMap<String, Int>,
		val activeMangaIds: HashSet<Long>,
	)

	private val queueFile = File(context.filesDir, QUEUE_FILE_NAME)
	// Chapter lists too long for WorkManager, one file per work id
	private val chaptersDir = File(context.filesDir, "download_chapters")
	private val mutex = Mutex()
	private val queue = ArrayList<QueuedDownload>()
	// Workers call dispatch() from finally before WorkManager flips their DB row to finished;
	// tracking them here prevents two simultaneous finishes from under-counting free slots.
	private val finishingWorkIds = HashSet<UUID>()
	// Running workers that were resumed while slots were full wait here in FIFO order.
	private val waitingResumes = LinkedHashMap<UUID, WaitingResume>()
	// Workers just granted a resume slot stay counted as active until WorkManager persists their unpaused progress.
	private val resumeGrants = HashSet<UUID>()
	// Unfinished workers that gave their slot away, with whether the user paused them. Saved on disk because
	// WorkManager restarts them unpaused after a lost connection or app kill, see requeueIfYielded().
	private val yieldedWorks by lazy { context.getSharedPreferences("download_yielded", Context.MODE_PRIVATE) }
	@Volatile
	private var isLoaded = false
	private val queuedFlow = MutableStateFlow<List<QueuedDownload>>(emptyList())

	fun observeQueued(): Flow<List<QueuedDownload>> = flow {
		if (!isLoaded) {
			mutex.withLock { ensureLoadedLocked() }
		}
		emitAll(queuedFlow)
	}

	suspend fun getQueuedTask(workId: UUID): DownloadTask? {
		if (!isLoaded) {
			mutex.withLock { ensureLoadedLocked() }
		}
		return queuedFlow.value.firstOrNull { it.id == workId }?.task
	}

	suspend fun enqueue(requested: Collection<Pair<Manga, DownloadTask>>) {
		// An empty chapter list is stored the same way as "the whole title", and would download all of it.
		val tasks = requested.filterNot { (_, task) -> task.chaptersIds?.isEmpty() == true }
		if (tasks.isEmpty()) return
		for ((manga, _) in tasks) {
			mangaDataRepository.storeManga(manga, replaceExisting = true)
		}
		mutex.withLock {
			ensureLoadedLocked()
			var ts = maxOf(System.currentTimeMillis(), (queue.maxOfOrNull { it.timestamp } ?: 0L) + 1L)
			for ((manga, task) in tasks) {
				queue.add(
					QueuedDownload(
						id = UUID.randomUUID(),
						sourceName = manga.source.name,
						task = task,
						timestamp = ts++,
					),
				)
			}
			persistLocked()
			dispatchLocked()
		}
	}

	suspend fun retry(id: UUID) {
		mutex.withLock {
			val task = workManager.getWorkInputData(id)?.let { DownloadTask(it) } ?: return
			val work = workManager.awaitWorkInfosByTag(DownloadWorker.TAG).firstOrNull { it.id == id }
			val sourceName = work?.let { extractSourceName(it) }
				?: mangaDataRepository.findMangaById(task.mangaId, withChapters = false)?.source?.name
				?: UNKNOWN_SOURCE
			ensureLoadedLocked()
			val ts = maxOf(System.currentTimeMillis(), (queue.maxOfOrNull { it.timestamp } ?: 0L) + 1L)
			queue.add(
				QueuedDownload(
					id = UUID.randomUUID(),
					sourceName = sourceName,
					task = task.copy(isPaused = false),
					timestamp = ts,
				),
			)
			persistLocked()
			workManager.deleteWork(id)
			dispatchLocked()
		}
	}

	suspend fun cancel(id: UUID) {
		val removedFromQueue = mutex.withLock {
			waitingResumes.remove(id)?.gate?.complete(false)
			resumeGrants.remove(id)
			setYielded(id, null)
			ensureLoadedLocked()
			val removed = queue.removeAll { it.id == id }
			if (removed) {
				persistLocked()
			}
			removed
		}
		if (!removedFromQueue) {
			workManager.cancelWorkById(id).await()
			dispatch(excludingWorkId = id)
		}
	}

	suspend fun cancelAll() {
		mutex.withLock {
			waitingResumes.values.forEach { it.gate.complete(false) }
			waitingResumes.clear()
			resumeGrants.clear()
			yieldedWorks.edit { clear() }
			ensureLoadedLocked()
			if (queue.isNotEmpty()) {
				queue.clear()
				persistLocked()
			}
		}
		workManager.cancelAllWorkByTag(DownloadWorker.TAG).await()
	}

	suspend fun delete(ids: Collection<UUID>) {
		if (ids.isEmpty()) return
		val idSet = ids.toSet()
		val remaining = mutex.withLock {
			yieldedWorks.edit {
				for (id in idSet) {
					waitingResumes.remove(id)?.gate?.complete(false)
					resumeGrants.remove(id)
					remove(id.toString())
				}
			}
			ensureLoadedLocked()
			val queuedIds = queue.mapTo(HashSet()) { it.id }
			if (queue.removeAll { it.id in idSet }) {
				persistLocked()
			}
			idSet - queuedIds
		}
		if (remaining.isNotEmpty()) {
			remaining.forEach { id -> workManager.cancelWorkById(id).await() }
			workManager.deleteWorks(remaining)
			dispatch()
		}
	}

	/** Paused entries stay in the queue without taking a slot until they are resumed. */
	suspend fun setPaused(ids: Set<UUID>, isPaused: Boolean, onApplied: () -> Unit = {}) {
		if (ids.isEmpty()) return
		mutex.withLock {
			ensureLoadedLocked()
			if (queue.any { it.id in ids && it.task.isPaused != isPaused }) {
				queue.replaceAll { if (it.id in ids) it.copy(task = it.task.copy(isPaused = isPaused)) else it }
				persistLocked()
			}
			val works = workManager.awaitWorkInfosByTag(DownloadWorker.TAG).filter { it.id in ids }
			if (isPaused) {
				for (id in ids) {
					waitingResumes.remove(id)?.gate?.complete(false)
					resumeGrants.remove(id)
				}
				// Move WorkManager-ENQUEUED jobs (e.g. waiting for Wi-Fi) back into the paused queue
				// so they don't start automatically once the network returns.
				works.filter { it.state == WorkInfo.State.ENQUEUED }.forEach { moveToQueueLocked(it, isPaused = true) }
			} else {
				// Half-finished titles get their slots back in original queue order before anything new starts.
				val toResume = works
					.filter {
						it.state == WorkInfo.State.RUNNING && it.id !in waitingResumes &&
							DownloadState.isPaused(it.progress)
					}
					.sortedBy { extractTimestamp(it) ?: Long.MAX_VALUE }
				for (work in toResume) {
					val sourceName = resolveSourceName(work)
					tryGrantLocked(work.id, sourceName)
				}
				dispatchLocked()
			}
			onApplied()
		}
	}

	/** Puts unfinished work back into the queue at its original place, under a new id as the old job may still be stopping. */
	@SuppressLint("RestrictedApi")
	private suspend fun moveToQueueLocked(work: WorkInfo, isPaused: Boolean) = withContext(NonCancellable) {
		val spec = workManager.getWorkSpec(work.id) ?: return@withContext
		val task = DownloadTask(spec.input)
		queue.removeAll { it.id == work.id }
		queue.add(
			QueuedDownload(
				id = UUID.randomUUID(),
				sourceName = extractSourceName(work)
					?: mangaDataRepository.findMangaById(task.mangaId, withChapters = false)?.source?.name
					?: UNKNOWN_SOURCE,
				task = task.copy(
					isPaused = isPaused,
					// updateConstraints() changes the constraint but not the input data
					allowMeteredNetwork = spec.constraints.requiredNetworkType != NetworkType.UNMETERED,
				),
				timestamp = extractTimestamp(work) ?: spec.lastEnqueueTime,
			),
		)
		queue.sortBy { it.timestamp }
		persistLocked()
		workManager.cancelWorkById(work.id).await()
		workManager.deleteWork(work.id)
		setYielded(work.id, null)
	}

	/**
	 * A worker without a slot must not simply run again after being stopped: that would undo the user's pause
	 * and exceed the limits. Returns true if it went back to the queue instead.
	 */
	suspend fun requeueIfYielded(workId: UUID, forcePausedByUser: Boolean = false): Boolean = withContext(NonCancellable) {
		mutex.withLock {
			val isYielded = yieldedWorks.contains(workId.toString())
			if (!isYielded && !forcePausedByUser) return@withContext false
			ensureLoadedLocked()
			val work = workManager.awaitWorkInfosByTag(DownloadWorker.TAG)
				.firstOrNull { it.id == workId && !it.state.isFinished }
				?: run {
					setYielded(workId, null)
					return@withContext false
				}
			waitingResumes.remove(workId)?.gate?.complete(false)
			resumeGrants.remove(workId)
			val isPausedByUser = forcePausedByUser || yieldedWorks.getBoolean(workId.toString(), false)
			moveToQueueLocked(work, isPaused = isPausedByUser)
			true
		}
	}

	private fun setYielded(workId: UUID, isPausedByUser: Boolean?) = yieldedWorks.edit {
		if (isPausedByUser == null) remove(workId.toString()) else putBoolean(workId.toString(), isPausedByUser)
	}

	private fun grantLocked(workId: UUID) {
		resumeGrants.add(workId)
		setYielded(workId, null)
	}

	private suspend fun tryGrantLocked(workId: UUID, sourceName: String): Boolean {
		val snapshot = computeActiveSnapshotLocked(
			workManager.awaitWorkInfosByTag(DownloadWorker.TAG),
			excludeId = workId,
		)
		val sourceActive = snapshot.activeCountBySource[sourceName] ?: 0
		if (snapshot.activeTotal >= MAX_CONCURRENT_DOWNLOADS || sourceActive >= MAX_CONCURRENT_PER_SOURCE) {
			return false
		}
		grantLocked(workId)
		return true
	}

	suspend fun onWorkPaused(workId: UUID, isByUser: Boolean, freesSlot: Boolean) {
		mutex.withLock {
			waitingResumes.remove(workId)?.gate?.complete(false)
			resumeGrants.remove(workId)
			setYielded(workId, isByUser.takeIf { freesSlot })
			if (!freesSlot) return
			ensureLoadedLocked()
			dispatchLocked()
		}
	}

	suspend fun cancelResumeWait(workId: UUID) {
		mutex.withLock {
			waitingResumes.remove(workId)?.gate?.complete(false)
			resumeGrants.remove(workId)
		}
	}

	/**
	 * Waits until [workId] fits within the concurrency limits before resuming. Returns false if
	 * cancelled by a new pause while waiting.
	 */
	suspend fun awaitResumeSlot(
		workId: UUID,
		sourceName: String,
		onWaiting: suspend () -> Unit,
	): Boolean {
		var shouldNotifyWaiting = false
		val gate = mutex.withLock {
			if (workId in resumeGrants) return true
			waitingResumes[workId]?.gate ?: run {
				if (tryGrantLocked(workId, sourceName)) return true
				setYielded(workId, false)
				shouldNotifyWaiting = true
				CompletableDeferred<Boolean>().also { deferred ->
					waitingResumes[workId] = WaitingResume(workId, sourceName, deferred)
				}
			}
		}
		if (shouldNotifyWaiting) {
			onWaiting()
		}
		return try {
			gate.await()
		} catch (e: CancellationException) {
			withContext(NonCancellable) {
				mutex.withLock {
					if (waitingResumes[workId]?.gate === gate) {
						waitingResumes.remove(workId)
					}
					resumeGrants.remove(workId)
				}
			}
			throw e
		}
	}

	suspend fun updateConstraints(allowMeteredNetwork: Boolean) {
		mutex.withLock {
			ensureLoadedLocked()
			if (queue.isNotEmpty()) {
				queue.replaceAll { it.copy(task = it.task.copy(allowMeteredNetwork = allowMeteredNetwork)) }
				persistLocked()
			}
		}
		val constraints = createConstraints(allowMeteredNetwork)
		val works = workManager.awaitWorkInfosByTag(DownloadWorker.TAG)
		for (work in works) {
			if (work.state.isFinished) continue
			val inputData = workManager.getWorkInputData(work.id) ?: continue
			val builder = OneTimeWorkRequestBuilder<DownloadWorker>()
				.setConstraints(constraints)
				.addTag(DownloadWorker.TAG)
				.setId(work.id)
				.keepResultsForAtLeast(30, TimeUnit.DAYS)
				.setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
				.setInputData(inputData)
				.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
			work.tags.forEach { builder.addTag(it) }
			workManager.awaitUpdateWork(builder.build())
		}
	}

	/** [excludingWorkId] must really be over: work the system stopped runs again and keeps its slot. */
	suspend fun dispatch(excludingWorkId: UUID? = null) {
		mutex.withLock {
			if (excludingWorkId != null) {
				finishingWorkIds.add(excludingWorkId)
				waitingResumes.remove(excludingWorkId)?.gate?.complete(false)
				resumeGrants.remove(excludingWorkId)
			}
			ensureLoadedLocked()
			if (queue.isEmpty() && waitingResumes.isEmpty()) return
			dispatchLocked()
		}
	}

	private suspend fun dispatchLocked() {
		if (queue.isEmpty() && waitingResumes.isEmpty()) return
		val allWorks = workManager.awaitWorkInfosByTag(DownloadWorker.TAG)
		val knownWorkIds = allWorks.mapTo(HashSet(allWorks.size)) { it.id }
		var queueDirty = queue.removeAll { it.id in knownWorkIds }
		chaptersDir.listFiles()?.forEach { if (UUID.fromString(it.name) !in knownWorkIds) it.delete() }
		val snapshot = computeActiveSnapshotLocked(allWorks)

		// Wake paused workers waiting to resume before starting brand-new queued titles.
		if (waitingResumes.isNotEmpty()) {
			val iter = waitingResumes.values.iterator()
			while (iter.hasNext() && snapshot.activeTotal < MAX_CONCURRENT_DOWNLOADS) {
				val waiter = iter.next()
				val sourceActive = snapshot.activeCountBySource[waiter.sourceName] ?: 0
				if (sourceActive < MAX_CONCURRENT_PER_SOURCE) {
					iter.remove()
					grantLocked(waiter.id)
					snapshot.activeTotal++
					snapshot.activeCountBySource[waiter.sourceName] = sourceActive + 1
					waiter.gate.complete(true)
				}
			}
		}

		if (queue.isEmpty()) {
			if (queueDirty) persistLocked()
			return
		}

		val toPromote = ArrayList<QueuedDownload>()
		for (entry in queue) {
			if (snapshot.activeTotal >= MAX_CONCURRENT_DOWNLOADS || snapshot.liveWorkCount >= MAX_LIVE_WORKERS) break
			if (entry.task.isPaused || entry.task.mangaId in snapshot.activeMangaIds) continue
			val sourceActive = snapshot.activeCountBySource[entry.sourceName] ?: 0
			if (sourceActive < MAX_CONCURRENT_PER_SOURCE) {
				toPromote.add(entry)
				snapshot.activeTotal++
				snapshot.liveWorkCount++
				snapshot.activeCountBySource[entry.sourceName] = sourceActive + 1
				snapshot.activeMangaIds.add(entry.task.mangaId)
			}
		}

		if (toPromote.isNotEmpty()) {
			val requests = toPromote.map { createRequest(it) }
			workManager.enqueue(requests).await()
			val promotedIds = toPromote.mapTo(HashSet(toPromote.size)) { it.id }
			queue.removeAll { it.id in promotedIds }
			queueDirty = true
		}

		if (queueDirty) {
			persistLocked()
		}
	}

	private suspend fun computeActiveSnapshotLocked(
		allWorks: List<WorkInfo>,
		excludeId: UUID? = null,
	): ActiveSnapshot {
		val unfinishedIds = allWorks.mapNotNullTo(HashSet(allWorks.size)) { if (it.state.isFinished) null else it.id }
		finishingWorkIds.retainAll(unfinishedIds)
		resumeGrants.retainAll(unfinishedIds)
		val staleYielded = yieldedWorks.all.keys.filter { key ->
			runCatching { UUID.fromString(key) }.getOrNull() !in unfinishedIds
		}
		if (staleYielded.isNotEmpty()) {
			yieldedWorks.edit { staleYielded.forEach(::remove) }
		}

		var activeTotal = 0
		var liveWorkCount = 0
		val activeCountBySource = HashMap<String, Int>()
		val activeMangaIds = HashSet<Long>()
		val isOnline = networkState.isOnline()

		for (work in allWorks) {
			if (work.state.isFinished || work.id in finishingWorkIds) continue
			liveWorkCount++
			if (work.state == WorkInfo.State.RUNNING && work.id in resumeGrants &&
				!DownloadState.isPaused(work.progress) && !DownloadState.isQueued(work.progress)
			) {
				resumeGrants.remove(work.id)
			}
			if (work.id == excludeId) continue

			val isWaitingResume = work.id in waitingResumes
			val isPaused = work.state == WorkInfo.State.RUNNING && work.id !in resumeGrants &&
				(DownloadState.isPaused(work.progress) || DownloadState.isQueued(work.progress))
			val hasError = DownloadState.getError(work.progress) != null
			// Offline error-paused works keep their global slot so losing internet never cascades through every extension.
			val isOfflinePause = isPaused && (DownloadState.isOfflineError(work.progress) || (hasError && !isOnline))
			val hasYielded = yieldedWorks.contains(work.id.toString())
			val freesGlobalSlot = isWaitingResume || (isPaused && hasYielded && !isOfflinePause)
			if (!freesGlobalSlot) activeTotal++

			val mangaId = extractMangaId(work)
				?: workManager.getWorkInputData(work.id)?.let { DownloadTask(it).mangaId }
				?: 0L
			val sourceName = extractSourceName(work)
				?: mangaId.takeIf { it != 0L }?.let {
					mangaDataRepository.findMangaById(it, withChapters = false)?.source?.name
				}
				?: "$UNKNOWN_SOURCE:${work.id}"
			// Error-paused works (captcha, rate limit, offline) keep blocking that extension.
			if (!freesGlobalSlot || (isPaused && hasError)) {
				activeCountBySource[sourceName] = (activeCountBySource[sourceName] ?: 0) + 1
			}
			if (mangaId != 0L) {
				activeMangaIds.add(mangaId)
			}
		}
		return ActiveSnapshot(activeTotal, liveWorkCount, activeCountBySource, activeMangaIds)
	}

	private fun createRequest(entry: QueuedDownload): OneTimeWorkRequest =
		OneTimeWorkRequestBuilder<DownloadWorker>()
			.setId(entry.id)
			.setConstraints(createConstraints(entry.task.allowMeteredNetwork))
			.addTag(DownloadWorker.TAG)
			.addTag(SOURCE_TAG_PREFIX + entry.sourceName)
			.addTag(MANGA_TAG_PREFIX + entry.task.mangaId)
			.addTag(TIME_TAG_PREFIX + entry.timestamp)
			.keepResultsForAtLeast(30, TimeUnit.DAYS)
			.setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
			.setInputData(entry.task.toData(File(chaptersDir, entry.id.toString())))
			.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
			.build()

	private fun createConstraints(allowMeteredNetwork: Boolean) = Constraints.Builder()
		.setRequiredNetworkType(if (allowMeteredNetwork) NetworkType.CONNECTED else NetworkType.UNMETERED)
		.build()

	private fun extractSourceName(work: WorkInfo): String? =
		work.tags.firstOrNull { it.startsWith(SOURCE_TAG_PREFIX) }?.removePrefix(SOURCE_TAG_PREFIX)

	private fun extractMangaId(work: WorkInfo): Long? =
		work.tags.firstOrNull { it.startsWith(MANGA_TAG_PREFIX) }?.removePrefix(MANGA_TAG_PREFIX)?.toLongOrNull()

	private fun extractTimestamp(work: WorkInfo): Long? =
		work.tags.firstOrNull { it.startsWith(TIME_TAG_PREFIX) }?.removePrefix(TIME_TAG_PREFIX)?.toLongOrNull()

	private suspend fun resolveSourceName(work: WorkInfo): String {
		extractSourceName(work)?.let { return it }
		val mangaId = extractMangaId(work)
			?: workManager.getWorkInputData(work.id)?.let { DownloadTask(it).mangaId }
			?: 0L
		return mangaId.takeIf { it != 0L }?.let {
			mangaDataRepository.findMangaById(it, withChapters = false)?.source?.name
		} ?: "$UNKNOWN_SOURCE:${work.id}"
	}

	private suspend fun ensureLoadedLocked() {
		if (isLoaded) return
		val loaded = withContext(Dispatchers.IO) { readFromDisk() }
		queue.clear()
		queue.addAll(loaded)
		queuedFlow.value = queue.toList()
		isLoaded = true
	}

	private suspend fun persistLocked() {
		val snapshot = queue.toList()
		queuedFlow.value = snapshot
		withContext(Dispatchers.IO) { writeToDisk(snapshot) }
	}

	private fun readFromDisk(): List<QueuedDownload> {
		if (!queueFile.isFile) return emptyList()
		return runCatching {
			val arr = JSONArray(queueFile.readText())
			ArrayList<QueuedDownload>(arr.length()).apply {
				for (i in 0 until arr.length()) {
					val obj = arr.getJSONObject(i)
					val chaptersJson = obj.optJSONArray("chapters")
					val chapters = chaptersJson?.let { ja ->
						LongArray(ja.length()) { idx -> ja.getLong(idx) }.takeUnless(LongArray::isEmpty)
					}
					add(
						QueuedDownload(
							id = UUID.fromString(obj.getString("id")),
							sourceName = obj.getString("source"),
							timestamp = obj.getLong("timestamp"),
							task = DownloadTask(
								mangaId = obj.getLong("manga_id"),
								isPaused = obj.optBoolean("paused", false),
								isSilent = obj.optBoolean("silent", false),
								chaptersIds = chapters,
								destination = obj.optString("dest").takeIf { it.isNotEmpty() }?.let { File(it) },
								format = obj.optString("format").takeIf { it.isNotEmpty() }
									?.let { DownloadFormat.entries.find(it) },
								allowMeteredNetwork = obj.optBoolean("metered", true),
							),
						),
					)
				}
			}
		}.onFailure { it.printStackTraceDebug() }.getOrDefault(emptyList())
	}

	private fun writeToDisk(items: List<QueuedDownload>) {
		runCatching {
			if (items.isEmpty()) {
				queueFile.delete()
				return
			}
			val arr = JSONArray()
			for (entry in items) {
				val t = entry.task
				val obj = JSONObject()
					.put("id", entry.id.toString())
					.put("source", entry.sourceName)
					.put("timestamp", entry.timestamp)
					.put("manga_id", t.mangaId)
					.put("paused", t.isPaused)
					.put("silent", t.isSilent)
					.put("metered", t.allowMeteredNetwork)
				t.chaptersIds?.let { ids ->
					val ja = JSONArray()
					for (cid in ids) ja.put(cid)
					obj.put("chapters", ja)
				}
				t.destination?.path?.let { obj.put("dest", it) }
				t.format?.name?.let { obj.put("format", it) }
				arr.put(obj)
			}
			val tmp = File(queueFile.parentFile, "$QUEUE_FILE_NAME.tmp")
			tmp.writeText(arr.toString())
			if (!tmp.renameTo(queueFile)) {
				tmp.copyTo(queueFile, overwrite = true)
				tmp.delete()
			}
		}.onFailure { it.printStackTraceDebug() }
	}

	companion object {

		const val MAX_CONCURRENT_DOWNLOADS = 6
		const val MAX_CONCURRENT_PER_SOURCE = 2
		// Keep a ceiling on total unfinished WorkManager workers (active + paused) well below
		// WorkManager's default 20-worker scheduler limit.
		private const val MAX_LIVE_WORKERS = 12

		private const val QUEUE_FILE_NAME = "download_queue.json"
		private const val SOURCE_TAG_PREFIX = "download_src:"
		private const val MANGA_TAG_PREFIX = "download_manga:"
		private const val TIME_TAG_PREFIX = "download_time:"
		private const val UNKNOWN_SOURCE = "unknown"
	}
}
