package org.koitharu.kotatsu.core.ui.util

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.app.ActivityCompat
import org.koitharu.kotatsu.core.ui.DefaultActivityLifecycleCallbacks
import org.koitharu.kotatsu.core.ui.ThemeSwitchCoverActivity
import java.util.WeakHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ActivityRecreationHandle @Inject constructor() : DefaultActivityLifecycleCallbacks {

	private val activities = WeakHashMap<Activity, Unit>()
	private val resumedActivities = WeakHashMap<Activity, Unit>()
	private val pendingRecreate = WeakHashMap<Activity, Unit>()

	override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
		activities[activity] = Unit
	}

	override fun onActivityResumed(activity: Activity) {
		resumedActivities[activity] = Unit
		if (pendingRecreate.remove(activity) != null) {
			ActivityCompat.recreate(activity)
		}
	}

	override fun onActivityPaused(activity: Activity) {
		resumedActivities.remove(activity)
	}

	override fun onActivityDestroyed(activity: Activity) {
		activities.remove(activity)
		resumedActivities.remove(activity)
		pendingRecreate.remove(activity)
	}

	fun recreateAll(
		immediateTarget: Activity? = null,
		fadeIn: Boolean = true,
	) {
		beginRecreate(fadeIn = fadeIn)
		val currentResumed = resumedActivities.keys.toList()
		val allActivities = activities.keys.toList()
		for (activity in allActivities) {
			if (activity is ThemeSwitchCoverActivity) continue
			if (activity === immediateTarget || currentResumed.contains(activity)) {
				ActivityCompat.recreate(activity)
			} else {
				pendingRecreate[activity] = Unit
			}
		}
	}

	fun recreate(cls: Class<out Activity>) {
		val activity = activities.keys.find { x -> x.javaClass == cls } ?: return
		beginRecreate(fadeIn = true)
		if (resumedActivities.containsKey(activity)) {
			ActivityCompat.recreate(activity)
		} else {
			pendingRecreate[activity] = Unit
		}
	}

	/**
	 * Returns true while a programmatic recreation (theme/colour change) is in progress.
	 * Other components (e.g. [AppProtectHelper]) can check this to avoid false-positive
	 * background-detection that would wrongly trigger the lock screen.
	 */
	val isRecreating: Boolean
		get() = isRecreateInProgress

	/**
	 * Flag the next few activity (re)creations as theme-driven so they fade their content in
	 * instead of popping (unless [fadeIn] is false because [ThemeSwitchCoverActivity] is already
	 * masking the transition with a circular reveal).
	 */
	private fun beginRecreate(fadeIn: Boolean) {
		isRecreateInProgress = true
		if (fadeIn) {
			isAnimatedRecreateInProgress = true
		}
		mainHandler.removeCallbacks(clearRecreateFlags)
		mainHandler.postDelayed(clearRecreateFlags, ANIMATED_RECREATE_WINDOW_MS)
	}

	companion object {

		// Extend the window a bit beyond the animation window so that any lingering
		// onActivityStarted callbacks fired by the recreated activity are still covered.
		private const val ANIMATED_RECREATE_WINDOW_MS = 1_500L
		private val mainHandler = Handler(Looper.getMainLooper())
		private val clearRecreateFlags = Runnable {
			isRecreateInProgress = false
			isAnimatedRecreateInProgress = false
		}

		@Volatile
		private var isRecreateInProgress = false

		/** True while activities recreated here should fade their content in (theme/colour change). */
		@JvmStatic
		@Volatile
		var isAnimatedRecreateInProgress = false
			private set
	}
}
