package org.koitharu.kotatsu.details.ui.pager

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect as AndroidRect
import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import coil3.ImageLoader
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.sidesheet.SideSheetDialog
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.bookmarks.domain.Bookmark
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.model.LocalMangaSource
import org.koitharu.kotatsu.core.model.ScanlatorMerge
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.nav.ReaderIntent
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ChaptersSortOrder
import org.koitharu.kotatsu.core.ui.dialog.showMultiChoiceDialog
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.ui.menu.showMenu
import org.koitharu.kotatsu.core.ui.sheet.AdaptiveSheetBehavior.Companion.STATE_DRAGGING
import org.koitharu.kotatsu.core.ui.sheet.AdaptiveSheetBehavior.Companion.STATE_EXPANDED
import org.koitharu.kotatsu.core.ui.sheet.AdaptiveSheetBehavior.Companion.STATE_HIDDEN
import org.koitharu.kotatsu.core.ui.sheet.AdaptiveSheetBehavior.Companion.STATE_SETTLING
import org.koitharu.kotatsu.core.ui.sheet.BaseAdaptiveSheet
import org.koitharu.kotatsu.core.ui.sheet.CompactHandlePadding
import org.koitharu.kotatsu.core.ui.util.PredictiveBackCallback
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.util.LocaleStringComparator
import org.koitharu.kotatsu.core.util.ext.findParentCallback
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.details.ui.DetailsExpressiveActivity
import org.koitharu.kotatsu.details.ui.DetailsViewModel
import org.koitharu.kotatsu.details.ui.model.ChapterListItem
import org.koitharu.kotatsu.details.ui.pager.bookmarks.BookmarksViewModel
import org.koitharu.kotatsu.details.ui.pager.pages.PageThumbnail
import org.koitharu.kotatsu.details.ui.pager.pages.PagesSavedObserver
import org.koitharu.kotatsu.details.ui.pager.pages.PagesViewModel
import org.koitharu.kotatsu.details.ui.withVolumeHeaders
import org.koitharu.kotatsu.download.ui.worker.DownloadStartedObserver
import org.koitharu.kotatsu.list.ui.GridColumns
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.local.data.input.PdfPages
import org.koitharu.kotatsu.local.data.isEpub
import org.koitharu.kotatsu.local.ui.LocalChaptersRemoveService
import org.koitharu.kotatsu.reader.ui.PageSaveHelper
import org.koitharu.kotatsu.reader.ui.ReaderNavigationCallback
import org.koitharu.kotatsu.reader.ui.ReaderState
import org.koitharu.kotatsu.reader.ui.pager.ReaderPage
import org.koitharu.kotatsu.reader.ui.showChapterJumpDialog
import javax.inject.Inject
import com.google.android.material.R as materialR

@AndroidEntryPoint
class ChaptersPagesSheet : BaseAdaptiveSheet() {

	@Inject
	lateinit var settings: AppSettings

	@Inject
	lateinit var coil: ImageLoader

	@Inject
	lateinit var pageSaveHelperFactory: PageSaveHelper.Factory

	private val viewModel by ChaptersPagesViewModel.ActivityVMLazy(this)
	private val pagesViewModel by viewModels<PagesViewModel>()
	private val bookmarksViewModel by viewModels<BookmarksViewModel>()
	private lateinit var pageSaveHelper: PageSaveHelper

	private var isSearchOpen by mutableStateOf(false)
	private var isSearchFocusReady by mutableStateOf(true)
	private var isGridSizeOpen by mutableStateOf(false)
	private var selectedChapterIds by mutableStateOf<Set<Long>>(emptySet())
	private var selectedPageIds by mutableStateOf<Set<Long>>(emptySet())
	private var selectedBookmarkIds by mutableStateOf<Set<Long>>(emptySet())
	private var pagesGridWidthPx by mutableIntStateOf(0)
	private var chaptersScrollToTopTick by mutableIntStateOf(0)
	private var pagesScrollToTopTick by mutableIntStateOf(0)
	private var bookmarksScrollToTopTick by mutableIntStateOf(0)

	private var startInsetPx by mutableIntStateOf(0)
	private var endInsetPx by mutableIntStateOf(0)
	private var bottomInsetPx by mutableIntStateOf(0)

	// Height of the pager that hangs below the screen, see onSheetMoved.
	private var offScreenPx by mutableIntStateOf(0)

	private var isEpubState by mutableStateOf(false)
	private var currentTabs by mutableStateOf(emptyList<SheetTab>())
	private lateinit var pagerState: PagerState
	private lateinit var chapterItemsFlow: Flow<List<ListModel>>

	private var isSheetUiLocked = false
	private var pendingCoverCleanup: (() -> Unit)? = null
	private var currentPagerPage = -1

	private val sheetBackCallback = object : PredictiveBackCallback(false) {
		override val backPreviewTarget: View?
			get() = view

		override fun onBackConfirmed() {
			when {
				hasActiveSelection() -> clearAllSelections()
				isSearchOpen -> closeSearch()
				isGridSizeOpen -> closeGridSize()
			}
		}
	}

	override val titleRes: Int
		get() = R.string.chapters

	override val handlePadding: PaddingValues
		get() = CompactHandlePadding

	override val isHandleCollapsible: Boolean
		get() = true

