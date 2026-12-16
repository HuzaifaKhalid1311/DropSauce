package org.koitharu.kotatsu.settings.about.changelog

import androidx.lifecycle.SavedStateHandle
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.koitharu.kotatsu.BuildConfig
import org.koitharu.kotatsu.core.github.AppUpdateRepository
import org.koitharu.kotatsu.core.github.AppVersion
import org.koitharu.kotatsu.core.github.VersionId
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.list.ui.model.ErrorState
import org.koitharu.kotatsu.list.ui.model.toErrorState
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject

@HiltViewModel
class WhatsNewViewModel @Inject constructor(
	savedStateHandle: SavedStateHandle,
	private val repository: AppUpdateRepository,
) : BaseViewModel() {

	/** The version the user came from; null shows the whole changelog. */
	private val since: String? = savedStateHandle[AppRouter.KEY_VERSION]

	val releases = MutableStateFlow<List<ReleaseNotes>>(emptyList())
	val error = MutableStateFlow<ErrorState?>(null)

	init {
		load()
	}

	fun load() {
		launchLoadingJob(Dispatchers.Default) {
			error.value = null
			runCatchingCancellable {
				repository.getAvailableVersions().sortedByDescending { it.versionId }
			}.onSuccess { versions ->
				val recent = since?.let { versions.installedSince(it, BuildConfig.VERSION_NAME) }.orEmpty()
				show(recent.ifEmpty { versions })
			}.onFailure {
				error.value = it.toErrorState()
			}
		}
	}

	private fun show(list: List<AppVersion>) {
		val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault())
		releases.value = list.map { version ->
			version.toReleaseNotes(
				date = runCatching { formatter.format(Instant.parse(version.publishedAt)) }.getOrDefault(""),
			)
		}
	}
}

/** Every release an update from [since] to [current] brought; just [current] when [since] isn't known (empty). */
internal fun List<AppVersion>.installedSince(since: String, current: String): List<AppVersion> {
	val currentId = VersionId(current)
	return if (since.isEmpty()) {
		filter { it.versionId == currentId }
	} else {
		val sinceId = VersionId(since)
		filter { it.versionId > sinceId && it.versionId <= currentId }
	}
}
