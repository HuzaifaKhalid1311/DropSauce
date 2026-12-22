package org.koitharu.kotatsu.core

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Environment
import androidx.annotation.WorkerThread
import android.os.Build
import androidx.core.content.edit
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import androidx.hilt.work.HiltWorkerFactory
import androidx.room.InvalidationTracker
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import okhttp3.internal.platform.PlatformRegistry
import org.acra.ACRA
import org.acra.config.dialog
import org.acra.data.StringFormat
import org.acra.ktx.initAcra
import org.koitharu.kotatsu.BuildConfig
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.logs.AppLogger
import org.koitharu.kotatsu.core.logs.UserActionLogger
import org.koitharu.kotatsu.core.logs.breadcrumb
import org.koitharu.kotatsu.core.os.AppValidator
import org.koitharu.kotatsu.core.os.RomCompat
import org.koitharu.kotatsu.settings.sources.catalog.EXTENSION_APK_PREFIX
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.DefaultActivityLifecycleCallbacks
import org.koitharu.kotatsu.core.ui.dialog.CrashDialogActivity
import org.koitharu.kotatsu.core.util.ext.applyNightMode
import org.koitharu.kotatsu.core.util.ext.processLifecycleScope
import org.koitharu.kotatsu.core.os.AppIconManager
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import org.koitharu.kotatsu.download.ui.worker.DownloadQueueManager
import org.koitharu.kotatsu.local.data.LocalStorageChanges
import org.koitharu.kotatsu.local.data.index.LocalMangaIndex
import org.koitharu.kotatsu.local.domain.model.LocalManga
import org.koitharu.kotatsu.mihon.ExtensionCrashGuard
import org.koitharu.kotatsu.parsers.util.suspendlazy.getOrNull
import org.koitharu.kotatsu.settings.compose.DropSauceFonts
import org.koitharu.kotatsu.settings.work.WorkScheduleManager
import org.koitharu.kotatsu.widget.common.WidgetThemeWatcher
import javax.inject.Inject
import javax.inject.Provider

@HiltAndroidApp
open class BaseApp : Application(), Configuration.Provider {

	@Inject
	lateinit var databaseObserversProvider: Provider<Set<@JvmSuppressWildcards InvalidationTracker.Observer>>

	@Inject
	lateinit var activityLifecycleCallbacks: Set<@JvmSuppressWildcards ActivityLifecycleCallbacks>

	@Inject
	lateinit var database: Provider<MangaDatabase>

	@Inject
	lateinit var settings: AppSettings

	@Inject
	lateinit var appLogger: AppLogger

	@Inject
	lateinit var workerFactory: HiltWorkerFactory

	@Inject
	lateinit var appValidator: AppValidator

	@Inject
	lateinit var workScheduleManager: WorkScheduleManager

	@Inject
	lateinit var localMangaIndexProvider: Provider<LocalMangaIndex>

	@Inject
	lateinit var downloadQueueManagerProvider: Provider<DownloadQueueManager>

	@Inject
	@LocalStorageChanges
	lateinit var localStorageChanges: MutableSharedFlow<LocalManga?>

	private val widgetThemeWatcher by lazy { WidgetThemeWatcher(this) }

	override val workManagerConfiguration: Configuration
		get() = Configuration.Builder()
			.setWorkerFactory(workerFactory)
			.build()

