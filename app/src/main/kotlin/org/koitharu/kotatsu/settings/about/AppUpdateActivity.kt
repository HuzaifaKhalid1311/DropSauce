package org.koitharu.kotatsu.settings.about

import android.Manifest
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.core.content.ContextCompat
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.BuildConfig
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.compose.CollapsingComposeActivity
import org.koitharu.kotatsu.core.util.FileSize
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.settings.about.changelog.toReleaseNotes
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@AndroidEntryPoint
class AppUpdateActivity : CollapsingComposeActivity() {

	override val isListPage: Boolean
		get() = false

	private val viewModel: AppUpdateViewModel by viewModels()
	private lateinit var downloadReceiver: UpdateDownloadReceiver
	private var isAutoDownloadStarted = false

	private val errorText = mutableStateOf<String?>(null)

	private val permissionRequest = registerForActivityResult(
		ActivityResultContracts.RequestPermission(),
	) {
		if (it) {
			viewModel.startDownload()
		} else {
			openInBrowser()
		}
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setTitle(R.string.update_available)
		downloadReceiver = UpdateDownloadReceiver(viewModel)

		ContextCompat.registerReceiver(
			this,
			downloadReceiver,
			IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
			ContextCompat.RECEIVER_EXPORTED,
		)
		viewModel.onError.observeEvent(this) { e ->
			errorText.value = e.getDisplayMessage(resources)
		}
		viewModel.onDownloadDone.observeEvent(this) { intent ->
			try {
				startActivity(intent)
			} catch (e: ActivityNotFoundException) {
				e.printStackTraceDebug()
			}
		}

		setPageContent { bottomInset ->
			Box {
				Changelog(bottomInset)
				ActionDock(bottomInset, Modifier.align(Alignment.BottomCenter))
			}
		}
	}

	@Composable
	private fun Changelog(bottomInset: Dp) {
		val version by viewModel.nextVersion.collectAsState()
		val fetchError by viewModel.fetchError.collectAsState()
		val isDownloading by viewModel.isDownloading.collectAsState()

		LaunchedEffect(version) {
			if (version != null &&
				intent?.getBooleanExtra(AppRouter.KEY_AUTO_DOWNLOAD, false) == true &&
				!isAutoDownloadStarted
			) {
				isAutoDownloadStarted = true
				doUpdate()
			}
		}

		val release = remember(version) {
			version?.let { v ->
				val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
					.withZone(ZoneId.systemDefault())
				val date = runCatching { formatter.format(Instant.parse(v.publishedAt)) }.getOrDefault("")
				v.toReleaseNotes(date)
			}
		}
		val apkSizeText = remember(version) {
			version?.takeIf { it.apkSize > 0L }?.let { FileSize.BYTES.format(this, it.apkSize) }.orEmpty()
		}

		AppUpdateContent(
			release = release,
			currentVersion = BuildConfig.VERSION_NAME,
			apkSizeText = apkSizeText,
			isDownloading = isDownloading,
			fetchError = fetchError,
			bottomInset = bottomInset,
			onRetryFetch = viewModel::fetchUpdate,
		)
	}

	/** Stays above the navigation bar while the changelog scrolls behind it. */
	@Composable
	private fun ActionDock(bottomInset: Dp, modifier: Modifier) {
		val version by viewModel.nextVersion.collectAsState()
		val isDownloading by viewModel.isDownloading.collectAsState()
		val downloadProgress by viewModel.downloadProgress.collectAsState()
		val downloadState by viewModel.downloadState.collectAsState()
		val installIntent by viewModel.installIntent.collectAsState()
		if (version != null) {
			val stateError = when (downloadState) {
				DownloadManager.STATUS_FAILED -> getString(R.string.error_occurred)
				DownloadManager.STATUS_PAUSED -> getString(R.string.downloads_paused)
				else -> null
			}
			UpdateActionDock(
				isDownloading = isDownloading,
				downloadProgress = downloadProgress,
				isReadyToInstall = installIntent != null,
				errorMessage = stateError ?: errorText.value,
				bottomInset = bottomInset,
				onUpdateClick = ::doUpdate,
				onCancelDownload = {
					errorText.value = null
					viewModel.cancelDownload()
				},
				modifier = modifier,
			)
		}
	}

	override fun onDestroy() {
		unregisterReceiver(downloadReceiver)
		super.onDestroy()
	}

	private fun doUpdate() {
		errorText.value = null
		viewModel.installIntent.value?.let { intent ->
			try {
				startActivity(intent)
			} catch (e: Exception) {
				errorText.value = e.getDisplayMessage(resources)
			}
			return
		}
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
			permissionRequest.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
		} else {
			viewModel.startDownload()
		}
	}

	private fun openInBrowser() {
		val latestVersion = viewModel.nextVersion.value ?: return
		if (!router.openExternalBrowser(latestVersion.url, getString(R.string.open_in_browser))) {
			Snackbar.make(composeView, R.string.operation_not_supported, Snackbar.LENGTH_SHORT).show()
		}
	}

	private class UpdateDownloadReceiver(
		private val viewModel: AppUpdateViewModel,
	) : BroadcastReceiver() {

		override fun onReceive(context: Context, intent: Intent) {
			when (intent.action) {
				DownloadManager.ACTION_DOWNLOAD_COMPLETE -> {
					viewModel.onDownloadComplete(intent)
				}
			}
		}
	}
}
