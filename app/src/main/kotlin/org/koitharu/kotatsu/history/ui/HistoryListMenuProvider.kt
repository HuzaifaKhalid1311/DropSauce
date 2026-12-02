package org.koitharu.kotatsu.history.ui

import android.content.Context
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import androidx.core.view.MenuProvider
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

		// History only sorts by date: one item that shows its direction and flips it on tap.
		menu.findItem(R.id.action_sort)?.isVisible = false
		menu.findItem(R.id.action_sort_date)?.showSortDirection()
	}

	/** The menu stays open on an option tap and re-reads this, so it must be set on every flip. */
	private fun MenuItem.showSortDirection() = setMenuOption(
		if (settings.historySortOrder.isAscending) R.drawable.ic_arrow_up else R.drawable.ic_arrow_down,
	)

	override fun onMenuItemSelected(menuItem: MenuItem): Boolean = when {
		menuItem.itemId == R.id.action_list_mode -> {
			router.showListConfigSheet(ListConfigSection.History)
			true
		}

		menuItem.itemId == R.id.action_sort_date -> {
			settings.historySortOrder = settings.historySortOrder.pick(ListSortOrder.Type.LAST_READ)
			menuItem.showSortDirection()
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
