package org.koitharu.kotatsu.main.ui

import android.view.View
import androidx.annotation.AnimatorRes
import androidx.annotation.IdRes
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.bookmarks.ui.AllBookmarksFragment
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.NavItem
import org.koitharu.kotatsu.core.ui.compose.ComposePageFragment
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import org.koitharu.kotatsu.explore.ui.ExploreFragment
import org.koitharu.kotatsu.favourites.ui.container.FavouritesContainerFragment
import org.koitharu.kotatsu.history.ui.HistoryListFragment
import org.koitharu.kotatsu.local.ui.LocalListFragment
import org.koitharu.kotatsu.main.ui.nav.BottomNavView
import org.koitharu.kotatsu.main.ui.nav.NavBarState
import org.koitharu.kotatsu.suggestions.ui.SuggestionsFragment
import org.koitharu.kotatsu.tracker.ui.feed.FeedFragment
import org.koitharu.kotatsu.core.ui.util.PredictiveBackCallback
import org.koitharu.kotatsu.tracker.ui.updates.UpdatesFragment
import java.util.LinkedList
import com.google.android.material.R as materialR

class MainNavigationDelegate(
	private val navBar: View,
	private val navState: NavBarState,
	private val fragmentManager: FragmentManager,
	private val settings: AppSettings,
) : PredictiveBackCallback(false) {

	private val listeners = LinkedList<OnFragmentChangedListener>()
	private val isRail = navBar !is BottomNavView

	var onExploreReselected: (() -> Unit)? = null

	// Tabs are kept alive (see [setPrimaryFragment]); the "primary" one is whichever tab fragment
	// is currently shown (not hidden). All others stay added but hidden + capped to STARTED.
	val primaryFragment: Fragment?
		get() = fragmentManager.fragments.lastOrNull {
			it.isAdded && !it.isHidden && getItemId(it) != 0
		}

	init {
		navState.onItemClick = ::selectItem
		navState.onItemReselected = ::onNavigationItemReselected
		navState.onExpandClick = { setNavbarIsExpanded(!navState.isExpanded) }
	}

	private fun selectItem(@IdRes itemId: Int) {
		if (itemId == navState.selectedId) {
			onNavigationItemReselected(itemId)
		} else if (onNavigationItemSelected(itemId)) {
			navState.selectedId = itemId
			navBar.hapticFeedback(HapticEffect.CONFIRM)
		}
	}

	private fun onNavigationItemReselected(@IdRes itemId: Int) {
		if (itemId == R.id.nav_explore) {
			onExploreReselected?.invoke()
		} else {
			(primaryFragment as? ComposePageFragment)?.scrollToTop(smooth = true)
		}
	}

	override val backPreviewTarget: View?
		get() = navBar.rootView?.findViewById(android.R.id.content)

	override fun onBackConfirmed() {
		selectItem(firstItemId() ?: return)
	}

	fun onCreate(lifecycleOwner: LifecycleOwner) {
		// Set before the first frame; observeSettings only gets there after it.
		navState.isLabeled = settings.isNavLabelsVisible
		(navBar as? BottomNavView)?.isFloating = !settings.isLegacyNavigationBar
		observeSettings(lifecycleOwner)
		val fragment = primaryFragment
		if (fragment != null) {
			normalizeFragmentLifecycles(fragment)
			onFragmentChanged(fragment, fromUser = false)
			selectNavItemSilently(getItemId(fragment))
		} else {
			onNavigationItemSelected(navState.selectedId)
		}
	}

	fun observeTitle() = callbackFlow {
		val listener = OnFragmentChangedListener { f, _, _ ->
			trySendBlocking(getItemId(f))
		}
		addOnFragmentChangedListener(listener)
		awaitClose { removeOnFragmentChangedListener(listener) }
	}.map {
		navState.findItem(it)?.let { item -> navBar.context.getString(item.title) }
	}

	fun setCounter(item: NavItem, counter: Int) {
		navState.setBadge(item.id, counter)
	}

	fun syncSelectedItem() {
		val fragment = primaryFragment ?: return
		onFragmentChanged(fragment, fromUser = false)
		selectNavItemSilently(getItemId(fragment))
	}

	private fun selectNavItemSilently(@IdRes itemId: Int) {
		if (navState.findItem(itemId) != null) {
			navState.selectedId = itemId
		}
	}

	fun setItemVisibility(@IdRes itemId: Int, isVisible: Boolean) {
		if (navState.findItem(itemId) == null) return
		navState.setItemVisible(itemId, isVisible)
		if (itemId == navState.selectedId && !isVisible) {
			selectItem(firstItemId() ?: return)
		}
	}

	fun addOnFragmentChangedListener(listener: OnFragmentChangedListener) {
		listeners.add(listener)
	}

	fun removeOnFragmentChangedListener(listener: OnFragmentChangedListener) {
		listeners.remove(listener)
	}

	private fun onNavigationItemSelected(@IdRes itemId: Int): Boolean {
		val newFragment = when (itemId) {
			R.id.nav_history -> HistoryListFragment::class.java
			R.id.nav_favorites -> FavouritesContainerFragment::class.java
			R.id.nav_explore -> ExploreFragment::class.java
			R.id.nav_feed -> FeedFragment::class.java
			R.id.nav_local -> LocalListFragment::class.java
			R.id.nav_suggestions -> SuggestionsFragment::class.java
			R.id.nav_bookmarks -> AllBookmarksFragment::class.java
			R.id.nav_updated -> UpdatesFragment::class.java
			else -> return false
		}
		if (!setPrimaryFragment(newFragment, itemId)) {
			// probably already selected
			onNavigationItemReselected(itemId)
		}
		return true
	}

	private fun getItemId(fragment: Fragment) = when (fragment) {
		is HistoryListFragment -> R.id.nav_history
		is FavouritesContainerFragment -> R.id.nav_favorites
		is ExploreFragment -> R.id.nav_explore
		is FeedFragment -> R.id.nav_feed
		is LocalListFragment -> R.id.nav_local
		is SuggestionsFragment -> R.id.nav_suggestions
		is AllBookmarksFragment -> R.id.nav_bookmarks
		is UpdatesFragment -> R.id.nav_updated
		else -> 0
	}

	private fun setPrimaryFragment(fragmentClass: Class<out Fragment>, @IdRes itemId: Int): Boolean {
		if (fragmentManager.isStateSaved || fragmentClass.isInstance(primaryFragment)) {
			return false
		}
		// Each tab is added once and then kept alive for the rest of the session: switching tabs
		// hides the current fragment and shows the target instead of destroying/recreating it. This
		// preserves the fragment's ViewModel, loaded content and scroll position, so returning to a
		// tab is instant instead of triggering a full reload. Hidden tabs are capped at STARTED so
		// their RESUMED-bound menu providers stay inactive and don't leak into the visible toolbar.
		val tag = fragmentClass.name
		val current = primaryFragment
		val transition = resolveTabTransition(current, itemId)
		val transaction = fragmentManager.beginTransaction()
			.setReorderingAllowed(true)
		if (transition != TabTransition.NONE) {
			transaction.setCustomAnimations(transition.enterAnimator, transition.exitAnimator)
		}
		if (current != null) {
			transaction.hide(current)
			transaction.setMaxLifecycle(current, Lifecycle.State.STARTED)
		}
		val existing = fragmentManager.findFragmentByTag(tag)
		val shownFragment: Fragment
		if (existing != null) {
			shownFragment = existing
			// Its view still holds the end state of the slide-out it was hidden with.
			existing.view?.run {
				alpha = 1f
				translationX = 0f
				translationY = 0f
				scaleX = 1f
				scaleY = 1f
			}
			transaction.show(existing)
		} else {
			shownFragment = instantiateFragment(fragmentClass)
			transaction.add(R.id.container, shownFragment, tag)
		}
		if (shownFragment is FavouritesContainerFragment && transition != TabTransition.NONE) {
			shownFragment.isTabsAttachDeferred = true
		}
		transaction.setMaxLifecycle(shownFragment, Lifecycle.State.RESUMED)
		transaction.runOnCommit {
			val shown = primaryFragment ?: shownFragment
			// Tabs are kept alive, so the list would otherwise retain its previous scroll position.
			// Reset it to the top so every tab always opens at the top. Done here, before the first
			// frame is drawn (and while the fade-in is still near-transparent), so there's no visible jump.
			(shown as? ComposePageFragment)?.scrollToTop(smooth = false)
			onFragmentChanged(shown, fromUser = true, transition)
		}
		transaction.commit()
		return true
	}

	// Content slides along the nav bar's axis, towards where the newly selected item sits.
	private fun resolveTabTransition(current: Fragment?, @IdRes targetItemId: Int): TabTransition {
		if (current == null || !navBar.isLaidOut || !navBar.context.isAnimationsEnabled) {
			return TabTransition.NONE
		}
		val visibleItems = navState.items.map { it.id }
		val isForward = visibleItems.indexOf(targetItemId) >= visibleItems.indexOf(getItemId(current))
		return when {
			isRail -> if (isForward) TabTransition.UP else TabTransition.DOWN
			isForward != (navBar.layoutDirection == View.LAYOUT_DIRECTION_RTL) -> TabTransition.LEFT
			else -> TabTransition.RIGHT
		}
	}

	/**
	 * Re-applies the correct max lifecycle to retained tab fragments after the activity is recreated
	 * (configuration change or process death). [androidx.fragment.app.FragmentTransaction.setMaxLifecycle]
	 * state is not persisted, so without this every restored tab would come back RESUMED — keeping
	 * hidden tabs' menu providers and observers active behind the visible one.
	 */
	private fun normalizeFragmentLifecycles(active: Fragment) {
		if (fragmentManager.isStateSaved) {
			return
		}
		val transaction = fragmentManager.beginTransaction().setReorderingAllowed(true)
		var hasChanges = false
		for (f in fragmentManager.fragments) {
			if (getItemId(f) == 0) {
				continue
			}
			transaction.setMaxLifecycle(
				f,
				if (f === active) Lifecycle.State.RESUMED else Lifecycle.State.STARTED,
			)
			hasChanges = true
		}
		if (hasChanges) {
			transaction.commitNow()
		}
	}

	private fun onFragmentChanged(
		fragment: Fragment,
		fromUser: Boolean,
		transition: TabTransition = TabTransition.NONE,
	) {
		isEnabled = getItemId(fragment) != firstItemId()
		listeners.forEach { it.onFragmentChanged(fragment, fromUser, transition) }
	}

	private fun instantiateFragment(fragmentClass: Class<out Fragment>): Fragment {
		val classLoader = navBar.context.classLoader
		return fragmentManager.fragmentFactory.instantiate(classLoader, fragmentClass.name)
	}

	private fun observeSettings(lifecycleOwner: LifecycleOwner) {
		settings.observe(
			AppSettings.KEY_TRACKER_ENABLED,
			AppSettings.KEY_SUGGESTIONS,
			AppSettings.KEY_NAV_LABELS,
			AppSettings.KEY_NAV_LEGACY,
		)
			.onEach {
				setItemVisibility(R.id.nav_suggestions, settings.isSuggestionsEnabled)
				setItemVisibility(R.id.nav_feed, settings.isTrackerEnabled)
				setNavbarIsLabeled(settings.isNavLabelsVisible)
				(navBar as? BottomNavView)?.isFloating = !settings.isLegacyNavigationBar
			}.launchIn(lifecycleOwner.lifecycleScope)
	}

	private fun firstItemId(): Int? = navState.items.firstOrNull()?.id

	private fun setNavbarIsLabeled(value: Boolean) {
		navState.isLabeled = value
		if (!value) {
			setNavbarIsExpanded(false)
		}
	}

	private fun setNavbarIsExpanded(value: Boolean) {
		if (navState.isExpanded == value) {
			return
		}
		navState.isExpanded = value
		@Suppress("DEPRECATION")
		navBar.announceForAccessibility(
			navBar.resources.getString(
				if (value) materialR.string.nav_rail_expanded_a11y_label else materialR.string.nav_rail_collapsed_a11y_label,
			),
		)
	}

	/** Direction the content moves in on a tab switch; [slideX]/[slideY] are that direction as a unit vector. */
	enum class TabTransition(
		@AnimatorRes val enterAnimator: Int,
		@AnimatorRes val exitAnimator: Int,
		val slideX: Int,
		val slideY: Int,
	) {
		NONE(0, 0, 0, 0),
		LEFT(R.animator.nav_tab_enter_from_right, R.animator.nav_tab_exit_to_left, -1, 0),
		RIGHT(R.animator.nav_tab_enter_from_left, R.animator.nav_tab_exit_to_right, 1, 0),
		UP(R.animator.nav_tab_enter_from_bottom, R.animator.nav_tab_exit_to_top, 0, -1),
		DOWN(R.animator.nav_tab_enter_from_top, R.animator.nav_tab_exit_to_bottom, 0, 1),
	}

	fun interface OnFragmentChangedListener {

		fun onFragmentChanged(fragment: Fragment, fromUser: Boolean, transition: TabTransition)
	}

	companion object {

		const val MAX_ITEM_COUNT = 6

		/** Past this many, the main screen sections list warns the bar may get cramped. */
		const val COMFORTABLE_ITEM_COUNT = 4
	}
}
