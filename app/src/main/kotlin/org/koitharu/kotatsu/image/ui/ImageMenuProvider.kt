package org.koitharu.kotatsu.image.ui

import android.Manifest
import android.graphics.Bitmap
import android.os.Build
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.snackbar.Snackbar
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.util.ext.isZipUri
import org.koitharu.kotatsu.core.util.ext.tryLaunch

class ImageMenuProvider(
	private val activity: ComponentActivity,
	private val snackbarHost: View,
	private val viewModel: ImageViewModel,
	private val bitmapProvider: () -> Bitmap?,
) {

	private val permissionLauncher = activity.registerForActivityResult(
		ActivityResultContracts.RequestPermission(),
	) { isGranted ->
		if (isGranted) {
			saveImage()
		}
	}

	private val saveLauncher = activity.registerForActivityResult(
		ActivityResultContracts.CreateDocument("image/png"),
	) { uri ->
		val bitmap = bitmapProvider()
		if (uri != null && bitmap != null) {
			viewModel.saveImage(uri, bitmap)
		}
	}

	/** Trigger the save flow directly (e.g. from a button rather than a menu item). */
	fun requestSave() {
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
			permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
		} else {
			saveImage()
		}
	}

	private fun saveImage() {
		val name = activity.intent.data?.let {
			if (it.isZipUri()) {
				it.fragment
			} else {
				it.lastPathSegment
			}?.substringBeforeLast('.')?.plus(".png")
		}
		if (name == null || !saveLauncher.tryLaunch(name)) {
			Snackbar.make(snackbarHost, R.string.operation_not_supported, Snackbar.LENGTH_SHORT).show()
		}
	}
}
