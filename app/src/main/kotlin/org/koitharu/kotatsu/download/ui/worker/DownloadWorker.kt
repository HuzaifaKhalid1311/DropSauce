package org.koitharu.kotatsu.download.ui.worker

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.Reusable
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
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
import org.koitharu.kotatsu.core.parser.FreshMangaDetailsRepository
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.MimeTypes
import org.koitharu.kotatsu.core.util.Throttler
import org.koitharu.kotatsu.core.util.ext.MimeType
import org.koitharu.kotatsu.core.util.ext.awaitFinishedWorkInfosByTag
import org.koitharu.kotatsu.core.util.ext.deleteAwait
import org.koitharu.kotatsu.core.util.ext.deleteWorks
import org.koitharu.kotatsu.core.util.ext.ensureSuccess
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.getQuantityStringSafe
import org.koitharu.kotatsu.core.util.ext.getWorkInputData
import org.koitharu.kotatsu.core.util.ext.getWorkSpecs
import org.koitharu.kotatsu.core.util.ext.openSource
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.toFileOrNull
import org.koitharu.kotatsu.core.util.ext.toMimeType
import org.koitharu.kotatsu.core.util.ext.toMimeTypeOrNull
import org.koitharu.kotatsu.core.util.ext.trySetForeground
import org.koitharu.kotatsu.core.util.ext.withTicker
import org.koitharu.kotatsu.core.util.ext.writeAllCancellable
import org.koitharu.kotatsu.core.util.progress.RealtimeEtaEstimator
import org.koitharu.kotatsu.core.work.dataSyncForegroundInfo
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
import java.time.Instant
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
	private val queueManager: DownloadQueueManager,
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
	private val stateMutex = Mutex()
	private val parkedPauseCount = AtomicInteger(0)

	override suspend fun doWork(): Result {
		val pausingHandle = PausingHandle()
		if (task.isPaused) {
			pausingHandle.pause()
		}
		var pausingReceiver: PausingReceiver? = null
		return try {
			if (queueManager.requeueIfYielded(id)) return Result.failure()
			trySetForeground() // Android 12+ refuses this in the background; the download still runs without it
			val manga = mangaDataRepository.findMangaById(task.mangaId, withChapters = true) ?: return Result.failure()
			pausingReceiver = PausingReceiver(id, pausingHandle).also { receiver ->
				ContextCompat.registerReceiver(
					applicationContext,
					receiver,
					PausingReceiver.createIntentFilter(id),
					ContextCompat.RECEIVER_NOT_EXPORTED,
				)
			}
			publishState(
				DownloadState(
					manga = manga,
					isIndeterminate = true,
					isPaused = pausingHandle.isPaused,
				).also { lastPublishedState = it },
			)
			val downloadedIds = getDoneChapters(manga)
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
			val state = lastPublishedState
			if (state != null) {
				withContext(NonCancellable) {
					val notification = notificationFactory.create(state.copy(isStopped = true))
					notificationManager.notify(id.hashCode(), notification)
				}
				Result.failure(
					state.copy(eta = -1L, isStuck = false).toWorkData(),
				)
			} else {
				Result.failure()
			}
		} catch (e: Exception) {
			e.printStackTraceDebug()
			val state = lastPublishedState
			if (state != null) {
				Result.failure(
					state.copy(
						error = e,
						errorMessage = e.getDisplayMessage(applicationContext.resources),
						eta = -1L,
						isStuck = false,
					).toWorkData(),
				)
			} else {
				Result.failure()
			}
		} finally {
			notificationManager.cancel(id.hashCode())
			withContext(NonCancellable) {
				pausingReceiver?.let { runCatching { applicationContext.unregisterReceiver(it) } }
				// Stopped by the system (e.g. connection lost) means it will run again, so its slot stays taken.
				// Without a slot (paused, captcha, waiting to resume) it goes back to the queue instead.
				if (isStopped) {
					val pausedBeforePark = pausingHandle.isPaused && lastPublishedState?.let {
						it.error == null && !it.isOfflineError
					} != false
					runCatchingCancellable { queueManager.requeueIfYielded(id, forcePausedByUser = pausedBeforePark) }
						.onFailure(Throwable::printStackTraceDebug)
				}
				dispatchQueue(finishedId = id.takeUnless { isStopped })
			}
		}
	}

	private suspend fun dispatchQueue(finishedId: UUID? = null) {
		runCatchingCancellable { queueManager.dispatch(excludingWorkId = finishedId) }
			.onFailure(Throwable::printStackTraceDebug)
	}

	override suspend fun getForegroundInfo() =
		dataSyncForegroundInfo(id.hashCode(), notificationFactory.create(lastPublishedState))

	private suspend fun downloadMangaImpl(
		subject: Manga,
		task: DownloadTask,
		excludedIds: Set<Long>,
	) {
		var manga = subject
		val chaptersToSkip = excludedIds.toMutableSet()
		val pausingHandle = PausingHandle.current()
		mangaLock.withLock(manga) {
			val destination = localMangaRepository.getOutputDir(manga, task.destination)
			checkNotNull(destination) { applicationContext.getString(R.string.cannot_find_available_storage) }
			var output: LocalMangaOutput? = null
			var isCompleted = false
			try {
				coroutineScope {
					val pauseWatcher = launch {
						pausingHandle.observePaused().collect {
							if (pausingHandle.isPaused) {
								updateState(force = true) { state ->
									if (state.isFinalState || state.isPaused || !pausingHandle.isPaused) {
										state
									} else {
										state.copy(isPaused = true, isQueued = false, eta = -1L, isStuck = false)
									}
								}
							} else if (parkedPauseCount.get() == 0) {
								// Resumed before in-flight work parked: restore active state immediately.
								updateState(force = true) { state ->
									if (state.isFinalState || !state.isPaused || state.error != null || pausingHandle.isPaused) {
										state
									} else {
										state.copy(isPaused = false, isQueued = false)
									}
								}
							}
						}
					}
					try {
						checkIsPaused()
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
						var savedChapters = 0
						var chapterError: Exception? = null
						for ((chapterIndex, chapter) in chapters.withIndex()) {
							checkIsPaused()
							if (chaptersToSkip.remove(chapter.value.id)) {
								updateState { it.copy(downloadedChapters = it.downloadedChapters + 1) }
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
								savedChapters++
								updateState { it.copy(downloadedChapters = it.downloadedChapters + 1) }
							}
						}
						// Nothing was saved: fail as a whole rather than leave an empty title behind.
						if (chapterError != null && failedChapters == chapters.size) throw chapterError
						val localManga = if (savedChapters > 0) {
							updateState { it.copy(isIndeterminate = true, eta = -1L, isStuck = false) }
							output.mergeWithExisting()
							output.finish()
							LocalMangaParser(output.rootFile).getManga(withDetails = false).also {
								localStorageChanges.emit(it)
							}
						} else {
							null
						}
						isCompleted = savedChapters > 0
						updateState(force = true) { state ->
							if (chapterError != null) {
								state.copy(
									isPaused = false,
									isQueued = false,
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
								state.copy(
									localManga = localManga,
									isPaused = false,
									isQueued = false,
									eta = -1L,
									isStuck = false,
								)
							}
						}
					} finally {
						pauseWatcher.cancel()
					}
				}
			} catch (e: Exception) {
				if (e !is CancellationException) {
					updateState(force = true) {
						it.copy(
							isPaused = false,
							isQueued = false,
							error = e,
							errorMessage = e.getDisplayMessage(applicationContext.resources),
						)
					}
				}
				throw e
			} finally {
				withContext(NonCancellable) {
					// cleanup() may still write to the output (salvaging a partial archive), so it goes first.
					// It can fail on its own now that finalizing reports a failed move instead of silently
					// destroying the download, and that must not skip the closing and sweeping below.
					val finalOutput = output
					runCatchingCancellable { finalOutput?.cleanup() }.onFailure(Throwable::printStackTraceDebug)
					finalOutput?.closeQuietly()
					if (!isCompleted && finalOutput != null && finalOutput.rootFile.exists()) {
						runCatchingCancellable {
							val parser = LocalMangaParser(finalOutput.rootFile)
							if (parser.hasChapters()) {
								localStorageChanges.emit(parser.getManga(withDetails = false))
							}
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
			if (repo is FreshMangaDetailsRepository) {
				repo.getFreshPages(manga, chapter.value)
			} else {
				repo.getPages(manga, chapter.value)
			}
		}
		if (pages.isNullOrEmpty()) {
			return false
		}
		val pausingHandle = PausingHandle.current()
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
			updateState { state ->
				val isPaused = pausingHandle.isPaused ||
					(state.isPaused && (state.error != null || parkedPauseCount.get() > 0))
				if (isPaused && state.currentChapter == progress.currentChapter && state.currentPage == progress.currentPage) {
					state
				} else {
					state.copy(
						totalChapters = progress.totalChapters,
						currentChapter = progress.currentChapter,
						totalPages = progress.totalPages,
						currentPage = progress.currentPage,
						isIndeterminate = false,
						isPaused = isPaused,
						eta = if (isPaused) -1L else etaEstimator.getEta(),
						isStuck = if (isPaused) false else etaEstimator.isStuck(),
					)
				}
			}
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
				val retryDelay = getRetryDelay(e, countDown)
				if (retryDelay == null) {
					if (!isBlockedForAll(e, networkState.isOnline())) {
						throw e
					}
					val pausingHandle = PausingHandle.current()
					if (pausingHandle.skipAllErrors()) {
						return null
					}
					val isOffline = e !is CloudFlareException && e !is TooManyRequestExceptions && !networkState.isOnline()
					val pausedErrorState = { state: DownloadState ->
						state.copy(
							isPaused = true,
							isQueued = false,
							isOfflineError = isOffline,
							error = e,
							errorMessage = e.getDisplayMessage(applicationContext.resources),
							eta = -1L,
							isStuck = false,
						)
					}
					updateState(force = true, transform = pausedErrorState)
					countDown = MAX_FAILSAFE_ATTEMPTS
					pausingHandle.pause()
					var resumed = false
					parkedPauseCount.incrementAndGet()
					try {
						runCatchingCancellable { queueManager.onWorkPaused(id, isByUser = false, freesSlot = !isOffline) }
							.onFailure(Throwable::printStackTraceDebug)
						awaitResumeWithSlot(pausingHandle, pausedErrorState)
						resumed = true
						if (pausingHandle.skipCurrentError()) {
							return null
						}
					} finally {
						parkedPauseCount.decrementAndGet()
						if (resumed) {
							updateState(force = true) {
								it.copy(
									isPaused = false,
									isQueued = false,
									isOfflineError = false,
									error = null,
									errorMessage = null,
								)
							}
						}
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
			val pausedState = { state: DownloadState ->
				state.copy(isPaused = true, isQueued = false, eta = -1L, isStuck = false)
			}
			updateState(force = true, transform = pausedState)
			var resumed = false
			parkedPauseCount.incrementAndGet()
			try {
				// A page that failed on a captcha or lost connection pauses the other pages too
				val state = currentState
				runCatchingCancellable {
					queueManager.onWorkPaused(id, isByUser = state.error == null, freesSlot = !state.isOfflineError)
				}.onFailure(Throwable::printStackTraceDebug)
				awaitResumeWithSlot(pausingHandle, pausedState)
				resumed = true
			} finally {
				parkedPauseCount.decrementAndGet()
				if (resumed) {
					updateState(force = true) { it.copy(isPaused = false, isQueued = false) }
				}
			}
		}
	}

	private suspend fun awaitResumeWithSlot(
		pausingHandle: PausingHandle,
		pausedState: (DownloadState) -> DownloadState,
	) {
		val sourceName = currentState.manga.source.name
		while (true) {
			pausingHandle.awaitResumed()
			val granted = coroutineScope {
				val pauseWatcher = launch {
					pausingHandle.awaitPaused()
					queueManager.cancelResumeWait(id)
				}
				try {
					queueManager.awaitResumeSlot(id, sourceName) {
						updateState(force = true) {
							it.copy(
								isPaused = false,
								isQueued = true,
								isOfflineError = false,
								error = null,
								errorMessage = null,
								eta = -1L,
								isStuck = false,
							)
						}
					}
				} finally {
					pauseWatcher.cancel()
				}
			}
			if (granted && !pausingHandle.isPaused) {
				return
			}
			if (!pausingHandle.isPaused) {
				pausingHandle.pause()
			}
			val rePaused = updateState(force = true, transform = pausedState)
			runCatchingCancellable { queueManager.onWorkPaused(id, isByUser = true, freesSlot = !rePaused.isOfflineError) }
				.onFailure(Throwable::printStackTraceDebug)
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

	private suspend fun updateState(
		force: Boolean = false,
		transform: (DownloadState) -> DownloadState,
	): DownloadState = stateMutex.withLock {
		val previousState = currentState
		val nextState = transform(previousState)
		if (nextState == previousState) {
			return@withLock nextState
		}
		publishStateLocked(previousState, nextState, force)
		nextState
	}

	private suspend fun publishState(state: DownloadState) = stateMutex.withLock {
		publishStateLocked(currentState, state, force = true)
	}

	private suspend fun publishStateLocked(
		previousState: DownloadState,
		state: DownloadState,
		force: Boolean,
	) {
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
		} else if (force || notificationThrottler.throttle()) {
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
		private val workManager: WorkManager,
		private val queueManager: DownloadQueueManager,
	) {

		fun observeWorks(): Flow<List<WorkInfo>> = workManager
			.getWorkInfosByTagFlow(TAG)

		fun observeQueued(): Flow<List<QueuedDownload>> = queueManager.observeQueued()

		suspend fun dispatchQueue() {
			queueManager.dispatch()
		}

		class WorkData(val data: Data, val timestamp: Instant = DownloadState.getTimestamp(data))

		@SuppressLint("RestrictedApi")
		suspend fun getInputData(ids: Collection<UUID>): Map<UUID, WorkData> {
			return workManager.getWorkSpecs(ids).mapValues { (_, spec) ->
				// The chapter IDs can already fill WorkManager's 10 KB limit.
				val timestamp = spec.scheduleRequestedAt.takeIf { it > 0L } ?: spec.lastEnqueueTime.coerceAtLeast(0L)
				WorkData(spec.input, Instant.ofEpochMilli(timestamp))
			}
		}

		suspend fun getTask(workId: UUID): DownloadTask? {
			return queueManager.getQueuedTask(workId)
				?: workManager.getWorkInputData(workId)?.let { DownloadTask(it) }
		}

		suspend fun cancel(id: UUID) {
			queueManager.cancel(id)
		}

		suspend fun cancelAll() {
			queueManager.cancelAll()
		}

		fun pause(id: UUID) = context.sendBroadcast(
			PausingReceiver.getPauseIntent(context, id),
		)

		/** Also holds back the ones still waiting in the queue, so they don't take the freed slots. */
		suspend fun pause(ids: Set<UUID>) {
			queueManager.setPaused(ids, true) {
				ids.forEach { pause(it) }
			}
		}

		suspend fun resume(ids: Set<UUID>) {
			queueManager.setPaused(ids, false) { // inside lock so grants and broadcasts stay ordered
				ids.forEach { context.sendBroadcast(PausingReceiver.getResumeIntent(context, it)) }
			}
		}

		fun skip(id: UUID) = context.sendBroadcast(
			PausingReceiver.getSkipIntent(context, id),
		)

		fun skipAll(id: UUID) = context.sendBroadcast(
			PausingReceiver.getSkipAllIntent(context, id),
		)

		/** Runs a failed download again in its place. Chapters it already saved are skipped. */
		suspend fun retry(id: UUID) {
			queueManager.retry(id)
		}

		suspend fun delete(ids: Collection<UUID>) {
			queueManager.delete(ids)
		}

		suspend fun removeCompleted() {
			val finishedWorks = workManager.awaitFinishedWorkInfosByTag(TAG)
			workManager.deleteWorks(finishedWorks.mapToSet { it.id })
		}

		suspend fun updateConstraints(allowMeteredNetwork: Boolean) {
			queueManager.updateConstraints(allowMeteredNetwork)
		}

		suspend fun schedule(tasks: Collection<Pair<Manga, DownloadTask>>) {
			queueManager.enqueue(tasks)
		}
	}

	companion object {

		private const val MAX_FAILSAFE_ATTEMPTS = 2
		// Mihon's default parallel-page limit is 5. Keeping extension downloads below that makes
		// DropSauce observably slower even after removing the accidental global rate limiter.
		private const val MAX_PAGES_PARALLELISM = 5
		private const val DOWNLOAD_ERROR_DELAY = 2_000L
		private const val MAX_RETRY_DELAY = 7_200_000L // 2 hours
		internal const val TAG = "download"

		/** How long to wait before trying again, or null when that is no use. */
		internal fun getRetryDelay(e: Exception, attemptsLeft: Int): Long? {
			val delay = if (e is TooManyRequestExceptions) e.getRetryDelay() else DOWNLOAD_ERROR_DELAY
			return delay.takeIf { e !is CloudFlareProtectedException && attemptsLeft > 0 && it in 0..MAX_RETRY_DELAY }
		}

		/**
		 * Only wait for the user when every other chapter would hit the same wall: a captcha,
		 * a rate limit or no connection.
		 */
		internal fun isBlockedForAll(e: Exception, isOnline: Boolean) =
			e is CloudFlareException || e is TooManyRequestExceptions || (e is IOException && !isOnline)
	}
}
