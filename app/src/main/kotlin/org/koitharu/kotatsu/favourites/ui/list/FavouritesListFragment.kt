package org.koitharu.kotatsu.favourites.ui.list

import android.os.Bundle
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.fragment.app.viewModels
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.topbar.addTopBarActions
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent

/**
 * Standalone Compose favourites list fragment (hosted by [org.koitharu.kotatsu.favourites.ui.FavouritesActivity]
 * when opening a single category directly from Manage categories, widgets, or shortcuts).
 */
@AndroidEntryPoint
class FavouritesListFragment : BaseFavouritesFragment() {

	private val viewModel by viewModels<FavouritesListViewModel>()

	override val selectionPage: FavouritesPageController
		get() = viewModel.page

	override fun onPageCreated(host: MovingContainerComposeHost, savedInstanceState: Bundle?) {
		super.onPageCreated(host, savedInstanceState)
		val page = viewModel.page
		val actions = PageActions(page)
		setPageContent {
			val pageState by page.state.collectAsState()
			val listMode by page.listMode.collectAsState()
			val sortOrder by page.sortOrder.collectAsState()
			val gridScale by viewModel.gridScale.collectAsState()
			val titleTapToRead by viewModel.isTitleTapToReadEnabled.collectAsState()
			val insets = pageInsets()

			FavouritesPageContent(
				host = host,
				gridState = rememberLazyGridState(),
				state = pageState,
				settingsListMode = listMode,
				sortOrder = sortOrder,
				gridScale = gridScale,
				isTitleTapToReadEnabled = titleTapToRead,
				selectedIds = selectedIds.value,
				canDragSelected = false,
				startInset = insets.start,
				endInset = insets.end,
				bottomInset = insets.bottom,
				imageLoader = coil,
				actions = actions,
			)
		}

		addTopBarActions { favouritesListActions(page.categoryId, page.sortOrder.value, page::setSortOrder) }
		page.state.observe(viewLifecycleOwner) { onPageChanged(page, it) }

		viewModel.onError.observeEvent(viewLifecycleOwner, SnackbarErrorObserver(host.composeView, this))
		viewModel.onActionDone.observeEvent(viewLifecycleOwner, ReversibleActionObserver(host.composeView))
	}

	companion object {

		const val NO_ID = 0L
	}
}
