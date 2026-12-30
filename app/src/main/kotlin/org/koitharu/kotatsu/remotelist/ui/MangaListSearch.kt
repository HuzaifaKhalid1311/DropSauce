package org.koitharu.kotatsu.remotelist.ui

import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.logs.breadcrumb
import org.koitharu.kotatsu.core.ui.topbar.TopBarSearch
import org.koitharu.kotatsu.core.ui.util.ReversibleAction
import org.koitharu.kotatsu.core.util.ext.call
import org.koitharu.kotatsu.filter.ui.FilterCoordinator
import org.koitharu.kotatsu.list.ui.MangaListViewModel
import org.koitharu.kotatsu.parsers.model.MangaListFilter
import org.koitharu.kotatsu.search.ui.MangaListActivity

/**
 * Lets the top bar search this list while the fragment is in front. Leaving the screen closes the search.
 * Does nothing on the main screen, which has a search of its own.
 */
fun Fragment.addMangaListSearch(filter: FilterCoordinator, viewModel: MangaListViewModel) {
	val bar = (activity as? MangaListActivity)?.topBar ?: return
	val search = TopBarSearch(
		hint = getString(R.string.search),
		isAvailable = { filter.capabilities.isSearchSupported },
		initialQuery = { filter.query.value.orEmpty() },
		isIncognito = { viewModel.isIncognitoModeEnabled },
		onSubmit = { query ->
			submitQuery(query, filter, viewModel)
			bar.search?.close()
			false
		},
		onQueryChange = {},
	)
	viewLifecycleOwner.lifecycle.addObserver(
		LifecycleEventObserver { _, event ->
			when (event) {
				Lifecycle.Event.ON_RESUME -> bar.search = search
				Lifecycle.Event.ON_PAUSE -> {
					search.close()
					// The list that replaces this one may be there already
					if (bar.search === search) bar.search = null
				}

				else -> Unit
			}
		},
	)
}

private fun submitQuery(query: String, filter: FilterCoordinator, viewModel: MangaListViewModel) {
	breadcrumb("Search") { "in-source search \"$query\"" }
	val snapshot = filter.snapshot()
	if (!filter.capabilities.isSearchWithFiltersSupported && snapshot.listFilter.hasNonSearchOptions()) {
		filter.set(MangaListFilter(query = query))
		viewModel.onActionDone.call(
			ReversibleAction(R.string.filter_search_warning) { filter.set(snapshot.listFilter) },
		)
	} else {
		filter.setQuery(query)
	}
}
