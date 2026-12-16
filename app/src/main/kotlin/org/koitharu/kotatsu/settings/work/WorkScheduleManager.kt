package org.koitharu.kotatsu.settings.work

import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.backup.local.ui.periodical.PeriodicalBackupWorker
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.processLifecycleScope
import org.koitharu.kotatsu.extensions.install.ExtensionUpdateWorker
import org.koitharu.kotatsu.settings.about.AppUpdateWorker
import org.koitharu.kotatsu.suggestions.ui.SuggestionsWorker
import org.koitharu.kotatsu.sync.SyncFeature
import org.koitharu.kotatsu.tracker.work.TrackWorker
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WorkScheduleManager @Inject constructor(
	private val settings: AppSettings,
	private val suggestionScheduler: SuggestionsWorker.Scheduler,
	private val trackerScheduler: TrackWorker.Scheduler,
	private val backupScheduler: PeriodicalBackupWorker.Scheduler,
	private val syncFeature: SyncFeature,
	private val extensionUpdateScheduler: ExtensionUpdateWorker.Scheduler,
	private val appUpdateScheduler: AppUpdateWorker.Scheduler,
) : SharedPreferences.OnSharedPreferenceChangeListener {

	override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
		when (key) {
			AppSettings.KEY_TRACKER_ENABLED,
			AppSettings.KEY_TRACKER_FREQUENCY,
			AppSettings.KEY_TRACKER_WIFI_ONLY -> updateWorker(
				scheduler = trackerScheduler,
				isEnabled = settings.isTrackerEnabled,
				force = key != AppSettings.KEY_TRACKER_ENABLED,
			)

			AppSettings.KEY_SUGGESTIONS,
			AppSettings.KEY_SUGGESTIONS_WIFI_ONLY -> updateWorker(
				scheduler = suggestionScheduler,
				isEnabled = settings.isSuggestionsEnabled,
				force = key != AppSettings.KEY_SUGGESTIONS,
			)

			AppSettings.KEY_BACKUP_PERIODICAL_ENABLED,
			AppSettings.KEY_BACKUP_PERIODICAL_FREQ,
			AppSettings.KEY_BACKUP_PERIODICAL_OUTPUT -> updateWorker(
				scheduler = backupScheduler,
				isEnabled = settings.isPeriodicalBackupEnabled && settings.periodicalBackupDirectory != null,
				force = key != AppSettings.KEY_BACKUP_PERIODICAL_ENABLED,
			)

			AppSettings.KEY_APP_AUTO_UPDATE -> updateWorker(
				scheduler = appUpdateScheduler,
				isEnabled = appUpdateScheduler.isEnabled,
				force = false,
			)

			AppSettings.KEY_AUTO_UPDATE_EXTENSIONS,
			AppSettings.KEY_SHIZUKU_INSTALLER,
			AppSettings.KEY_EXTENSION_UPDATE_NOTIFICATIONS,
			AppSettings.KEY_PRIVATE_INSTALLER -> {
				val enabled = isExtensionUpdateWorkerNeeded()
				updateWorker(extensionUpdateScheduler, enabled, force = false)
				if (enabled) {
					processLifecycleScope.launch(Dispatchers.Default) {
						extensionUpdateScheduler.startNow()
					}
				}
			}
		}
	}

	fun init() {
		settings.subscribe(this)
		syncFeature.startTriggers()
		processLifecycleScope.launch(Dispatchers.Default) {
			updateWorkerImpl(trackerScheduler, settings.isTrackerEnabled, true)
			updateWorkerImpl(suggestionScheduler, settings.isSuggestionsEnabled, true)
			updateWorkerImpl(
				scheduler = backupScheduler,
				isEnabled = settings.isPeriodicalBackupEnabled && settings.periodicalBackupDirectory != null,
				force = false,
			)
			// Sync interval lives in its own prefs file (not observed here); just re-assert the schedule.
			// Foreground/background syncs are driven by SyncTrigger. No sync in the F-Droid version.
			syncFeature.periodicScheduler?.let {
				updateWorkerImpl(scheduler = it, isEnabled = syncFeature.isPeriodicEnabled, force = false)
			}
			val extensionUpdatesEnabled = isExtensionUpdateWorkerNeeded()
			updateWorkerImpl(appUpdateScheduler, appUpdateScheduler.isEnabled, force = false)
			// Forced, so the older once-a-day schedule is replaced.
			updateWorkerImpl(extensionUpdateScheduler, extensionUpdatesEnabled, force = true)
			if (extensionUpdatesEnabled) {
				extensionUpdateScheduler.startNow()
			}
		}
	}

	private fun isExtensionUpdateWorkerNeeded(): Boolean =
		settings.isAutoUpdateExtensionsEnabled || settings.isExtensionUpdateNotificationsEnabled

	private fun updateWorker(scheduler: PeriodicWorkScheduler, isEnabled: Boolean, force: Boolean) {
		processLifecycleScope.launch(Dispatchers.Default) {
			updateWorkerImpl(scheduler, isEnabled, force)
		}
	}

	private suspend fun updateWorkerImpl(scheduler: PeriodicWorkScheduler, isEnabled: Boolean, force: Boolean) {
		if (force || scheduler.isScheduled() != isEnabled) {
			if (isEnabled) {
				scheduler.schedule()
			} else {
				scheduler.unschedule()
			}
		}
	}
}
