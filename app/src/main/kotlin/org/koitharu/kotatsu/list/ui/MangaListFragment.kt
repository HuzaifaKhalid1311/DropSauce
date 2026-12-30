package org.koitharu.kotatsu.list.ui

import android.graphics.Rect
import android.os.Bundle
import androidx.annotation.CallSuper
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.R as appcompatR
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.ExceptionResolver
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.compose.ComposePageFragment
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.list.SelectionController
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.ui.topbar.addTopBarActions
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.ui.util.anchorAboveNav
import org.koitharu.kotatsu.core.ui.widgets.ChipsView
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.viewLifecycleScope
import org.koitharu.kotatsu.favourites.ui.list.FavouritesPageActions
import org.koitharu.kotatsu.favourites.ui.list.FavouritesPageContent
import org.koitharu.kotatsu.filter.data.PersistableFilter
import org.koitharu.kotatsu.filter.ui.FilterCoordinator
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.domain.QuickFilterListener
import org.koitharu.kotatsu.list.ui.compose.showCategoryFilterPopup
import org.koitharu.kotatsu.list.ui.config.ListConfigSection
import org.koitharu.kotatsu.list.ui.model.CategoryFilter
import org.koitharu.kotatsu.list.ui.model.ErrorFooter
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.main.ui.BottomBlurFactorProvider
import org.koitharu.kotatsu.main.ui.bottomBlurFactor
import org.koitharu.kotatsu.parsers.model.ContentRating
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.Demographic
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaState
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.search.ui.MangaListActivity
import java.util.Locale

