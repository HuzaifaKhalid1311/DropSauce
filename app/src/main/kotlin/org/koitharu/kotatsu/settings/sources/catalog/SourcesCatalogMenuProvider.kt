package org.koitharu.kotatsu.settings.sources.catalog

import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import androidx.appcompat.widget.SearchView
import androidx.appcompat.widget.Toolbar
import androidx.core.view.MenuProvider
import org.koitharu.kotatsu.R

internal class SourcesCatalogMenuProvider(
	private val toolbar: Toolbar,
	private val viewModel: SourcesCatalogViewModel,
	private val openStores: () -> Unit,
) : MenuProvider,
	MenuItem.OnActionExpandListener,
	SearchView.OnQueryTextListener {

	override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
		menuInflater.inflate(R.menu.opt_sources_catalog, menu)
		val searchMenuItem = menu.findItem(R.id.action_search)
		searchMenuItem.setOnActionExpandListener(this)
		val searchView = searchMenuItem.actionView as SearchView
		searchView.setOnQueryTextListener(this)
		searchView.setIconifiedByDefault(false)
		searchView.queryHint = searchMenuItem.title
		viewModel.currentQuery?.let { query ->
			searchMenuItem.expandActionView()
			searchView.setQuery(query, false)
		}
	}

	override fun onMenuItemSelected(menuItem: MenuItem): Boolean = when (menuItem.itemId) {
		R.id.action_repo -> {
			openStores()
			true
		}
		else -> false
	}

	override fun onMenuItemActionExpand(item: MenuItem): Boolean {
		val resources = toolbar.resources
		toolbar.contentInsetStartWithNavigation =
			resources.getDimensionPixelSize(R.dimen.top_bar_navigation_button_margin_start) +
			resources.getDimensionPixelSize(R.dimen.top_bar_navigation_button_size)
		return true
	}

	override fun onMenuItemActionCollapse(item: MenuItem): Boolean {
		(item.actionView as SearchView).setQuery("", false)
		toolbar.contentInsetStartWithNavigation =
			toolbar.resources.getDimensionPixelSize(R.dimen.top_bar_title_inset_with_navigation)
		viewModel.performSearch(null)
		return true
	}

	override fun onQueryTextSubmit(query: String?): Boolean = false

	override fun onQueryTextChange(newText: String?): Boolean {
		viewModel.performSearch(newText)
		return true
	}
}
