package org.koitharu.kotatsu.tracker.work

import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.provider.Settings
import androidx.annotation.CheckResult
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.PendingIntentCompat
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkQuery
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.workDataOf
import dagger.Lazy
import dagger.Reusable
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.CloudFlareException
import org.koitharu.kotatsu.core.exceptions.resolve.CaptchaHandler
import org.koitharu.kotatsu.core.model.ids
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.TriStateOption
import org.koitharu.kotatsu.core.util.ext.awaitUniqueWorkInfoByName
import org.koitharu.kotatsu.core.util.ext.checkNotificationPermission
import org.koitharu.kotatsu.core.util.ext.onEachIndexed
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.trySetForeground
import org.koitharu.kotatsu.download.ui.worker.DownloadTask
import org.koitharu.kotatsu.download.ui.worker.DownloadWorker
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.mihon.MihonSourceMetadataStore
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.settings.work.PeriodicWorkScheduler
import org.koitharu.kotatsu.tracker.domain.CheckNewChaptersUseCase
import org.koitharu.kotatsu.tracker.domain.GetTracksUseCase
import org.koitharu.kotatsu.tracker.domain.model.MangaTracking
import org.koitharu.kotatsu.tracker.domain.model.MangaUpdates
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Provider
import kotlin.math.roundToInt
import androidx.appcompat.R as appcompatR