/** Any list of titles outside the library (an extension, Local storage, Suggestions…), drawn with the Favourites page's cards. */
@AndroidEntryPoint
abstract class MangaListFragment :
	ComposePageFragment(),
	FavouritesPageActions,
	BottomBlurFactorProvider {

	protected abstract val viewModel: MangaListViewModel
	protected open val isSwipeRefreshEnabled = true
	protected open val listConfigSection: ListConfigSection = ListConfigSection.General

	private val isRefreshing = mutableStateOf(false)

	/** In on-screen order. */
	protected val selectedItems: Set<Manga>
		get() {
			val ids = selectedItemsIds
			return viewModel.state.value.items.mapNotNullTo(LinkedHashSet()) { model ->
				model.manga.takeIf { it.id in ids }
			}
		}

	@CallSuper
	override fun onPageCreated(host: MovingContainerComposeHost, savedInstanceState: Bundle?) {
		super.onPageCreated(host, savedInstanceState)
		setPageContent { Content(host) }
		addTopBarActions { listOf(listOptionsAction(listConfigSection)) }
		viewModel.state.observe(viewLifecycleOwner) { state ->
			// Between two loads the list is briefly empty; that says nothing about the selected titles.
			if (state.hasManga || state.emptyState != null) {
				selectionController?.retainAll(state.validIds())
				selectionController?.invalidate()
			}
		}
		viewModel.onError.observeEvent(viewLifecycleOwner, SnackbarErrorObserver(host.composeView, this))
		viewModel.onActionDone.observeEvent(viewLifecycleOwner, ReversibleActionObserver(host.composeView))
	}

	@OptIn(ExperimentalMaterial3Api::class)
	@Composable
	private fun Content(host: MovingContainerComposeHost) {
		val state by viewModel.state.collectAsStateWithLifecycle()
		val listMode by viewModel.listMode.collectAsStateWithLifecycle()
		val sortOrder by viewModel.sortOrder.collectAsStateWithLifecycle()
		val gridScale by viewModel.gridScale.collectAsStateWithLifecycle()
		val gridState = rememberLazyGridState().also { lazyGridState = it }
		val insets = pageInsets()
		val pullState = rememberPullToRefreshState()
		// Pulling down while selecting or with a hidden top bar must not refresh.
		val blockRefreshConnection = remember(host) {
			object : NestedScrollConnection {
				override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
					val isBlocked = !isSwipeRefreshEnabled || selectedIds.value.isNotEmpty() || !host.isAppBarFullyExpanded()
					return if (isBlocked && available.y > 0f) Offset(0f, available.y) else Offset.Zero
				}
			}
		}
		PullToRefreshBox(
			isRefreshing = isRefreshing.value,
			onRefresh = ::onRefresh,
			state = pullState,
			indicator = {
				PullToRefreshDefaults.LoadingIndicator(
					state = pullState,
					isRefreshing = isRefreshing.value,
					modifier = Modifier.align(Alignment.TopCenter),
				)
			},
			modifier = Modifier.fillMaxSize(),
		) {
			Box(Modifier.nestedScroll(blockRefreshConnection)) {
				FavouritesPageContent(
					host = host,
					gridState = gridState,
					state = state,
					settingsListMode = listMode,
					sortOrder = sortOrder,
					gridScale = gridScale,
					isTitleTapToReadEnabled = false,
					selectedIds = selectedIds.value,
					canDragSelected = false,
					startInset = insets.start,
					endInset = insets.end,
					bottomInset = insets.bottom,
					imageLoader = coil,
					actions = this@MangaListFragment,
				)
			}
		}
	}

	override fun getBottomBlurFactor(screenBottomInContainer: Float, barOverlap: Float): Float {
		if (!viewModel.state.value.hasManga) return 0f
		return lazyGridState?.bottomBlurFactor(screenBottomInContainer, barOverlap) ?: 0f
	}

	@CallSuper
	protected open fun onRefresh() {
		isRefreshing.value = true
		viewModel.onRefresh()
		viewLifecycleScope.launch {
			try {
				delay(MIN_REFRESH_TIME) // some lists reload instantly, the spinner would only blink
				viewModel.awaitRefresh()
			} finally {
				isRefreshing.value = false
			}
		}
	}

	protected fun showMessage(@StringRes textRes: Int, duration: Int = Snackbar.LENGTH_SHORT) {
		Snackbar.make(pageHost?.composeView ?: return, textRes, duration).anchorAboveNav().show()
	}

	// region FavouritesPageActions

	override fun onItemClick(item: MangaListModel) {
		if (toggleSelection(item.id)) return
		val manga = item.toMangaWithOverride()
		if ((activity as? MangaListActivity)?.showPreview(manga) != true) {
			router.openDetails(manga)
		}
	}

	override fun onItemLongClick(item: MangaListModel) = startSelection(item.id)

	override fun onReadClick(manga: Manga) = router.openReader(manga)

	override fun onFilterOptionClick(option: ListFilterOption) {
		selectionController?.clear()
		(viewModel as? QuickFilterListener)?.toggleFilterOption(option)
	}

	override fun onCategoryFilterClick(filter: CategoryFilter, anchorBounds: Rect) {
		val listener = viewModel as? QuickFilterListener ?: return
		showCategoryFilterPopup(
			anchorView = pageHost?.composeView ?: return,
			anchorBounds = anchorBounds,
			filter = filter,
			onOptionChanged = { option, isApplied ->
				selectionController?.clear()
				listener.setFilterOption(option, isApplied)
			},
			onReset = { options ->
				selectionController?.clear()
				options.forEach { listener.setFilterOption(it, false) }
			},
		)
	}

	/** Chips of a source's own filter: a closable one goes away on tap, a genre or saved filter switches on or off. */
	override fun onOtherChipClick(chip: ChipsView.ChipModel) {
		val filter = (this as? FilterCoordinator.Owner)?.filterCoordinator ?: return
		selectionController?.clear()
		when (val data = chip.data) {
			null -> if (filter.isDynamicFilter) {
				router.showFilterSheet()
			} else {
				router.showTagsCatalogSheet(excludeMode = false)
			}

			is MangaTag -> filter.toggleTag(data, !chip.isChecked)
			is PersistableFilter -> if (chip.isChecked) {
				filter.clearSavedFilter()
			} else {
				filter.applySavedFilter(data)
			}

			is ContentRating -> filter.toggleContentRating(data, false)
			is Demographic -> filter.toggleDemographic(data, false)
			is ContentType -> filter.toggleContentType(data, false)
			is MangaState -> filter.toggleState(data, false)
			is Locale -> filter.setLocale(null)
			filter.snapshot().listFilter.author -> filter.setAuthor(null)
			is String -> filter.setQuery(null)
		}
	}

	override fun onOtherChipLongClick(chip: ChipsView.ChipModel) {
		val filter = (this as? FilterCoordinator.Owner)?.filterCoordinator ?: return
		val savedFilter = chip.data as? PersistableFilter ?: return
		showConfirmDialog(
			context = context ?: return,
			icon = R.drawable.ic_delete,
			title = savedFilter.name,
			confirmLabel = getString(R.string.delete),
			destructive = true,
		) {
			filter.deleteSavedFilter(savedFilter.id)
		}
	}

	override fun onClearFiltersClick() = Unit

	override fun onRetryClick() {
		val state = viewModel.state.value
		val error = state.error?.exception ?: (state.footer as? ErrorFooter)?.exception
		if (error == null || !ExceptionResolver.canResolve(error)) {
			viewModel.onRetry()
			return
		}
		viewLifecycleScope.launch {
			if (exceptionResolver.resolve(error)) {
				viewModel.onRetry()
			}
		}
	}

	// endregion

	// region Selection

	override fun selectionActions(controller: SelectionController): List<MenuAction> = listOfNotNull(
		shareAction(::selectedItems),
		favouriteAction(::selectedItems),
		saveAction(::selectedItems).takeIf { selectedItems.none { it.isLocal } },
		selectAllAction(controller, R.drawable.ic_select_group),
	)

	/** Null once everything is selected. */
	protected fun selectAllAction(
		controller: SelectionController,
		@DrawableRes icon: Int = appcompatR.drawable.abc_ic_menu_selectall_mtrl_alpha,
	): MenuAction? = MenuAction(getString(android.R.string.selectAll), icon) {
		controller.addAll(viewModel.state.value.validIds())
	}.takeIf { controller.count < viewModel.state.value.regular.size }

	// endregion

	private companion object {

		const val MIN_REFRESH_TIME = 400L
	}
}
