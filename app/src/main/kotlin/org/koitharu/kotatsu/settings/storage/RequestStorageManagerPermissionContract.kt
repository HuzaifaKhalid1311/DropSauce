package org.koitharu.kotatsu.settings.storage

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.result.ActivityResultCallback
import androidx.activity.result.ActivityResultCaller
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.core.net.toUri

/** Asks for access to the phone's files: to all of them since Android 11, the storage permission before that. */
fun ActivityResultCaller.registerForStorageAccess(
	callback: ActivityResultCallback<Boolean>,
): ActivityResultLauncher<String> = registerForActivityResult(
	if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
		RequestStorageManagerPermissionContract()
	} else {
		ActivityResultContracts.RequestPermission()
	},
	callback,
)

@RequiresApi(Build.VERSION_CODES.R)
private class RequestStorageManagerPermissionContract : ActivityResultContract<String, Boolean>() {

	override fun createIntent(context: Context, input: String): Intent {
		val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
		intent.addCategory("android.intent.category.DEFAULT")
		intent.data = "package:${context.packageName}".toUri()
		return intent
	}

	override fun parseResult(resultCode: Int, intent: Intent?): Boolean {
		return Environment.isExternalStorageManager()
	}

	override fun getSynchronousResult(context: Context, input: String): SynchronousResult<Boolean>? {
		return if (Environment.isExternalStorageManager()) {
			SynchronousResult(true)
		} else {
			null
		}
	}
}
