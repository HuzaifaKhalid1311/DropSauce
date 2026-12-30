package org.koitharu.kotatsu.favourites.ui.container

import android.graphics.Rect
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.isGone
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.compose.rememberCoordinatorBarScrollConnection
import org.koitharu.kotatsu.core.ui.compose.scrollToTop
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.list.SelectionController
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.ui.menu.showMenu
import org.koitharu.kotatsu.core.ui.topbar.addTopBarActions
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.viewLifecycleScope
import org.koitharu.kotatsu.favourites.ui.list.BaseFavouritesFragment
import org.koitharu.kotatsu.favourites.ui.list.FavouritesListFragment.Companion.NO_ID
import org.koitharu.kotatsu.favourites.ui.list.FavouritesPageContent
import org.koitharu.kotatsu.favourites.ui.list.FavouritesPageController
import org.koitharu.kotatsu.favourites.ui.list.favouritesListActions
import org.koitharu.kotatsu.list.ui.compose.ExpressiveEmptyState
import org.koitharu.kotatsu.list.ui.compose.rememberFilterChipHeightPx
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.main.ui.BottomBlurFactorProvider
import org.koitharu.kotatsu.main.ui.MainNavigationDelegate.TabTransition
import org.koitharu.kotatsu.main.ui.bottomBlurFactor
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner
import org.koitharu.kotatsu.main.ui.owners.BottomNavOwner
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.roundToInt

private const val KEY_SELECTED_CATEGORY_ID = "selected_category_id"
private const val KEY_SELECTION_CATEGORY_ID = "selection_category_id"

