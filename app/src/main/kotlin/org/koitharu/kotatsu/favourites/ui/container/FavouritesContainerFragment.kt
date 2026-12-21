package org.koitharu.kotatsu.favourites.ui.container

import android.graphics.Rect
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import androidx.appcompat.view.ActionMode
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isGone
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.recyclerview.widget.RecyclerView
import coil3.ImageLoader
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.alternatives.ui.AutoFixService
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.BaseFragment
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.compose.rememberCoordinatorBarScrollConnection
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.list.ListSelectionController
import org.koitharu.kotatsu.core.ui.list.decor.AbstractSelectionItemDecoration
import org.koitharu.kotatsu.core.ui.util.ActionModeListener
import org.koitharu.kotatsu.core.ui.util.PopupMenuMediator
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.util.ShareHelper
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.addMenuProvider
import org.koitharu.kotatsu.core.util.ext.consumeAll
import org.koitharu.kotatsu.core.util.ext.findAppCompatDelegate
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.systemBarsInsets
import org.koitharu.kotatsu.core.util.ext.toSet
import org.koitharu.kotatsu.core.util.ext.viewLifecycleScope
import kotlin.math.roundToInt
import org.koitharu.kotatsu.favourites.ui.list.FavouritesHostBinding
import org.koitharu.kotatsu.favourites.ui.list.FavouritesListFragment.Companion.NO_ID
import org.koitharu.kotatsu.favourites.ui.list.FavouritesListMenuProvider
import org.koitharu.kotatsu.favourites.ui.list.FavouritesPageActions
import org.koitharu.kotatsu.favourites.ui.list.FavouritesPageContent
import org.koitharu.kotatsu.favourites.ui.list.FavouritesPageController
import org.koitharu.kotatsu.favourites.ui.list.showFavouritesExtensionFilterPopup
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.ui.compose.ExpressiveEmptyState
import org.koitharu.kotatsu.list.ui.compose.rememberFilterChipHeightPx
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ExtensionFilter
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.main.ui.BottomBlurFactorProvider
import org.koitharu.kotatsu.main.ui.MainNavigationDelegate.TabTransition
import org.koitharu.kotatsu.main.ui.bottomBlurFactor
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner
import org.koitharu.kotatsu.main.ui.owners.BottomNavOwner
import kotlin.math.abs
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import javax.inject.Inject

private const val KEY_SELECTED_CATEGORY_ID = "selected_category_id"
private const val KEY_SELECTION_CATEGORY_ID = "selection_category_id"

