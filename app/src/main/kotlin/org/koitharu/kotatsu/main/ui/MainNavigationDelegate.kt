package org.koitharu.kotatsu.main.ui

import android.os.Bundle
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.FrameLayout
import androidx.annotation.AnimatorRes
import androidx.annotation.IdRes
import androidx.core.view.isEmpty
import androidx.core.view.isVisible
import androidx.core.view.iterator
import androidx.core.view.size
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.navigation.NavigationBarView
import com.google.android.material.navigationrail.NavigationRailView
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
import org.koitharu.kotatsu.core.ui.util.RecyclerViewOwner
import org.koitharu.kotatsu.core.ui.widgets.FloatingBottomNavigationView
import org.koitharu.kotatsu.core.ui.widgets.SlidingBottomNavigationView
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import org.koitharu.kotatsu.core.util.ext.setContentDescriptionAndTooltip
import org.koitharu.kotatsu.core.util.ext.smoothScrollToTop
import org.koitharu.kotatsu.databinding.NavigationRailFabBinding
import org.koitharu.kotatsu.explore.ui.ExploreFragment
import org.koitharu.kotatsu.favourites.ui.container.FavouritesContainerFragment
import org.koitharu.kotatsu.history.ui.HistoryListFragment
import org.koitharu.kotatsu.local.ui.LocalListFragment
import org.koitharu.kotatsu.suggestions.ui.SuggestionsFragment
import org.koitharu.kotatsu.tracker.ui.feed.FeedFragment
import org.koitharu.kotatsu.core.ui.util.PredictiveBackCallback
import org.koitharu.kotatsu.tracker.ui.updates.UpdatesFragment
import java.util.LinkedList
import com.google.android.material.R as materialR