	override fun onCreate() {
		super.onCreate()
		DropSauceFonts.useSystemFont = settings.isSystemFontEnabled
		PlatformRegistry.applicationContext = this // TODO replace with OkHttp.initialize
		if (ACRA.isACRASenderServiceProcess()) {
			return
		}
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
			// The system keeps it between launches; this only catches up after a restore or sync, off the main thread.
			processLifecycleScope.launch(Dispatchers.Default) { applyNightMode(settings.theme) }
		} else {
			applyNightMode(settings.theme)
		}
		settings.subscribe(widgetThemeWatcher)
		appLogger.setEnabled(settings.isVerboseLoggingEnabled)
		// Keep default platform security provider.
		setupActivityLifecycleCallbacks()
		processLifecycleScope.launch(Dispatchers.IO) {
			ensureLinksAliasEnabled()
			cleanupDownloadedExtensionApks()
		}
		processLifecycleScope.launch(Dispatchers.Default) {
			ACRA.errorReporter.putCustomData("isOriginalApp", appValidator.isOriginalApp.getOrNull().toString())
			ACRA.errorReporter.putCustomData("isMiui", RomCompat.isMiui.getOrNull().toString())
		}
		processLifecycleScope.launch(Dispatchers.Default) {
			setupDatabaseObservers()
			localStorageChanges.collect(localMangaIndexProvider.get())
		}
		workScheduleManager.init()
		processLifecycleScope.launch(Dispatchers.Default) {
			downloadQueueManagerProvider.get().dispatch()
		}
		// Swapping the launcher icon closes the app's task, so it only happens once the app is left.
		ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onStop(owner: LifecycleOwner) {
				processLifecycleScope.launch(Dispatchers.Default) { AppIconManager.apply(this@BaseApp, settings) }
			}
		})
	}

	override fun attachBaseContext(base: Context) {
		super.attachBaseContext(base)
		if (ACRA.isACRASenderServiceProcess()) {
			return
		}
		initAcra {
			buildConfigClass = BuildConfig::class.java
			reportFormat = StringFormat.JSON
			
			dialog {
				// CrashDialogActivity brings its own title/text/buttons
				reportDialogClass = CrashDialogActivity::class.java
			}
		}
		ExtensionCrashGuard.install()
	}

	@WorkerThread
	private fun setupDatabaseObservers() {
		val tracker = database.get().invalidationTracker
		databaseObserversProvider.get().forEach {
			tracker.addObserver(it)
		}
	}

	private fun setupActivityLifecycleCallbacks() {
		activityLifecycleCallbacks.forEach {
			registerActivityLifecycleCallbacks(it)
		}
		// Verbose logging: which screens, sheets and dialogs the user moves through, and what they tap.
		// Installed for every activity; each line is only written while a log is being recorded.
		registerActivityLifecycleCallbacks(object : DefaultActivityLifecycleCallbacks {
			override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
				UserActionLogger.install(activity)
				(activity as? FragmentActivity)?.supportFragmentManager?.registerFragmentLifecycleCallbacks(
					object : FragmentManager.FragmentLifecycleCallbacks() {
						override fun onFragmentResumed(fm: FragmentManager, f: Fragment) = breadcrumb("Screen") {
							"${activity.javaClass.simpleName} > ${f.javaClass.simpleName}"
						}
					},
					true,
				)
			}

			override fun onActivityResumed(activity: Activity) = breadcrumb("Screen") {
				activity.javaClass.simpleName
			}
		})
	}

	@WorkerThread
	private fun ensureLinksAliasEnabled() {
		runCatching {
			val prefs = getSharedPreferences(STARTUP_PREFS, MODE_PRIVATE)
			if (prefs.getBoolean(KEY_LINKS_ALIAS_MIGRATED, false)) {
				return
			}
			// Link handling is no longer a setting; re-enable the alias for users who turned it off before.
			val linksAlias = ComponentName(this, "org.koitharu.kotatsu.details.ui.DetailsByLinkActivity")
			if (packageManager.getComponentEnabledSetting(linksAlias) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
				packageManager.setComponentEnabledSetting(
					linksAlias,
					PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
					PackageManager.DONT_KILL_APP,
				)
			}
			prefs.edit { putBoolean(KEY_LINKS_ALIAS_MIGRATED, true) }
		}
	}

	@WorkerThread
	private fun cleanupDownloadedExtensionApks() {
		runCatching {
			cacheDir.listFiles()?.forEach { file ->
				if (file.isFile && file.name.startsWith(EXTENSION_APK_PREFIX)) {
					file.delete()
				}
			}
			// Older builds downloaded extensions into the external files dir; drop the leftovers.
			getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
				?.listFiles()
				?.forEach { file ->
					if (file.isFile && file.name.endsWith(".apk", ignoreCase = true)) {
						file.delete()
					}
				}
		}
	}

	private companion object {
		const val STARTUP_PREFS = "app_startup_state"
		const val KEY_LINKS_ALIAS_MIGRATED = "links_alias_migrated"
	}
}
