package org.koitharu.kotatsu.settings.about

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.os.Environment
import androidx.core.net.toUri
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.github.AppUpdateRepository
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.core.util.ext.MutableEventFlow
import org.koitharu.kotatsu.core.util.ext.call
import org.koitharu.kotatsu.list.ui.model.ErrorState
import org.koitharu.kotatsu.list.ui.model.toErrorState
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import javax.inject.Inject

@HiltViewModel
class AppUpdateViewModel @Inject constructor(
	private val repository: AppUpdateRepository,
	@ApplicationContext context: Context,
) : BaseViewModel() {

	val nextVersion = repository.observeAvailableUpdate()
	val fetchError = MutableStateFlow<ErrorState?>(null)
	val isDownloading = MutableStateFlow(false)
	val downloadProgress = MutableStateFlow(-1f)
	val downloadState = MutableStateFlow(DownloadManager.STATUS_PENDING)
	val installIntent = MutableStateFlow<Intent?>(null)
	val onDownloadDone = MutableEventFlow<Intent>()

	private val downloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
	private val appName = context.getString(R.string.app_name)
	@Volatile
	private var currentDownloadId: Long? = null
	private var downloadJob: Job? = null

	init {
		if (nextVersion.value == null) {
			fetchUpdate()
		}
	}

	fun fetchUpdate() {
		launchLoadingJob(Dispatchers.Default) {
			fetchError.value = null
			runCatchingCancellable {
				repository.fetchUpdate()
			}.onFailure {
				fetchError.value = it.toErrorState()
			}
		}
	}

	fun startDownload() {
		if (isDownloading.value) return
		val version = nextVersion.value ?: return
		downloadJob?.cancel()
		downloadJob = launchLoadingJob(Dispatchers.Default) {
			val url = version.apkUrl.toUri()
			val request = DownloadManager.Request(url)
				.setTitle("$appName v${version.name}")
				.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, url.lastPathSegment)
				.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
				.setMimeType("application/vnd.android.package-archive")
			isDownloading.value = true
			downloadProgress.value = -1f
			downloadState.value = DownloadManager.STATUS_PENDING
			installIntent.value = null
			try {
				val downloadId = downloadManager.enqueue(request)
				currentDownloadId = downloadId
				observeDownload(downloadId)
			} finally {
				isDownloading.value = false
			}
		}
	}

	fun cancelDownload() {
		val id = currentDownloadId
		currentDownloadId = null
		downloadJob?.cancel()
		downloadJob = null
		if (id != null) {
			downloadManager.remove(id)
		}
		isDownloading.value = false
		downloadProgress.value = -1f
		downloadState.value = DownloadManager.STATUS_PENDING
		installIntent.value = null
	}

	fun onDownloadComplete(intent: Intent) {
		val downloadId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, 0L)
		if (downloadId == 0L || downloadId != currentDownloadId) {
			return
		}
		launchLoadingJob(Dispatchers.Default) {
			finishDownload(downloadId)
		}
	}

	private fun finishDownload(downloadId: Long) {
		if (downloadId != currentDownloadId || installIntent.value != null) {
			return
		}
		val uri = downloadManager.getUriForDownloadedFile(downloadId) ?: return
		val mimeType = downloadManager.getMimeTypeForDownloadedFile(downloadId)
			?: "application/vnd.android.package-archive"
		@Suppress("DEPRECATION")
		val installerIntent = Intent(Intent.ACTION_INSTALL_PACKAGE)
		installerIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
		installerIntent.setDataAndType(uri, mimeType)
		installerIntent.putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
		installIntent.value = installerIntent
		isDownloading.value = false
		onDownloadDone.call(installerIntent)
	}

	private suspend fun observeDownload(id: Long) {
		val query = DownloadManager.Query()
		query.setFilterById(id)
		while (currentCoroutineContext().isActive) {
			val done = downloadManager.query(query).use { cursor ->
				if (!cursor.moveToFirst()) {
					// Download removed externally (e.g. cancelled from the system notification).
					if (currentDownloadId == id) currentDownloadId = null
					true
				} else {
					val bytesDownloaded = cursor.getLong(
						cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
					)
					val bytesTotal = cursor.getLong(
						cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES),
					)
					downloadProgress.value = if (bytesTotal > 0L) {
						(bytesDownloaded.toFloat() / bytesTotal).coerceIn(0f, 1f)
					} else {
						-1f
					}
					val state = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
					downloadState.value = state
					when (state) {
						DownloadManager.STATUS_SUCCESSFUL -> {
							finishDownload(id)
							true
						}
						DownloadManager.STATUS_FAILED -> true
						else -> false
					}
				}
			}
			if (done) return
			delay(100)
		}
	}
}