@HiltWorker
class TrackWorker @AssistedInject constructor(
	@Assisted context: Context,
	@Assisted workerParams: WorkerParameters,
	private val captchaHandler: CaptchaHandler,
	private val notificationHelper: TrackerNotificationHelper,
	private val settings: AppSettings,
	private val getTracksUseCase: GetTracksUseCase,
	private val checkNewChaptersUseCase: CheckNewChaptersUseCase,
	private val workManager: WorkManager,
	private val favouritesRepository: FavouritesRepository,
	private val downloadSchedulerLazy: Lazy<DownloadWorker.Scheduler>,
) : CoroutineWorker(context, workerParams) {

	private val notificationManager by lazy { NotificationManagerCompat.from(applicationContext) }
	private val contentIntent by lazy {
		PendingIntentCompat.getActivity(
			applicationContext,
			0,
			AppRouter.trackerSettingsIntent(applicationContext),
			0,
			false,
		)
	}
	private val cancelIntent by lazy {
		workManager.createCancelPendingIntent(id)
	}
	private val settingsActionIntent by lazy {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
			PendingIntentCompat.getActivity(
				applicationContext,
				SETTINGS_ACTION_CODE,
				Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
					.putExtra(Settings.EXTRA_APP_PACKAGE, applicationContext.packageName)
					.putExtra(Settings.EXTRA_CHANNEL_ID, WORKER_CHANNEL_ID),
				0,
				false,
			)
		} else {
			null
		}
	}

	override suspend fun doWork(): Result {
		notificationHelper.updateChannels()
		trySetForeground()
		return try {
			doWorkImpl()
		} catch (e: CancellationException) {
			throw e
		} catch (e: Throwable) {
			e.printStackTraceDebug()
			Result.failure()
		} finally {
			withContext(NonCancellable) {
				notificationManager.cancel(WORKER_NOTIFICATION_ID)
			}
		}
	}

	private suspend fun doWorkImpl(): Result {
		val categoryId = inputData.getLong(DATA_CATEGORY_ID, NO_CATEGORY_ID)
		migrateLegacyDownloadStrategy()
		val tracks = if (categoryId != NO_CATEGORY_ID) {
			getTracksUseCase.forCategory(categoryId)
		} else {
			if (!settings.isTrackerEnabled) {
				return Result.success()
			}
			// Like Mihon, every run checks every title, so the chosen interval is how often notifications can come.
			// If a run is cut short, the next one starts with the titles checked longest ago.
			getTracksUseCase(Int.MAX_VALUE)
		}.let { all ->
			// Also like Mihon, without the ones already checked whose extension says they never change
			val metadata = MihonSourceMetadataStore(applicationContext)
			all.filterNot { !it.isEmpty() && metadata.isFetchedOnce(it.manga) }
		}
		if (tracks.isEmpty()) {
			return Result.success()
		}

		checkUpdatesAsync(tracks)
		return Result.success()
	}

	@CheckResult
	private suspend fun checkUpdatesAsync(tracks: List<MangaTracking>) {
		val semaphore = Semaphore(MAX_PARALLELISM)
		var hasAlerted = false
		var failedChecks = 0
		var isCancelled = false

		try {
			channelFlow {
				// Match Mihon's library updater: different sources may run concurrently, but titles
				// from the same extension are checked sequentially. Several extensions keep mutable
				// request state and sites commonly rate-limit concurrent requests from one source.
				for (sourceTracks in tracks.groupBy { it.manga.source.name }.values) {
					launch {
						semaphore.withPermit {
							for (track in sourceTracks) {
								send(
									runCatchingCancellable {
										checkNewChaptersUseCase.invoke(track)
									}.getOrElse { error ->
										MangaUpdates.Failure(
											manga = track.manga,
											error = error,
										)
									},
								)
							}
						}
					}
				}
			}.onEachIndexed { index, it ->
				setProgress(workDataOf(DATA_PROGRESS to index + 1, DATA_MAX to tracks.size))
				if (applicationContext.checkNotificationPermission(WORKER_CHANNEL_ID)) {
					notificationManager.notify(
						WORKER_NOTIFICATION_ID,
						createWorkerNotification(tracks.size, index + 1)
					)
				}

				when (it) {
					is MangaUpdates.Failure -> {
						failedChecks++
						val e = it.error
						if (e is CloudFlareException) {
							captchaHandler.handle(e, tryAutoResolve = false)
						}
					}

					is MangaUpdates.Success -> {
						processDownload(it)

						// Shown right away, grouped with the others; only the check's first one rings
						if (it.isValid && it.isNotEmpty() &&
							notificationHelper.showNewChaptersNotification(it, alert = !hasAlerted)
						) {
							hasAlerted = true
						}
					}
				}
			}.collect()

		} catch (e: CancellationException) {
			isCancelled = true
			e.printStackTraceDebug()
		} finally {
			withContext(NonCancellable) {
				if (!isCancelled && failedChecks > 0 &&
					applicationContext.checkNotificationPermission(TrackerNotificationHelper.CHANNEL_ID)) {
					notificationHelper.createFailedChecksNotification(failedChecks)?.let { notification ->
						notificationManager.notify(
							TrackerNotificationHelper.TAG_FAILED_CHECKS,
							TrackerNotificationHelper.FAILED_CHECKS_NOTIFICATION_ID,
							notification,
						)
					}
				}
			}
		}
	}

	override suspend fun getForegroundInfo(): ForegroundInfo {
		val channel = NotificationChannelCompat.Builder(
			WORKER_CHANNEL_ID,
			NotificationManagerCompat.IMPORTANCE_LOW,
		)
			.setName(applicationContext.getString(R.string.check_for_new_chapters))
			.setShowBadge(false)
			.setVibrationEnabled(false)
			.setSound(null, null)
			.setLightsEnabled(false)
			.build()
		notificationManager.createNotificationChannel(channel)

		val notification = createWorkerNotification(0, 0)
		return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
			ForegroundInfo(WORKER_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
		} else {
			ForegroundInfo(WORKER_NOTIFICATION_ID, notification)
		}
	}

	private fun createWorkerNotification(max: Int, progress: Int) = NotificationCompat.Builder(
		applicationContext,
		WORKER_CHANNEL_ID,
	).apply {
		setContentTitle(applicationContext.getString(R.string.check_for_new_chapters))
		setPriority(NotificationCompat.PRIORITY_MIN)
		setCategory(NotificationCompat.CATEGORY_SERVICE)
		setDefaults(0)
		setOngoing(false)
		setOnlyAlertOnce(true)
		setSilent(true)
		setContentIntent(contentIntent)
		addAction(
			appcompatR.drawable.abc_ic_clear_material,
			applicationContext.getString(android.R.string.cancel),
			cancelIntent,
		)
		setProgress(max, progress, max == 0)
		setSmallIcon(R.drawable.general_notification)
		setForegroundServiceBehavior(
			if (TAG_ONESHOT in tags) {
				NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE
			} else {
				NotificationCompat.FOREGROUND_SERVICE_DEFERRED
			},
		)
		settingsActionIntent?.let { actionIntent ->
			addAction(
				R.drawable.ic_settings,
				applicationContext.getString(R.string.notifications_settings),
				actionIntent,
			)
		}
	}.build()

	private suspend fun processDownload(mangaUpdates: MangaUpdates.Success) {
		if (!mangaUpdates.isValid || mangaUpdates.newChapters.isEmpty()) {
			return
		}
		if (!favouritesRepository.isNewChaptersDownloadEnabled(mangaUpdates.manga.id)) {
			return
		}
		val task = DownloadTask(
			mangaId = mangaUpdates.manga.id,
			isPaused = false,
			isSilent = false,
			chaptersIds = mangaUpdates.newChapters.ids().toLongArray(),
			destination = null,
			format = null,
			allowMeteredNetwork = settings.allowDownloadOnMeteredNetwork != TriStateOption.DISABLED,
		)
		downloadSchedulerLazy.get().schedule(setOf(mangaUpdates.manga to task))
	}

	private suspend fun migrateLegacyDownloadStrategy() {
		if (settings.consumeLegacyTrackerDownloadStrategy()) {
			favouritesRepository.enableNewChaptersDownloadForTrackedCategories()
		}
	}

	@Reusable
	class Scheduler @Inject constructor(
		private val workManagerProvider: Provider<WorkManager>,
		private val settings: AppSettings,
	) : PeriodicWorkScheduler {

		override suspend fun schedule() {
			val frequency = settings.trackerFrequencyFactor
			if (frequency <= 0f) {
				return unschedule()
			}
			val constraints = createConstraints()
			val interval = (18f / frequency).roundToInt().coerceAtLeast(2)
			val request = PeriodicWorkRequestBuilder<TrackWorker>(interval.toLong(), TimeUnit.HOURS)
				.setConstraints(constraints)
				.addTag(TAG)
				.setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.MINUTES)
				.build()
			workManagerProvider.get()
				.enqueueUniquePeriodicWork(TAG, ExistingPeriodicWorkPolicy.UPDATE, request)
				.await()
		}

		override suspend fun unschedule() {
			workManagerProvider.get()
				.cancelUniqueWork(TAG)
				.await()
		}

		override suspend fun isScheduled(): Boolean {
			return workManagerProvider.get()
				.awaitUniqueWorkInfoByName(TAG)
				.any { !it.state.isFinished }
		}

		fun startNow() {
			enqueueOneShot(workData = null)
		}

		fun startForCategory(categoryId: Long) {
			enqueueOneShot(workData = workDataOf(DATA_CATEGORY_ID to categoryId))
		}

		suspend fun isOneShotRunning(): Boolean {
			return workManagerProvider.get()
				.awaitUniqueWorkInfoByName(TAG_ONESHOT)
				.any { !it.state.isFinished }
		}

		private fun enqueueOneShot(workData: androidx.work.Data?) {
			val constraints = Constraints.Builder()
				.setRequiredNetworkType(NetworkType.CONNECTED)
				.build()
			val request = OneTimeWorkRequestBuilder<TrackWorker>()
				.setConstraints(constraints)
				.addTag(TAG_ONESHOT)
				.apply {
					if (workData != null) {
						setInputData(workData)
					}
				}
				.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
				.build()
			// Unique + KEEP so a double tap (or swipe-refresh + menu) cannot run two full checks at once
			workManagerProvider.get().enqueueUniqueWork(TAG_ONESHOT, ExistingWorkPolicy.KEEP, request)
		}

		suspend fun stopNow() {
			val workManager = workManagerProvider.get()
			workManager.cancelAllWorkByTag(TAG_ONESHOT).await()
			// The "stop" menu action is also shown while a background periodic pass is running.
			// WorkManager cannot stop a single iteration, so cancel the periodic chain and
			// re-schedule it to keep future automatic checks alive.
			if (workManager.awaitUniqueWorkInfoByName(TAG).any { it.state == WorkInfo.State.RUNNING }) {
				workManager.cancelUniqueWork(TAG).await()
				schedule()
			}
		}

		fun observeWorkState(): Flow<TrackerWorkState> {
			val query = WorkQuery.Builder.fromTags(listOf(TAG, TAG_ONESHOT)).build()
			return workManagerProvider.get().getWorkInfosFlow(query)
				.map { works ->
					val active = works.firstOrNull { x -> x.state == WorkInfo.State.RUNNING }
						?: works.firstOrNull { x -> isTrackerWorkActive(x.state, x.tags) }
					if (active == null) {
						TrackerWorkState.IDLE
					} else {
						TrackerWorkState(
							isRunning = true,
							progress = active.progress.getInt(DATA_PROGRESS, 0),
							max = active.progress.getInt(DATA_MAX, 0),
						)
					}
				}
		}

		private fun createConstraints() = Constraints.Builder()
			.setRequiredNetworkType(if (settings.isTrackerWifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
			.build()
	}

	private companion object {

		const val WORKER_CHANNEL_ID = "track_worker"
		const val WORKER_NOTIFICATION_ID = 35
		const val TAG = "tracking"
		const val TAG_ONESHOT = TAG_ONESHOT_VALUE
		const val MAX_PARALLELISM = 6
		const val SETTINGS_ACTION_CODE = 5
		const val DATA_PROGRESS = "progress"
		const val DATA_MAX = "max"
		const val DATA_CATEGORY_ID = "category_id"
		const val NO_CATEGORY_ID = -1L
	}
}

data class TrackerWorkState(
	val isRunning: Boolean,
	val progress: Int,
	val max: Int,
) {
	companion object {
		val IDLE = TrackerWorkState(isRunning = false, progress = 0, max = 0)
	}
}

internal fun isTrackerWorkActive(state: WorkInfo.State, tags: Set<String>): Boolean {
	return state == WorkInfo.State.RUNNING ||
		(TAG_ONESHOT_VALUE in tags && !state.isFinished)
}

private const val TAG_ONESHOT_VALUE = "tracking_oneshot"