class MainNavigationDelegate(
	private val navBar: NavigationBarView,
	private val fragmentManager: FragmentManager,
	private val settings: AppSettings,
) : PredictiveBackCallback(false),
	NavigationBarView.OnItemSelectedListener,
	NavigationBarView.OnItemReselectedListener, View.OnClickListener {

	private val listeners = LinkedList<OnFragmentChangedListener>()
	val navRailHeader = (navBar as? NavigationRailView)?.headerView?.let {
		NavigationRailFabBinding.bind(it)
	}

	var onExploreReselected: (() -> Unit)? = null
	var onNavRailExpandedChanged: (() -> Unit)? = null
	private var isSyncingSelection = false

	// Tabs are kept alive (see [setPrimaryFragment]); the "primary" one is whichever tab fragment
	// is currently shown (not hidden). All others stay added but hidden + capped to STARTED.
	val primaryFragment: Fragment?
		get() = fragmentManager.fragments.lastOrNull {
			it.isAdded && !it.isHidden && getItemId(it) != 0
		}

	init {
		navBar.setOnItemSelectedListener(this)
		navBar.setOnItemReselectedListener(this)
		navRailHeader?.run {
			root.updateLayoutParams<FrameLayout.LayoutParams> {
				gravity = Gravity.TOP or Gravity.CENTER
			}
			val horizontalPadding = (navBar as NavigationRailView).itemActiveIndicatorMarginHorizontal
			root.setPadding(horizontalPadding, 0, horizontalPadding, 0)
			buttonExpand.setOnClickListener(this@MainNavigationDelegate)
			buttonExpand.setContentDescriptionAndTooltip(R.string.expand)
			railFab.isExtended = false
			railFab.isAnimationEnabled = false
		}
	}

	override fun onNavigationItemSelected(item: MenuItem): Boolean {
		if (isSyncingSelection) {
			item.isChecked = true
			return true
		}
		return if (onNavigationItemSelected(item.itemId)) {
			item.isChecked = true
			navBar.hapticFeedback(HapticEffect.CONFIRM)
			true
		} else {
			false
		}
	}

	override fun onNavigationItemReselected(item: MenuItem) {
		if (isSyncingSelection) return
		if (item.itemId == R.id.nav_explore) {
			onExploreReselected?.invoke()
			return
		}
		onNavigationItemReselected()
	}

	override fun onClick(v: View) {
		when (v.id) {
			R.id.button_expand -> {
				if (navBar is NavigationRailView) {
					setNavbarIsExpanded(!navBar.isExpanded)
				}
			}
		}
	}

	override val backPreviewTarget: View?
		get() = navBar.rootView?.findViewById(android.R.id.content)

	override fun onBackConfirmed() {
		navBar.selectedItemId = firstItem()?.itemId ?: return
	}

	fun onCreate(lifecycleOwner: LifecycleOwner, savedInstanceState: Bundle?) {
		if (navBar.menu.isEmpty()) {
			createMenu(settings.mainNavItems, navBar.menu)
		}
		(navBar as? FloatingBottomNavigationView)?.let { floating ->
			floating.setComposeItems(settings.mainNavItems)
			floating.setComposeLabeled(settings.isNavLabelsVisible)
			floating.setUseLegacyNavigation(settings.isLegacyNavigationBar)
		}
		observeSettings(lifecycleOwner)
		val fragment = primaryFragment
		if (fragment != null) {
			normalizeFragmentLifecycles(fragment)
			onFragmentChanged(fragment, fromUser = false)
			selectNavItemSilently(getItemId(fragment))
		} else {
			val itemId = if (savedInstanceState == null) {
				firstItem()?.itemId ?: navBar.selectedItemId
			} else {
				navBar.selectedItemId
			}
			onNavigationItemSelected(itemId)
		}
	}

	fun observeTitle() = callbackFlow {
		val listener = OnFragmentChangedListener { f, _, _ ->
			trySendBlocking(getItemId(f))
		}
		addOnFragmentChangedListener(listener)
		awaitClose { removeOnFragmentChangedListener(listener) }
	}.map {
		navBar.menu.findItem(it)?.title
	}

	fun setCounter(item: NavItem, counter: Int) {
		setCounter(item.id, counter)
	}

	fun syncSelectedItem() {
		val fragment = primaryFragment ?: return
		onFragmentChanged(fragment, fromUser = false)
		selectNavItemSilently(getItemId(fragment))
	}

	private fun selectNavItemSilently(@IdRes itemId: Int) {
		if (navBar.selectedItemId == itemId) return
		isSyncingSelection = true
		try {
			navBar.selectedItemId = itemId
		} finally {
			isSyncingSelection = false
		}
	}

	private fun setCounter(@IdRes id: Int, counter: Int) {
		if (counter == 0) {
			navBar.getBadge(id)?.isVisible = false
		} else {
			val badge = navBar.getOrCreateBadge(id)
			if (counter < 0) {
				badge.clearNumber()
			} else {
				badge.number = counter
			}
			badge.isVisible = true
		}
		(navBar as? FloatingBottomNavigationView)?.setComposeBadge(id, counter)
	}

	fun setItemVisibility(@IdRes itemId: Int, isVisible: Boolean) {
		val item = navBar.menu.findItem(itemId) ?: return
		item.isVisible = isVisible
		(navBar as? FloatingBottomNavigationView)?.setComposeItemVisibility(itemId, isVisible)
		if (item.isChecked && !isVisible) {
			navBar.selectedItemId = firstItem()?.itemId ?: return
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
			if (itemId == R.id.nav_explore) {
				onExploreReselected?.invoke()
			} else {
				onNavigationItemReselected()
			}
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
			shown.resetContentToTop()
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
		val visibleItems = navBar.menu.iterator().asSequence().filter { it.isVisible }.map { it.itemId }.toList()
		val isForward = visibleItems.indexOf(targetItemId) >= visibleItems.indexOf(getItemId(current))
		return when {
			navBar is NavigationRailView -> if (isForward) TabTransition.UP else TabTransition.DOWN
			isForward != (navBar.layoutDirection == View.LAYOUT_DIRECTION_RTL) -> TabTransition.LEFT
			else -> TabTransition.RIGHT
		}
	}

	private fun Fragment.resetContentToTop() {
		// Most tabs are Compose screens rather than RecyclerView lists.
		val recyclerView = (this as? RecyclerViewOwner)?.recyclerView ?: run {
			(this as? ExploreFragment)?.scrollToTop(smooth = false)
			(this as? FeedFragment)?.scrollToTop(smooth = false)
			(this as? FavouritesContainerFragment)?.scrollToTop(smooth = false)
			(this as? HistoryListFragment)?.scrollToTop(smooth = false)
			(this as? LocalListFragment)?.scrollToTop(smooth = false)
			(this as? AllBookmarksFragment)?.scrollToTop(smooth = false)
			return
		}
		when (val lm = recyclerView.layoutManager) {
			is LinearLayoutManager -> lm.scrollToPositionWithOffset(0, 0)
			else -> recyclerView.scrollToPosition(0)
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

	private fun onNavigationItemReselected() {
		val fragment = primaryFragment
		val recyclerView = (fragment as? RecyclerViewOwner)?.recyclerView ?: run {
			(fragment as? FeedFragment)?.scrollToTop(smooth = true)
			(fragment as? FavouritesContainerFragment)?.scrollToTop(smooth = true)
			(fragment as? HistoryListFragment)?.scrollToTop(smooth = true)
			(fragment as? LocalListFragment)?.scrollToTop(smooth = true)
			(fragment as? AllBookmarksFragment)?.scrollToTop(smooth = true)
			return
		}
		recyclerView.smoothScrollToTop()
	}

	private fun onFragmentChanged(
		fragment: Fragment,
		fromUser: Boolean,
		transition: TabTransition = TabTransition.NONE,
	) {
		isEnabled = getItemId(fragment) != firstItem()?.itemId
		listeners.forEach { it.onFragmentChanged(fragment, fromUser, transition) }
	}

	private fun createMenu(items: List<NavItem>, menu: Menu) {
		for (item in items) {
			menu.add(Menu.NONE, item.id, Menu.NONE, item.title)
				.setIcon(item.icon)
			if (menu.size >= navBar.maxItemCount) {
				break
			}
		}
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
				(navBar as? FloatingBottomNavigationView)?.setUseLegacyNavigation(settings.isLegacyNavigationBar)
			}.launchIn(lifecycleOwner.lifecycleScope)
	}

	private fun firstItem(): MenuItem? {
		val menu = navBar.menu
		for (item in menu) {
			if (item.isVisible) return item
		}
		return null
	}

	private fun setNavbarIsLabeled(value: Boolean) {
		if (navBar is SlidingBottomNavigationView) {
			navBar.minimumHeight = navBar.resources.getDimensionPixelSize(
				if (value) {
					materialR.dimen.m3_bottom_nav_min_height
				} else {
					R.dimen.nav_bar_height_compact
				},
			)
		}
		(navBar as? FloatingBottomNavigationView)?.setComposeLabeled(value)
		navRailHeader?.buttonExpand?.isVisible = value
		if (!value) {
			setNavbarIsExpanded(false)
		}
		navBar.labelVisibilityMode = if (value) {
			NavigationBarView.LABEL_VISIBILITY_LABELED
		} else {
			NavigationBarView.LABEL_VISIBILITY_UNLABELED
		}
	}

	private fun setNavbarIsExpanded(value: Boolean) {
		if (navBar !is NavigationRailView) {
			return
		}
		if (value) {
			navBar.expand()
			navRailHeader?.run {
				root.updateLayoutParams<FrameLayout.LayoutParams> {
					gravity = Gravity.TOP or Gravity.START
				}
				railFab.extend()
				buttonExpand.setImageResource(R.drawable.ic_drawer_menu_open)
				buttonExpand.setContentDescriptionAndTooltip(R.string.collapse)
				val horizontalPadding = navBar.itemActiveIndicatorExpandedMarginHorizontal
				root.setPadding(horizontalPadding, 0, horizontalPadding, 0)
			}
		} else {
			navBar.collapse()
			navRailHeader?.run {
				root.updateLayoutParams<FrameLayout.LayoutParams> {
					gravity = Gravity.TOP or Gravity.CENTER
				}
				railFab.shrink()
				buttonExpand.setImageResource(R.drawable.ic_drawer_menu)
				buttonExpand.setContentDescriptionAndTooltip(R.string.expand)
				val horizontalPadding = navBar.itemActiveIndicatorMarginHorizontal
				root.setPadding(horizontalPadding, 0, horizontalPadding, 0)
			}
		}
		onNavRailExpandedChanged?.invoke()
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
