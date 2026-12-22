package org.koitharu.kotatsu.settings.storage.directories

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.os.OpenDocumentTreeHelper
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.ui.util.anchorAboveNav
import org.koitharu.kotatsu.core.util.ext.listInsets
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.tryLaunch
import org.koitharu.kotatsu.databinding.ActivityStatsBinding
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import org.koitharu.kotatsu.settings.storage.RequestStorageManagerPermissionContract

@AndroidEntryPoint
class MangaDirectoriesActivity : BaseActivity<ActivityStatsBinding>(), AppBarOwner {

	override val appBar: AppBarLayout get() = viewBinding.appbar

	private val viewModel: MangaDirectoriesViewModel by viewModels()
	private val bottomInset = mutableIntStateOf(0)
	private val expandedHeight = mutableIntStateOf(0)

	private val pickFileTreeLauncher = OpenDocumentTreeHelper(
		activityResultCaller = this,
		flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
			or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
			or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
	) {
		if (it != null) viewModel.onCustomDirectoryPicked(it)
	}
	private val permissionRequestLauncher = registerForActivityResult(
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
			RequestStorageManagerPermissionContract()
		} else {
			ActivityResultContracts.RequestPermission()
		},
	) {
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
		setContentView(ActivityStatsBinding.inflate(layoutInflater))
		setDisplayHomeAsUp(isEnabled = true, showUpAsClose = false)
		if (resources.configuration.screenHeightDp < 480) appBar.setExpanded(false, false)
		appBar.addOnOffsetChangedListener(AppBarLayout.OnOffsetChangedListener { bar, offset ->
			expandedHeight.intValue = (bar.totalScrollRange + offset).coerceAtLeast(0)
		})

		viewBinding.composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		viewBinding.composeView.setContent {
			DropSauceTheme {
				val items by viewModel.items.collectAsStateWithLifecycle()
				val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
				val bottom = with(LocalDensity.current) { (bottomInset.intValue + expandedHeight.intValue).toDp() }
				MangaDirectoriesScreen(
					items = items,
					isLoading = isLoading,
					bottomInset = bottom,
					onRemoveClick = viewModel::onRemoveClick,
					onAddClick = ::onAddDirectoryClick,
				)
			}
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

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
			.listInsets(resources)
		appBar.updatePadding(left = bars.left, top = bars.top, right = bars.right)
		viewBinding.composeView.updatePadding(left = bars.left, right = bars.right)
		bottomInset.intValue = maxOf(bars.bottom, insets.getInsets(WindowInsetsCompat.Type.ime()).bottom)
		return insets
	}
}
