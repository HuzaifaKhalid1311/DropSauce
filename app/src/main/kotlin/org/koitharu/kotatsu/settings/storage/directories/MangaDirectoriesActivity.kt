package org.koitharu.kotatsu.settings.storage.directories

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.os.OpenDocumentTreeHelper
import org.koitharu.kotatsu.core.ui.compose.CollapsingComposeActivity
import org.koitharu.kotatsu.core.ui.util.anchorAboveNav
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.tryLaunch
import org.koitharu.kotatsu.settings.storage.registerForStorageAccess

@AndroidEntryPoint
class MangaDirectoriesActivity : CollapsingComposeActivity() {

	private val viewModel: MangaDirectoriesViewModel by viewModels()

	private val pickFileTreeLauncher = OpenDocumentTreeHelper(
		activityResultCaller = this,
		flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
			or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
			or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
	) {
		if (it != null) viewModel.onCustomDirectoryPicked(it)
	}
	private val permissionRequestLauncher = registerForStorageAccess {
		if (it) {
			viewModel.updateList()
			if (!pickFileTreeLauncher.tryLaunch(null)) {
				Snackbar.make(
					viewBinding.composeView, R.string.operation_not_supported, Snackbar.LENGTH_SHORT,
				).anchorAboveNav().show()
			}
		}
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setPageContent { bottomInset ->
			val items by viewModel.items.collectAsStateWithLifecycle()
			val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
			MangaDirectoriesScreen(
				items = items,
				isLoading = isLoading,
				bottomInset = bottomInset,
				onRemoveClick = viewModel::onRemoveClick,
				onAddClick = ::onAddDirectoryClick,
			)
		}

		viewModel.onError.observeEvent(
			this,
			SnackbarErrorObserver(viewBinding.root, null, exceptionResolver) {
				if (it) viewModel.updateList()
			},
		)
	}

	private fun onAddDirectoryClick() {
		if (!permissionRequestLauncher.tryLaunch(Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
			Snackbar.make(
				viewBinding.composeView, R.string.operation_not_supported, Snackbar.LENGTH_SHORT,
			).show()
		}
	}
}
