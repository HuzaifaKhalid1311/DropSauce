package org.koitharu.kotatsu.local.ui

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.work.workerForegroundInfo
import org.koitharu.kotatsu.local.data.LocalMangaRepository
import org.koitharu.kotatsu.local.domain.DeleteReadChaptersUseCase
import java.util.concurrent.TimeUnit

@HiltWorker
class LocalStorageCleanupWorker @AssistedInject constructor(
	@Assisted appContext: Context,
	@Assisted params: WorkerParameters,
	private val settings: AppSettings,
	private val localMangaRepository: LocalMangaRepository,
	private val dataRepository: MangaDataRepository,
	private val deleteReadChaptersUseCase: DeleteReadChaptersUseCase,
) : CoroutineWorker(appContext, params) {

	override suspend fun doWork(): Result {
		if (settings.isAutoLocalChaptersCleanupEnabled) {
			deleteReadChaptersUseCase.invoke()
		}
		return if (localMangaRepository.cleanup()) {
			dataRepository.cleanupLocalManga()
			Result.success()
		} else {
			Result.retry()
		}
	}

	override suspend fun getForegroundInfo(): ForegroundInfo = applicationContext.workerForegroundInfo(
		channelId = WORKER_CHANNEL_ID,
		notificationId = WORKER_NOTIFICATION_ID,
		title = applicationContext.getString(R.string.local_storage_cleanup),
		contentIntent = AppRouter.suggestionsSettingsIntent(applicationContext),
		settingsRequestCode = SETTINGS_ACTION_CODE,
	)

	companion object {

		private const val TAG = "cleanup"
		private const val WORKER_CHANNEL_ID = "storage_cleanup"
		private const val WORKER_NOTIFICATION_ID = 32
		private const val SETTINGS_ACTION_CODE = 6

		suspend fun enqueue(context: Context) {
			val request = OneTimeWorkRequestBuilder<LocalStorageCleanupWorker>()
				.addTag(TAG)
				.setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.MINUTES)
				.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
				.build()
			WorkManager.getInstance(context).enqueueUniqueWork(TAG, ExistingWorkPolicy.KEEP, request).await()
		}
	}
}
