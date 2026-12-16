package org.koitharu.kotatsu.download.ui.worker

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import dagger.Reusable
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.internal.closeQuietly
import okio.IOException
import okio.buffer
import okio.sink
import okio.use
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.CloudFlareException
import org.koitharu.kotatsu.core.exceptions.CloudFlareProtectedException
import org.koitharu.kotatsu.core.image.BitmapDecoderCompat
import org.koitharu.kotatsu.core.model.ids
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.network.MangaHttpClient
import org.koitharu.kotatsu.core.network.imageproxy.ImageProxyInterceptor
import org.koitharu.kotatsu.core.os.NetworkState
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.MimeTypes
import org.koitharu.kotatsu.core.util.Throttler
import org.koitharu.kotatsu.core.util.ext.MimeType
import org.koitharu.kotatsu.core.util.ext.awaitFinishedWorkInfosByTag
import org.koitharu.kotatsu.core.util.ext.awaitUpdateWork
import org.koitharu.kotatsu.core.util.ext.awaitWorkInfosByTag
import org.koitharu.kotatsu.core.util.ext.deleteAwait
import org.koitharu.kotatsu.core.util.ext.deleteWork
import org.koitharu.kotatsu.core.util.ext.deleteWorks
import org.koitharu.kotatsu.core.util.ext.ensureSuccess
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.getQuantityStringSafe
import org.koitharu.kotatsu.core.util.ext.getWorkInputData
import org.koitharu.kotatsu.core.util.ext.getWorkSpec
import org.koitharu.kotatsu.core.util.ext.openSource
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.toFileOrNull
import org.koitharu.kotatsu.core.util.ext.toMimeType
import org.koitharu.kotatsu.core.util.ext.toMimeTypeOrNull
import org.koitharu.kotatsu.core.util.ext.withTicker
import org.koitharu.kotatsu.core.util.ext.writeAllCancellable
import org.koitharu.kotatsu.core.util.progress.RealtimeEtaEstimator
import org.koitharu.kotatsu.download.domain.DownloadProgress
import org.koitharu.kotatsu.download.domain.DownloadState
import org.koitharu.kotatsu.local.data.LocalMangaRepository
import org.koitharu.kotatsu.local.data.LocalStorageCache
import org.koitharu.kotatsu.local.data.LocalStorageChanges
import org.koitharu.kotatsu.local.data.PageCache
import org.koitharu.kotatsu.local.data.input.LocalMangaParser
import org.koitharu.kotatsu.local.data.output.LocalMangaOutput
import org.koitharu.kotatsu.local.domain.MangaLock
import org.koitharu.kotatsu.local.domain.model.LocalManga
import org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.util.ifNullOrEmpty
import org.koitharu.kotatsu.parsers.util.mapToSet
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.reader.domain.PageLoader
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject

