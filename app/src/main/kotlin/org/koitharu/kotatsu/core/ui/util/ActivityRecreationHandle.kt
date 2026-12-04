package org.koitharu.kotatsu.core.ui.util

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.app.ActivityCompat
import org.koitharu.kotatsu.core.ui.DefaultActivityLifecycleCallbacks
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

	/**
	 * Recreates [foreground] immediately behind [org.koitharu.kotatsu.core.ui.ThemeSwitchCoverActivity]
	 * and queues every other activity to recreate when resumed, without triggering the alpha-dip fade.
	 */
	fun recreateFromCover(foreground: Activity) {
		beginAnimatedRecreate(fromCover = true)
		val allActivities = activities.keys.toList()
		for (activity in allActivities) {
			if (activity === foreground) {
				ActivityCompat.recreate(activity)
			} else if (activity.javaClass.simpleName != "ThemeSwitchCoverActivity") {
				pendingRecreate[activity] = Unit
			}
		}
	}

	fun recreateAll() {
		beginAnimatedRecreate()
		val currentResumed = resumedActivities.keys.toList()
		val allActivities = activities.keys.toList()
		for (activity in allActivities) {
			if (currentResumed.contains(activity)) {
				ActivityCompat.recreate(activity)
			} else {
				pendingRecreate[activity] = Unit
			}
		}
	}

	fun recreate(cls: Class<out Activity>) {
		val activity = activities.keys.find { x -> x.javaClass == cls } ?: return
		beginAnimatedRecreate()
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
		get() = isAnimatedRecreateInProgress

	/**
	 * Flag the next few activity (re)creations as theme-driven so they fade their content in
	 * instead of popping. An in-place [ActivityCompat.recreate] has no enter transition, so the
	 * fresh toolbar otherwise visibly settles (back button + title reflow); the fade masks it.
	 */
	private fun beginAnimatedRecreate(fromCover: Boolean = false) {
		isAnimatedRecreateInProgress = true
		isCoverRecreateInProgress = fromCover
		mainHandler.removeCallbacks(clearAnimatedRecreate)
		mainHandler.postDelayed(clearAnimatedRecreate, ANIMATED_RECREATE_WINDOW_MS)
	}

	companion object {

		// Extend the window a bit beyond the animation window so that any lingering
		// onActivityStarted callbacks fired by the recreated activity are still covered.
		private const val ANIMATED_RECREATE_WINDOW_MS = 1_500L
		private val mainHandler = Handler(Looper.getMainLooper())
		private val clearAnimatedRecreate = Runnable {
			isAnimatedRecreateInProgress = false
			isCoverRecreateInProgress = false
		}

		/** True while activities recreated here should fade their content in (theme/colour change). */
		@JvmStatic
		@Volatile
		var isAnimatedRecreateInProgress = false
			private set

		/** True when [org.koitharu.kotatsu.core.ui.ThemeSwitchCoverActivity] is already masking the switch. */
		@JvmStatic
		@Volatile
		var isCoverRecreateInProgress = false
			private set
	}
}
