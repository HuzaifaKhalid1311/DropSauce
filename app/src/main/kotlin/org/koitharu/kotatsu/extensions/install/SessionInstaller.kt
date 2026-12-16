package org.koitharu.kotatsu.extensions.install

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.IntentSender
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koitharu.kotatsu.BuildConfig
import org.koitharu.kotatsu.extensions.install.ShizukuExtensionInstaller.InstallResult
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Android's own installer, used the way app stores do: from Android 12 on, an app that DropSauce installed
 * (or DropSauce itself) updates without any prompt. Anything else is confirmed once and is silent after that.
 */
@Singleton
class SessionInstaller @Inject constructor(
	@ApplicationContext private val context: Context,
) {

	/** Xiaomi's installer breaks install sessions, so those phones keep the classic prompt, like in Mihon. */
	val isSupported: Boolean
		get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
			context.packageManager.canRequestPackageInstalls() &&
			runCatching { context.packageManager.getPackageInfo(MIUI_INSTALLER, 0) }.isFailure

	@SuppressLint("NewApi") // checked by isSupported
	fun canUpdateSilently(packageName: String): Boolean = isSupported && (
		packageName == context.packageName || runCatching {
			context.packageManager.getInstallSourceInfo(packageName).installingPackageName
		}.getOrNull() == context.packageName
		)

	/** Without [canPrompt] an install that Android wants confirmed fails with [PackageInstaller.STATUS_PENDING_USER_ACTION]. */
	@SuppressLint("NewApi") // checked by isSupported
	suspend fun install(apk: File, packageName: String, canPrompt: Boolean): InstallResult = withContext(Dispatchers.IO) {
		val installer = context.packageManager.packageInstaller
		var sessionId = 0
		var isInstalled = false
		try {
			val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
				setAppPackageName(packageName)
				setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
			}
			sessionId = installer.createSession(params)
			installer.openSession(sessionId).use { session ->
				session.openWrite("base.apk", 0L, apk.length()).use { output ->
					apk.inputStream().use { it.copyTo(output) }
					session.fsync(output)
				}
				val result = withTimeoutOrNull(if (canPrompt) PROMPT_TIMEOUT_MS else SILENT_TIMEOUT_MS) {
					context.awaitInstallResult(
						action = "$ACTION_INSTALL_RESULT.$sessionId",
						onConfirm = { confirmation: Intent ->
							context.startActivity(confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
						}.takeIf { canPrompt },
						start = session::commit,
					)
				} ?: InstallResult.Failure(PackageInstaller.STATUS_FAILURE_TIMEOUT, null)
				isInstalled = result is InstallResult.Success
				result
			}
		} catch (e: Exception) {
			if (e is kotlinx.coroutines.CancellationException) throw e
			InstallResult.Failure(status = null, message = e.message)
		} finally {
			if (!isInstalled && sessionId != 0) {
				runCatching { installer.abandonSession(sessionId) }
			}
		}
	}

	private companion object {
		const val MIUI_INSTALLER = "com.miui.packageinstaller"
		const val ACTION_INSTALL_RESULT = "${BuildConfig.APPLICATION_ID}.INSTALL_RESULT"
		const val SILENT_TIMEOUT_MS = 180_000L
		const val PROMPT_TIMEOUT_MS = 600_000L
	}
}

/** Hands [start] the sender an install session reports to, and waits for the final result. */
internal suspend fun Context.awaitInstallResult(
	action: String,
	onConfirm: ((Intent) -> Unit)? = null,
	start: (IntentSender) -> Unit,
): InstallResult = suspendCancellableCoroutine { continuation ->
	val receiver = object : BroadcastReceiver() {
		override fun onReceive(context: Context?, intent: Intent) {
			if (!continuation.isActive) return
			val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
			if (status == PackageInstaller.STATUS_PENDING_USER_ACTION && onConfirm != null) {
				val isShown = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
					?.let { runCatching { onConfirm(it) }.isSuccess } == true
				if (isShown) return // the answer arrives as another broadcast
			}
			runCatching { unregisterReceiver(this) }
			continuation.resume(
				if (status == PackageInstaller.STATUS_SUCCESS) {
					InstallResult.Success
				} else {
					InstallResult.Failure(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
				},
			)
		}
	}
	ContextCompat.registerReceiver(this, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
	continuation.invokeOnCancellation {
		runCatching { unregisterReceiver(receiver) }
	}
	try {
		val statusIntent = PendingIntent.getBroadcast(
			this,
			0,
			Intent(action).setPackage(packageName),
			PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
		)
		start(statusIntent.intentSender)
	} catch (e: Exception) {
		runCatching { unregisterReceiver(receiver) }
		if (continuation.isActive) {
			continuation.resume(InstallResult.Failure(status = null, message = e.message))
		}
	}
}
