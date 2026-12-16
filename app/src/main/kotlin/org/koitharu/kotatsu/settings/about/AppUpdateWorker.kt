package org.koitharu.kotatsu.settings.about

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.PendingIntentCompat
import androidx.hilt.work.HiltWorker
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import dagger.Reusable
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.buffer
import okio.sink
import org.koitharu.kotatsu.BuildConfig
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.github.AppUpdateRepository
import org.koitharu.kotatsu.core.github.AppVersion
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.network.BaseHttpClient
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.activityManager
import org.koitharu.kotatsu.core.util.ext.awaitUniqueWorkInfoByName
import org.koitharu.kotatsu.core.util.ext.checkNotificationPermission
import org.koitharu.kotatsu.core.util.ext.ensureSuccess
import org.koitharu.kotatsu.core.util.ext.writeAllCancellable
import org.koitharu.kotatsu.extensions.install.SessionInstaller
import org.koitharu.kotatsu.extensions.install.ShizukuExtensionInstaller.InstallResult
import org.koitharu.kotatsu.parsers.util.await
import org.koitharu.kotatsu.settings.work.PeriodicWorkScheduler
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Provider

/**
 * Downloads a new version of the app over Wi-Fi and installs it once the app isn't in use. Where Android
 * doesn't allow that without a prompt, it shows one notification per version instead.
 * Never scheduled in the F-Droid version, which only F-Droid may update.
 */
@HiltWorker
class AppUpdateWorker @AssistedInject constructor(
	@Assisted appContext: Context,
	@Assisted params: WorkerParameters,
	private val repository: AppUpdateRepository,
	private val settings: AppSettings,
	private val installer: SessionInstaller,
	private val scheduler: Scheduler,
	@BaseHttpClient private val httpClient: OkHttpClient,
) : CoroutineWorker(appContext, params) {

	override suspend fun doWork(): Result = mutex.withLock {
		withContext(Dispatchers.IO) {
			val directory = File(applicationContext.cacheDir, "app_update")
			val version = repository.fetchUpdate()
			if (version == null) {
				directory.deleteRecursively()
				return@withContext Result.success()
			}
			if (version.name == settings.promptedUpdateVersion) {
				return@withContext Result.success()
			}
			if (!scheduler.isInstalledSilently(version)) {
				prompt(version)
				return@withContext Result.success()
			}
			val apk = File(directory, "${version.id}.apk")
			if (apk.length() != version.apkSize) {
				directory.deleteRecursively()
				directory.mkdirs()
				try {
					download(version.apkUrl, apk)
				} catch (_: IOException) {
					return@withContext Result.retry()
				}
			}
			if (isAppInUse()) {
				return@withContext Result.retry()
			}
			// On success Android ends this process, so whatever comes back is a failure.
			if (installer.install(apk, applicationContext.packageName, canPrompt = false) !is InstallResult.Success) {
				directory.deleteRecursively()
				prompt(version)
			}
			Result.success()
		}
	}

	private suspend fun download(url: String, destination: File) {
		httpClient.newCall(Request.Builder().url(url).build()).await().ensureSuccess().use { response ->
			destination.sink().buffer().use { it.writeAllCancellable(response.body.source()) }
		}
	}

	/** Installing closes the app, so it waits for an open screen, a download, read aloud, a backup and so on. */
	private fun isAppInUse(): Boolean {
		@Suppress("DEPRECATION") // still returns the app's own services, which is all that's needed
		val services = applicationContext.activityManager?.getRunningServices(Int.MAX_VALUE).orEmpty()
		return services.any { it.foreground } ||
			ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
	}

	private fun prompt(version: AppVersion) {
		settings.promptedUpdateVersion = version.name
		if (!applicationContext.checkNotificationPermission(CHANNEL_ID)) {
			return
		}
		val notificationManager = NotificationManagerCompat.from(applicationContext)
		val title = applicationContext.getString(R.string.app_update_available)
		notificationManager.createNotificationChannel(
			NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
				.setName(title)
				.build(),
		)
		val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
			.setSmallIcon(R.drawable.general_notification)
			.setContentTitle(title)
			.setContentText(applicationContext.getString(R.string.new_version_s, version.name))
			.setAutoCancel(true)
			.setContentIntent(
				PendingIntentCompat.getActivity(
					applicationContext,
					0,
					Intent(applicationContext, AppUpdateActivity::class.java)
						.putExtra(AppRouter.KEY_AUTO_DOWNLOAD, true),
					PendingIntent.FLAG_UPDATE_CURRENT,
					false,
				),
			)
			.build()
		notificationManager.notify(CHANNEL_ID, NOTIFICATION_ID, notification)
	}

	@Reusable
	class Scheduler @Inject constructor(
		@ApplicationContext private val context: Context,
		private val workManagerProvider: Provider<WorkManager>,
		private val settings: AppSettings,
		private val installer: SessionInstaller,
	) : PeriodicWorkScheduler {

		// Debug and preview builds are separate apps: a release apk can't update them.
		val isEnabled: Boolean
			get() = settings.isAppAutoUpdateEnabled && BuildConfig.BUILD_TYPE == "release"

		/** False when the user has to install [version] themselves. */
		fun isInstalledSilently(version: AppVersion): Boolean = isEnabled &&
			version.name != settings.promptedUpdateVersion &&
			installer.canUpdateSilently(context.packageName)

		override suspend fun schedule() {
			val request = PeriodicWorkRequestBuilder<AppUpdateWorker>(6, TimeUnit.HOURS)
				.setConstraints(constraints())
				.setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.MINUTES)
				.build()
			workManagerProvider.get()
				.enqueueUniquePeriodicWork(PERIODIC_WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
				.await()
		}

		override suspend fun unschedule() {
			val workManager = workManagerProvider.get()
			workManager.cancelUniqueWork(PERIODIC_WORK_NAME).await()
			workManager.cancelUniqueWork(IMMEDIATE_WORK_NAME).await()
		}

		override suspend fun isScheduled(): Boolean = workManagerProvider.get()
			.awaitUniqueWorkInfoByName(PERIODIC_WORK_NAME)
			.any { !it.state.isFinished }

		suspend fun startNow() {
			val request = OneTimeWorkRequestBuilder<AppUpdateWorker>()
				.setConstraints(constraints())
				.setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.MINUTES)
				.build()
			workManagerProvider.get()
				.enqueueUniqueWork(IMMEDIATE_WORK_NAME, ExistingWorkPolicy.KEEP, request)
				.await()
		}

		private fun constraints() = Constraints.Builder()
			.setRequiredNetworkType(NetworkType.UNMETERED)
			.setRequiresBatteryNotLow(true)
			.build()
	}

	private companion object {
		const val CHANNEL_ID = "app_update"
		const val NOTIFICATION_ID = 53
		const val PERIODIC_WORK_NAME = "app_auto_update"
		const val IMMEDIATE_WORK_NAME = "app_auto_update_now"

		/** The periodic and the immediate run share one downloaded file. */
		val mutex = Mutex()
	}
}
