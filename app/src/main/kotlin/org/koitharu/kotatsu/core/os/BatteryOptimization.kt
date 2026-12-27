package org.koitharu.kotatsu.core.os

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.result.ActivityResultLauncher
import androidx.core.net.toUri
import org.koitharu.kotatsu.core.util.ext.powerManager
import org.koitharu.kotatsu.core.util.ext.tryLaunch

/** Whether the system still puts the app to sleep in the background, so it makes sense to ask it not to. */
fun Context.isDozeIgnoreAvailable(): Boolean =
	powerManager?.isIgnoringBatteryOptimizations(packageName) == false

/** Returns false when this device has no screen for it. */
@SuppressLint("BatteryLife")
fun Context.requestIgnoreDoze(launcher: ActivityResultLauncher<Intent>): Boolean = !isDozeIgnoreAvailable() ||
	launcher.tryLaunch(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:$packageName".toUri()))
