package org.koitharu.kotatsu.extensions.install

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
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
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import dagger.Reusable
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.network.BaseHttpClient
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.awaitUniqueWorkInfoByName
import org.koitharu.kotatsu.core.util.ext.checkNotificationPermission
import org.koitharu.kotatsu.extensions.install.ShizukuExtensionInstaller.InstallResult
import org.koitharu.kotatsu.lnreader.LnPluginManager
import org.koitharu.kotatsu.mihon.MihonExtensionLoader
import org.koitharu.kotatsu.mihon.MihonExtensionManager
import org.koitharu.kotatsu.settings.sources.catalog.ExternalExtensionRepoRepository
import org.koitharu.kotatsu.settings.sources.catalog.ExtensionInstallMode
import org.koitharu.kotatsu.settings.sources.catalog.ExtensionStoreManager
import org.koitharu.kotatsu.settings.sources.catalog.StoreHealth
import org.koitharu.kotatsu.settings.sources.catalog.SourcesCatalogActivity
import org.koitharu.kotatsu.settings.sources.catalog.isLnPlugin
import org.koitharu.kotatsu.settings.sources.catalog.isNewerPluginVersion
import org.koitharu.kotatsu.settings.sources.catalog.isNewerThan
import org.koitharu.kotatsu.settings.work.PeriodicWorkScheduler
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Provider