@HiltWorker
class DownloadWorker @AssistedInject constructor(
	@Assisted appContext: Context,
	@Assisted params: WorkerParameters,
	@MangaHttpClient private val okHttp: OkHttpClient,
	@PageCache private val cache: LocalStorageCache,
	private val localMangaRepository: LocalMangaRepository,
	private val mangaLock: MangaLock,
	private val mangaDataRepository: MangaDataRepository,
	private val mangaRepositoryFactory: MangaRepository.Factory,
	private val settings: AppSettings,
	@LocalStorageChanges private val localStorageChanges: MutableSharedFlow<LocalManga?>,
	private val sourceThrottler: DownloadSourceThrottler,
	private val imageProxyInterceptor: ImageProxyInterceptor,
	private val networkState: NetworkState,
	notificationFactoryFactory: DownloadNotificationFactory.Factory,
) : CoroutineWorker(appContext, params) {

	private val task = DownloadTask(params.inputData)
	private val notificationFactory = notificationFactoryFactory.create(uuid = params.id, isSilent = task.isSilent)
	private val notificationManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

	@Volatile
	private var lastPublishedState: DownloadState? = null
	private val currentState: DownloadState
		get() = checkNotNull(lastPublishedState)

	private val etaEstimator = RealtimeEtaEstimator()
	private val notificationThrottler = Throttler(400)

	override suspend fun doWork(): Result {
		setForeground(getForegroundInfo())
		val manga = mangaDataRepository.findMangaById(task.mangaId, withChapters = true) ?: return Result.failure()
		publishState(DownloadState(manga = manga, isIndeterminate = true).also { lastPublishedState = it })
		val downloadedIds = getDoneChapters(manga)
		return try {
			val pausingHandle = PausingHandle()
			if (task.isPaused) {
				pausingHandle.pause()
			}
			withContext(pausingHandle) {
				downloadMangaImpl(manga, task, downloadedIds)
			}
			// Finished, but with chapters that failed on their own: Retry fetches just those
			if (currentState.error != null) {
				Result.failure(currentState.toWorkData())
			} else {
				Result.success(currentState.toWorkData())
			}
		} catch (_: CancellationException) {
			withContext(NonCancellable) {
				val notification = notificationFactory.create(currentState.copy(isStopped = true))
				notificationManager.notify(id.hashCode(), notification)
			}
			Result.failure(
				currentState.copy(eta = -1L, isStuck = false).toWorkData(),
			)
		} catch (e: Exception) {
			e.printStackTraceDebug()
			Result.failure(
				currentState.copy(
					error = e,
					errorMessage = e.getDisplayMessage(applicationContext.resources),
					eta = -1L,
					isStuck = false,
				).toWorkData(),
			)
		} finally {
			notificationManager.cancel(id.hashCode())
		}
	}

	override suspend fun getForegroundInfo() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
		ForegroundInfo(
			id.hashCode(),
			notificationFactory.create(lastPublishedState),
			ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
		)
	} else {
		ForegroundInfo(
			id.hashCode(),
			notificationFactory.create(lastPublishedState),
		)
	}

	private suspend fun downloadMangaImpl(
		subject: Manga,
		task: DownloadTask,
		excludedIds: Set<Long>,
	) {
		var manga = subject
		val chaptersToSkip = excludedIds.toMutableSet()
		val pausingReceiver = PausingReceiver(id, PausingHandle.current())
		mangaLock.withLock(manga) {
			val destination = localMangaRepository.getOutputDir(manga, task.destination)
			checkNotNull(destination) { applicationContext.getString(R.string.cannot_find_available_storage) }
			ContextCompat.registerReceiver(
				applicationContext,
				pausingReceiver,
				PausingReceiver.createIntentFilter(id),
				ContextCompat.RECEIVER_NOT_EXPORTED,
			)
			var output: LocalMangaOutput? = null
			var isCompleted = false
			try {
				if (manga.isLocal) {
					manga = localMangaRepository.getRemoteManga(manga)
						?: error("Cannot obtain remote manga instance")
				}
				val repo = mangaRepositoryFactory.create(manga.source)
				val mangaDetails = if (manga.chapters.isNullOrEmpty() || manga.description.isNullOrEmpty()) repo.getDetails(manga) else manga
				output = LocalMangaOutput.getOrCreate(
					root = destination,
					manga = mangaDetails,
					format = task.format ?: settings.preferredDownloadFormat,
				)
				val coverUrl = mangaDetails.largeCoverUrl.ifNullOrEmpty { mangaDetails.coverUrl }
				if (!coverUrl.isNullOrEmpty()) {
					// A dead cover link is no reason to lose the chapters.
					runCatchingCancellable {
						val file = downloadFile(coverUrl, destination, repo)
						output.addCover(file, getMediaType(coverUrl, file))
						file.deleteAwait()
					}.onFailure(Throwable::printStackTraceDebug)
				}
				val chapters = getChapters(mangaDetails, task)
				var failedChapters = 0
				var chapterError: Exception? = null
				for ((chapterIndex, chapter) in chapters.withIndex()) {
					checkIsPaused()
					if (chaptersToSkip.remove(chapter.value.id)) {
						publishState(currentState.copy(downloadedChapters = currentState.downloadedChapters + 1))
						continue
					}
					val downloaded = try {
						downloadChapter(output, destination, repo, mangaDetails, chapter, chapterIndex, chapters.size)
					} catch (e: CancellationException) {
						throw e
					} catch (e: Exception) {
						// Like Mihon, only this chapter is lost and the rest of the queue carries on.
						// What would fail every chapter alike pauses in runFailsafe instead.
						e.printStackTraceDebug()
						output.discardChapter(chapter.value)
						failedChapters++
						chapterError = e
						continue
					}
					if (downloaded) {
						publishState(currentState.copy(downloadedChapters = currentState.downloadedChapters + 1))
					}
				}
				// Nothing was saved: fail as a whole rather than leave an empty title behind.
				if (chapterError != null && failedChapters == chapters.size) throw chapterError
				publishState(currentState.copy(isIndeterminate = true, eta = -1L, isStuck = false))
				output.mergeWithExisting()
				output.finish()
				val localManga = LocalMangaParser(output.rootFile).getManga(withDetails = false)
				localStorageChanges.emit(localManga)
				isCompleted = true
				publishState(
					if (chapterError != null) {
						currentState.copy(
							eta = -1L,
							isStuck = false,
							error = chapterError,
							errorMessage = applicationContext.resources.getQuantityStringSafe(
								R.plurals.download_chapters_failed,
								failedChapters,
								failedChapters,
								chapterError.getDisplayMessage(applicationContext.resources),
							),
						)
					} else {
						currentState.copy(localManga = localManga, eta = -1L, isStuck = false)
					},
				)
			} catch (e: Exception) {
				if (e !is CancellationException) {
					publishState(
						currentState.copy(
							error = e,
							errorMessage = e.getDisplayMessage(applicationContext.resources),
						),
					)
				}
				throw e
			} finally {
				withContext(NonCancellable) {
					runCatching { applicationContext.unregisterReceiver(pausingReceiver) }
					// cleanup() may still write to the output (salvaging a partial archive), so it goes first.
					// It can fail on its own now that finalizing reports a failed move instead of silently
					// destroying the download, and that must not skip the closing and sweeping below.
					runCatchingCancellable { output?.cleanup() }.onFailure(Throwable::printStackTraceDebug)
					output?.closeQuietly()
					if (!isCompleted && output != null && output.rootFile.exists()) {
						runCatchingCancellable {
							localStorageChanges.emit(LocalMangaParser(output.rootFile).getManga(withDetails = false))
						}.onFailure(Throwable::printStackTraceDebug)
					}
					// Only this download's own page files: other downloads share the folder and their
					// in-progress archives are .tmp files too, so a blanket sweep broke them mid-write.
					destination.listFiles { f -> f.name.startsWith(tempFilePrefix) && f.name.endsWith(".tmp") }
						?.forEach { it.deleteAwait() }
				}
			}
		}
	}

	private suspend fun downloadChapter(
		output: LocalMangaOutput,
		destination: File,
		repo: MangaRepository,
		manga: Manga,
		chapter: IndexedValue<MangaChapter>,
		chapterIndex: Int,
		chaptersCount: Int,
	): Boolean {
		val pages = runFailsafe {
			repo.getPages(manga, chapter.value)
		}
		if (pages.isNullOrEmpty()) {
			return false
		}
		val pageCounter = AtomicInteger(0)
		val savedPages = AtomicInteger(0)
		channelFlow {
			val semaphore = Semaphore(MAX_PAGES_PARALLELISM)
			for ((pageIndex, page) in pages.withIndex()) {
				checkIsPaused()
				launch {
					semaphore.withPermit {
						runFailsafe {
							val url = repo.getPageUrl(page)
							val file = cache[url]
								?: downloadFile(url, destination, repo, page)
							output.addPage(
								chapter = chapter,
								file = file,
								pageNumber = pageIndex,
								type = getMediaType(url, file),
							)
							if (file.extension == "tmp") {
								file.deleteAwait()
							}
							savedPages.incrementAndGet()
						}
						send(pageIndex)
					}
				}
			}
		}.map {
			DownloadProgress(
				totalChapters = chaptersCount,
				currentChapter = chapterIndex,
				totalPages = pages.size,
				currentPage = pageCounter.getAndIncrement(),
			)
		}.withTicker(2L, TimeUnit.SECONDS).collect { progress ->
			publishState(
				currentState.copy(
					totalChapters = progress.totalChapters,
					currentChapter = progress.currentChapter,
					totalPages = progress.totalPages,
					currentPage = progress.currentPage,
					isIndeterminate = false,
					eta = etaEstimator.getEta(),
					isStuck = etaEstimator.isStuck(),
				),
			)
		}
		if (savedPages.get() == 0) {
			// every page was skipped: don't leave an empty chapter file behind
			output.discardChapter(chapter.value)
			return false
		}
		if (output.flushChapter(chapter.value)) {
			runCatchingCancellable {
				localStorageChanges.emit(LocalMangaParser(output.rootFile).getManga(withDetails = false))
			}.onFailure(Throwable::printStackTraceDebug)
		}
		return true
	}

	private suspend fun <R> runFailsafe(
		block: suspend () -> R,
	): R? {
		checkIsPaused()
		var countDown = MAX_FAILSAFE_ATTEMPTS
		failsafe@ while (true) {
			try {
				return block()
			} catch (e: CancellationException) {
				throw e
			} catch (e: Exception) {
				val retryDelay = if (e is TooManyRequestExceptions) {
					e.getRetryDelay()
				} else {
					DOWNLOAD_ERROR_DELAY
				}
				if (e is CloudFlareProtectedException || countDown <= 0 || retryDelay < 0 || retryDelay > MAX_RETRY_DELAY) {
					// Only wait for the user when every other chapter would hit the same wall: a captcha,
					// a rate limit or no connection.
					val isBlocked = e is CloudFlareException || e is TooManyRequestExceptions ||
						(e is IOException && !networkState.isOnline())
					if (!isBlocked) {
						throw e
					}
					val pausingHandle = PausingHandle.current()
					if (pausingHandle.skipAllErrors()) {
						return null
					}
					publishState(
						currentState.copy(
							isPaused = true,
							error = e,
							errorMessage = e.getDisplayMessage(applicationContext.resources),
							eta = -1L,
							isStuck = false,
						),
					)
					countDown = MAX_FAILSAFE_ATTEMPTS
					pausingHandle.pause()
					try {
						pausingHandle.awaitResumed()
						if (pausingHandle.skipCurrentError()) {
							return null
						}
					} finally {
						publishState(currentState.copy(isPaused = false, error = null, errorMessage = null))
					}
				} else {
					countDown--
					delay(retryDelay)
				}
			}
		}
	}

	private suspend fun checkIsPaused() {
		val pausingHandle = PausingHandle.current()
		if (pausingHandle.isPaused) {
			publishState(currentState.copy(isPaused = true, eta = -1L, isStuck = false))
			try {
				pausingHandle.awaitResumed()
			} finally {
				publishState(currentState.copy(isPaused = false))
			}
		}
	}

	private suspend fun getMediaType(url: String, file: File): MimeType? = runInterruptible(Dispatchers.IO) {
		BitmapDecoderCompat.probeMimeType(file)?.let {
			return@runInterruptible it
		}
		MimeTypes.getMimeTypeFromUrl(url)
	}

	private suspend fun downloadFile(
		url: String,
		destination: File,
		repo: MangaRepository,
		page: MangaPage? = null,
	): File {
		val source = repo.source
		if (url.startsWith("content:", ignoreCase = true) || url.startsWith("file:", ignoreCase = true)) {
			val uri = url.toUri()
			val cr = applicationContext.contentResolver
			val ext = uri.toFileOrNull()?.let {
				MimeTypes.getNormalizedExtension(it.name)
			} ?: cr.getType(uri)?.toMimeTypeOrNull()?.let { MimeTypes.getExtension(it) }
			val file = destination.createTempFile(ext)
			try {
				cr.openSource(uri).use { input ->
					file.sink(append = false).buffer().use {
						it.writeAllCancellable(input)
					}
				}
			} catch (e: Exception) {
				file.delete()
				throw e
			}
			return file
		}
		// The page parallelism above is per-chapter and knows nothing about other running downloads,
		// so the shared per-source slot (and the optional slowdown) is applied here, around the
		// request itself.
		return sourceThrottler.withRequestPermit(source) {
			// Mihon extensions must fetch through their own client. For pages, getImageStream() runs the
			// extension's getImage(): it resolves relative image urls (e.g. MangaDex "/data/..."), runs
			// decryption/unscrambling overrides, and applies per-source headers (Referer, etc.). For
			// covers (page == null), getCoverStream() fetches via the extension's client + headers like
			// Mihon's MangaCoverFetcher — the app's shared client is 403'd by some cover CDNs (e.g.
			// Comick). Both return null for non-extension sources, falling back to a direct request.
			val response = (if (page != null) repo.getImageStream(url, page) else repo.getCoverStream(url))
				?: run {
					val imageHeaders = if (page != null) {
						repo.getImageRequestHeaders(url, page)
					} else {
						repo.getCoverRequestHeaders(url)
					}
					val request = PageLoader.createPageRequest(url, source, imageHeaders)
					imageProxyInterceptor.interceptPageRequest(request, okHttp)
				}
			response
				.ensureSuccess()
				.use { r ->
					var file: File? = null
					try {
						r.body.use { body ->
							file = destination.createTempFile(
								ext = MimeTypes.getExtension(body.contentType()?.toMimeType())
							)
							file.sink(append = false).buffer().use {
								it.writeAllCancellable(body.source())
							}
						}
					} catch (e: Exception) {
						file?.delete()
						throw e
					}
					checkNotNull(file)
				}
		}
	}

	private val tempFilePrefix = "dl-$id-"

	private fun File.createTempFile(ext: String?) = File(
		this,
		buildString {
			append(tempFilePrefix)
			append(UUID.randomUUID().toString())
			if (!ext.isNullOrEmpty()) {
				append('.')
				append(ext)
			}
			append(".tmp")
		},
	)

	private suspend fun publishState(state: DownloadState) {
		val previousState = currentState
		lastPublishedState = state
		if (previousState.isParticularProgress && state.isParticularProgress) {
			etaEstimator.onProgressChanged(state.progress, state.max)
		} else {
			etaEstimator.reset()
			notificationThrottler.reset()
		}
		val notification = notificationFactory.create(state)
		if (state.isFinalState) {
			if (!notificationFactory.isSilent) {
				notificationManager.notify(id.toString(), id.hashCode(), notification)
			}
		} else if (notificationThrottler.throttle()) {
			notificationManager.notify(id.hashCode(), notification)
		} else {
			return
		}
		setProgress(state.toWorkData())
	}

	private suspend fun getDoneChapters(manga: Manga) = runCatchingCancellable {
		localMangaRepository.getDetails(manga).chapters?.ids()
	}.getOrNull().orEmpty()

	private fun getChapters(
		manga: Manga,
		task: DownloadTask,
	): List<IndexedValue<MangaChapter>> {
		val chapters = checkNotNull(manga.chapters) { "Chapters list must not be null" }
		val chaptersIdsSet = task.chaptersIds?.toMutableSet()
		val result = ArrayList<IndexedValue<MangaChapter>>((chaptersIdsSet ?: chapters).size)
		val counters = HashMap<String?, Int>()
		for (chapter in chapters) {
			val index = counters[chapter.branch] ?: 0
			counters[chapter.branch] = index + 1
			if (chaptersIdsSet != null && !chaptersIdsSet.remove(chapter.id)) {
				continue
			}
			result.add(IndexedValue(index, chapter))
		}
		if (chaptersIdsSet != null) {
			check(chaptersIdsSet.isEmpty()) {
				"${chaptersIdsSet.size} of ${task.chaptersIds.size} requested chapters not found in manga"
			}
		}
		check(result.isNotEmpty()) { "Chapters list must not be empty" }
		return result
	}

	@Reusable
	class Scheduler @Inject constructor(
		@ApplicationContext private val context: Context,
		private val mangaDataRepository: MangaDataRepository,
		private val workManager: WorkManager,
	) {

		fun observeWorks(): Flow<List<WorkInfo>> = workManager
			.getWorkInfosByTagFlow(TAG)

		@SuppressLint("RestrictedApi")
		suspend fun getInputData(id: UUID): Data? {
			val spec = workManager.getWorkSpec(id) ?: return null
			return Data.Builder()
				.putAll(spec.input)
				.putLong(DownloadState.DATA_TIMESTAMP, spec.scheduleRequestedAt)
				.build()
		}

		suspend fun getTask(workId: UUID): DownloadTask? {
			return workManager.getWorkInputData(workId)?.let { DownloadTask(it) }
		}

		suspend fun cancel(id: UUID) {
			workManager.cancelWorkById(id).await()
		}

		suspend fun cancelAll() {
			workManager.cancelAllWorkByTag(TAG).await()
		}

		fun pause(id: UUID) = context.sendBroadcast(
			PausingReceiver.getPauseIntent(context, id),
		)

		fun resume(id: UUID) = context.sendBroadcast(
			PausingReceiver.getResumeIntent(context, id),
		)

		fun skip(id: UUID) = context.sendBroadcast(
			PausingReceiver.getSkipIntent(context, id),
		)

		fun skipAll(id: UUID) = context.sendBroadcast(
			PausingReceiver.getSkipAllIntent(context, id),
		)

		suspend fun delete(id: UUID) {
			workManager.deleteWork(id)
		}

		/** Runs a failed download again in its place. Chapters it already saved are skipped. */
		suspend fun retry(id: UUID) {
			val task = getTask(id) ?: return
			workManager.enqueue(
				createRequest(
					DownloadTask(
						mangaId = task.mangaId,
						isPaused = false,
						isSilent = task.isSilent,
						chaptersIds = task.chaptersIds,
						destination = task.destination,
						format = task.format,
						allowMeteredNetwork = task.allowMeteredNetwork,
					),
				),
			).await()
			workManager.deleteWork(id)
		}

		suspend fun delete(ids: Collection<UUID>) {
			val wm = workManager
			ids.forEach { id -> wm.cancelWorkById(id).await() }
			workManager.deleteWorks(ids)
		}

		suspend fun removeCompleted() {
			val finishedWorks = workManager.awaitFinishedWorkInfosByTag(TAG)
			workManager.deleteWorks(finishedWorks.mapToSet { it.id })
		}

		suspend fun updateConstraints(allowMeteredNetwork: Boolean) {
			val constraints = createConstraints(allowMeteredNetwork)
			val works = workManager.awaitWorkInfosByTag(TAG)
			for (work in works) {
				if (work.state.isFinished) {
					continue
				}
				// updateWork replaces the whole spec, so the task data and policies must be carried over
				val inputData = workManager.getWorkInputData(work.id) ?: continue
				val request = OneTimeWorkRequestBuilder<DownloadWorker>()
					.setConstraints(constraints)
					.addTag(TAG)
					.setId(work.id)
					.keepResultsForAtLeast(30, TimeUnit.DAYS)
					.setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
					.setInputData(inputData)
					.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
					.build()
				workManager.awaitUpdateWork(request)
			}
		}

		suspend fun schedule(tasks: Collection<Pair<Manga, DownloadTask>>) {
			if (tasks.isEmpty()) {
				return
			}
			val requests = tasks.map { (manga, task) ->
				mangaDataRepository.storeManga(manga, replaceExisting = true)
				createRequest(task)
			}
			workManager.enqueue(requests).await()
		}

		private fun createRequest(task: DownloadTask) = OneTimeWorkRequestBuilder<DownloadWorker>()
			.setConstraints(createConstraints(task.allowMeteredNetwork))
			.addTag(TAG)
			.keepResultsForAtLeast(30, TimeUnit.DAYS)
			.setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
			.setInputData(task.toData())
			.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
			.build()

		private fun createConstraints(allowMeteredNetwork: Boolean) = Constraints.Builder()
			.setRequiredNetworkType(if (allowMeteredNetwork) NetworkType.CONNECTED else NetworkType.UNMETERED)
			.build()
	}

	private companion object {

		const val MAX_FAILSAFE_ATTEMPTS = 2
		// Mihon's default parallel-page limit is 5. Keeping extension downloads below that makes
		// DropSauce observably slower even after removing the accidental global rate limiter.
		const val MAX_PAGES_PARALLELISM = 5
		const val DOWNLOAD_ERROR_DELAY = 2_000L
		const val MAX_RETRY_DELAY = 7_200_000L // 2 hours
		const val TAG = "download"
	}
}