	override fun getTheme(): Int {
		return if (context?.resources?.getBoolean(R.bool.is_tablet) == true) {
			super.getTheme()
		} else {
			R.style.ThemeOverlay_Kotatsu_DetailsBottomSheetDialog
		}
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		// The same saved state can move between a popup and a two-pane host.
		showsDialog = id == 0
		currentPagerPage = savedInstanceState?.getInt(STATE_CURRENT_TAB, -1) ?: -1
		pageSaveHelper = pageSaveHelperFactory.create(this)
		viewModel.mangaDetails.observe(this, bookmarksViewModel)
		if (settings.isPagesTabEnabled) {
			combine(
				viewModel.mangaDetails,
				viewModel.readingState,
				viewModel.selectedBranch,
				viewModel.isChaptersReversed,
			) { details, readingState, branch, isReversed ->
				if (details != null && !details.toManga().isEpub && (details.isLoaded || details.chapters.isNotEmpty())) {
					PagesViewModel.State(details.filterChapters(branch), readingState, branch, isReversed)
				} else {
					null
				}
			}.flowOn(Dispatchers.Default)
				.observe(this, pagesViewModel::updateState)
		}
	}

	override fun onSheetCreated(savedInstanceState: Bundle?) {
		disableFitToContents()

		val args = arguments ?: Bundle.EMPTY
		isEpubState = viewModel.getMangaOrNull()?.isEpub == true
		currentTabs = buildTabs(isEpub = isEpubState)
		var defaultTab = if (currentPagerPage >= 0) {
			currentPagerPage
		} else {
			var tab = args.getInt(AppRouter.KEY_TAB, settings.defaultDetailsTab)
			if (isEpubState) {
				tab = if (tab == TAB_BOOKMARKS) 1 else TAB_CHAPTERS
			} else if (!settings.isPagesTabEnabled) {
				tab = (tab - 1).coerceAtLeast(TAB_CHAPTERS)
			}
			tab
		}
		defaultTab = defaultTab.coerceIn(0, currentTabs.lastIndex)
		currentPagerPage = defaultTab

		pagerState = PagerState(currentPage = defaultTab, pageCount = { currentTabs.size })
		val appContext = requireContext().applicationContext

		viewModel.mangaDetails.observe(viewLifecycleOwner) { details ->
			val epub = details?.toManga()?.isEpub == true
			if (epub != isEpubState) {
				val prevTab = currentTabs.getOrNull(pagerState.currentPage)
				isEpubState = epub
				val updatedTabs = buildTabs(isEpub = epub)
				currentTabs = updatedTabs
				val mapped = when (prevTab) {
					SheetTab.BOOKMARKS, SheetTab.HIGHLIGHTS -> updatedTabs.lastIndex
					else -> 0
				}.coerceIn(0, updatedTabs.lastIndex)
				if (mapped != pagerState.currentPage) {
					viewLifecycleOwner.lifecycleScope.launch {
						pagerState.scrollToPage(mapped)
					}
				}
			}
		}

		// Restore search bar if an active query survived a configuration change.
		if (viewModel.chaptersQuery.value.isNotEmpty()) {
			isSearchOpen = true
			syncSheetLockAndBack()
		}

		chapterItemsFlow = combine(
			viewModel.chapters,
			viewModel.chaptersQuery,
			viewModel.isDownloadedOnly,
			viewModel.chaptersSortOrder,
		) { list, query, downloadedOnly, sortOrder ->
			// Volume headers and "missing chapters" gaps only describe the source's own ordering, so
			// they are dropped once the list is re-sorted.
			if (sortOrder != ChaptersSortOrder.SOURCE) {
				ArrayList<ListModel>(list)
			} else {
				list.withVolumeHeaders(appContext, showMissingChapters = query.isEmpty() && !downloadedOnly)
			}
		}.flowOn(Dispatchers.Default)

		onBackPressedDispatcher.addCallback(viewLifecycleOwner, sheetBackCallback)
		val snackbarHost = requireView()

		viewModel.onOpenChapterInBrowser.observeEvent(viewLifecycleOwner) { url ->
			val manga = viewModel.getMangaOrNull()
			router.openBrowser(url = url, source = manga?.source, title = manga?.title)
		}
		pagesViewModel.onPageSaved.observeEvent(viewLifecycleOwner, PagesSavedObserver(snackbarHost))
		pagesViewModel.onError.observeEvent(viewLifecycleOwner, SnackbarErrorObserver(snackbarHost, this))
		bookmarksViewModel.onError.observeEvent(viewLifecycleOwner, SnackbarErrorObserver(snackbarHost, this))
		bookmarksViewModel.onActionDone.observeEvent(viewLifecycleOwner, ReversibleActionObserver(snackbarHost))
		// Embedded as the details screen's right pane (no dialog), the activity shows these messages.
		if (dialog != null) {
			viewModel.onError.observeEvent(viewLifecycleOwner, SnackbarErrorObserver(snackbarHost, this))
			viewModel.onActionDone.observeEvent(viewLifecycleOwner, ReversibleActionObserver(snackbarHost))
			viewModel.onDownloadStarted.observeEvent(viewLifecycleOwner, DownloadStartedObserver(snackbarHost))
		}
	}

	@Composable
	override fun Content() {
		val surfaceColor = remember { ComposeColor(detailsSheetSurfaceColor()) }
		Column(modifier = Modifier.fillMaxSize()) {
			TabsHeader(surfaceColor)
			TabsPager(surfaceColor, Modifier.weight(1f))
		}
	}

