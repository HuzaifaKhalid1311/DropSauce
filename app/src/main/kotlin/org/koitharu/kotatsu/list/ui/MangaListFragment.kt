package org.koitharu.kotatsu.list.ui

import android.graphics.Rect
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.annotation.CallSuper
import androidx.annotation.MenuRes
import androidx.annotation.StringRes
import androidx.appcompat.view.ActionMode
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.recyclerview.widget.RecyclerView
import coil3.ImageLoader
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.ExceptionResolver
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.BaseFragment
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.list.ListSelectionController
import org.koitharu.kotatsu.core.ui.list.decor.AbstractSelectionItemDecoration
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.ui.util.anchorAboveNav
import org.koitharu.kotatsu.core.ui.widgets.ChipsView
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
import org.koitharu.kotatsu.favourites.ui.list.FavouritesHostBinding
import org.koitharu.kotatsu.favourites.ui.list.FavouritesPageActions
import org.koitharu.kotatsu.favourites.ui.list.FavouritesPageContent
import org.koitharu.kotatsu.filter.data.PersistableFilter
import org.koitharu.kotatsu.filter.ui.FilterCoordinator
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.domain.QuickFilterListener
import org.koitharu.kotatsu.list.ui.compose.showCategoryFilterPopup
import org.koitharu.kotatsu.list.ui.model.CategoryFilter
import org.koitharu.kotatsu.list.ui.model.ErrorFooter
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.main.ui.BottomBlurFactorProvider
import org.koitharu.kotatsu.main.ui.bottomBlurFactor
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner
import org.koitharu.kotatsu.parsers.model.ContentRating
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.Demographic
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaState
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.search.ui.MangaListActivity
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import java.util.Locale
import javax.inject.Inject

