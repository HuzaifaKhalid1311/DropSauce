package org.koitharu.kotatsu.scrobbling.mangaupdates.ui

import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.core.util.ext.MutableEventFlow
import org.koitharu.kotatsu.core.util.ext.call
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.scrobbling.mangaupdates.domain.MangaUpdatesScrobbler
import javax.inject.Inject

@HiltViewModel
class MangaUpdatesAuthViewModel @Inject constructor(
	private val scrobbler: MangaUpdatesScrobbler,
) : BaseViewModel() {

	val error = MutableStateFlow<Throwable?>(null)
	val onSignedIn = MutableEventFlow<Unit>()

	private var loginJob: Job? = null

	fun signIn(username: String, password: String) {
		if (loginJob?.isActive == true) return
		val trimmedUser = username.trim()
		if (trimmedUser.isEmpty() || password.isEmpty()) return
		error.value = null
		loginJob = launchLoadingJob(Dispatchers.Default) {
			runCatchingCancellable {
				scrobbler.login(trimmedUser, password)
			}.onSuccess {
				onSignedIn.call(Unit)
			}.onFailure { e ->
				e.printStackTraceDebug()
				error.value = e
			}
		}
	}

	fun clearError() {
		error.value = null
	}
}