	@Composable
	private fun TabsHeader(surfaceColor: ComposeColor) {
		val density = LocalDensity.current
		val scope = rememberCoroutineScope()
		val newChaptersCount by viewModel.newChaptersCount.collectAsStateWithLifecycle()
		val searchQuery by viewModel.chaptersQuery.collectAsStateWithLifecycle()
		val allChapters by viewModel.chapters.collectAsStateWithLifecycle()
		val gridScale by pagesViewModel.gridScale.collectAsStateWithLifecycle()

		val tabs = currentTabs
		val isEpub = isEpubState
		val currentTab = tabs.getOrElse(pagerState.currentPage) { SheetTab.CHAPTERS }
		val activeSelectedCount = when (currentTab) {
			SheetTab.CHAPTERS -> selectedChapterIds.size
			SheetTab.PAGES -> selectedPageIds.size
			SheetTab.BOOKMARKS, SheetTab.HIGHLIGHTS -> selectedBookmarkIds.size
		}
		val selectionActions = when (currentTab) {
			SheetTab.CHAPTERS -> remember(selectedChapterIds, allChapters) {
				buildChapterSelectionActions(allChapters)
			}

			SheetTab.PAGES -> remember(selectedPageIds) {
				buildPageSelectionActions()
			}

			SheetTab.BOOKMARKS, SheetTab.HIGHLIGHTS -> remember(selectedBookmarkIds, isEpub) {
				buildBookmarkSelectionActions(isEpub)
			}
		}

		val effectiveWidth = pagesGridWidthPx.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
		val maxGridColumns = remember(effectiveWidth) {
			GridColumns.maxColumns(resources, effectiveWidth)
		}
		val currentGridColumns = remember(effectiveWidth, gridScale) {
			GridColumns.columnsFor(resources, effectiveWidth, gridScale)
		}

		ChaptersPagesHeaderBar(
			surfaceColor = surfaceColor,
			isEmbedded = dialog == null,
			tabs = tabs,
			pagerState = pagerState,
			newChaptersCount = newChaptersCount,
			isSearchOpen = isSearchOpen,
			isSearchFocusReady = isSearchFocusReady,
			searchQuery = searchQuery,
			isGridSizeOpen = isGridSizeOpen,
			gridColumns = currentGridColumns,
			maxGridColumns = maxGridColumns,
			selectedCount = activeSelectedCount,
			selectionActions = selectionActions,
			startInset = with(density) { startInsetPx.toDp() },
			endInset = with(density) { endInsetPx.toDp() },
			onTabClick = { index, isReselect ->
				if (isReselect) {
					when (tabs.getOrNull(index)) {
						SheetTab.CHAPTERS -> chaptersScrollToTopTick++
						SheetTab.PAGES -> pagesScrollToTopTick++
						SheetTab.BOOKMARKS, SheetTab.HIGHLIGHTS -> bookmarksScrollToTopTick++
						null -> Unit
					}
				} else {
					scope.launch { pagerState.animateScrollToPage(index) }
				}
			},
			onOpenSearch = ::openSearch,
			onSearchQueryChange = { viewModel.performChapterSearch(it) },
			onCloseSearch = ::closeSearch,
			onOpenOverflowMenu = { bounds -> showChaptersOverflowMenu(requireView(), bounds) },
			onOpenSelectionOverflowMenu = { overflow, bounds ->
				showSelectionOverflowMenu(requireView(), overflow, bounds)
			},
			onOpenGridSize = ::openGridSize,
			onGridColumnsChange = { cols ->
				val width = pagesGridWidthPx.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
				settings.gridSizePages = GridColumns.gridSizeFor(resources, width, cols)
			},
			onCloseGridSize = ::closeGridSize,
			onClearSelection = ::clearAllSelections,
		)
	}

