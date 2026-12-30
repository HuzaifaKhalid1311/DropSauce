package org.koitharu.kotatsu.core.ui.compose

import android.os.Bundle
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.WindowInsetsCompat
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.ui.topbar.TopBarPage
import org.koitharu.kotatsu.core.ui.topbar.TopBarState
import org.koitharu.kotatsu.core.util.ext.listInsets
import org.koitharu.kotatsu.core.util.ext.systemBarsInsets
import org.koitharu.kotatsu.settings.compose.DropSauceTheme

/** Puts the screen into a CoordinatorLayout, which is what lets its snackbars be swiped away. */
fun ComposeView.withSwipeableSnackbars() = CoordinatorLayout(context).also {
	it.addView(this, CoordinatorLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
}

/** A page of its own in Compose: the collapsing top bar, whose state is [bar], and content below it. */
abstract class CollapsingComposeActivity : BaseActivity() {

	/**
	 * Rows don't get too long on big screens, screens with little height start with the bar collapsed, and the page
	 * keeps clear of the keyboard. Not a constructor parameter: Hilt can't deal with default values there.
	 */
	protected open val isListPage: Boolean
		get() = true

	protected lateinit var bar: TopBarState
		private set

	private val bottomInset = mutableIntStateOf(0)

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		bar = createBar()
		if (isListPage && resources.configuration.screenHeightDp < 480) {
			bar.setExpanded(isExpanded = false, isAnimated = false)
		}
		setContentView(composeView.withSwipeableSnackbars())
	}

	protected open fun createBar(): TopBarState = createTopBar()

	/** [content] gets the space it has to keep free at the bottom. */
	protected fun setPageContent(content: @Composable (Dp) -> Unit) {
		composeView.setContent {
			DropSauceTheme {
				TopBarPage(bar) {
					content(with(LocalDensity.current) { bottomInset.intValue.toDp() })
				}
			}
		}
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val bars = if (isListPage) {
			insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
				.listInsets(resources)
		} else {
			insets.systemBarsInsets
		}
		bar.insets = bars
		val keyboard = if (isListPage) insets.getInsets(WindowInsetsCompat.Type.ime()).bottom else 0
		bottomInset.intValue = maxOf(bars.bottom, keyboard)
		return insets
	}
}
