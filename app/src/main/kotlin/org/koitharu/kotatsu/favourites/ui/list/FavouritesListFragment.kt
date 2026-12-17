package org.koitharu.kotatsu.favourites.ui.list

import android.graphics.Rect
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.view.ActionMode
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.viewModels
import androidx.recyclerview.widget.RecyclerView
import androidx.viewbinding.ViewBinding
import coil3.ImageLoader
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.alternatives.ui.AutoFixService
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.BaseFragment
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.list.ListSelectionController
import org.koitharu.kotatsu.core.ui.list.decor.AbstractSelectionItemDecoration
import org.koitharu.kotatsu.core.ui.util.MenuInvalidator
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
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.ui.model.ExtensionFilter
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import javax.inject.Inject

class FavouritesHostBinding(
	val host: MovingContainerComposeHost,
) : ViewBinding {
	override fun getRoot(): View = host
}

/**
 * Standalone Compose favourites list fragment (hosted by [org.koitharu.kotatsu.favourites.ui.FavouritesActivity]
 * when opening a single category directly from Manage categories, widgets, or shortcuts).
 */
@AndroidEntryPoint
class FavouritesListFragment :
	BaseFragment<FavouritesHostBinding>(),
	FavouritesPageActions,
	ListSelectionController.Callback {

	@Inject
	lateinit var coil: ImageLoader

	val viewModel by viewModels<FavouritesListViewModel>()

	private var selectionController: ListSelectionController? = null
	private var lazyGridState: LazyGridState? = null
	private var composeScope: CoroutineScope? = null

	private val selectedIds = mutableStateOf(emptySet<Long>())
	private val leftInsetPx = mutableIntStateOf(0)
	private val rightInsetPx = mutableIntStateOf(0)
	private val bottomInsetPx = mutableIntStateOf(0)
	private var pendingSelectAll: Boolean = false
	private var pendingSelectAllSeen: Set<Long> = emptySet()

	val categoryId: Long
		get() = viewModel.categoryId

	private val selectedItemsIds: Set<Long>
		get() = selectionController?.snapshot().orEmpty()

	private val selectedItems: Set<Manga>
		get() = viewModel.getLoadedManga(selectedItemsIds)

	override fun onCreateViewBinding(
		inflater: LayoutInflater,
		container: ViewGroup?,
	): FavouritesHostBinding = FavouritesHostBinding(MovingContainerComposeHost(inflater.context))

	override fun onViewBindingCreated(binding: FavouritesHostBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		selectionController = ListSelectionController(
			appCompatDelegate = checkNotNull(findAppCompatDelegate()),
			decoration = object : AbstractSelectionItemDecoration() {
				override fun getItemId(parent: RecyclerView, child: View) = RecyclerView.NO_ID
			},
			registryOwner = this,
			callback = this,
		)

		binding.host.composeView.setContent {
			val pageState by viewModel.state.collectAsState()
			val listMode by viewModel.listMode.collectAsState()
			val sortOrder by viewModel.sortOrder.collectAsState()
			val gridScale by viewModel.gridScale.collectAsState()
			val titleTapToRead by viewModel.isTitleTapToReadEnabled.collectAsState()
			val gridState = rememberLazyGridState().also { lazyGridState = it }
			val scope = rememberCoroutineScope().also { composeScope = it }
			DisposableEffect(scope) {
				onDispose {
					if (composeScope === scope) composeScope = null
				}
			}

			val density = LocalDensity.current
			val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
			val leftDp = with(density) { leftInsetPx.intValue.toDp() }
			val rightDp = with(density) { rightInsetPx.intValue.toDp() }
			val bottomDp = with(density) { bottomInsetPx.intValue.toDp() }

			DropSauceTheme {
				FavouritesPageContent(
					host = binding.host,
					gridState = gridState,
					state = pageState,
					settingsListMode = listMode,
					sortOrder = sortOrder,
					gridScale = gridScale,
					isTitleTapToReadEnabled = titleTapToRead,
					selectedIds = selectedIds.value,
					canDragSelected = false,
					startInset = if (isRtl) rightDp else leftDp,
					endInset = if (isRtl) leftDp else rightDp,
					bottomInset = bottomDp,
					imageLoader = coil,
					actions = this,
				)
			}
		}

		addMenuProvider(
			FavouritesListMenuProvider(
				router = router,
				categoryIdProvider = { categoryId },
				sortOrderProvider = { viewModel.sortOrder.value },
				onSortOrderSelected = viewModel::setSortOrder,
			),
		)
		// Standalone FavouritesActivity inflates its toolbar menu once on create before the Room query resolves.
		viewModel.sortOrder.observe(viewLifecycleOwner, MenuInvalidator(requireActivity()))

		viewModel.state.observe(viewLifecycleOwner) { pageState ->
			if (pageState.isLoading || pageState.error != null) return@observe
			val controller = selectionController
			if (controller != null && controller.count > 0) {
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
						viewModel.retainSelection(selectedIds.value)
						pendingSelectAllSeen = emptySet()
					}
				}
			}
		}

		viewModel.onError.observeEvent(viewLifecycleOwner, SnackbarErrorObserver(binding.host.composeView, this))
		viewModel.onActionDone.observeEvent(viewLifecycleOwner, ReversibleActionObserver(binding.host.composeView))
	}

	override fun onDestroyView() {
		selectionController = null
		lazyGridState = null
		composeScope = null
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

	fun scrollToTop(smooth: Boolean) {
		(activity as? AppBarOwner)?.appBar?.setExpanded(true, smooth)
		val state = lazyGridState ?: return
		val scope = composeScope ?: return
		scope.launch {
			if (smooth) {
				if (state.firstVisibleItemIndex > 24) {
					state.scrollToItem(24)
				}
				state.animateScrollToItem(0)
			} else {
				state.scrollToItem(0)
			}
		}
	}

	// region FavouritesPageActions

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
		viewModel.toggleFilterOption(option)
	}

	override fun onExtensionFilterClick(filter: ExtensionFilter, anchorBounds: Rect) {
		val hostView = viewBinding?.host?.composeView ?: return
		showFavouritesExtensionFilterPopup(
			anchorView = hostView,
			anchorBounds = anchorBounds,
			initialFilter = filter,
			pageStateFlow = viewModel.state,
			imageLoader = coil,
			onOptionChanged = { option, isApplied ->
				selectionController?.clear()
				viewModel.setFilterOption(option, isApplied)
			},
			onReset = { options ->
				selectionController?.clear()
				viewModel.clearFilterOptions(options)
			},
		)
	}

	override fun onClearFiltersClick() = viewModel.clearFilter()

	override fun onTogglePinnedCollapsed() = viewModel.togglePinnedCollapsed()

	override fun onVisible(first: Int, last: Int) = viewModel.onVisible(first, last)

	// endregion

	// region Selection

	override fun onSelectionChanged(controller: ListSelectionController, count: Int) {
		selectedIds.value = if (count == 0) emptySet() else controller.peekCheckedIds().toSet()
		if (!pendingSelectAll || count == 0) viewModel.retainSelection(selectedIds.value)
		if (count == 0) {
			pendingSelectAll = false
			pendingSelectAllSeen = emptySet()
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
		val pinned = viewModel.pinnedIds.value
		val ids = selectedItemsIds
		val items = selectedItems
		val hasNoLocal = items.none { it.isLocal }
		val isSingleSelection = controller.count == 1
		menu.findItem(R.id.action_pin)?.isVisible = ids.isNotEmpty() && ids.none { it in pinned }
		menu.findItem(R.id.action_unpin)?.isVisible = ids.isNotEmpty() && ids.all { it in pinned }
		menu.findItem(R.id.action_save)?.isVisible = hasNoLocal
		menu.findItem(R.id.action_fix)?.isVisible = hasNoLocal
		menu.findItem(R.id.action_edit_override)?.isVisible = isSingleSelection
		menu.findItem(R.id.action_select_all)?.isVisible = !pendingSelectAll &&
			(viewModel.state.value.canLoadMore || controller.count < viewModel.allLoadedMangaIds().size)
		return super.onPrepareActionMode(controller, mode, menu)
	}

	override fun onActionItemClicked(controller: ListSelectionController, mode: ActionMode?, item: MenuItem): Boolean {
		return when (item.itemId) {
			R.id.action_pin -> {
				viewModel.setPinned(selectedItemsIds, true)
				mode?.finish()
				true
			}

			R.id.action_unpin -> {
				viewModel.setPinned(selectedItemsIds, false)
				mode?.finish()
				true
			}

			R.id.action_remove -> {
				viewModel.removeFromFavourites(selectedItemsIds)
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
					viewModel.markAsRead(itemsSnapshot, isRead)
					mode?.finish()
				}
				true
			}

			R.id.action_select_all -> {
				val loaded = viewModel.allLoadedMangaIds()
				pendingSelectAll = viewModel.state.value.canLoadMore
				controller.addAll(loaded)
				if (pendingSelectAll) {
					pendingSelectAllSeen = loaded.toSet()
					viewModel.requestAllItems()
				}
				true
			}

			else -> false
		}
	}

	// endregion

	companion object {

		const val NO_ID = 0L
	}
}
