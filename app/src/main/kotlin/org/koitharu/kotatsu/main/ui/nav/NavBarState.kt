package org.koitharu.kotatsu.main.ui.nav

import android.graphics.Rect
import androidx.annotation.IdRes
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toAndroidRectF
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.core.graphics.toRect
import org.koitharu.kotatsu.core.prefs.NavItem

/**
 * What the main screen's navigation shows, whichever face draws it: the floating bar, the legacy bar
 * or the tablet side bar. MainNavigationDelegate and MainActivity write to it.
 */
@Stable
class NavBarState(private val allItems: List<NavItem>) {

	private val hiddenIds = mutableStateSetOf<Int>()
	private val badges = mutableStateMapOf<Int, Int>()

	/** The items on show, in the user's order. */
	val items: List<FloatingNavBarItem> by derivedStateOf {
		allItems.filterNot { it.id in hiddenIds }.map {
			FloatingNavBarItem(id = it.id, titleRes = it.title, icon = it.icon, badgeCount = badges[it.id] ?: 0)
		}
	}

	var selectedId by mutableIntStateOf(allItems.first().id)
	var isLabeled by mutableStateOf(true)

	/** The side bar shows its labels beside the icons. */
	var isExpanded by mutableStateOf(false)

	var isContinueVisible by mutableStateOf(false)
	var isContinueEnabled by mutableStateOf(true)

	/** System bar space the side bar has to keep clear, in px. */
	var startInset by mutableIntStateOf(0)
	var bottomInset by mutableIntStateOf(0)

	var onItemClick: (Int) -> Unit = {}
	var onItemReselected: (Int) -> Unit = {}
	var onExpandClick: () -> Unit = {}
	var onContinueClick: () -> Unit = {}
	var onContinueLongClick: () -> Unit = {}

	internal var headerCoordinates: LayoutCoordinates? = null

	/** Where the buttons on top of the side bar are inside its view: the reader opens from there. */
	val headerBounds: Rect?
		get() = headerCoordinates?.takeIf { it.isAttached }?.boundsInRoot()?.toAndroidRectF()?.toRect()

	fun findItem(@IdRes id: Int): NavItem? = allItems.find { it.id == id }

	fun setItemVisible(@IdRes id: Int, isVisible: Boolean) {
		if (isVisible) hiddenIds.remove(id) else hiddenIds.add(id)
	}

	/** A negative [count] is a plain dot, 0 removes the badge. */
	fun setBadge(@IdRes id: Int, count: Int) {
		if (count == 0) badges.remove(id) else badges[id] = count
	}
}
