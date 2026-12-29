package org.koitharu.kotatsu.core.ui.compose

import android.os.Bundle
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.Dp
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.android.material.appbar.AppBarLayout
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.util.ext.listInsets
import org.koitharu.kotatsu.databinding.ActivityStatsBinding
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner
import org.koitharu.kotatsu.settings.compose.DropSauceTheme

/** A page of its own with the collapsing title bar on top of Compose content. */
abstract class CollapsingComposeActivity : BaseActivity<ActivityStatsBinding>(), AppBarOwner {

	final override val appBar: AppBarLayout get() = viewBinding.appbar
	private val bottomInset = mutableIntStateOf(0)
	private val expandedHeight = mutableIntStateOf(0)

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setContentView(ActivityStatsBinding.inflate(layoutInflater))
		setDisplayHomeAsUp(isEnabled = true, showUpAsClose = false)
		if (resources.configuration.screenHeightDp < 480) appBar.setExpanded(false, false)
		// CoordinatorLayout measures the scrolling view with the bar collapsed. Keep floating
		// actions above the real bottom edge even on a short list with the title expanded.
		appBar.addOnOffsetChangedListener(AppBarLayout.OnOffsetChangedListener { bar, offset ->
			expandedHeight.intValue = (bar.totalScrollRange + offset).coerceAtLeast(0)
		})
		viewBinding.composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
	}

	/** [content] gets the space it has to keep free at the bottom. */
	protected fun setPageContent(content: @Composable (Dp) -> Unit) {
		viewBinding.composeView.setContent {
			DropSauceTheme {
				content(with(LocalDensity.current) { (bottomInset.intValue + expandedHeight.intValue).toDp() })
			}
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
