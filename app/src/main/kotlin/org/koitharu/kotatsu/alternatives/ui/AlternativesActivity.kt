package org.koitharu.kotatsu.alternatives.ui

import android.os.Bundle
import android.widget.Toast
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.compose.CollapsingComposeActivity
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.parsers.model.Manga
import javax.inject.Inject

@AndroidEntryPoint
class AlternativesActivity : CollapsingComposeActivity() {

	@Inject
	lateinit var coil: ImageLoader

	private val viewModel by viewModels<AlternativesViewModel>()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setPageContent { bottomInset ->
			val items by viewModel.list.collectAsStateWithLifecycle()
			AlternativesScreen(
				items = items,
				imageLoader = coil,
				bottomInset = bottomInset,
				onMangaClick = { router.openDetails(it) },
				onSourceClick = { router.openSearch(it.source, viewModel.manga.title) },
				onMigrateClick = ::confirmMigration,
			)
		}

		viewModel.onError.observeEvent(this, SnackbarErrorObserver(viewBinding.composeView, null))
		viewModel.onMigrated.observeEvent(this) {
			Toast.makeText(this, R.string.migration_completed, Toast.LENGTH_SHORT).show()
			router.openDetails(it)
			finishAfterTransition()
		}
	}

	private fun confirmMigration(target: Manga) {
		showConfirmDialog(
			context = this,
			icon = R.drawable.ic_swap,
			title = getString(R.string.manga_migration),
			message = getString(
				R.string.migrate_confirmation,
				viewModel.manga.title,
				viewModel.manga.source.getTitle(this),
				target.title,
				target.source.getTitle(this),
			),
			confirmLabel = getString(R.string.migrate),
		) {
			viewModel.migrate(target)
		}
	}
}
