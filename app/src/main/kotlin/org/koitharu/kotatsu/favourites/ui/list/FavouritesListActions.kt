package org.koitharu.kotatsu.favourites.ui.list

import androidx.fragment.app.Fragment
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.list.ui.config.ListConfigSection
import org.koitharu.kotatsu.list.ui.listOptionsAction

/** Sort order and List options of a category. [sortOrder] is null until it is loaded. */
internal fun Fragment.favouritesListActions(
	categoryId: Long,
	sortOrder: ListSortOrder?,
	onSortOrderSelected: (ListSortOrder) -> Unit,
): List<MenuAction> = listOfNotNull(
	sortOrder?.let { sortOrderAction(it, onSortOrderSelected) },
	listOptionsAction(ListConfigSection.Favorites(categoryId)),
)

/** The active option shows its direction after its title; picking it again flips it. */
private fun Fragment.sortOrderAction(current: ListSortOrder, onSelected: (ListSortOrder) -> Unit): MenuAction {
	// What the open menu shows; a category's own sort reaches the view model after its DB write.
	var shown = current
	return MenuAction(
		title = getString(R.string.sort_order),
		icon = R.drawable.ic_sort_asc,
		order = 35,
		children = {
			ListSortOrder.FAVORITES.map { type ->
				MenuAction(
					title = getString(type.titleResId),
					trailingIcon = when {
						type != shown.type -> 0
						shown.isAscending -> R.drawable.ic_arrow_up
						else -> R.drawable.ic_arrow_down
					},
					keepOpen = true,
				) {
					shown = shown.pick(type)
					onSelected(shown)
				}
			}
		},
	)
}