@HiltWorker
class ExtensionUpdateWorker @AssistedInject constructor(
	@Assisted appContext: Context,
	@Assisted params: WorkerParameters,
	private val settings: AppSettings,
	private val repoRepository: ExternalExtensionRepoRepository,
	private val storeManager: ExtensionStoreManager,
	private val extensionLoader: MihonExtensionLoader,
	private val extensionManager: MihonExtensionManager,
	private val shizukuInstaller: ShizukuExtensionInstaller,
	private val sessionInstaller: SessionInstaller,
	private val lnPluginManager: LnPluginManager,
	@BaseHttpClient private val httpClient: OkHttpClient,
) : CoroutineWorker(appContext, params) {

	override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
		var storesRefreshed = false
		val ensureStoresRefreshed: suspend () -> Unit = {
			if (!storesRefreshed) {
				storeManager.refresh(forceRefresh = true)
				storesRefreshed = true
			}
		}
		// Novel plugins are files in our own filesDir: no PackageManager, no Shizuku, no user prompt.
		val novelRetryNeeded = settings.isAutoUpdateExtensionsEnabled && updateNovelPlugins(ensureStoresRefreshed)
		val apkResult = updateExtensions(ensureStoresRefreshed)
		// A transient plugin download failure must not turn a permanent APK failure into a retry.
		if (novelRetryNeeded && apkResult == Result.success()) Result.retry() else apkResult
	}

	/**
	 * Installs the newest build of every installed plugin a store carries. A plugin can be updated from
	 * any store that has a newer version, not just the one it came from, since there is no signature to
	 * keep consistent — mirrors what "Update all" does in the catalog.
	 *
	 * @return true if an update failed transiently and the run is worth retrying.
	 */
	private suspend fun updateNovelPlugins(refreshStores: suspend () -> Unit): Boolean {
		lnPluginManager.initialize()
		val plugins = lnPluginManager.getAll()
		if (plugins.isEmpty()) return false
		refreshStores()
		val candidates = storeManager.states.value
			.filter { it.store.enabled && it.health == StoreHealth.AVAILABLE }
			.flatMap { state -> state.catalog.filter { it.isLnPlugin }.map { state to it } }
		if (candidates.isEmpty()) return false
		var retryNeeded = false
		for (source in plugins) {
			if (isStopped) break
			val plugin = source.plugin
			val (state, entry) = candidates
				.filter { (_, e) ->
					e.packageName == plugin.id && isNewerPluginVersion(e.versionName, plugin.version)
				}
				.minByOrNull { (s, _) -> if (s.store.id == plugin.storeId) 0 else 1 }
				?: continue
			try {
				lnPluginManager.install(
					pluginId = entry.packageName,
					rawCode = downloadText(entry.apkName),
					iconUrl = entry.iconUrl.orEmpty(),
					lang = entry.lang.orEmpty(),
					storeId = state.store.id,
				)
			} catch (e: Exception) {
				// A broken plugin build throws on evaluation and is never written to disk, so the old
				// one keeps working; only network failures are worth another run.
				if (e is IOException) retryNeeded = true
				Log.e(TAG, "Failed to update novel plugin ${entry.packageName}", e)
			}
		}
		return retryNeeded
	}

	private suspend fun updateExtensions(refreshStores: suspend () -> Unit): Result {
		val mode = if (settings.isPrivateInstallEnabled) ExtensionInstallMode.SANDBOX else ExtensionInstallMode.SYSTEM
		return try {
			val installed = extensionLoader.getInstalledExtensions(
				applicationContext,
				privateMode = mode == ExtensionInstallMode.SANDBOX,
			).associateBy { it.pkgName }
			if (installed.isEmpty()) return Result.success()
			refreshStores()
			val allStoreStates = storeManager.states.value.filter { it.store.enabled }
			val storeStates = allStoreStates.filter { it.health == StoreHealth.AVAILABLE }
			if (storeStates.isEmpty()) {
				return if (allStoreStates.isNotEmpty()) Result.retry() else Result.success()
			}

			val downloadDir = File(applicationContext.cacheDir, "extension_updates").apply { mkdirs() }
			val isShizukuReady = mode == ExtensionInstallMode.SYSTEM && settings.isAutoUpdateExtensionsEnabled &&
				settings.isShizukuInstallerEnabled && shizukuInstaller.awaitReady()
			var installedAny = false
			var retryNeeded = allStoreStates.any { it.health == StoreHealth.UNAVAILABLE }
			var pendingCount = 0 // updates only the user can install
			repoLoop@ for (state in storeStates) {
				val owned = installed.values.filter {
					storeManager.owner(mode, it)?.id == state.store.id
				}.associateBy { it.pkgName }
				val updates = state.catalog.filter { entry ->
					owned[entry.packageName]?.let(entry::isNewerThan) == true
				}.sortedBy { it.name.lowercase() }
				for (entry in updates) {
					if (isStopped) break@repoLoop
					val canInstall = settings.isAutoUpdateExtensionsEnabled && (
						mode == ExtensionInstallMode.SANDBOX || isShizukuReady ||
							sessionInstaller.canUpdateSilently(entry.packageName)
						)
					if (!canInstall) {
						pendingCount++
						continue
					}
					val apk = File(downloadDir, "${entry.packageName}-${entry.versionCode}.apk")
					try {
						download(repoRepository.resolveApkUrl(state.store.indexUrl, entry.apkName), apk)
						val result = when {
							mode == ExtensionInstallMode.SANDBOX -> if (
								MihonExtensionLoader.installPrivateExtensionFile(
									context = applicationContext,
									file = apk,
									expectedPackageName = entry.packageName,
								)
							) InstallResult.Success else InstallResult.InvalidPackage

							isShizukuReady -> shizukuInstaller.install(apk, entry.packageName)
							else -> sessionInstaller.install(apk, entry.packageName, canPrompt = false)
						}
						when {
							result is InstallResult.Success -> installedAny = true
							result is InstallResult.Unavailable || result is InstallResult.Failure &&
								(result.status == null || result.status == PackageInstaller.STATUS_FAILURE_TIMEOUT) ->
								retryNeeded = true

							else -> {
								Log.e(TAG, "Failed to update ${entry.packageName}: $result")
								pendingCount++
							}
						}
					} catch (_: IOException) {
						retryNeeded = true
					} finally {
						apk.delete()
					}
				}
			}
			if (installedAny) extensionManager.loadExtensions()
			if (pendingCount > 0 && settings.isExtensionUpdateNotificationsEnabled) {
				val now = System.currentTimeMillis()
				if (now - settings.lastExtensionUpdateNotificationTime >= TimeUnit.DAYS.toMillis(1)) {
					notifyUpdatesAvailable(pendingCount)
					settings.lastExtensionUpdateNotificationTime = now
				}
			}
			if (isStopped || retryNeeded) Result.retry() else Result.success()
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			Log.e(TAG, "Extension auto-update failed", e)
			Result.failure()
		}
	}

	private fun notifyUpdatesAvailable(count: Int) {
		if (!applicationContext.checkNotificationPermission(CHANNEL_ID)) {
			return
		}
		val notificationManager = NotificationManagerCompat.from(applicationContext)
		val channel = NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
			.setName(applicationContext.getString(R.string.extension_updates_available))
			.build()
		notificationManager.createNotificationChannel(channel)

		val intent = Intent(applicationContext, SourcesCatalogActivity::class.java)
		val contentIntent = PendingIntentCompat.getActivity(
			applicationContext,
			0,
			intent,
			PendingIntent.FLAG_UPDATE_CURRENT,
			false,
		)
		val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
			.setSmallIcon(R.drawable.general_notification)
			.setContentTitle(applicationContext.getString(R.string.extension_updates_available))
			.setContentText(
				applicationContext.resources.getQuantityString(
					R.plurals.extension_updates_available_message,
					count,
					count,
				),
			)
			.setAutoCancel(true)
			.setContentIntent(contentIntent)
			.build()
		notificationManager.notify(TAG, NOTIFICATION_ID, notification)
	}

	private fun download(url: String, destination: File) {
		val request = Request.Builder().url(url).get().build()
		httpClient.newCall(request).execute().use { response ->
			if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
			val body = response.body
			val length = body.contentLength()
			if (length > MAX_APK_BYTES) throw IOException("Extension APK is too large")
			body.byteStream().use { input ->
				destination.outputStream().buffered().use { output ->
					val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
					var total = 0L
					while (true) {
						val count = input.read(buffer)
						if (count < 0) break
						total += count
						if (total > MAX_APK_BYTES) throw IOException("Extension APK is too large")
						output.write(buffer, 0, count)
					}
				}
			}
		}
	}

	/** Plugin code is a small text file, so it goes straight to memory instead of via the cache dir. */
	private fun downloadText(url: String): String {
		val request = Request.Builder().url(url).get().build()
		return httpClient.newCall(request).execute().use { response ->
			if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
			val body = response.body
			if (body.contentLength() > MAX_PLUGIN_BYTES) throw IOException("Plugin is too large")
			body.string()
		}
	}

	@Reusable
	class Scheduler @Inject constructor(
		private val workManagerProvider: Provider<WorkManager>,
	) : PeriodicWorkScheduler {

		override suspend fun schedule() {
			val request = PeriodicWorkRequestBuilder<ExtensionUpdateWorker>(6, TimeUnit.HOURS)
				.setConstraints(periodicConstraints())
				.setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
				.build()
			workManagerProvider.get().enqueueUniquePeriodicWork(
				PERIODIC_WORK_NAME,
				ExistingPeriodicWorkPolicy.UPDATE,
				request,
			).await()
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
			val request = OneTimeWorkRequestBuilder<ExtensionUpdateWorker>()
				.setConstraints(immediateConstraints())
				.setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES)
				.build()
			workManagerProvider.get().enqueueUniqueWork(
				IMMEDIATE_WORK_NAME,
				ExistingWorkPolicy.KEEP,
				request,
			).await()
		}

		private fun immediateConstraints() = Constraints.Builder()
			.setRequiredNetworkType(NetworkType.CONNECTED)
			.build()

		private fun periodicConstraints() = Constraints.Builder()
			.setRequiredNetworkType(NetworkType.CONNECTED)
			.setRequiresBatteryNotLow(true)
			.build()
	}

	private companion object {
		const val TAG = "ExtensionUpdateWorker"
		const val CHANNEL_ID = "extension_updates"
		const val NOTIFICATION_ID = 39
		const val PERIODIC_WORK_NAME = "extension_auto_updates"
		const val IMMEDIATE_WORK_NAME = "extension_auto_updates_now"
		const val MAX_APK_BYTES = 100L * 1024L * 1024L
		const val MAX_PLUGIN_BYTES = 4L * 1024L * 1024L
	}
}