@AndroidEntryPoint
class FavouritesContainerFragment :
	BaseFavouritesFragment(),
	BottomBlurFactorProvider {

	@Inject
	lateinit var settings: AppSettings

	private val viewModel: FavouritesContainerViewModel by viewModels()

	// Set by MainNavigationDelegate when an animated tab switch creates this tab, so onViewCreated leaves
	// the category strip for showTabsInAppBar to add at the handoff.
	var isTabsAttachDeferred = false
	private var pendingTabsEnter: Runnable? = null

	private var tabsComposeView: ComposeView? = null
	private var dragOverlayHost: FavouritesDragOverlayHost? = null

	private val dragController = FavouritesDragController()
	private val gridStates = HashMap<Long, LazyGridState>()
	private val tabsState = mutableStateOf<List<FavouriteTabModel>>(emptyList())

	private var pagerState: PagerState? = null
	private var restoredCategoryId: Long? = null
	private var isReconcilingTabs: Boolean = false
	private var selectionCategoryId: Long = NO_ID

	private val activeCategoryId: Long
		get() = viewModel.activeCategoryId.value ?: NO_ID

	override val selectionPage: FavouritesPageController?
		get() = viewModel.pageControllerOrNull(selectionCategoryId)

	override fun onSaveInstanceState(outState: Bundle) {
		super.onSaveInstanceState(outState)
		viewModel.activeCategoryId.value?.let { outState.putLong(KEY_SELECTED_CATEGORY_ID, it) }
		outState.putLong(KEY_SELECTION_CATEGORY_ID, selectionCategoryId)
	}

	override fun onPageCreated(host: MovingContainerComposeHost, savedInstanceState: Bundle?) {
		super.onPageCreated(host, savedInstanceState)
		restoredCategoryId = if (savedInstanceState?.containsKey(KEY_SELECTED_CATEGORY_ID) == true) {
			savedInstanceState.getLong(KEY_SELECTED_CATEGORY_ID)
		} else {
			null
		}
		selectionCategoryId = if (savedInstanceState?.containsKey(KEY_SELECTION_CATEGORY_ID) == true) {
			savedInstanceState.getLong(KEY_SELECTION_CATEGORY_ID)
		} else {
			restoredCategoryId ?: activeCategoryId
		}

		val initialTabs = viewModel.categories.value
		tabsState.value = initialTabs
		dragController.updateTabs(initialTabs)
		val initialPage = restoredCategoryId?.let { id ->
			initialTabs.indexOfFirst { it.id == id }.takeIf { it >= 0 }
		} ?: 0

		val sharedPagerState = PagerState(
			currentPage = initialPage,
			pageCount = { tabsState.value.size },
		)
		pagerState = sharedPagerState

		// Single observer updates both Compose trees (AppBar tabs & HorizontalPager) outside composition.
		viewModel.categories.observe(viewLifecycleOwner, Lifecycle.State.STARTED) { tabs ->
			tabsState.value = tabs
			dragController.updateTabs(tabs)
		}

		val context = host.context
		val tabsView = ComposeView(context).apply {
			clipChildren = false
			clipToPadding = false
			setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
			setContent {
				val tabs = tabsState.value
				val isSelecting = selectedIds.value.isNotEmpty()
				val insets = pageInsets()

				DropSauceTheme {
					FavouritesCategoryTabStrip(
						tabs = tabs,
						pagerState = sharedPagerState,
						isSelecting = isSelecting,
						dragController = dragController,
						startInset = insets.start,
						endInset = insets.end,
						onTabSelected = { _, reselected ->
							if (reselected) {
								scrollToTop(smooth = true)
							}
						},
						onTabLongClick = ::showTabPopupMenu,
					)
				}
			}
		}
		tabsComposeView = tabsView

		setPageContent {
			val tabs = tabsState.value
			val isEmpty by viewModel.isEmpty.collectAsStateWithLifecycle()
			val listMode by viewModel.listMode.collectAsStateWithLifecycle()
			val gridScale by viewModel.gridScale.collectAsStateWithLifecycle()
			val titleTapToRead by viewModel.isTitleTapToReadEnabled.collectAsStateWithLifecycle()
			val currentSelectedIds = selectedIds.value
			val isSelecting = currentSelectedIds.isNotEmpty()

			// Hoisted once above HorizontalPager so disposing an offscreen page never kills nested
			// scroll and newly composed pages never inflate/measure Android Chip Views mid-swipe.
			val barScrollConnection = rememberCoordinatorBarScrollConnection(host)
			val chipHeightPx = rememberFilterChipHeightPx()
			var pagerWidthPx by remember { mutableIntStateOf(0) }
			var pagerHeightPx by remember { mutableIntStateOf(0) }

			// Reconcile pager index ONLY when the list/order of category IDs actually changes
			// (never on background count updates, which would yank an in-flight swipe backward).
			val tabIds = remember(tabs) { tabs.map { it.id } }
			LaunchedEffect(tabIds) {
				val currentTabs = tabsState.value
				val validTabIds = currentTabs.mapTo(HashSet(currentTabs.size)) { it.id }
				gridStates.keys.retainAll(validTabIds)
				viewModel.releaseStalePages(validTabIds)
				if (isSelecting && selectionCategoryId !in validTabIds) {
					selectionBar.finish()
				}
				if (currentTabs.isEmpty()) return@LaunchedEffect

				isReconcilingTabs = true
				try {
					val targetId = restoredCategoryId ?: viewModel.activeCategoryId.value
					val targetIdx = targetId?.let { id -> currentTabs.indexOfFirst { it.id == id } } ?: -1
					when {
						targetIdx >= 0 -> {
							if (sharedPagerState.currentPage != targetIdx) {
								sharedPagerState.scrollToPage(targetIdx)
							}
							viewModel.setActiveCategory(currentTabs[targetIdx].id)
							if (restoredCategoryId == targetId) {
								restoredCategoryId = null
							}
						}

						sharedPagerState.currentPage >= currentTabs.size -> {
							val clamped = currentTabs.lastIndex
							sharedPagerState.scrollToPage(clamped)
							viewModel.setActiveCategory(currentTabs[clamped].id)
							restoredCategoryId = null
						}

						else -> {
							viewModel.setActiveCategory(currentTabs[sharedPagerState.currentPage].id)
							restoredCategoryId = null
						}
					}
				} finally {
					isReconcilingTabs = false
				}
			}

			// Track user swipes and tab clicks after the pager settles so ViewModel work never stutters mid-fling.
			LaunchedEffect(sharedPagerState) {
				snapshotFlow { sharedPagerState.settledPage }
					.distinctUntilChanged()
					.collect { page ->
						if (isReconcilingTabs || restoredCategoryId != null) return@collect
						val tab = viewModel.categories.value.getOrNull(page) ?: return@collect
						if (tab.id != viewModel.activeCategoryId.value) {
							viewModel.setActiveCategory(tab.id)
						}
					}
			}

			val insets = pageInsets()
			when {
				isEmpty -> {
					Box(
						modifier = Modifier
							.fillMaxSize()
							.padding(start = insets.start, end = insets.end, bottom = insets.bottom),
						contentAlignment = Alignment.Center,
					) {
						ExpressiveEmptyState(
							state = EmptyState(
								icon = R.drawable.ic_empty_favourites,
								textPrimary = R.string.text_empty_holder_primary,
								textSecondary = R.string.empty_favourite_categories,
								actionStringRes = R.string.manage,
							),
							onActionClick = { router.openFavoriteCategories() },
							modifier = Modifier.fillMaxSize(),
						)
					}
				}

				tabs.isNotEmpty() -> {
					Box(
						modifier = Modifier
							.fillMaxSize()
							.onSizeChanged {
								pagerWidthPx = it.width
								pagerHeightPx = it.height
							},
					) {
						HorizontalPager(
							state = sharedPagerState,
							key = { page -> tabs.getOrNull(page)?.id ?: page.toLong() },
							beyondViewportPageCount = 1,
							flingBehavior = PagerDefaults.flingBehavior(
								state = sharedPagerState,
								snapPositionalThreshold = 0.35f,
							),
							userScrollEnabled = tabs.size > 1 && !isSelecting,
							modifier = Modifier.fillMaxSize(),
						) { page ->
							val tab = tabs.getOrNull(page) ?: return@HorizontalPager
							// The page two steps away is rebuilt the moment a swipe starts, which stalled that first
							// frame. Off-screen pages stay empty until the pager rests (or they scroll into view),
							// before creating a page controller or subscribing to Room queries.
							var isBuilt by remember(tab.id) { mutableStateOf(false) }
							val canBuild by remember(page) {
								derivedStateOf {
									!sharedPagerState.isScrollInProgress ||
										sharedPagerState.layoutInfo.visiblePagesInfo.any { it.index == page }
								}
							}
							if (!isBuilt && !canBuild) return@HorizontalPager
							SideEffect { isBuilt = true }

							val pageController = remember(tab.id) { viewModel.pageController(tab.id) }
							val pageState by pageController.state.collectAsStateWithLifecycle()
							val pageSortOrder by pageController.sortOrder.collectAsStateWithLifecycle()
							val savedScroll = remember(tab.id) { viewModel.getSavedScrollPosition(tab.id) }
							val gridState = rememberLazyGridState(
								initialFirstVisibleItemIndex = savedScroll.first,
								initialFirstVisibleItemScrollOffset = savedScroll.second,
							)
							DisposableEffect(tab.id, gridState) {
								gridStates[tab.id] = gridState
								onDispose {
									viewModel.saveScrollPosition(
										tab.id,
										gridState.firstVisibleItemIndex,
										gridState.firstVisibleItemScrollOffset,
									)
									if (gridStates[tab.id] === gridState) {
										gridStates.remove(tab.id)
									}
								}
							}
							val isSelectionOwner = !isSelecting || selectionCategoryId == tab.id

							LaunchedEffect(pageState) {
								// Not isSelectionOwner: a restored selection can arrive between composition and this
								if (selectionCategoryId == tab.id) onPageChanged(pageController, pageState)
							}

							FavouritesPageContent(
								host = host,
								gridState = gridState,
								state = pageState,
								settingsListMode = listMode,
								sortOrder = pageSortOrder,
								gridScale = gridScale,
								isTitleTapToReadEnabled = titleTapToRead,
								selectedIds = if (isSelectionOwner) currentSelectedIds else emptySet(),
								canDragSelected = isSelectionOwner && tabs.any { it.id != NO_ID && it.id != tab.id },
								startInset = insets.start,
								endInset = insets.end,
								bottomInset = insets.bottom,
								imageLoader = coil,
								actions = remember(tab.id, pageController) { DraggablePageActions(tab.id, pageController) },
								barScrollConnection = barScrollConnection,
								hostWidthPx = pagerWidthPx,
								hostHeightPx = pagerHeightPx,
								chipHeightPx = chipHeightPx,
							)
						}
					}
				}
			}
		}

		if (!isHidden && !isTabsAttachDeferred) {
			attachTabsToAppBar()
		}
		viewModel.isEmpty.observe(viewLifecycleOwner, Lifecycle.State.STARTED, ::onEmptyStateChanged)
		addTopBarActions(::menuActions)
		viewModel.onError.observeEvent(viewLifecycleOwner, SnackbarErrorObserver(host.composeView, this))
		viewModel.onActionDone.observeEvent(viewLifecycleOwner, ReversibleActionObserver(host.composeView))
	}

	override fun onPause() {
		super.onPause()
		cancelActiveDrag()
	}

	/** The category on screen, which only becomes the active one once the pager rests. */
	private fun currentCategoryId(): Long? = pagerState?.currentPage?.let { tabsState.value.getOrNull(it)?.id }

	private fun menuActions() = buildList {
		add(MenuAction(getString(R.string.random), R.drawable.ic_dice, order = 30, onClick = ::openRandomFromCurrentTab))
		if (viewModel.categories.value.isNotEmpty()) {
			val id = currentCategoryId()
			addAll(
				favouritesListActions(
					categoryId = id ?: activeCategoryId,
					sortOrder = id?.let { viewModel.pageControllerOrNull(it)?.sortOrder?.value }
						?: viewModel.activeSortOrder.value,
					onSortOrderSelected = { order ->
						if (id != null) {
							viewModel.pageController(id).setSortOrder(order)
						} else {
							viewModel.setActiveSortOrder(order)
						}
					},
				),
			)
		}
		add(
			MenuAction(
				title = getString(R.string.manage_categories),
				icon = R.drawable.ic_list_group,
				order = 48,
				onClick = router::openFavoriteCategories,
			),
		)
	}

	private fun openRandomFromCurrentTab() {
		val categoryId = currentCategoryId() ?: activeCategoryId
		viewLifecycleScope.launch {
			val manga = withContext(Dispatchers.Default) { viewModel.findRandomManga(categoryId) }
			if (!isResumed) return@launch
			if (manga != null) {
				router.openDetails(manga)
			} else {
				pageHost?.composeView?.let { anchor ->
					Snackbar.make(anchor, R.string.nothing_found, Snackbar.LENGTH_SHORT)
						.setAnchorView((activity as? BottomNavOwner)?.snackbarAnchor)
						.show()
				}
			}
		}
	}

	override fun onDestroyView() {
		cancelActiveDrag()
		dragOverlayHost?.dispose()
		dragOverlayHost = null
		for ((categoryId, state) in gridStates) {
			viewModel.saveScrollPosition(
				categoryId,
				state.firstVisibleItemIndex,
				state.firstVisibleItemScrollOffset,
			)
		}
		cancelPendingTabsEnter()
		detachTabsFromAppBar()
		tabsComposeView?.disposeComposition()
		tabsComposeView = null
		pagerState = null
		gridStates.clear()
		super.onDestroyView()
	}

	override fun onHiddenChanged(hidden: Boolean) {
		super.onHiddenChanged(hidden)
		if (hidden) {
			cancelActiveDrag()
		}
	}

	override fun getBottomBlurFactor(screenBottomInContainer: Float, barOverlap: Float): Float {
		if (viewModel.isEmpty.value) return 0f
		val pager = pagerState ?: return 0f
		val tabs = tabsState.value
		if (tabs.isEmpty()) return 0f
		val current = pager.currentPage
		val currentFactor = pageBottomBlurFactor(current, tabs, screenBottomInContainer, barOverlap)
		val offset = pager.currentPageOffsetFraction
		if (offset == 0f) return currentFactor
		val adjacent = if (offset > 0f) current + 1 else current - 1
		if (adjacent !in tabs.indices) return currentFactor
		val adjacentFactor = pageBottomBlurFactor(adjacent, tabs, screenBottomInContainer, barOverlap)
		val fraction = abs(offset).coerceIn(0f, 1f)
		return currentFactor + (adjacentFactor - currentFactor) * fraction
	}

	private fun pageBottomBlurFactor(
		pageIndex: Int,
		tabs: List<FavouriteTabModel>,
		screenBottomInContainer: Float,
		barOverlap: Float,
	): Float {
		val tab = tabs.getOrNull(pageIndex) ?: return 0f
		val state = viewModel.pageControllerOrNull(tab.id)?.state?.value
		if (state == null || state.isLoading || state.error != null || state.emptyState != null) {
			return 0f
		}
		val gridState = gridStates[tab.id] ?: return 0f
		return gridState.bottomBlurFactor(screenBottomInContainer, barOverlap)
	}

	/** When [smooth] is false (reopening the Favourites bottom-nav tab), resets every cached category page to the top. */
	override fun scrollContentToTop(scope: CoroutineScope, smooth: Boolean) {
		if (smooth) {
			val state = gridStates[activeCategoryId] ?: return
			scope.launch { state.scrollToTop(smooth = true) }
		} else {
			viewModel.clearSavedScrollPositions()
			// Not scrollToItem: an off-screen page that isn't built yet would suspend it until it is.
			for (state in gridStates.values) {
				state.requestScrollToItem(0)
			}
		}
	}

	private fun onEmptyStateChanged(isEmpty: Boolean) {
		tabsComposeView?.isGone = isEmpty
	}

	/** Picked titles can also be dragged onto another category's tab. */
	private inner class DraggablePageActions(
		private val categoryId: Long,
		page: FavouritesPageController,
	) : PageActions(page) {

		override fun onItemLongClick(item: MangaListModel) {
			selectionCategoryId = categoryId
			super.onItemLongClick(item)
		}

		override fun onDragStart(lead: MangaListModel, windowPosition: Offset, alreadySelected: Boolean): Boolean {
			selectionCategoryId = categoryId
			val current = selectedItems
			val selected = if (current.any { it.id == lead.id }) current else current + lead.manga
			if (selected.isEmpty()) return false
			if (!dragController.startDrag(categoryId, lead, selected, windowPosition)) {
				return false
			}
			// Reveal category tabs if the user had scrolled the app bar off-screen.
			(activity as? AppBarOwner)?.appBar?.setExpanded(true, true)
			attachDragOverlay()
			if (alreadySelected) {
				view?.hapticFeedback(HapticEffect.LONG_PRESS)
			} else {
				view?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
			}
			return true
		}

		override fun onDragMove(windowPosition: Offset) {
			val enteredTab = dragController.updateDrag(windowPosition)
			if (enteredTab != null) {
				view?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
			}
		}

		override fun onDragEnd() {
			val result = dragController.finishDrag()
			detachDragOverlay()
			if (result != null) {
				viewModel.moveToCategory(result.sourceCategoryId, result.targetTab, result.manga) { moved ->
					if (!isAdded) return@moveToCategory
					if (moved) {
						view?.hapticFeedback(HapticEffect.CONFIRM)
						selectionBar.finish()
					} else {
						view?.hapticFeedback(HapticEffect.REJECT)
					}
				}
			}
		}

		override fun onDragCancel() {
			cancelActiveDrag()
		}
	}

	private fun attachDragOverlay() {
		// Mount on decorView so landscape drags aren't hidden behind the selection bar.
		val root = (activity?.window?.decorView as? ViewGroup)
			?: activity?.findViewById<ViewGroup>(android.R.id.content)
			?: return
		val overlay = dragOverlayHost ?: FavouritesDragOverlayHost(
			context = root.context,
			controller = dragController,
			imageLoader = coil,
		).also { dragOverlayHost = it }
		overlay.attachTo(root)
	}

	private fun detachDragOverlay() {
		dragOverlayHost?.detach()
	}

	private fun cancelActiveDrag() {
		if (dragController.isDragging) {
			dragController.cancelDrag()
		}
		detachDragOverlay()
	}

	private fun showTabPopupMenu(tab: FavouriteTabModel, boundsInWindow: Rect) {
		val tabsView = tabsComposeView ?: return
		if (showMenu(tabsView, boundsInWindow) { tabActions(tab.id) }) {
			tabsView.hapticFeedback(HapticEffect.LONG_PRESS)
		}
	}

	private fun tabActions(categoryId: Long): List<MenuAction> {
		val update = MenuAction(getString(R.string.update), R.drawable.ic_tab_update) { viewModel.updateCategory(categoryId) }
		val hide = MenuAction(getString(R.string.hide), R.drawable.ic_eye_off) { viewModel.hide(categoryId) }
		return if (categoryId == NO_ID) {
			listOf(
				update,
				hide,
				MenuAction(getString(R.string.manage), R.drawable.ic_list_group, onClick = router::openFavoriteCategories),
			)
		} else {
			listOf(
				update,
				MenuAction(getString(R.string.edit), R.drawable.ic_edit) { router.openFavoriteCategoryEdit(categoryId) },
				MenuAction(getString(R.string.delete), R.drawable.ic_delete) { confirmDeleteCategory(categoryId) },
				hide,
			)
		}
	}

	private fun confirmDeleteCategory(categoryId: Long) {
		showConfirmDialog(
			context = requireContext(),
			icon = R.drawable.ic_delete,
			title = getString(R.string.remove_category),
			message = getString(R.string.categories_delete_confirm),
			confirmLabel = getString(R.string.remove),
			destructive = true,
		) { viewModel.deleteCategory(categoryId) }
	}

	override fun onSelectionChanged(controller: SelectionController, count: Int) {
		super.onSelectionChanged(controller, count)
		if (count == 0) cancelActiveDrag()
	}

	// region AppBar Tab Strip Attachment

	// The category tabs live in the activity's AppBarLayout while this tab is visible, so they scroll
	// off-screen together with the search bar instead of being pinned above the edge-to-edge lists.
	fun showTabsInAppBar(transition: TabTransition) {
		val tabs = tabsComposeView ?: return
		val appBar = (activity as? AppBarOwner)?.appBar ?: return
		cancelPendingTabsEnter()
		when {
			transition == TabTransition.NONE -> {
				attachTabsToAppBar()
				tabs.stopTabsAnimation()
			}

			// Switched back before the strip finished sliding out: glide it back from where it is.
			tabs.parent === appBar -> tabs.slideTabsIn()
			else -> {
				val enter = Runnable {
					pendingTabsEnter = null
					attachTabsToAppBar()
					val distance = resources.getDimension(R.dimen.nav_tab_slide_distance)
					tabs.alpha = 0f
					tabs.translationX = -transition.slideX * distance
					tabs.translationY = -transition.slideY * distance
					tabs.slideTabsIn()
				}
				pendingTabsEnter = enter
				requireView().postDelayed(enter, resources.getInteger(R.integer.nav_tab_exit_duration).toLong())
			}
		}
	}

	fun hideTabsFromAppBar(transition: TabTransition) {
		val tabs = tabsComposeView ?: return
		cancelPendingTabsEnter()
		if (transition == TabTransition.NONE || tabs.parent !== (activity as? AppBarOwner)?.appBar) {
			detachTabsFromAppBar()
			return
		}
		val distance = resources.getDimension(R.dimen.nav_tab_exit_distance)
		tabs.animate()
			.alpha(0f)
			.translationX(transition.slideX * distance)
			.translationY(transition.slideY * distance)
			.setDuration(resources.getInteger(R.integer.nav_tab_exit_duration).toLong())
			.setInterpolator(AnimationUtils.loadInterpolator(tabs.context, R.interpolator.m3_easing_emphasized_accelerate))
			.withLayer()
			.withEndAction(::detachTabsFromAppBar)
	}

	// Same curve as the incoming tab's content after its hold (see interpolator/nav_tab_enter).
	private fun View.slideTabsIn() {
		animate()
			.alpha(1f)
			.translationX(0f)
			.translationY(0f)
			.setDuration(
				(resources.getInteger(R.integer.nav_tab_enter_duration) -
					resources.getInteger(R.integer.nav_tab_exit_duration)).toLong(),
			)
			.setInterpolator(AnimationUtils.loadInterpolator(context, R.interpolator.m3_easing_emphasized_decelerate))
			.withLayer()
	}

	private fun View.stopTabsAnimation() {
		animate().cancel()
		alpha = 1f
		translationX = 0f
		translationY = 0f
	}

	private fun cancelPendingTabsEnter() {
		isTabsAttachDeferred = false
		val enter = pendingTabsEnter ?: return
		pendingTabsEnter = null
		view?.removeCallbacks(enter)
	}

	private fun attachTabsToAppBar() {
		val tabs = tabsComposeView ?: return
		val appBar = (activity as? AppBarOwner)?.appBar ?: return
		if (tabs.parent === appBar) {
			return
		}
		(tabs.parent as? ViewGroup)?.removeView(tabs)
		tabs.isGone = viewModel.isEmpty.value
		appBar.addView(
			tabs,
			AppBarLayout.LayoutParams(
				AppBarLayout.LayoutParams.MATCH_PARENT,
				AppBarLayout.LayoutParams.WRAP_CONTENT,
			).apply {
				// Pull the flat strip close under layout_search's bottom padding (matching legacy XML -10dp).
				topMargin = (-10f * resources.displayMetrics.density).roundToInt()
				scrollFlags = if (settings.isNavBarPinned) {
					AppBarLayout.LayoutParams.SCROLL_FLAG_ENTER_ALWAYS or
						AppBarLayout.LayoutParams.SCROLL_FLAG_SNAP
				} else {
					AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL or
						AppBarLayout.LayoutParams.SCROLL_FLAG_ENTER_ALWAYS or
						AppBarLayout.LayoutParams.SCROLL_FLAG_SNAP
				}
			},
		)
	}

	private fun detachTabsFromAppBar() {
		val tabs = tabsComposeView ?: return
		tabs.stopTabsAnimation()
		val parent = tabs.parent as? ViewGroup ?: return
		parent.removeView(tabs)
	}

	// endregion
}