/** Any list of titles outside the library (an extension, Local storage, Suggestions…), drawn with the Favourites page's cards. */
@AndroidEntryPoint
abstract class MangaListFragment :
	BaseFragment<FavouritesHostBinding>(),
	FavouritesPageActions,
	ListSelectionController.Callback,
	BottomBlurFactorProvider {

	@Inject
	lateinit var coil: ImageLoader

	protected abstract val viewModel: MangaListViewModel
	protected open val isSwipeRefreshEnabled = true

	@get:MenuRes
	protected open val selectionMenu = R.menu.mode_remote

	protected var selectionController: ListSelectionController? = null
		private set
	private var lazyGridState: LazyGridState? = null
	private var composeScope: CoroutineScope? = null

	private val selectedIds = mutableStateOf(emptySet<Long>())
	private val isRefreshing = mutableStateOf(false)
	private val leftInsetPx = mutableIntStateOf(0)
	private val rightInsetPx = mutableIntStateOf(0)
	private val bottomInsetPx = mutableIntStateOf(0)

	/** In on-screen order. */
	private val selectedItems: Set<Manga>
		get() {
			val ids = selectionController?.snapshot().orEmpty()
			return viewModel.state.value.items.mapNotNullTo(LinkedHashSet()) { model ->
				model.manga.takeIf { it.id in ids }
			}
		}

	override fun onCreateViewBinding(
		inflater: LayoutInflater,
		container: ViewGroup?,
	) = FavouritesHostBinding(MovingContainerComposeHost(inflater.context))

	@CallSuper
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
			DropSauceTheme {
				Content(binding.host)
			}
		}
		addMenuProvider(MangaListMenuProvider(this))
		viewModel.state.observe(viewLifecycleOwner) { state ->
			// Between two loads the list is briefly empty; that says nothing about the selected titles.
			if (state.hasManga || state.emptyState != null) {
				selectionController?.retainAll(state.validIds())
				selectionController?.invalidate()
			}
		}
		viewModel.onError.observeEvent(viewLifecycleOwner, SnackbarErrorObserver(binding.host.composeView, this))
		viewModel.onActionDone.observeEvent(viewLifecycleOwner, ReversibleActionObserver(binding.host.composeView))
	}

	@OptIn(ExperimentalMaterial3Api::class)
	@Composable
	private fun Content(host: MovingContainerComposeHost) {
		val state by viewModel.state.collectAsStateWithLifecycle()
		val listMode by viewModel.listMode.collectAsStateWithLifecycle()
		val sortOrder by viewModel.sortOrder.collectAsStateWithLifecycle()
		val gridScale by viewModel.gridScale.collectAsStateWithLifecycle()
		val gridState = rememberLazyGridState().also { lazyGridState = it }
		composeScope = rememberCoroutineScope()

		val density = LocalDensity.current
		val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
		val leftDp = with(density) { leftInsetPx.intValue.toDp() }
		val rightDp = with(density) { rightInsetPx.intValue.toDp() }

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
					startInset = if (isRtl) rightDp else leftDp,
					endInset = if (isRtl) leftDp else rightDp,
					bottomInset = with(density) { bottomInsetPx.intValue.toDp() },
					imageLoader = coil,
					actions = this@MangaListFragment,
				)
			}
		}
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

	override fun onDestroyView() {
		selectionController = null
		lazyGridState = null
		composeScope = null
		super.onDestroyView()
	}

	override fun getBottomBlurFactor(screenBottomInContainer: Float, barOverlap: Float): Float {
		if (!viewModel.state.value.hasManga) return 0f
		return lazyGridState?.bottomBlurFactor(screenBottomInContainer, barOverlap) ?: 0f
	}

	/** Back to the top (and re-expands a hidden top bar), for tab switches and reselecting its nav item. */
	fun scrollToTop(smooth: Boolean) {
		(activity as? AppBarOwner)?.appBar?.setExpanded(true, smooth)
		val state = lazyGridState ?: return
		composeScope?.launch {
			if (smooth) {
				if (state.firstVisibleItemIndex > 24) state.scrollToItem(24)
				state.animateScrollToItem(0)
			} else {
				state.scrollToItem(0)
			}
		}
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
		Snackbar.make(viewBinding?.host?.composeView ?: return, textRes, duration).anchorAboveNav().show()
	}

	// region FavouritesPageActions

	override fun onItemClick(item: MangaListModel) {
		val controller = selectionController ?: return
		if (controller.onItemClick(null, item.id)) {
			val isChecked = item.id in controller.peekCheckedIds()
			view?.hapticFeedback(if (isChecked) HapticEffect.LIGHT_CLICK else HapticEffect.DESELECT)
			return
		}
		val manga = item.toMangaWithOverride()
		if ((activity as? MangaListActivity)?.showPreview(manga) != true) {
			router.openDetails(manga)
		}
	}

	override fun onItemLongClick(item: MangaListModel) {
		if (selectionController?.onItemLongClick(null, item.id) == true) {
			view?.hapticFeedback(HapticEffect.LONG_PRESS)
		}
	}

	override fun onReadClick(manga: Manga) = router.openReader(manga)

	override fun onFilterOptionClick(option: ListFilterOption) {
		selectionController?.clear()
		(viewModel as? QuickFilterListener)?.toggleFilterOption(option)
	}

	override fun onCategoryFilterClick(filter: CategoryFilter, anchorBounds: Rect) {
		val listener = viewModel as? QuickFilterListener ?: return
		showCategoryFilterPopup(
			anchorView = viewBinding?.host?.composeView ?: return,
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

	override fun onSelectionChanged(controller: ListSelectionController, count: Int) {
		selectedIds.value = if (count == 0) emptySet() else controller.peekCheckedIds().toSet()
	}

	override fun onCreateActionMode(
		controller: ListSelectionController,
		menuInflater: MenuInflater,
		menu: Menu,
	): Boolean {
		menuInflater.inflate(selectionMenu, menu)
		return true
	}

	override fun onPrepareActionMode(controller: ListSelectionController, mode: ActionMode?, menu: Menu): Boolean {
		menu.findItem(R.id.action_save)?.isVisible = selectedItems.none { it.isLocal }
		menu.findItem(R.id.action_edit_override)?.isVisible = controller.count == 1
		menu.findItem(R.id.action_select_all)?.isVisible = controller.count < viewModel.state.value.regular.size
		return super.onPrepareActionMode(controller, mode, menu)
	}

	override fun onActionItemClicked(controller: ListSelectionController, mode: ActionMode?, item: MenuItem): Boolean {
		when (item.itemId) {
			R.id.action_select_all -> {
				controller.addAll(viewModel.state.value.validIds())
				return true
			}

			R.id.action_share -> ShareHelper(requireContext()).shareMangaLinks(selectedItems)
			R.id.action_favourite -> router.showFavoriteDialog(selectedItems)
			R.id.action_save -> router.showDownloadDialog(selectedItems, viewBinding?.host)
			R.id.action_edit_override -> router.openMangaOverrideConfig(selectedItems.singleOrNull() ?: return false)
			else -> return false
		}
		mode?.finish()
		return true
	}

	// endregion

	private companion object {

		const val MIN_REFRESH_TIME = 400L
	}
}
