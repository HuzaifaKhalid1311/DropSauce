package org.koitharu.kotatsu.main.ui.protect

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock
import android.view.ViewTreeObserver
import android.view.inspector.WindowInspector
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import org.acra.dialog.CrashReportDialog
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.DefaultActivityLifecycleCallbacks
import org.koitharu.kotatsu.core.ui.util.ActivityRecreationHandle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AppProtectHelper @Inject constructor(
	@ApplicationContext private val context: Context,
	private val settings: AppSettings,
	private val recreationHandle: ActivityRecreationHandle,
) : DefaultActivityLifecycleCallbacks {

	private val _isUnlocked = MutableStateFlow(!settings.isAppProtectionEnabled)
	val isUnlockedFlow = _isUnlocked.asStateFlow()

	private var isUnlocked: Boolean
		get() = _isUnlocked.value
		set(value) {
			_isUnlocked.value = value
		}

	private val isLocked: Boolean
		get() = settings.isAppProtectionEnabled && !isUnlocked

	private var startedActivities = 0
	private var lastBackgroundAt = 0L
	/** When recents (or home) was opened over the unlocked app, 0 if it wasn't. */
	private var recentsOpenedAt = 0L
	/** The last resumed non-protect activity, used to lock the app when it comes back from recents. */
	private var resumedActivity: WeakReference<Activity>? = null

	/**
	 * Newer Android versions don't pause or stop the app while recents is open: this is the only sign of it.
	 * Going home does stop it, but only after a second or so, which reopening the app can beat.
	 */
	private val recentsReceiver = object : BroadcastReceiver() {
		override fun onReceive(context: Context, intent: Intent) {
			when (intent.getStringExtra("reason")) {
				"recentapps", "homekey" -> onRecentsOpened()
			}
		}
	}

	override fun onActivityStarted(activity: Activity) {
		ensureProtectionAvailability(activity)
		if (activity is ProtectActivity) {
			return
		}
		// Counted even while the protection is off, so that turning it on later starts from the right number
		if (++startedActivities == 1) {
			ContextCompat.registerReceiver(
				context,
				recentsReceiver,
				@Suppress("DEPRECATION") IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS),
				ContextCompat.RECEIVER_EXPORTED, // some launchers send it themselves, and all it can do is lock
			)
		}
		if (!settings.isAppProtectionEnabled) {
			isUnlocked = true
		} else if (startedActivities == 1 && lastBackgroundAt > 0L && !isRecreating(activity)) {
			lockIfAwaySince(lastBackgroundAt, settings.appProtectionTimeoutMillis)
		}
		updateActivityVisibility(activity)
	}

	override fun onActivityResumed(activity: Activity) {
		if (activity is ProtectActivity || activity is CrashReportDialog) {
			return
		}
		resumedActivity = WeakReference(activity)
		updateActivityVisibility(activity)
		// A resumed activity has no lock screen above it, so this is always the right moment to show one
		if (isLocked) {
			showProtectScreen(activity)
		}
	}

	override fun onActivityStopped(activity: Activity) {
		if (activity is ProtectActivity) {
			return
		}
		startedActivities = (startedActivities - 1).coerceAtLeast(0)
		if (startedActivities > 0) {
			return
		}
		context.unregisterReceiver(recentsReceiver)
		recentsOpenedAt = 0L
		if (settings.isAppProtectionEnabled && !isRecreating(activity)) {
			lastBackgroundAt = SystemClock.elapsedRealtime()
			lockIfAwaySince(lastBackgroundAt, settings.appProtectionTimeoutMillis)
		}
	}

	override fun onActivityDestroyed(activity: Activity) {
		if (activity !is ProtectActivity && activity.isFinishing && activity.isTaskRoot) {
			restoreLock()
		}
	}

	fun unlock() {
		isUnlocked = true
		lastBackgroundAt = 0L
	}

	private fun onRecentsOpened() {
		if (!settings.isAppProtectionEnabled || !isUnlocked) {
			return
		}
		val decorView = resumedActivity?.get()?.window?.decorView ?: return
		if (recentsOpenedAt == 0L) {
			recentsOpenedAt = SystemClock.elapsedRealtime()
		}
		// The focus comes back to whichever window had it, which may be a sheet or a dialog
		val windows = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
			WindowInspector.getGlobalWindowViews()
		} else {
			listOf(decorView)
		}
		windows.forEach { view ->
			view.viewTreeObserver.addOnWindowFocusChangeListener(
				object : ViewTreeObserver.OnWindowFocusChangeListener {
					override fun onWindowFocusChanged(hasFocus: Boolean) {
						if (hasFocus) {
							view.viewTreeObserver.removeOnWindowFocusChangeListener(this)
							onReturnedFromRecents()
						} else if (SystemClock.elapsedRealtime() - recentsOpenedAt > RECENTS_GRACE_MS) {
							// Lost to something else later on (e.g. notifications): recents never really opened
							recentsOpenedAt = 0L
						}
					}
				},
			)
		}
	}

	private fun onReturnedFromRecents() {
		val openedAt = recentsOpenedAt
		recentsOpenedAt = 0L
		if (openedAt == 0L || !settings.isAppProtectionEnabled) {
			return
		}
		lockIfAwaySince(openedAt, settings.appProtectionTimeoutMillis.coerceAtLeast(RECENTS_GRACE_MS))
		val activity = resumedActivity?.get() ?: return
		if (isLocked) {
			updateActivityVisibility(activity)
			showProtectScreen(activity)
		}
	}

	private fun lockIfAwaySince(time: Long, timeout: Long) {
		if (SystemClock.elapsedRealtime() - time >= timeout) {
			isUnlocked = false
		}
	}

	/** A theme/colour change or rotation stops and starts the activity too, which isn't leaving the app. */
	private fun isRecreating(activity: Activity) = recreationHandle.isRecreating || activity.isChangingConfigurations

	private fun restoreLock() {
		isUnlocked = !settings.isAppProtectionEnabled
	}

	private fun updateActivityVisibility(activity: Activity) {
		if (activity is CrashReportDialog) {
			return
		}
		// Not the visibility: the system resets that to visible right after every resume
		val decorView = activity.window.decorView
		if (isLocked) {
			decorView.alpha = 0f
		} else if (decorView.alpha == 0f) {
			decorView.alpha = 1f
		}
	}

	private fun showProtectScreen(activity: Activity) {
		if (activity.isFinishing || activity.isDestroyed) {
			return
		}
		// Single top: the system itself won't stack a second lock screen over one that is still opening
		val intent = Intent(activity, ProtectActivity::class.java)
			.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_SINGLE_TOP)
		activity.startActivity(intent)
		@Suppress("DEPRECATION")
		activity.overridePendingTransition(0, 0)
	}

	private fun ensureProtectionAvailability(activity: Activity) {
		// A custom PIN does not depend on biometric/credential hardware being set up.
		if (!settings.isAppProtectionEnabled || settings.isAppPasswordSet) {
			return
		}
		val canAuthenticate = BiometricManager.from(activity)
			.canAuthenticate(BIOMETRIC_WEAK or DEVICE_CREDENTIAL) == BIOMETRIC_SUCCESS
		if (!canAuthenticate) {
			settings.isAppProtectionEnabled = false
			isUnlocked = true
			lastBackgroundAt = 0L
		}
	}

	private companion object {

		/** A real trip to recents takes longer than this, a swipe that was let go doesn't. */
		const val RECENTS_GRACE_MS = 700L
	}
}