@AndroidEntryPoint
class FavouritesContainerFragment :
	BaseFragment<FavouritesHostBinding>(),
	ActionModeListener,
	ListSelectionController.Callback,
	BottomBlurFactorProvider {

	@Inject
	lateinit var coil: ImageLoader

	@Inject
	lateinit var settings: AppSettings

	private val viewModel: FavouritesContainerViewModel by viewModels()

	// Set by MainNavigationDelegate when an animated tab switch creates this tab, so onViewCreated leaves
	// the category strip for showTabsInAppBar to add at the handoff.
	var isTabsAttachDeferred = false
	private var pendingTabsEnter: Runnable? = null

	private var tabsComposeView: ComposeView? = null
	private var dragOverlayHost: FavouritesDragOverlayHost? = null
	private var selectionController: ListSelectionController? = null
	private var composeScope: CoroutineScope? = null

	private val dragController = FavouritesDragController()
	private val gridStates = HashMap<Long, LazyGridState>()
	private val tabsState = mutableStateOf<List<FavouriteTabModel>>(emptyList())
	private val selectedIds = mutableStateOf(emptySet<Long>())
	private val leftInsetPx = mutableIntStateOf(0)
	private val rightInsetPx = mutableIntStateOf(0)
	private val bottomInsetPx = mutableIntStateOf(0)

	private var pagerState: PagerState? = null
	private var restoredCategoryId: Long? = null
	private var isReconcilingTabs: Boolean = false
	private var pendingSelectAll: Boolean = false
	private var pendingSelectAllSeen: Set<Long> = emptySet()
	private var selectionCategoryId: Long = NO_ID

	private val activeCategoryId: Long
		get() = viewModel.activeCategoryId.value ?: NO_ID

	private val selectedItemsIds: Set<Long>
		get() = selectionController?.snapshot().orEmpty()

	private val selectedItems: Set<Manga>
		get() = viewModel.pageControllerOrNull(selectionCategoryId)?.getLoadedManga(selectedItemsIds).orEmpty()

	override fun onCreateViewBinding(
		inflater: LayoutInflater,
		container: ViewGroup?,
	): FavouritesHostBinding = FavouritesHostBinding(MovingContainerComposeHost(inflater.context))

	override fun onSaveInstanceState(outState: Bundle) {
		super.onSaveInstanceState(outState)
		viewModel.activeCategoryId.value?.let { outState.putLong(KEY_SELECTED_CATEGORY_ID, it) }
		outState.putLong(KEY_SELECTION_CATEGORY_ID, selectionCategoryId)
	}

	override fun onViewBindingCreated(binding: FavouritesHostBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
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

		selectionController = ListSelectionController(
			appCompatDelegate = checkNotNull(findAppCompatDelegate()),
			decoration = object : AbstractSelectionItemDecoration() {
				override fun getItemId(parent: RecyclerView, child: View) = RecyclerView.NO_ID
			},
			registryOwner = this,
			callback = this,
		)

		val context = binding.host.context
		val tabsView = ComposeView(context).apply {
			clipChildren = false
			clipToPadding = false
			setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
			setContent {
				val tabs = tabsState.value
				val isSelecting = selectedIds.value.isNotEmpty()
				val density = LocalDensity.current
				val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
				val leftDp = with(density) { leftInsetPx.intValue.toDp() }
				val rightDp = with(density) { rightInsetPx.intValue.toDp() }

				DropSauceTheme {
					FavouritesCategoryTabStrip(
						tabs = tabs,
						pagerState = sharedPagerState,
						isSelecting = isSelecting,
						dragController = dragController,
						startInset = if (isRtl) rightDp else leftDp,
						endInset = if (isRtl) leftDp else rightDp,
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

		binding.host.composeView.setContent {
			val tabs = tabsState.value
			val isEmpty by viewModel.isEmpty.collectAsStateWithLifecycle()
			val listMode by viewModel.listMode.collectAsStateWithLifecycle()
			val gridScale by viewModel.gridScale.collectAsStateWithLifecycle()
			val titleTapToRead by viewModel.isTitleTapToReadEnabled.collectAsStateWithLifecycle()
			val currentSelectedIds = selectedIds.value
			val isSelecting = currentSelectedIds.isNotEmpty()

			// Hoisted once above HorizontalPager so disposing an offscreen page never kills nested
			// scroll and newly composed pages never inflate/measure Android Chip Views mid-swipe.
			val barScrollConnection = rememberCoordinatorBarScrollConnection(binding.host)
			val chipHeightPx = rememberFilterChipHeightPx()
			var pagerWidthPx by remember { mutableIntStateOf(0) }
			var pagerHeightPx by remember { mutableIntStateOf(0) }

			val scope = rememberCoroutineScope().also { composeScope = it }
			DisposableEffect(scope) {
				onDispose {
					if (composeScope === scope) composeScope = null
				}
			}

			// Reconcile pager index ONLY when the list/order of category IDs actually changes
			// (never on background count updates, which would yank an in-flight swipe backward).
			val tabIds = remember(tabs) { tabs.map { it.id } }
			LaunchedEffect(tabIds) {
				val currentTabs = tabsState.value
				val validTabIds = currentTabs.mapTo(HashSet(currentTabs.size)) { it.id }
				gridStates.keys.retainAll(validTabIds)
				viewModel.releaseStalePages(validTabIds)
				if (isSelecting && selectionCategoryId !in validTabIds) {
					actionModeDelegate.finishActionMode()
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

			val density = LocalDensity.current
			val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
			val leftDp = with(density) { leftInsetPx.intValue.toDp() }
			val rightDp = with(density) { rightInsetPx.intValue.toDp() }
			val bottomDp = with(density) { bottomInsetPx.intValue.toDp() }
			val startDp = if (isRtl) rightDp else leftDp
			val endDp = if (isRtl) leftDp else rightDp

			DropSauceTheme {
				when {
					isEmpty -> {
						Box(
							modifier = Modifier
								.fillMaxSize()
								.padding(start = startDp, end = endDp, bottom = bottomDp),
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
								val pageSelectedIds = if (isSelectionOwner) currentSelectedIds else emptySet()
								val canDrag = isSelectionOwner && tabs.any { it.id != NO_ID && it.id != tab.id }

								LaunchedEffect(pageState, isSelectionOwner) {
									if (!isSelectionOwner || pageState.isLoading || pageState.error != null) return@LaunchedEffect
									val controller = selectionController ?: return@LaunchedEffect
									if (controller.count > 0) {
										controller.retainAll(pageState.validIds())
										if (pendingSelectAll && selectedIds.value.isNotEmpty()) {
											val validIds = pageState.allMangaModels().mapTo(HashSet()) { it.id }
											val newlyLoaded = validIds - pendingSelectAllSeen
											if (newlyLoaded.isNotEmpty()) {
												controller.addAll(newlyLoaded)
											}
											pendingSelectAllSeen = pendingSelectAllSeen + validIds
											if (!pageState.canLoadMore) {
												pendingSelectAll = false
												pageController.retainSelection(selectedIds.value)
												pendingSelectAllSeen = emptySet()
											}
										}
										controller.invalidate()
									}
								}

								val pageActions = remember(tab.id, pageController) {
									createPageActions(tab.id, pageController)
								}

								FavouritesPageContent(
									host = binding.host,
									gridState = gridState,
									state = pageState,
									settingsListMode = listMode,
									sortOrder = pageSortOrder,
									gridScale = gridScale,
									isTitleTapToReadEnabled = titleTapToRead,
									selectedIds = pageSelectedIds,
									canDragSelected = canDrag,
									startInset = startDp,
									endInset = endDp,
									bottomInset = bottomDp,
									imageLoader = coil,
									actions = pageActions,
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
		}

		if (!isHidden && !isTabsAttachDeferred) {
			attachTabsToAppBar()
		}
		actionModeDelegate.addListener(this)
		viewModel.isEmpty.observe(viewLifecycleOwner, Lifecycle.State.STARTED, ::onEmptyStateChanged)
		addMenuProvider(FavouritesContainerMenuProvider(router, ::openRandomFromCurrentTab))
		addMenuProvider(
			FavouritesListMenuProvider(
				router = router,
				categoryIdProvider = {
					val page = pagerState?.currentPage
					page?.let { tabsState.value.getOrNull(it)?.id } ?: activeCategoryId
				},
				sortOrderProvider = {
					val id = pagerState?.currentPage?.let { tabsState.value.getOrNull(it)?.id }
					id?.let { viewModel.pageControllerOrNull(it)?.sortOrder?.value }
						?: viewModel.activeSortOrder.value
				},
				onSortOrderSelected = { order ->
					val id = pagerState?.currentPage?.let { tabsState.value.getOrNull(it)?.id }
					if (id != null) {
						viewModel.pageController(id).setSortOrder(order)
					} else {
						viewModel.setActiveSortOrder(order)
					}
				},
				isVisibleProvider = { viewModel.categories.value.isNotEmpty() },
			),
		)
		viewModel.onError.observeEvent(viewLifecycleOwner, SnackbarErrorObserver(binding.host.composeView, this))
		viewModel.onActionDone.observeEvent(viewLifecycleOwner, ReversibleActionObserver(binding.host.composeView))
	}

	override fun onPause() {
		super.onPause()
		cancelActiveDrag()
	}

	private fun openRandomFromCurrentTab() {
		val categoryId = pagerState?.currentPage?.let { tabsState.value.getOrNull(it)?.id } ?: activeCategoryId
		viewLifecycleScope.launch {
			val manga = withContext(Dispatchers.Default) { viewModel.findRandomManga(categoryId) }
			if (!isResumed) return@launch
			if (manga != null) {
				router.openDetails(manga)
			} else {
				viewBinding?.host?.composeView?.let { anchor ->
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
		actionModeDelegate.removeListener(this)
		selectionController = null
		pagerState = null
		composeScope = null
		gridStates.clear()
		super.onDestroyView()
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val bars = insets.systemBarsInsets
		val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
		leftInsetPx.intValue = maxOf(bars.left, cutout.left)
		rightInsetPx.intValue = maxOf(bars.right, cutout.right)
		bottomInsetPx.intValue = bars.bottom
		return insets.consumeAll(
			WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
		)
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

	/**
	 * Back to the top of Favourites (and re-expands a hidden top bar). When [smooth] is false
	 * (reopening the Favourites bottom-nav tab), resets every cached category page to the top.
	 */
	fun scrollToTop(smooth: Boolean) {
		(activity as? AppBarOwner)?.appBar?.setExpanded(true, smooth)
		val scope = composeScope ?: return
		if (smooth) {
			val state = gridStates[activeCategoryId] ?: return
			scope.launch {
				if (state.firstVisibleItemIndex > 24) {
					state.scrollToItem(24)
				}
				state.animateScrollToItem(0)
			}
		} else {
			viewModel.clearSavedScrollPositions()
			// Not scrollToItem: an off-screen page that isn't built yet would suspend it until it is.
			for (state in gridStates.values) {
				state.requestScrollToItem(0)
			}
		}
	}

	override fun onActionModeStarted(mode: ActionMode) = Unit

	override fun onActionModeFinished(mode: ActionMode) {
		cancelActiveDrag()
	}

	private fun onEmptyStateChanged(isEmpty: Boolean) {
		tabsComposeView?.isGone = isEmpty
	}

	private fun createPageActions(
		categoryId: Long,
		pageController: FavouritesPageController,
	): FavouritesPageActions = object : FavouritesPageActions {

		override fun onItemClick(item: MangaListModel) {
			val controller = selectionController ?: return
			if (controller.onItemClick(null, item.id)) {
				val isChecked = item.id in controller.peekCheckedIds()
				view?.hapticFeedback(if (isChecked) HapticEffect.LIGHT_CLICK else HapticEffect.DESELECT)
			} else {
				router.openDetails(item.toMangaWithOverride())
			}
		}

		override fun onItemLongClick(item: MangaListModel) {
			selectionCategoryId = categoryId
			if (selectionController?.onItemLongClick(null, item.id) == true) {
				view?.hapticFeedback(HapticEffect.LONG_PRESS)
			}
		}

		override fun onReadClick(manga: Manga) {
			val controller = selectionController ?: return
			if (controller.onItemClick(null, manga.id)) {
				val isChecked = manga.id in controller.peekCheckedIds()
				view?.hapticFeedback(if (isChecked) HapticEffect.LIGHT_CLICK else HapticEffect.DESELECT)
			} else {
				router.openReader(manga)
			}
		}

		override fun onFilterOptionClick(option: ListFilterOption) {
			selectionController?.clear()
			pageController.toggleFilterOption(option)
		}

		override fun onExtensionFilterClick(filter: ExtensionFilter, anchorBounds: Rect) {
			val hostView = viewBinding?.host?.composeView ?: return
			showFavouritesExtensionFilterPopup(
				anchorView = hostView,
				anchorBounds = anchorBounds,
				initialFilter = filter,
				pageStateFlow = pageController.state,
				imageLoader = coil,
				onOptionChanged = { option, isApplied ->
					selectionController?.clear()
					pageController.setFilterOption(option, isApplied)
				},
				onReset = { options ->
					selectionController?.clear()
					pageController.clearFilterOptions(options)
				},
			)
		}

		override fun onClearFiltersClick() = pageController.clearFilter()

		override fun onTogglePinnedCollapsed() = pageController.togglePinnedCollapsed()

		override fun onVisible(first: Int, last: Int) = pageController.onVisible(first, last)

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
						actionModeDelegate.finishActionMode()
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
		// Mount on decorView (above ActionBarContextView) so landscape drags aren't clipped behind ActionMode.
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
		val provider = FavouriteTabPopupMenuProvider(tabsView.context, router, viewModel, tab.id)
		PopupMenuMediator(provider).show(tabsView, boundsInWindow)
	}

	// region Selection

	override fun onSelectionChanged(controller: ListSelectionController, count: Int) {
		selectedIds.value = if (count == 0) emptySet() else controller.peekCheckedIds().toSet()
		if (!pendingSelectAll || count == 0) viewModel.pageControllerOrNull(selectionCategoryId)?.retainSelection(selectedIds.value)
		if (count == 0) {
			pendingSelectAll = false
			pendingSelectAllSeen = emptySet()
			cancelActiveDrag()
		}
	}

	override fun onCreateActionMode(
		controller: ListSelectionController,
		menuInflater: MenuInflater,
		menu: Menu,
	): Boolean {
		menuInflater.inflate(R.menu.mode_favourites, menu)
		return true
	}

	override fun onPrepareActionMode(controller: ListSelectionController, mode: ActionMode?, menu: Menu): Boolean {
		val page = viewModel.pageControllerOrNull(selectionCategoryId)
		val pinned = page?.pinnedIds?.value.orEmpty()
		val ids = selectedItemsIds
		val items = selectedItems
		val hasNoLocal = items.none { it.isLocal }
		val isSingleSelection = controller.count == 1
		menu.findItem(R.id.action_pin)?.isVisible = ids.isNotEmpty() && ids.none { it in pinned }
		menu.findItem(R.id.action_unpin)?.isVisible = ids.isNotEmpty() && ids.all { it in pinned }
		menu.findItem(R.id.action_save)?.isVisible = hasNoLocal
		menu.findItem(R.id.action_fix)?.isVisible = hasNoLocal
		menu.findItem(R.id.action_edit_override)?.isVisible = isSingleSelection
		menu.findItem(R.id.action_select_all)?.isVisible = !pendingSelectAll && page != null &&
			(page.state.value.canLoadMore || controller.count < page.allLoadedMangaIds().size)
		return super.onPrepareActionMode(controller, mode, menu)
	}

	override fun onActionItemClicked(controller: ListSelectionController, mode: ActionMode?, item: MenuItem): Boolean {
		val page = viewModel.pageControllerOrNull(selectionCategoryId) ?: return false
		return when (item.itemId) {
			R.id.action_pin -> {
				page.setPinned(selectedItemsIds, true)
				mode?.finish()
				true
			}

			R.id.action_unpin -> {
				page.setPinned(selectedItemsIds, false)
				mode?.finish()
				true
			}

			R.id.action_remove -> {
				page.removeFromFavourites(selectedItemsIds)
				mode?.finish()
				true
			}

			R.id.action_share -> {
				ShareHelper(requireContext()).shareMangaLinks(selectedItems)
				mode?.finish()
				true
			}

			R.id.action_favourite -> {
				router.showFavoriteDialog(selectedItems)
				mode?.finish()
				true
			}

			R.id.action_save -> {
				router.showDownloadDialog(selectedItems, viewBinding?.host)
				mode?.finish()
				true
			}

			R.id.action_edit_override -> {
				router.openMangaOverrideConfig(selectedItems.singleOrNull() ?: return false)
				mode?.finish()
				true
			}

			R.id.action_fix -> {
				val itemsSnapshot = selectedItemsIds
				val ctx = context ?: return false
				showConfirmDialog(
					context = ctx,
					icon = R.drawable.ic_auto_fix,
					title = item.title?.toString().orEmpty(),
					message = ctx.getString(R.string.manga_fix_prompt),
					confirmLabel = ctx.getString(R.string.fix),
				) {
					AutoFixService.start(ctx, itemsSnapshot)
					mode?.finish()
				}
				true
			}

			R.id.action_mark_read, R.id.action_mark_unread -> {
				val isRead = item.itemId == R.id.action_mark_read
				val itemsSnapshot = selectedItems
				val ctx = context ?: return false
				showConfirmDialog(
					context = ctx,
					icon = if (isRead) R.drawable.ic_eye_check else R.drawable.ic_mark_unread,
					title = ctx.getString(if (isRead) R.string.mark_as_read else R.string.mark_as_unread),
					message = ctx.getString(if (isRead) R.string.mark_as_completed_prompt else R.string.mark_as_unread_prompt),
				) {
					page.markAsRead(itemsSnapshot, isRead)
					mode?.finish()
				}
				true
			}

			R.id.action_select_all -> {
				val loaded = page.allLoadedMangaIds()
				pendingSelectAll = page.state.value.canLoadMore
				controller.addAll(loaded)
				if (pendingSelectAll) {
					pendingSelectAllSeen = loaded.toSet()
					page.requestAllItems()
				}
				true
			}

			else -> false
		}
	}

	// endregion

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
