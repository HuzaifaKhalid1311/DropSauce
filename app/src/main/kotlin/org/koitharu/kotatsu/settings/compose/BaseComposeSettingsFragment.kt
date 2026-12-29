package org.koitharu.kotatsu.settings.compose

import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.MenuProvider
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.material.appbar.AppBarLayout
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner
import org.koitharu.kotatsu.settings.SettingsActivity

/**
 * Common base for any Compose-hosted settings screen: subclasses only draw their [Content].
 *
 * - Pushes the screen's title up to the host activity's MaterialToolbar in `onCreate`/`onStart`/
 *   `onResume`, synchronously — no SideEffect race.
 * - Provides [addToolbarMenuProvider] so toolbar icons appear/disappear on frame 0 of fragment
 *   transitions instead of waiting ~300ms for `MaterialSharedAxis` animations to finish.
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
	 * Registers a toolbar [MenuProvider] gated on whether this fragment is currently the active
	 * destination in its container. Without this, `Lifecycle.State.RESUMED` delays incoming icons
	 * until after `MaterialSharedAxis` finishes (~300ms), while bare `viewLifecycleOwner` keeps
	 * outgoing icons alive during the exit animation (shrinking the toolbar title width and
	 * causing long titles like "Check for new chapters" to briefly ellipsize).
	 */
	protected fun addToolbarMenuProvider(provider: MenuProvider) {
		val host = requireActivity()
		val owner = viewLifecycleOwner
		val fm = parentFragmentManager
		fun isActive(): Boolean {
			if (!isAdded || isRemoving || isDetached || view == null) return false
			val containerId = id
			if (containerId == View.NO_ID) return true
			return fm.findFragmentById(containerId) === this
		}
		val gated = object : MenuProvider {
			override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
				if (isActive()) provider.onCreateMenu(menu, menuInflater)
			}

			override fun onPrepareMenu(menu: Menu) {
				if (isActive()) provider.onPrepareMenu(menu)
			}

			override fun onMenuItemSelected(menuItem: MenuItem): Boolean =
				isActive() && provider.onMenuItemSelected(menuItem)

			override fun onMenuClosed(menu: Menu) {
				if (isActive()) provider.onMenuClosed(menu)
			}
		}
		host.addMenuProvider(gated, owner)
		val backStackListener = FragmentManager.OnBackStackChangedListener {
			host.invalidateMenu()
		}
		fm.addOnBackStackChangedListener(backStackListener)
		owner.lifecycle.addObserver(
			object : DefaultLifecycleObserver {
				override fun onStart(owner: LifecycleOwner) = host.invalidateMenu()
				override fun onResume(owner: LifecycleOwner) = host.invalidateMenu()
				override fun onPause(owner: LifecycleOwner) = host.invalidateMenu()
				override fun onDestroy(owner: LifecycleOwner) {
					fm.removeOnBackStackChangedListener(backStackListener)
				}
			},
		)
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
