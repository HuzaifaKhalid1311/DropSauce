package org.koitharu.kotatsu.core.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.View
import android.view.WindowManager
import android.view.animation.PathInterpolator
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.WindowCompat
import androidx.core.view.doOnPreDraw
import org.koitharu.kotatsu.core.util.ext.applyNightMode
import kotlin.math.hypot
import kotlin.math.max

/**
 * Covers the restart caused by a light/dark theme switch and reveals the rebuilt screen underneath
 * with an expanding circular wave originating from the tapped control.
 */
class ThemeSwitchCoverActivity : Activity() {

	private var coverView: CircularRevealCoverView? = null
	private var targetClass: Class<out Activity>? = null
	private var isRevealed = false
	private var revealAnimator: ValueAnimator? = null

	private val lifecycleCallbacks = object : DefaultActivityLifecycleCallbacks {
		override fun onActivityStarted(activity: Activity) {
			if (activity === this@ThemeSwitchCoverActivity) return
			val expected = targetClass
			if (expected == null || activity::class.java == expected) {
				// Reveal as soon as the rebuilt screen commits its first draw.
				activity.window.decorView.doOnPreDraw {
					coverView?.post(::reveal)
				}
			}
		}
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
			overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
			overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
		}
		val shot = pendingShot
		val action = pendingAction
		targetClass = pendingTargetClass
		val originX = pendingOriginX
		val originY = pendingOriginY
		val timeoutMs = pendingTimeoutMs
		pendingShot = null
		pendingAction = null
		pendingTargetClass = null
		pendingOriginX = -1f
		pendingOriginY = -1f
		pendingTimeoutMs = TIMEOUT_MS
		if (shot == null || action == null) {
			isSwitching = false
			finish()
			return
		}
		WindowCompat.setDecorFitsSystemWindows(window, false)
		@Suppress("DEPRECATION")
		window.statusBarColor = Color.TRANSPARENT
		@Suppress("DEPRECATION")
		window.navigationBarColor = Color.TRANSPARENT
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
			@Suppress("DEPRECATION")
			window.isStatusBarContrastEnforced = false
			window.isNavigationBarContrastEnforced = false
		}
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
			window.attributes = window.attributes.apply {
				layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
			}
		}
		val view = CircularRevealCoverView(this, shot, originX, originY)
		coverView = view
		setContentView(view)
		application.registerActivityLifecycleCallbacks(lifecycleCallbacks)
		// Run right after the cover's first draw submits so system_server processes the switch immediately.
		view.doOnPreDraw {
			mainHandler.postAtFrontOfQueue { action() }
		}
		view.postDelayed(::reveal, timeoutMs)
	}

	override fun onDestroy() {
		revealAnimator?.cancel()
		revealAnimator = null
		application.unregisterActivityLifecycleCallbacks(lifecycleCallbacks)
		coverView?.release()
		coverView = null
		isSwitching = false
		super.onDestroy()
	}

	@Deprecated("Deprecated in Java")
	override fun onBackPressed() = Unit

	private fun reveal() {
		val view = coverView ?: return
		if (isRevealed) return
		isRevealed = true
		val maxRadius = view.computeMaxRadius()
		if (maxRadius <= 0f) {
			finishWithoutTransition()
			return
		}
		revealAnimator = ValueAnimator.ofFloat(0f, maxRadius).apply {
			duration = REVEAL_DURATION_MS
			interpolator = EmphasizedDecelerate
			addUpdateListener { anim ->
				view.setRevealRadius(anim.animatedValue as Float)
			}
			addListener(object : AnimatorListenerAdapter() {
				override fun onAnimationEnd(animation: Animator) {
					finishWithoutTransition()
				}
			})
			start()
		}
	}

	private fun finishWithoutTransition() {
		if (!isFinishing) {
			finish()
			@Suppress("DEPRECATION")
			overridePendingTransition(0, 0)
		}
	}

	private class CircularRevealCoverView(
		context: Context,
		private var bitmap: Bitmap?,
		private val rawOriginX: Float,
		private val rawOriginY: Float,
	) : View(context) {

		private val destRect = RectF()
		private val clipPath = Path()
		private var revealRadius = 0f

		private fun resolvedOriginX(): Float =
			if (rawOriginX in 0f..width.toFloat()) rawOriginX else width / 2f

		private fun resolvedOriginY(): Float =
			if (rawOriginY in 0f..height.toFloat()) rawOriginY else height / 2f

		fun computeMaxRadius(): Float {
			if (width <= 0 || height <= 0) return 0f
			val ox = resolvedOriginX()
			val oy = resolvedOriginY()
			val dx = max(ox, width - ox)
			val dy = max(oy, height - oy)
			return hypot(dx, dy)
		}

		fun setRevealRadius(radius: Float) {
			revealRadius = radius
			invalidate()
		}

		fun release() {
			bitmap?.recycle()
			bitmap = null
		}

		override fun onDraw(canvas: Canvas) {
			val bmp = bitmap ?: return
			destRect.set(0f, 0f, width.toFloat(), height.toFloat())
			if (revealRadius > 0f) {
				clipPath.rewind()
				clipPath.addCircle(resolvedOriginX(), resolvedOriginY(), revealRadius, Path.Direction.CW)
				val save = canvas.save()
				canvas.clipOutPath(clipPath)
				canvas.drawBitmap(bmp, null, destRect, null)
				canvas.restoreToCount(save)
			} else {
				canvas.drawBitmap(bmp, null, destRect, null)
			}
		}
	}

	companion object {

		private const val REVEAL_DURATION_MS = 300L
		private const val TIMEOUT_MS = 900L
		private const val UNKNOWN_TARGET_TIMEOUT_MS = 280L
		private const val ORIGIN_MAX_AGE_MS = 600L

		private val EmphasizedDecelerate = PathInterpolator(0.2f, 0f, 0f, 1f)
		private val mainHandler = Handler(Looper.getMainLooper())

		private var pendingShot: Bitmap? = null
		private var pendingAction: (() -> Unit)? = null
		private var pendingTargetClass: Class<out Activity>? = null
		private var pendingOriginX: Float = -1f
		private var pendingOriginY: Float = -1f
		private var pendingTimeoutMs: Long = TIMEOUT_MS
		private var isSwitching: Boolean = false

		private var lastOriginX: Float = -1f
		private var lastOriginY: Float = -1f
		private var lastOriginAt: Long = 0L

		/** Records window coordinates of the tapped theme control so the next switch expands from it. */
		fun recordRevealOrigin(x: Float, y: Float) {
			lastOriginX = x
			lastOriginY = y
			lastOriginAt = SystemClock.uptimeMillis()
		}

		/**
		 * Applies night [mode] (an AppCompatDelegate constant) from [activity] with a smooth reveal.
		 * [onBeforeApply] runs right before applying the mode (behind the frozen cover when one is shown)
		 * so callers don't mutate UI state before PixelCopy captures the old frame.
		 */
		fun switchNightMode(activity: Activity, mode: Int, onBeforeApply: (() -> Unit)? = null) {
			switchTheme(
				activity = activity,
				mode = mode,
				needsRecreate = false,
				onBeforeApply = onBeforeApply,
				onRecreate = null,
			)
		}

		/**
		 * Applies a theme change (night [mode] and/or OLED toggle) with the expanding circular reveal
		 * cover whenever the screen is going to redraw in a new palette, including Dark <-> Black.
		 */
		fun switchTheme(
			activity: Activity,
			mode: Int,
			needsRecreate: Boolean,
			onBeforeApply: (() -> Unit)? = null,
			onRecreate: (() -> Unit)? = null,
		) {
			// If effective dark/light state isn't changing (e.g. Dark -> Follow System on a dark phone),
			// Android won't recreate the activity, so apply directly unless [needsRecreate] (e.g. OLED toggle)
			// is going to rebuild the theme anyway.
			// On Android 12+, Resources.getSystem().configuration reflects the app's own setApplicationNightMode
			// override instead of the device setting, so read the system night mode from UiModeManager.
			val currentDark = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
				Configuration.UI_MODE_NIGHT_YES
			val targetDark: Boolean? = when (mode) {
				AppCompatDelegate.MODE_NIGHT_YES -> true
				AppCompatDelegate.MODE_NIGHT_NO -> false
				else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
					when (activity.getSystemService(UiModeManager::class.java).nightMode) {
						UiModeManager.MODE_NIGHT_YES -> true
						UiModeManager.MODE_NIGHT_NO -> false
						else -> null // AUTO / CUSTOM schedule: unknown while overridden by the app
					}
				} else {
					(Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
						Configuration.UI_MODE_NIGHT_YES
				}
			}
			val modeChangesPalette = targetDark == null || currentDark != targetDark
			if (!modeChangesPalette && !needsRecreate) {
				onBeforeApply?.invoke()
				activity.applyNightMode(mode)
				return
			}
			val timeoutMs = if (targetDark == null && !needsRecreate) UNKNOWN_TARGET_TIMEOUT_MS else TIMEOUT_MS
			val appContext = activity.applicationContext
			launchWithCover(activity, timeoutMs) {
				onBeforeApply?.invoke()
				appContext.applyNightMode(mode)
				if (needsRecreate) {
					if (!modeChangesPalette) {
						onRecreate?.invoke()
					} else if (targetDark == null) {
						// Under Auto/Custom night schedule we can't tell ahead of time if applyNightMode
						// changed the dark/light state; if the host wasn't recreated, force OLED recreate.
						mainHandler.postDelayed({
							if (!activity.isDestroyed && !activity.isChangingConfigurations) {
								onRecreate?.invoke()
							}
						}, 160L)
					}
				}
			}
		}

		private fun launchWithCover(activity: Activity, timeoutMs: Long, action: () -> Unit) {
			if (isSwitching || activity.isFinishing || activity.isDestroyed) {
				action()
				return
			}
			val window = activity.window
			val decor = window.decorView
			// A protected window can't be copied; switch the plain way.
			val isSecure = window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
			if (isSecure || decor.width == 0 || decor.height == 0) {
				action()
				return
			}
			val hasFreshOrigin = SystemClock.uptimeMillis() - lastOriginAt <= ORIGIN_MAX_AGE_MS
			val originX = if (hasFreshOrigin) lastOriginX else -1f
			val originY = if (hasFreshOrigin) lastOriginY else -1f
			lastOriginAt = 0L

			isSwitching = true
			val shot = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.RGB_565)
			PixelCopy.request(window, shot, { result ->
				if (result == PixelCopy.SUCCESS && !activity.isFinishing && !activity.isDestroyed) {
					pendingShot = shot
					pendingAction = action
					pendingTargetClass = activity::class.java
					pendingOriginX = originX
					pendingOriginY = originY
					pendingTimeoutMs = timeoutMs
					activity.startActivity(Intent(activity, ThemeSwitchCoverActivity::class.java))
					@Suppress("DEPRECATION")
					activity.overridePendingTransition(0, 0)
				} else {
					shot.recycle()
					isSwitching = false
					action()
				}
			}, mainHandler)
		}
	}
}
