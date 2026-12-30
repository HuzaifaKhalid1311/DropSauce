package org.koitharu.kotatsu.scrobbling.kitsu.ui

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.core.ui.compose.CollapsingComposeActivity
import org.koitharu.kotatsu.core.util.ext.MutableEventFlow
import org.koitharu.kotatsu.core.util.ext.call
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import org.koitharu.kotatsu.scrobbling.kitsu.data.KitsuRepository
import javax.inject.Inject

@AndroidEntryPoint
class KitsuAuthActivity : CollapsingComposeActivity() {

	private val viewModel by viewModels<KitsuAuthViewModel>()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setPageContent { bottomInset ->
			val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
			KitsuAuthScreen(bottomInset, isLoading, viewModel::signIn)
		}
		viewModel.onError.observeEvent(this, SnackbarErrorObserver(viewBinding.composeView, null))
		viewModel.onSignedIn.observeEvent(this) {
			router.openScrobblerSettings(ScrobblerService.KITSU)
			finishAfterTransition()
		}
	}
}

@HiltViewModel
class KitsuAuthViewModel @Inject constructor(
	private val repository: KitsuRepository,
) : BaseViewModel() {

	val onSignedIn = MutableEventFlow<Unit>()
	private var signInJob: Job? = null

	fun signIn(email: String, password: String) {
		if (signInJob?.isActive == true) return
		signInJob = launchLoadingJob(Dispatchers.Default) {
			repository.signIn(email, password)
			onSignedIn.call(Unit)
		}
	}
}
