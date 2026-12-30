package org.koitharu.kotatsu.settings.about.changelog

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.ui.compose.CollapsingComposeActivity

/** What an update brought, or the whole changelog when opened from the About settings. */
@AndroidEntryPoint
class WhatsNewActivity : CollapsingComposeActivity() {

	override val isListPage: Boolean
		get() = false

	private val viewModel: WhatsNewViewModel by viewModels()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setTitle(if (intent.hasExtra(AppRouter.KEY_VERSION)) R.string.whats_new else R.string.changelog)
		setPageContent { bottomInset ->
			val releases by viewModel.releases.collectAsState()
			val error by viewModel.error.collectAsState()
			WhatsNewScreen(
				releases = releases,
				error = error,
				bottomInset = bottomInset,
				onRetry = viewModel::load,
			)
		}
	}
}
