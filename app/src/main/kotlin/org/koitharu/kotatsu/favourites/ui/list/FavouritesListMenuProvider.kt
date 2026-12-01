package org.koitharu.kotatsu.favourites.ui.list

import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import androidx.core.view.MenuProvider
import androidx.core.view.forEach
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.ui.menu.setMenuOption
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.list.ui.config.ListConfigSection

/**
 * Provides Favourites' Sort order submenu and List options item in the top overflow menu,
 * mirroring [org.koitharu.kotatsu.list.ui.MangaListMenuProvider] so the menu behaves identically.
 */
class FavouritesListMenuProvider(
	private val router: AppRouter,
	private val categoryIdProvider: () -> Long,
	private val sortOrderProvider: () -> ListSortOrder?,
	private val onSortOrderSelected: (ListSortOrder) -> Unit,
	private val isVisibleProvider: () -> Boolean = { true },
) : MenuProvider {

	private var sortMenu: Menu? = null
	// What the open menu shows; a category's own sort reaches the view model after its DB write.
	private var shownSortOrder: ListSortOrder? = null

	override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
		menuInflater.inflate(R.menu.opt_list, menu)
	}

	override fun onPrepareMenu(menu: Menu) {
		val visible = isVisibleProvider()
		menu.findItem(R.id.action_list_mode)?.isVisible = visible
		val sortItem = menu.findItem(R.id.action_sort) ?: return
		val current = if (visible) sortOrderProvider() else null
		sortItem.isVisible = current != null
		val subMenu = sortItem.subMenu ?: return
		this.sortMenu = subMenu
		subMenu.clear()
		if (current == null) return
		ListSortOrder.FAVORITES.forEach { type ->
			subMenu.add(R.id.action_sort, Menu.FIRST + type.ordinal, Menu.NONE, type.titleResId)
		}
		showSortOrder(subMenu, current)
	}

	/** The active option shows its direction after its title; picking it again flips it. */
	private fun showSortOrder(sortMenu: Menu, order: ListSortOrder?) {
		shownSortOrder = order
		sortMenu.forEach { item ->
			val isActive = order != null && item.itemId == Menu.FIRST + order.type.ordinal
			item.setMenuOption(
				when {
					!isActive -> 0
					order.isAscending -> R.drawable.ic_arrow_up
					else -> R.drawable.ic_arrow_down
				},
			)
		}
	}

	override fun onMenuItemSelected(menuItem: MenuItem): Boolean = when {
		menuItem.itemId == R.id.action_list_mode -> {
			router.showListConfigSheet(ListConfigSection.Favorites(categoryIdProvider()))
			true
		}

		menuItem.groupId == R.id.action_sort -> {
			shownSortOrder?.pick(ListSortOrder.Type.entries[menuItem.itemId - Menu.FIRST])?.let { value ->
				onSortOrderSelected(value)
				sortMenu?.let { showSortOrder(it, value) }
			}
			true
		}

		else -> false
	}
}