	@Composable
	private fun TabsPager(surfaceColor: ComposeColor, modifier: Modifier) {
		val density = LocalDensity.current
		val chapterItems by chapterItemsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
		val quickFilter by viewModel.quickFilter.collectAsStateWithLifecycle(initialValue = emptyList())
		val isGridView by viewModel.isChaptersInGridView.collectAsStateWithLifecycle()
		val isReversed by viewModel.isChaptersReversed.collectAsStateWithLifecycle()
		val isChaptersLoading by viewModel.isLoading.collectAsStateWithLifecycle()
		val emptyReason by viewModel.emptyReason.collectAsStateWithLifecycle()
		val searchQuery by viewModel.chaptersQuery.collectAsStateWithLifecycle()

		val pageItems by pagesViewModel.thumbnails.collectAsStateWithLifecycle()
		val pagesGridScale by pagesViewModel.gridScale.collectAsStateWithLifecycle()
		val isPagesLoading by pagesViewModel.isLoading.collectAsStateWithLifecycle()
		val isPagesLoadingUp by pagesViewModel.isLoadingUp.collectAsStateWithLifecycle()
		val isPagesLoadingDown by pagesViewModel.isLoadingDown.collectAsStateWithLifecycle()

		val bookmarkItems by bookmarksViewModel.content.collectAsStateWithLifecycle()
		val bookmarksGridScale by bookmarksViewModel.gridScale.collectAsStateWithLifecycle()

		val startDp = with(density) { startInsetPx.toDp() }
		val endDp = with(density) { endInsetPx.toDp() }
		val bottomDp = with(density) { bottomInsetPx.toDp() }

		val tabs = currentTabs
		val isEpub = isEpubState
		LaunchedEffect(chapterItems) {
			if (selectedChapterIds.isNotEmpty()) {
				val valid = chapterItems.mapNotNullTo(HashSet()) { (it as? ChapterListItem)?.chapter?.id }
				val pruned = selectedChapterIds.intersect(valid)
				if (pruned != selectedChapterIds) {
					selectedChapterIds = pruned
					syncSheetLockAndBack()
				}
			}
		}
		LaunchedEffect(pageItems) {
			if (selectedPageIds.isNotEmpty()) {
				val valid = pageItems.mapNotNullTo(HashSet()) { (it as? PageThumbnail)?.page?.id }
				val pruned = selectedPageIds.intersect(valid)
				if (pruned != selectedPageIds) {
					selectedPageIds = pruned
					syncSheetLockAndBack()
				}
			}
		}
		LaunchedEffect(bookmarkItems) {
			if (selectedBookmarkIds.isNotEmpty()) {
				val valid = bookmarkItems.mapNotNullTo(HashSet()) { (it as? Bookmark)?.pageId }
				val pruned = selectedBookmarkIds.intersect(valid)
				if (pruned != selectedBookmarkIds) {
					selectedBookmarkIds = pruned
					syncSheetLockAndBack()
				}
			}
		}
		LaunchedEffect(pagerState, tabs) {
			snapshotFlow { pagerState.currentPage }
				.distinctUntilChanged()
				.collect { page ->
					currentPagerPage = page
					tabs.getOrNull(page)?.let { settings.lastDetailsTab = it.tabId }
				}
		}

		val isInteractionLocked = isSearchOpen || isGridSizeOpen || hasActiveSelection()

		HorizontalPager(
			state = pagerState,
			key = { tabs.getOrNull(it) ?: it },
			beyondViewportPageCount = (tabs.size - 1).coerceAtLeast(0),
			userScrollEnabled = tabs.size > 1 && !isInteractionLocked,
			modifier = modifier
				.sheetScrollArea()
				.layout { measurable, constraints ->
					val height = (constraints.maxHeight - offScreenPx).coerceAtLeast(0)
					val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth, height))
					layout(placeable.width, constraints.maxHeight) { placeable.place(0, 0) }
				}
				.background(surfaceColor),
		) { pageIndex ->
			when (tabs.getOrNull(pageIndex)) {
				SheetTab.CHAPTERS -> ChaptersTabContent(
					items = chapterItems,
					quickFilter = quickFilter,
					isGridView = isGridView,
					isReversed = isReversed,
					isLoading = isChaptersLoading,
					emptyReason = emptyReason,
					searchQuery = searchQuery,
					selectedIds = selectedChapterIds,
					scrollToTopTrigger = chaptersScrollToTopTick,
					startInset = startDp,
					endInset = endDp,
					bottomInset = bottomDp,
					imageLoader = coil,
					onChapterClick = ::onChapterClick,
					onChapterLongClick = ::onChapterLongClick,
					onBranchSelected = viewModel::setSelectedBranch,
				)

				SheetTab.PAGES -> PagesTabContent(
					items = pageItems,
					gridScale = pagesGridScale,
					isLoading = isPagesLoading,
					isLoadingUp = isPagesLoadingUp,
					isLoadingDown = isPagesLoadingDown,
					emptyReason = emptyReason,
					selectedIds = selectedPageIds,
					scrollToTopTrigger = pagesScrollToTopTick,
					startInset = startDp,
					endInset = endDp,
					bottomInset = bottomDp,
					imageLoader = coil,
					onGridWidthChanged = { pagesGridWidthPx = it },
					onPageClick = ::onPageClick,
					onPageLongClick = ::onPageLongClick,
					onLoadPrevChapter = pagesViewModel::loadPrevChapter,
					onLoadNextChapter = pagesViewModel::loadNextChapter,
				)

				SheetTab.BOOKMARKS, SheetTab.HIGHLIGHTS -> BookmarksTabContent(
					items = bookmarkItems,
					gridScale = bookmarksGridScale,
					isEpub = isEpub,
					selectedIds = selectedBookmarkIds,
					scrollToTopTrigger = bookmarksScrollToTopTick,
					startInset = startDp,
					endInset = endDp,
					bottomInset = bottomDp,
					imageLoader = coil,
					onGridWidthChanged = { pagesGridWidthPx = it },
					onBookmarkClick = ::onBookmarkClick,
					onBookmarkLongClick = ::onBookmarkLongClick,
				)

				null -> Unit
			}
		}
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		if (dialog == null) {
			// Embedded floating sidebar clears system bars and cutouts via its outer card margins.
			startInsetPx = 0
			endInsetPx = 0
			bottomInsetPx = 0
			return insets
		}
		val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
		val isRightAnchored = dialog is SideSheetDialog
		startInsetPx = if (isRightAnchored) 0 else bars.left
		endInsetPx = bars.right
		bottomInsetPx = bars.bottom
		return insets
	}

	override fun onStart() {
		super.onStart()
		applyDetailsSheetSurface()
		// In the details screen the sheet opens half-expanded, its top level with the progress card (just
		// under the cover in the centred layout). Keep nested list swipes for the Compose lists; only
		// direct drags on the header/tabs move the sheet.
		if (viewModel is DetailsViewModel) {
			setHalfExpanded(anchoredHalfRatio())
		}
	}

	override fun onSaveInstanceState(outState: Bundle) {
		super.onSaveInstanceState(outState)
		if (currentPagerPage >= 0) {
			outState.putInt(STATE_CURRENT_TAB, currentPagerPage)
		}
	}

	override fun onDestroyView() {
		pendingCoverCleanup?.invoke()
		pendingCoverCleanup = null
		if (isSearchOpen && activity?.isChangingConfigurations != true) {
			viewModel.performChapterSearch(null)
		}
		isSearchOpen = false
		isSearchFocusReady = true
		isGridSizeOpen = false
		selectedChapterIds = emptySet()
		selectedPageIds = emptySet()
		selectedBookmarkIds = emptySet()
		isSheetUiLocked = false
		super.onDestroyView()
	}

	// The sheet is match_parent tall, so short of full screen its bottom hangs off-screen and the lists'
	// last items (and the fast-scroll track's end) can't be reached. Pad the pager up to the screen edge.
	// While the sheet is moving the pager may only grow (so rising content is revealed live); it is
	// trimmed once the sheet rests. Otherwise dragging the sheet away would squeeze the lists to
	// nothing, and the only part that changes is off-screen anyway.
	override fun onSheetMoved(sheet: View) {
		val parent = sheet.parent as? View ?: return
		val offScreen = (sheet.bottom - parent.height).coerceAtLeast(0)
		offScreenPx = when (behavior?.state) {
			STATE_DRAGGING, STATE_SETTLING, STATE_HIDDEN -> minOf(offScreen, offScreenPx)
			else -> offScreen
		}
	}

	/** Share of the screen below the details screen's anchor; the default when it is off screen or too low. */
	private fun anchoredHalfRatio(): Float {
		val anchor = (activity as? DetailsExpressiveActivity)?.chaptersSheetTop ?: Float.NaN
		val root = requireActivity().window.decorView
		val rootTop = IntArray(2).also(root::getLocationOnScreen)[1]
		val ratio = (rootTop + root.height - anchor) / root.height
		return if (ratio in 0.3f..0.92f) ratio else HALF_EXPANDED_RATIO
	}

	private fun applyDetailsSheetSurface() {
		val surfaceColor = detailsSheetSurfaceColor()
		view?.setBackgroundColor(surfaceColor)
		val sheetView = dialog?.findViewById<View>(materialR.id.m3_side_sheet)
			?: dialog?.findViewById<View>(materialR.id.design_bottom_sheet)
			?: return
		val surfaceColorState = ColorStateList.valueOf(surfaceColor)
		sheetView.elevation = 0f
		sheetView.clipToOutline = true
		sheetView.backgroundTintList = surfaceColorState
		fun applyShapeSurface() {
			(sheetView.background as? MaterialShapeDrawable)?.apply {
				fillColor = surfaceColorState
				tintList = surfaceColorState
				elevation = 0f
				parentAbsoluteElevation = 0f
			}
		}
		applyShapeSurface()
		sheetView.doOnLayout { applyShapeSurface() }
	}

	override fun onStateChanged(sheet: View, newState: Int) {
		super.onStateChanged(sheet, newState)
		if (newState == STATE_EXPANDED && isSearchOpen && !isSearchFocusReady) {
			isSearchFocusReady = true
		}
	}

	// region Header & Mode Transitions

	private fun hasActiveSelection(): Boolean =
		selectedChapterIds.isNotEmpty() || selectedPageIds.isNotEmpty() || selectedBookmarkIds.isNotEmpty()

	private fun syncSheetLockAndBack() {
		val shouldLock = isSearchOpen || isGridSizeOpen || hasActiveSelection()
		sheetBackCallback.isEnabled = shouldLock
		if (shouldLock && !isSheetUiLocked) {
			isSheetUiLocked = true
			// Full height once before rising, so the pager isn't measured again in every frame of the way up.
			offScreenPx = 0
			if (behavior != null) {
				expandAndLock()
			} else {
				view?.post(::expandAndLock)
			}
		} else if (!shouldLock && isSheetUiLocked) {
			isSheetUiLocked = false
			unlock()
		}
	}

	private fun openSearch() {
		isGridSizeOpen = false
		val needsRise = dialog is BottomSheetDialog && !isExpanded
		isSearchFocusReady = !needsRise
		isSearchOpen = true
		syncSheetLockAndBack()
		if (needsRise) {
			view?.postDelayed({
				if (isSearchOpen && !isSearchFocusReady) {
					isSearchFocusReady = true
				}
			}, SEARCH_FOCUS_FALLBACK_MS)
		}
	}

	private fun closeSearch() {
		if (!isSearchOpen) return
		isSearchOpen = false
		isSearchFocusReady = true
		viewModel.performChapterSearch(null)
		syncSheetLockAndBack()
	}

	private fun openGridSize() {
		isSearchOpen = false
		isGridSizeOpen = true
		syncSheetLockAndBack()
	}

	private fun closeGridSize() {
		if (!isGridSizeOpen) return
		isGridSizeOpen = false
		syncSheetLockAndBack()
	}

	private fun clearAllSelections() {
		selectedChapterIds = emptySet()
		selectedPageIds = emptySet()
		selectedBookmarkIds = emptySet()
		syncSheetLockAndBack()
	}

	private fun showChaptersOverflowMenu(anchor: View, anchorBounds: AndroidRect) {
		showMenu(anchor, anchorBounds) {
			fun toggle(@StringRes title: Int, @DrawableRes icon: Int, isChecked: Boolean, onChange: (Boolean) -> Unit) =
				MenuAction(getString(title), icon, isChecked = isChecked, group = 1) { onChange(!isChecked) }

			listOfNotNull(
				MenuAction(getString(R.string.sort_order), R.drawable.ic_sort_asc, children = ::chapterSortActions),
				toggle(R.string.reverse_list, R.drawable.ic_revert, settings.isChaptersReverse) {
					settings.isChaptersReverse = it
				},
				toggle(R.string.downloads_only, R.drawable.ic_storage, viewModel.isDownloadedOnly.value) {
					viewModel.isDownloadedOnly.value = it
				}.takeIf { viewModel.mangaDetails.value?.local != null },
				toggle(R.string.chapters_grid_view, R.drawable.ic_grid, settings.isChaptersGridView) {
					settings.isChaptersGridView = it
				},
				// Opens a picker rather than toggling, so it sits after the tick-box items.
				MenuAction(
					title = getString(R.string.merge_scanlators),
					icon = R.drawable.ic_merge,
					group = 1,
					onClick = ::showMergeScanlatorsDialog,
				).takeIf { (viewModel.mangaDetails.value?.scanlators?.size ?: 0) > 1 },
			)
		}
	}

	private fun chapterSortActions(): List<MenuAction> {
		fun option(@StringRes title: Int, @DrawableRes icon: Int, order: ChaptersSortOrder) = MenuAction(
			title = getString(title),
			icon = icon,
			isChecked = viewModel.chaptersSortOrder.value == order,
			isRadio = true,
		) { viewModel.setChaptersSortOrder(order) }

		return listOf(
			option(R.string.sort_chapters_by_source, R.drawable.ic_sort_source_order, ChaptersSortOrder.SOURCE),
			option(R.string.sort_chapters_by_name, R.drawable.ic_sort_by_name, ChaptersSortOrder.NAME),
			option(R.string.sort_chapters_by_date, R.drawable.ic_sort_by_date, ChaptersSortOrder.DATE),
		)
	}

	private fun showSelectionOverflowMenu(anchor: View, actions: List<SelectionAction>, anchorBounds: AndroidRect) {
		showMenu(anchor, anchorBounds) {
			actions.map { MenuAction(getString(it.labelRes), it.iconRes, onClick = it.onClick) }
		}
	}

	private fun showMergeScanlatorsDialog() {
		val context = requireContext()
		val scanlators = viewModel.mangaDetails.value?.scanlators?.entries
			?.sortedWith(compareBy(LocaleStringComparator()) { it.key })
			?: return
		val merge = viewModel.scanlatorMerge.value
		showMultiChoiceDialog(
			context = context,
			icon = R.drawable.ic_merge,
			title = context.getString(R.string.merge_scanlators),
			message = context.getString(R.string.merge_scanlators_summary),
			options = scanlators.map { (name, _) -> name ?: context.getString(R.string.system_default) },
			counts = scanlators.map { (_, count) -> count.toString() },
			selectedIndices = scanlators.indices.filterTo(HashSet()) { index ->
				when (merge) {
					ScanlatorMerge.None -> false
					ScanlatorMerge.All -> true
					is ScanlatorMerge.Some -> scanlators[index].key in merge.branches
				}
			},
			confirmLabel = context.getString(R.string.apply),
			isValid = { it.size != 1 }, // one scanlator alone has nothing to merge with
			onConfirm = { selected ->
				viewModel.setScanlatorMerge(
					when (selected.size) {
						0 -> ScanlatorMerge.None
						scanlators.size -> ScanlatorMerge.All
						else -> ScanlatorMerge.Some(selected.mapTo(HashSet()) { scanlators[it].key })
					},
				)
			},
		)
	}

	// endregion

	// region Chapter Interactions & Selection

	private fun onChapterClick(item: ChapterListItem) {
		if (selectedChapterIds.isNotEmpty()) {
			selectedChapterIds = selectedChapterIds.toggle(item.chapter.id)
			syncSheetLockAndBack()
			return
		}
		val listener = findParentCallback(ReaderNavigationCallback::class.java)
		if (listener != null && listener.onChapterSelected(item.chapter)) {
			if (dialog != null) dismiss()
			return
		}
		val state = if (item.isCurrent && viewModel.readingState.value?.chapterId == item.chapter.id) {
			viewModel.readingState.value!!
		} else {
			ReaderState(item.chapter.id, 0, 0)
		}
		openReaderAt(state)
	}

	/** Opens the reader, asking first when that would move the reading progress. */
	private fun openReaderAt(state: ReaderState) {
		val manga = viewModel.getMangaOrNull() ?: return
		val context = requireContext()
		viewLifecycleOwner.lifecycleScope.launch {
			val openReader = { peek: Boolean ->
				router.openReader(
					ReaderIntent.Builder(context)
						.manga(manga)
						.state(state)
						.apply { if (peek) peek() }
						.build(),
				)
				dismissWhenCovered()
			}
			when (viewModel.getChapterOpenMode(state.chapterId)) {
				ChaptersPagesViewModel.ChapterOpenMode.NORMAL -> openReader(false)
				ChaptersPagesViewModel.ChapterOpenMode.ASK -> showChapterJumpDialog(
					activity = requireActivity(),
					onPeek = { openReader(true) },
					onMoveProgress = { openReader(false) },
					onDisable = { viewModel.disableChapterJumpDialog() },
				)
			}
		}
	}

	private fun onChapterLongClick(item: ChapterListItem) {
		selectedChapterIds = selectedChapterIds.toggle(item.chapter.id)
		syncSheetLockAndBack()
	}

	private fun buildChapterSelectionActions(allItems: List<ChapterListItem>): List<SelectionAction> {
		val ids = selectedChapterIds
		if (ids.isEmpty()) return emptyList()
		val selectedIndexed = allItems.withIndex().filter { it.value.chapter.id in ids }
		if (selectedIndexed.isEmpty()) return emptyList()

		var canSave = true
		var canDelete = true
		selectedIndexed.forEach { (_, x) ->
			val isLocal = x.isDownloaded || x.chapter.source == LocalMangaSource
			if (isLocal) canSave = false else canDelete = false
		}
		// A PDF split by its contents is one file: only all of its chapters can go.
		val isPartOfPdf = selectedIndexed.size < allItems.size &&
			selectedIndexed.any { PdfPages.chapterPages(it.value.chapter.url) != null }
		val showDelete = canDelete && !isPartOfPdf
		val showMarkCurrent = selectedIndexed.size == 1
		val showBrowser = selectedIndexed.size == 1 && viewModel.getSourceMangaOrNull()?.isLocal == false
		val showSelectAll = selectedIndexed.size < allItems.size
		var hasGap = false
		for (i in 0 until selectedIndexed.size - 1) {
			if (selectedIndexed[i].index + 1 != selectedIndexed[i + 1].index) {
				hasGap = true
				break
			}
		}

		return buildList {
			if (canSave) {
				add(
					SelectionAction("save", R.drawable.ic_save, R.string.save) {
						val snapshot = selectedChapterIds.toSet()
						clearAllSelections()
						if (snapshot.isNotEmpty()) {
							router.askForDownloadOverMeteredNetwork { allow ->
								viewModel.download(snapshot, allow)
							}
						}
					},
				)
			}
			if (showDelete) {
				add(
					SelectionAction("delete", R.drawable.ic_delete, R.string.delete) {
						val snapshot = selectedChapterIds.toSet()
						val manga = viewModel.getMangaOrNull()
						when {
							snapshot.isEmpty() || manga == null -> Unit
							snapshot.size == manga.chapters?.size -> viewModel.deleteLocal()
							else -> {
								val hostView = view
								LocalChaptersRemoveService.start(requireContext(), manga, snapshot)
								try {
									if (hostView != null) {
										Snackbar.make(
											hostView,
											R.string.chapters_will_removed_background,
											Snackbar.LENGTH_LONG,
										).show()
									} else {
										Toast.makeText(
											requireContext(),
											R.string.chapters_will_removed_background,
											Toast.LENGTH_SHORT,
										).show()
									}
								} catch (e: IllegalArgumentException) {
									e.printStackTraceDebug()
									Toast.makeText(
										requireContext(),
										R.string.chapters_will_removed_background,
										Toast.LENGTH_SHORT,
									).show()
								}
							}
						}
						clearAllSelections()
					},
				)
			}
			if (showMarkCurrent) {
				add(
					SelectionAction("mark_current", R.drawable.ic_eye_check, R.string.mark_as_current) {
						selectedChapterIds.singleOrNull()?.let(viewModel::markChapterAsCurrent)
						clearAllSelections()
					},
				)
			}
			if (hasGap) {
				add(
					SelectionAction("select_range", R.drawable.ic_select_range, R.string.select_range) {
						val updated = selectedChapterIds.toMutableSet()
						val buffer = HashSet<Long>()
						var isAdding = false
						for (x in viewModel.chapters.value) {
							if (x.chapter.id in updated) {
								isAdding = true
								if (buffer.isNotEmpty()) {
									updated.addAll(buffer)
									buffer.clear()
								}
							} else if (isAdding) {
								buffer.add(x.chapter.id)
							}
						}
						selectedChapterIds = updated
					},
				)
			}
			if (showSelectAll) {
				add(
					SelectionAction("select_all", R.drawable.ic_select_group, android.R.string.selectAll) {
						selectedChapterIds = viewModel.chapters.value.mapTo(HashSet()) { it.chapter.id }
					},
				)
			}
			if (showBrowser) {
				add(
					SelectionAction("browser", R.drawable.ic_open_external, R.string.open_in_browser) {
						selectedChapterIds.singleOrNull()?.let(viewModel::openChapterInBrowser)
						clearAllSelections()
					},
				)
			}
		}
	}

	// endregion

	// region Page & Bookmark Interactions

	private fun onPageClick(item: PageThumbnail) {
		if (selectedPageIds.isNotEmpty()) {
			selectedPageIds = selectedPageIds.toggle(item.page.id)
			syncSheetLockAndBack()
			return
		}
		val listener = findParentCallback(ReaderNavigationCallback::class.java)
		if (listener != null && listener.onPageSelected(item.page)) {
			if (dialog != null) dismiss()
			return
		}
		openReaderAt(ReaderState(item.page.chapterId, item.page.index, 0))
	}

	private fun onPageLongClick(item: PageThumbnail) {
		selectedPageIds = selectedPageIds.toggle(item.page.id)
		syncSheetLockAndBack()
	}

	private fun buildPageSelectionActions(): List<SelectionAction> {
		if (selectedPageIds.isEmpty()) return emptyList()
		return listOf(
			SelectionAction("save_pages", R.drawable.ic_save, R.string.save) {
				val checkedIds = selectedPageIds
				val selectedPages = LinkedHashSet<ReaderPage>(checkedIds.size)
				for (item in pagesViewModel.thumbnails.value) {
					if (item is PageThumbnail && item.page.id in checkedIds) {
						selectedPages.add(item.page)
					}
				}
				pagesViewModel.savePages(pageSaveHelper, selectedPages)
				clearAllSelections()
			},
		)
	}

	private fun onBookmarkClick(item: Bookmark) {
		if (selectedBookmarkIds.isNotEmpty()) {
			selectedBookmarkIds = selectedBookmarkIds.toggle(item.pageId)
			syncSheetLockAndBack()
			return
		}
		val listener = findParentCallback(ReaderNavigationCallback::class.java)
		if (listener != null && listener.onBookmarkSelected(item)) {
			if (dialog != null) dismiss()
			return
		}
		val manga = viewModel.getMangaOrNull() ?: return
		val intent = ReaderIntent.Builder(requireContext())
			.manga(manga)
			.bookmark(item)
			.incognito()
			.build()
		router.openReader(intent)
		dismissWhenCovered()
	}

	private fun onBookmarkLongClick(item: Bookmark) {
		selectedBookmarkIds = selectedBookmarkIds.toggle(item.pageId)
		syncSheetLockAndBack()
	}

	private fun buildBookmarkSelectionActions(isEpub: Boolean): List<SelectionAction> {
		if (selectedBookmarkIds.isEmpty()) return emptyList()
		return buildList {
			add(
				SelectionAction("remove_bookmarks", R.drawable.ic_delete, R.string.remove) {
					val ids = selectedBookmarkIds.toSet()
					bookmarksViewModel.removeBookmarks(ids)
					clearAllSelections()
				},
			)
			if (!isEpub) {
				add(
					SelectionAction("save_bookmarks", R.drawable.ic_save, R.string.save) {
						val ids = selectedBookmarkIds.toSet()
						bookmarksViewModel.savePages(pageSaveHelper, ids)
						clearAllSelections()
					},
				)
			}
		}
	}

	// endregion

	/**
	 * Closes this modal sheet once the reader it just opened covers the screen, so Back lands on
	 * the details page underneath without flashing either the details page on open or a stale sheet
	 * snapshot on return. No-op when embedded as a tablet pane.
	 */
	private fun dismissWhenCovered() {
		val decorView = dialog?.window?.decorView ?: return
		pendingCoverCleanup?.invoke()
		var dismissed = false
		var focusListener: ViewTreeObserver.OnWindowFocusChangeListener? = null
		var delayedDismiss: Runnable? = null
		var lifecycleObserver: DefaultLifecycleObserver? = null

		fun cleanup() {
			delayedDismiss?.let(decorView::removeCallbacks)
			delayedDismiss = null
			focusListener?.let { listener ->
				if (decorView.viewTreeObserver.isAlive) {
					decorView.viewTreeObserver.removeOnWindowFocusChangeListener(listener)
				}
			}
			focusListener = null
			lifecycleObserver?.let(lifecycle::removeObserver)
			lifecycleObserver = null
			pendingCoverCleanup = null
		}

		fun dismissOnce() {
			if (dismissed) return
			dismissed = true
			cleanup()
			if (isAdded) {
				dismissWithoutAnimation()
			}
		}

		val hasFocusNow = decorView.hasWindowFocus()
		val observer = object : DefaultLifecycleObserver {
			override fun onPause(owner: LifecycleOwner) {
				if (!hasFocusNow && !dismissed) {
					val runnable = Runnable { dismissOnce() }
					delayedDismiss = runnable
					decorView.postDelayed(runnable, COVER_DISMISS_DELAY_MS + 100L)
				}
			}

			override fun onStop(owner: LifecycleOwner) = dismissOnce()
		}
		lifecycleObserver = observer
		lifecycle.addObserver(observer)

		if (hasFocusNow && decorView.viewTreeObserver.isAlive) {
			val listener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
				if (!hasFocus && !dismissed) {
					val runnable = Runnable { dismissOnce() }
					delayedDismiss = runnable
					decorView.postDelayed(runnable, COVER_DISMISS_DELAY_MS)
				}
			}
			focusListener = listener
			decorView.viewTreeObserver.addOnWindowFocusChangeListener(listener)
		}
		pendingCoverCleanup = ::cleanup
	}

	private fun buildTabs(isEpub: Boolean): List<SheetTab> = buildList {
		add(SheetTab.CHAPTERS)
		if (settings.isPagesTabEnabled && !isEpub) add(SheetTab.PAGES)
		add(if (isEpub) SheetTab.HIGHLIGHTS else SheetTab.BOOKMARKS)
	}

	private fun Set<Long>.toggle(id: Long): Set<Long> = if (id in this) this - id else this + id

	companion object {

		/**
		 * The sheet's surface for both the modal popup and the embedded tablet pane.
		 * In OLED dark mode `colorSurface` is pure black, so fall back to `colorSurfaceDim`
		 * (the theme's regular tinted dark surface) to lift the sheet cleanly off the black page
		 * while preserving contrast against `colorSurfaceContainer` cards and pills.
		 */
		fun Context.detailsSheetSurfaceColor(): Int {
			val surface = getThemeColor(materialR.attr.colorSurface)
			return if (surface == Color.BLACK) {
				getThemeColor(materialR.attr.colorSurfaceDim)
			} else {
				surface
			}
		}

		fun Fragment.detailsSheetSurfaceColor(): Int = requireActivity().detailsSheetSurfaceColor()

		const val TAB_CHAPTERS = 0
		const val TAB_PAGES = 1
		const val TAB_BOOKMARKS = 2
		private const val STATE_CURRENT_TAB = "current_tab"
		private const val COVER_DISMISS_DELAY_MS = 150L
		private const val SEARCH_FOCUS_FALLBACK_MS = 180L
	}
}
