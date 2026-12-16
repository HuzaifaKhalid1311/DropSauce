package org.koitharu.kotatsu.core.util.ext

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import androidx.preference.PreferenceManager
import org.koitharu.kotatsu.core.prefs.AppSettings

/**
 * Semantic haptic effects used throughout the app.
 *
 * Each value maps to the most expressive [HapticFeedbackConstants] available on the running
 * platform, falling back gracefully on older API levels (the app supports minSdk 23). The
 * intent follows Material 3 Expressive / Jetpack haptics guidance: pick feedback that matches
 * the *meaning* of an interaction instead of firing one generic tap everywhere.
 */
enum class HapticEffect {

	/** A light confirmation for an ordinary tap (button, nav item, list-row open). */
	CLICK,

	/** A very light confirmation for dense tool buttons. */
	LIGHT_CLICK,

	/** A discrete tick for stepping through values — slider stops, segmented progress. */
	TICK,

	/** A softer frequent tick for dense sliders and scrubbers. */
	LIGHT_TICK,

	/** Turning a binary control on. */
	TOGGLE_ON,

	/** Turning a binary control off. */
	TOGGLE_OFF,

	/** Taking an item out of a multi-selection: a soft, fading double tick, unlike the single select tap. */
	DESELECT,

	/** A committed, successful action (selection confirmed, page / chapter switched). */
	CONFIRM,

	/** A blocked or invalid action, e.g. trying to page past the last page. */
	REJECT,

	/** A long-press being recognised (entering selection mode, opening a context menu). */
	LONG_PRESS,

	/** A firm thud for a long-press that arms something bigger than a menu (back button's go-home). */
	HEAVY_PRESS,

	/** A gentle, playful bubble-pop feel (soft quick swell into a light crisp pop) for floating reader pills. */
	BUBBLE_POP,

	/** A continuous gesture begins — drag / slider touch-down, pull-to-refresh arming. */
	GESTURE_START,

	/** A continuous gesture commits or ends — slider release, pull-to-refresh firing. */
	GESTURE_END,
}

private fun HapticEffect.toConstant(): Int = when (this) {
	HapticEffect.CLICK -> HapticFeedbackConstants.VIRTUAL_KEY

	HapticEffect.LIGHT_CLICK -> HapticFeedbackConstants.KEYBOARD_TAP

	HapticEffect.TICK -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
		HapticFeedbackConstants.SEGMENT_TICK
	} else {
		HapticFeedbackConstants.CLOCK_TICK
	}

	HapticEffect.LIGHT_TICK -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
		HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
	} else {
		HapticFeedbackConstants.KEYBOARD_TAP
	}

	HapticEffect.TOGGLE_ON -> when {
		Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> HapticFeedbackConstants.TOGGLE_ON
		Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> HapticFeedbackConstants.CONFIRM
		else -> HapticFeedbackConstants.VIRTUAL_KEY
	}

	HapticEffect.TOGGLE_OFF, HapticEffect.DESELECT -> when {
		Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> HapticFeedbackConstants.TOGGLE_OFF
		else -> HapticFeedbackConstants.CLOCK_TICK
	}

	HapticEffect.CONFIRM -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
		HapticFeedbackConstants.CONFIRM
	} else {
		HapticFeedbackConstants.KEYBOARD_TAP
	}

	HapticEffect.REJECT -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
		HapticFeedbackConstants.REJECT
	} else {
		HapticFeedbackConstants.LONG_PRESS
	}

	HapticEffect.LONG_PRESS, HapticEffect.HEAVY_PRESS -> HapticFeedbackConstants.LONG_PRESS

	HapticEffect.BUBBLE_POP -> HapticFeedbackConstants.CLOCK_TICK

	HapticEffect.GESTURE_START -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
		HapticFeedbackConstants.GESTURE_START
	} else {
		HapticFeedbackConstants.CLOCK_TICK
	}

	HapticEffect.GESTURE_END -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
		HapticFeedbackConstants.GESTURE_END
	} else {
		HapticFeedbackConstants.CLOCK_TICK
	}
}

private fun isHapticFeedbackEnabledInApp(context: Context): Boolean =
	PreferenceManager.getDefaultSharedPreferences(context)
		.getBoolean(AppSettings.KEY_HAPTIC_FEEDBACK, true)

