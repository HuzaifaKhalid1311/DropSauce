package org.koitharu.kotatsu.reader.ui.colorfilter

import android.os.Bundle
import android.view.View
import androidx.activity.viewModels
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.WindowInsetsCompat
import coil3.ImageLoader
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.os.NetworkState
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.databinding.ActivitySearchBinding
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import javax.inject.Inject

@AndroidEntryPoint
class ColorFilterConfigActivity : BaseActivity<ActivitySearchBinding>() {

	@Inject
	lateinit var coil: ImageLoader

	@Inject
	lateinit var networkState: NetworkState

	private val viewModel: ColorFilterConfigViewModel by viewModels()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setContentView(ActivitySearchBinding.inflate(layoutInflater))
		viewBinding.composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		viewBinding.composeView.setContent {
			DropSauceTheme {
				ColorFilterConfigScreen(
					viewModel = viewModel,
					imageLoader = coil,
					networkState = networkState,
					onCloseClick = ::dispatchNavigateUp,
					onDoneClick = ::showSaveConfirmation,
				)
			}
		}
		onBackPressedDispatcher.addCallback(ColorFilterConfigBackPressedDispatcher(this, viewModel))
		viewModel.onDismiss.observeEvent(this) {
			finishAfterTransition()
		}
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
		viewBinding.root.setPadding(bars.left, bars.top, bars.right, bars.bottom)
		return insets
	}

	fun showSaveConfirmation() {
		showConfirmDialog(
			context = this,
			icon = R.drawable.ic_save,
			title = getString(R.string.apply),
			message = getString(R.string.color_correction_apply_text),
			confirmLabel = getString(R.string.this_manga),
			secondaryLabel = getString(R.string.globally),
			onSecondary = viewModel::saveGlobally,
			onConfirm = viewModel::save,
		)
	}
}
