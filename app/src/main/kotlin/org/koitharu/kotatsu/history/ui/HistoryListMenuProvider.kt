package org.koitharu.kotatsu.history.ui

import android.content.Context
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import androidx.core.view.MenuProvider
import androidx.core.view.forEach
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.dialog.showSingleChoiceDialog
import org.koitharu.kotatsu.core.ui.menu.setMenuOption
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.list.ui.config.ListConfigSection
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

class HistoryListMenuProvider(
	private val context: Context,
	private val router: AppRouter,
	private val settings: AppSettings,
	private val viewModel: HistoryListViewModel,
) : MenuProvider {

	private var sortMenu: Menu? = null
	private var shownSortOrder: ListSortOrder? = null

	override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
		menuInflater.inflate(R.menu.opt_list, menu)
		menuInflater.inflate(R.menu.opt_history, menu)
	}

	override fun onPrepareMenu(menu: Menu) {
		super.onPrepareMenu(menu)
		menu.findItem(R.id.action_stats)?.isVisible = viewModel.isStatsEnabled.value
		val sections = viewModel.content.value.filterIsInstance<HistorySection>()
		val anyCollapsed = sections.any { it.isCollapsed }
		menu.findItem(R.id.action_expand_all)?.isVisible = anyCollapsed
		menu.findItem(R.id.action_collapse_all)?.isVisible = sections.isNotEmpty() && !anyCollapsed

		val sortItem = menu.findItem(R.id.action_sort) ?: return
		val current = settings.historySortOrder
		sortItem.isVisible = true
		val subMenu = sortItem.subMenu ?: return
		this.sortMenu = subMenu
		subMenu.clear()
		ListSortOrder.HISTORY.forEach { type ->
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
			router.showListConfigSheet(ListConfigSection.History)
			true
		}

		menuItem.groupId == R.id.action_sort -> {
			shownSortOrder?.pick(ListSortOrder.Type.entries[menuItem.itemId - Menu.FIRST])?.let { value ->
				settings.historySortOrder = value
				sortMenu?.let { showSortOrder(it, value) }
			}
			true
		}

		menuItem.itemId == R.id.action_expand_all -> {
			viewModel.expandAllSections()
			true
		}

		menuItem.itemId == R.id.action_collapse_all -> {
			viewModel.collapseAllSections()
			true
		}

		menuItem.itemId == R.id.action_clear_history -> {
			showClearHistoryDialog()
			true
		}

		menuItem.itemId == R.id.action_stats -> {
			router.openStatistic()
			true
		}

		else -> false
	}

	private fun showClearHistoryDialog() {
		showSingleChoiceDialog(
			context = context,
			icon = R.drawable.ic_delete_all,
			title = context.getString(R.string.clear_history),
			options = listOf(
				context.getString(R.string.last_2_hours),
				context.getString(R.string.today),
				context.getString(R.string.not_in_favorites),
				context.getString(R.string.clear_all_history),
			),
			selectedIndex = 1,
			confirmLabel = context.getString(R.string.clear),
			destructive = true,
		) { selection ->
			when (selection) {
				0 -> viewModel.clearHistory(Instant.now().minus(2, ChronoUnit.HOURS))
				1 -> viewModel.clearHistory(LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant())
				2 -> viewModel.removeNotFavorite()
				3 -> viewModel.clearHistory(null)
			}
		}
	}
}
