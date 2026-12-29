package org.koitharu.kotatsu.tracker.ui.debug

import androidx.annotation.StringRes
import org.koitharu.kotatsu.parsers.model.Manga
import java.time.Instant

data class TrackDebugItem(
	val manga: Manga,
	val newChapters: Int,
	val lastCheckTime: Instant?,
	val lastResult: Int,
	val lastError: String?,
	@StringRes val skipReasonRes: Int? = null,
)
