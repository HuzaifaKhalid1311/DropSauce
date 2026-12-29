package org.koitharu.kotatsu.tracker.ui.debug

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.os.NetworkState
import org.koitharu.kotatsu.core.ui.compose.CollapsingComposeActivity
import javax.inject.Inject

@AndroidEntryPoint
class TrackerDebugActivity : CollapsingComposeActivity() {

	@Inject
	lateinit var imageLoader: ImageLoader

	@Inject
	lateinit var networkState: NetworkState

	private val viewModel by viewModels<TrackerDebugViewModel>()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setPageContent { bottomInset ->
			val items by viewModel.content.collectAsStateWithLifecycle()
			TrackerDebugScreen(
				items = items,
				imageLoader = imageLoader,
				networkState = networkState,
				bottomInset = bottomInset,
				onItemClick = { router.openDetails(it.manga) },
			)
		}
	}
}
