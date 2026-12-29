package org.koitharu.kotatsu.settings.about.changelog

import android.os.Bundle
import android.view.View
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePaddingRelative
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.util.ext.end
import org.koitharu.kotatsu.core.util.ext.padTopBar
import org.koitharu.kotatsu.core.util.ext.start
import org.koitharu.kotatsu.core.util.ext.systemBarsInsets
import org.koitharu.kotatsu.databinding.ActivityStatsBinding
import org.koitharu.kotatsu.settings.compose.DropSauceTheme

/** What an update brought, or the whole changelog when opened from the About settings. */
@AndroidEntryPoint
class WhatsNewActivity : BaseActivity<ActivityStatsBinding>() {

	private val viewModel: WhatsNewViewModel by viewModels()

	private val bottomInset = mutableIntStateOf(0)

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setContentView(ActivityStatsBinding.inflate(layoutInflater)) // the same app bar and Compose content
		setDisplayHomeAsUp(isEnabled = true, showUpAsClose = false)
		setTitle(if (intent.hasExtra(AppRouter.KEY_VERSION)) R.string.whats_new else R.string.changelog)
		viewBinding.composeView.setViewCompositionStrategy(
			ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
		)
		viewBinding.composeView.setContent {
			DropSauceTheme {
				val releases by viewModel.releases.collectAsState()
				val error by viewModel.error.collectAsState()
				WhatsNewScreen(
					releases = releases,
					error = error,
					bottomInset = with(LocalDensity.current) { bottomInset.intValue.toDp() },
					onRetry = viewModel::load,
				)
			}
		}
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val bars = insets.systemBarsInsets
		viewBinding.appbar.padTopBar(bars)
		viewBinding.composeView.updatePaddingRelative(start = bars.start(v), end = bars.end(v))
		bottomInset.intValue = bars.bottom
		return insets
	}
}
