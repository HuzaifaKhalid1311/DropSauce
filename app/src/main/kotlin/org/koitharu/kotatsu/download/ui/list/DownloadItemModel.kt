package org.koitharu.kotatsu.download.ui.list

import android.text.format.DateUtils
import androidx.work.WorkInfo
import kotlinx.coroutines.flow.StateFlow
import org.koitharu.kotatsu.download.ui.list.chapters.DownloadChapter
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.parsers.model.Manga
import java.time.Instant
import java.util.UUID

data class DownloadItemModel(
	val id: UUID,
	val workState: WorkInfo.State,
	val isIndeterminate: Boolean,
	val isPaused: Boolean,
	val manga: Manga?,
	val error: String?,
	val captchaUrl: String? = null,
	val captchaUserAgent: String? = null,
	val max: Int,
	val progress: Int,
	val eta: Long,
	val isStuck: Boolean,
	val timestamp: Instant,
	val chaptersDownloaded: Int,
	val isExpanded: Boolean,
	val chapters: StateFlow<List<DownloadChapter>?>,
) : ListModel {

	val percent: Float
		get() = if (max > 0) (progress / max.toFloat()).coerceIn(0f, 1f) else 0f

	val hasEta: Boolean
		get() = workState == WorkInfo.State.RUNNING && !isPaused && eta > 0L

	val canPause: Boolean
		get() = !workState.isFinished && !isPaused && error == null

	val canResume: Boolean
		get() = !workState.isFinished && isPaused

	val canRetry: Boolean
		get() = workState == WorkInfo.State.FAILED

	val canContinue: Boolean
		get() = workState == WorkInfo.State.CANCELLED

	val isCaptchaError: Boolean
		get() = !captchaUrl.isNullOrEmpty()

	fun getEtaString(): CharSequence? = if (hasEta) {
		DateUtils.getRelativeTimeSpanString(
			eta,
			System.currentTimeMillis(),
			DateUtils.SECOND_IN_MILLIS,
		)
	} else {
		null
	}

	override fun areItemsTheSame(other: ListModel): Boolean {
		return other is DownloadItemModel && other.id == id
	}
}
