package org.koitharu.kotatsu.settings.compose

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.material.appbar.AppBarLayout
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.ui.topbar.topBar
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner
import org.koitharu.kotatsu.settings.SettingsActivity

/**
 * Common base for any Compose-hosted settings screen: subclasses only draw their [Content].
 *
 * - Pushes the screen's title up to the host activity's top bar in `onCreate`/`onStart`/
 *   `onResume`, synchronously — no SideEffect race.
 * - Provides [addToolbarActions] for buttons in that bar.
 */
abstract class BaseComposeSettingsFragment(
	@StringRes private val titleId: Int,
) : Fragment() {

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		updateTitle()
	}

	final override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = ComposeView(requireContext()).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		setContent {
			DropSauceTheme {
				// A plain `Content()` here would be the ComposeView's own and recurse forever.
				this@BaseComposeSettingsFragment.Content()
			}
		}
	}

	@Composable
	protected abstract fun Content()

	override fun onStart() {
		super.onStart()
		updateTitle()
	}

	override fun onResume() {
		super.onResume()
		updateTitle()
	}

	/** Opens another settings page on top of this one. */
	protected fun openPage(fragmentClass: Class<out Fragment>, args: Bundle? = null) {
		(activity as? SettingsActivity)?.openFragment(fragmentClass, args, isFromRoot = false)
	}

	/**
	 * For a page with something pinned to its bottom. The fragment container is laid out for the
	 * collapsed appbar (ScrollingViewBehavior), so while the appbar is expanded the bottom of the page
	 * is pushed off-screen. This makes up for it with bottom padding equal to the current expansion.
	 */
	protected fun keepBottomOnScreen(view: View) {
		val appBar = (requireActivity() as AppBarOwner).appBar
		val offsetListener = AppBarLayout.OnOffsetChangedListener { bar, verticalOffset ->
			view.updatePadding(bottom = bar.totalScrollRange + verticalOffset)
			// Moved mid-layout (snapping back, the list resizing), the new padding would otherwise wait for the
			// next scroll, leaving the bottom button pushed partly off screen
			if (view.isInLayout) view.post { view.requestLayout() }
		}
		appBar.addOnOffsetChangedListener(offsetListener)
		viewLifecycleOwner.lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onDestroy(owner: LifecycleOwner) = appBar.removeOnOffsetChangedListener(offsetListener)
		})
	}

	/**
	 * Adds buttons to the top bar while this page is the one in front, so they change right as the pages set off.
	 * Once the page is resumed would be too late, and until its view is gone too long.
	 */
	protected fun addToolbarActions(provider: () -> List<MenuAction>) {
		val fm = parentFragmentManager
		topBar?.addActions(viewLifecycleOwner) {
			if (fm.findFragmentById(id) === this) provider() else emptyList()
		}
	}

	private fun updateTitle() {
		if (titleId != 0) {
			val host = activity
			if (host is SettingsActivity && id == R.id.container) {
				host.setSectionTitle(getText(titleId))
			} else {
				host?.setTitle(titleId)
			}
		}
	}
}