/**
 * Perform a semantic [HapticEffect] on this view, honouring the app-wide haptic toggle
 * (Settings → Appearance). The view's own `isHapticFeedbackEnabled` flag is bypassed so the
 * feedback fires regardless of the widget type, but the system-wide haptic setting is still
 * respected — disabling touch feedback in Android settings silences these too.
 */
fun View.hapticFeedback(effect: HapticEffect) {
	if (!isHapticFeedbackEnabledInApp(context)) {
		return
	}
	if (effect == HapticEffect.DESELECT && context.playDeselectHaptic()) {
		return
	}
	if (effect == HapticEffect.HEAVY_PRESS && context.playHeavyPressHaptic()) {
		return
	}
	if (effect == HapticEffect.BUBBLE_POP && context.playBubblePopHaptic()) {
		return
	}
	performHapticFeedback(effect.toConstant(), HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
}

/**
 * Two ticks, the second softer, so a deselect reads as "letting go". Plays as touch feedback so the
 * system touch-haptics setting still applies. Returns false where primitives aren't available.
 */
private fun Context.playDeselectHaptic(): Boolean {
	if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
		return false
	}
	val vibrator = getSystemService(VibratorManager::class.java)?.defaultVibrator ?: return false
	if (!vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK)) {
		return false
	}
	vibrator.vibrate(
		VibrationEffect.startComposition()
			.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.6f)
			.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.25f, 55)
			.compose(),
		VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH),
	)
	return true
}

/** A full-strength thud (a strong click where the vibrator has no thud); false where primitives aren't available. */
private fun Context.playHeavyPressHaptic(): Boolean {
	if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
		return false
	}
	val vibrator = getSystemService(VibratorManager::class.java)?.defaultVibrator ?: return false
	val primitive = when {
		vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_THUD) -> VibrationEffect.Composition.PRIMITIVE_THUD
		vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK) -> VibrationEffect.Composition.PRIMITIVE_CLICK
		else -> return false
	}
	vibrator.vibrate(
		VibrationEffect.startComposition().addPrimitive(primitive, 1f).compose(),
		VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH),
	)
	return true
}

/**
 * A gentle, rounded single-tap pop for floating reader pills: uses `PRIMITIVE_LOW_TICK` (a single
 * soft, hollow tap with no buzz or multi-pulse vibration tail), falling back to a single light
 * `PRIMITIVE_TICK`. Plays with [VibrationAttributes.USAGE_TOUCH] so touch-haptics settings apply.
 */
private fun Context.playBubblePopHaptic(): Boolean {
	if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
		return false
	}
	val vibrator = getSystemService(VibratorManager::class.java)?.defaultVibrator ?: return false
	val effect = when {
		vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_LOW_TICK) ->
			VibrationEffect.startComposition()
				.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.85f)
				.compose()

		vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK) ->
			VibrationEffect.startComposition()
				.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.65f)
				.compose()

		else -> return false
	}
	vibrator.vibrate(
		effect,
		VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH),
	)
	return true
}

/**
 * Returns a callback that performs semantic [HapticEffect]s from Compose, routed through the
 * host [android.view.View] so it shares the exact same platform constants, fallbacks and
 * app-wide toggle as the rest of the app.
 */
@Composable
fun rememberHapticEffect(): (HapticEffect) -> Unit {
	val view = LocalView.current
	return remember(view) { { effect: HapticEffect -> view.hapticFeedback(effect) } }
}

/**
 * A soft swell that settles into a light tap — reserved for the eye health reminder so it never
 * feels like an ordinary UI tap. Silently skipped where the vibrator can't play primitives.
 */
fun Context.playReminderHaptic() {
	if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !isHapticFeedbackEnabledInApp(this)) {
		return
	}
	val vibrator = getSystemService(VibratorManager::class.java)?.defaultVibrator ?: return
	val primitives = intArrayOf(
		VibrationEffect.Composition.PRIMITIVE_SLOW_RISE,
		VibrationEffect.Composition.PRIMITIVE_QUICK_FALL,
		VibrationEffect.Composition.PRIMITIVE_TICK,
	)
	if (!vibrator.areAllPrimitivesSupported(*primitives)) {
		return
	}
	vibrator.vibrate(
		VibrationEffect.startComposition()
			.addPrimitive(VibrationEffect.Composition.PRIMITIVE_SLOW_RISE, 0.45f)
			.addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_FALL, 0.4f)
			.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.7f, 90)
			.compose(),
	)
}
