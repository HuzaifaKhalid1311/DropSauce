package org.koitharu.kotatsu.favourites.ui.list

import android.os.Bundle
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.fragment.app.viewModels
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.compose.ComposeHostBinding
import org.koitharu.kotatsu.core.ui.util.MenuInvalidator
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.util.ext.addMenuProvider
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

	override fun onViewBindingCreated(binding: ComposeHostBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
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
				host = binding.host,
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

		addMenuProvider(
			FavouritesListMenuProvider(
				router = router,
				categoryIdProvider = { page.categoryId },
				sortOrderProvider = { page.sortOrder.value },
				onSortOrderSelected = page::setSortOrder,
			),
		)
		// Standalone FavouritesActivity inflates its toolbar menu once on create before the Room query resolves.
		page.sortOrder.observe(viewLifecycleOwner, MenuInvalidator(requireActivity()))
		page.state.observe(viewLifecycleOwner) { onPageChanged(page, it) }

		viewModel.onError.observeEvent(viewLifecycleOwner, SnackbarErrorObserver(binding.host.composeView, this))
		viewModel.onActionDone.observeEvent(viewLifecycleOwner, ReversibleActionObserver(binding.host.composeView))
	}

	companion object {

		const val NO_ID = 0L
	}
}
