package org.koitharu.kotatsu.tracker.ui.feed

import android.graphics.Rect as AndroidRect
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.appcompat.view.ActionMode
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.compose.ComposeHostBinding
import org.koitharu.kotatsu.core.ui.compose.ComposePageFragment
import org.koitharu.kotatsu.core.ui.list.ListSelectionController
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.util.ext.addMenuProvider
import org.koitharu.kotatsu.core.util.ext.consumeAllSystemBarsInsets
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.systemBarsInsets
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.ui.compose.showCategoryFilterPopup
import org.koitharu.kotatsu.list.ui.model.CategoryFilter
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.main.ui.BottomBlurFactorProvider
import org.koitharu.kotatsu.main.ui.bottomBlurFactor
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner
import org.koitharu.kotatsu.tracker.ui.feed.model.FeedItem

@AndroidEntryPoint
class FeedFragment :
	ComposePageFragment(),
	FeedActions,
	BottomBlurFactorProvider {

	private val viewModel by viewModels<FeedViewModel>()
	override val selectionMenu = R.menu.mode_feed
	private var lazyListState: LazyListState? = null

	override fun getBottomBlurFactor(screenBottomInContainer: Float, barOverlap: Float): Float {
		if (viewModel.content.value.none { it is FeedItem }) return 0f
		return lazyListState?.bottomBlurFactor(screenBottomInContainer, barOverlap) ?: 0f
	}

	override fun onViewBindingCreated(binding: ComposeHostBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		setPageContent {
			val items by viewModel.content.collectAsStateWithLifecycle()
			val workState by viewModel.workState.collectAsStateWithLifecycle()
			val lastCheckTimeMillis by viewModel.lastCheckTimeMillis.collectAsStateWithLifecycle()
			val undoEpoch by viewModel.undoEpoch.collectAsStateWithLifecycle()
			val isSwipeEnabled by viewModel.isSwipeGesturesEnabled.collectAsStateWithLifecycle()
			val insets = pageInsets()
			FeedScreen(
				host = binding.host,
				listState = rememberLazyListState().also { lazyListState = it },
				items = items,
				selectedIds = selectedIds.value,
				workState = workState,
				lastCheckTimeMillis = lastCheckTimeMillis,
				undoEpoch = undoEpoch,
				isSwipeEnabled = isSwipeEnabled,
				startInset = insets.start,
				endInset = insets.end,
				bottomInset = insets.bottom,
				imageLoader = coil,
				actions = this,
			)
		}

		addMenuProvider(FeedMenuProvider(binding.host.composeView, viewModel, router))

		viewModel.content.observe(viewLifecycleOwner, Lifecycle.State.STARTED) { rows ->
			val controller = selectionController
			if (controller != null && controller.count > 0 && rows.none { it is LoadingState }) {
				controller.retainAll(viewModel.feedIds().toSet())
				controller.invalidate()
			}
		}
		viewModel.onError.observeEvent(viewLifecycleOwner, SnackbarErrorObserver(binding.host.composeView, this))
		viewModel.onActionDone.observeEvent(viewLifecycleOwner, ReversibleActionObserver(binding.host.composeView))
		viewModel.isRunning.observe(viewLifecycleOwner, Lifecycle.State.STARTED) { activity?.invalidateMenu() }
		viewModel.unreadCount.observe(viewLifecycleOwner, Lifecycle.State.STARTED) { activity?.invalidateMenu() }
		viewModel.totalCount.observe(viewLifecycleOwner, Lifecycle.State.STARTED) { activity?.invalidateMenu() }
	}

	/** Back to the top of Feed (and re-expands a hidden top bar), for tab switches and reselecting its nav item. */
	fun scrollToTop(smooth: Boolean) {
		(activity as? AppBarOwner)?.appBar?.setExpanded(true, smooth)
		val state = lazyListState ?: return
		val scope = composeScope ?: return
		scope.launch {
			if (smooth) {
				if (state.firstVisibleItemIndex > 20) {
					state.scrollToItem(20)
				}
				state.animateScrollToItem(0)
			} else {
				state.scrollToItem(0)
			}
		}
	}

	override fun onPause() {
		super.onPause()
		viewModel.collapseAll()
	}

	override fun onDestroyView() {
		lazyListState = null
		super.onDestroyView()
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		contentInsets.value = insets.systemBarsInsets
		return insets.consumeAllSystemBarsInsets()
	}

	// region FeedActions

	override fun onRefresh() {
		viewModel.update()
	}

	override fun onFilterOptionClick(option: ListFilterOption) {
		viewModel.toggleFilterOption(option)
	}

	override fun onCategoryFilterClick(filter: CategoryFilter, anchorBounds: AndroidRect) {
		val anchor = viewBinding?.host?.composeView ?: return
		showCategoryFilterPopup(
			anchorView = anchor,
			anchorBounds = anchorBounds,
			filter = filter,
			onOptionChanged = { option, isApplied ->
				viewModel.setFilterOption(option, isApplied)
			},
			onReset = { options ->
				viewModel.clearFilterOptions(options)
			},
		)
	}

	override fun onClearFiltersClick() {
		viewModel.clearFilters()
	}

	override fun onTipDismiss() {
		viewModel.dismissGesturesTip()
	}

	override fun onItemClick(item: FeedItem) {
		if (!toggleSelection(item.id)) router.openDetails(item.toMangaWithOverride())
	}

	override fun onItemLongClick(item: FeedItem) = startSelection(item.id)

	override fun onToggleExpand(item: FeedItem) {
		viewModel.toggleExpanded(item)
	}

	override fun onReadClick(item: FeedItem) {
		router.openReader(item.toMangaWithOverride())
	}

	override fun onSwipeMarkRead(item: FeedItem) {
		viewModel.markAsRead(item)
	}

	override fun onSwipeRemove(item: FeedItem) {
		viewModel.remove(item)
	}

	override fun onVisible(first: Int, last: Int) = viewModel.onVisible(first, last)

	// endregion

	// region Selection

	override fun onPrepareActionMode(controller: ListSelectionController, mode: ActionMode?, menu: Menu): Boolean {
		menu.findItem(R.id.action_select_all)?.isVisible =
			controller.count < viewModel.feedIds().size
		return super.onPrepareActionMode(controller, mode, menu)
	}

	override fun onActionItemClicked(
		controller: ListSelectionController,
		mode: ActionMode?,
		item: MenuItem,
	): Boolean = when (item.itemId) {
		R.id.action_mark_read -> {
			viewModel.markAsRead(controller.snapshot())
			mode?.finish()
			true
		}

		R.id.action_remove -> {
			viewModel.remove(controller.snapshot())
			mode?.finish()
			true
		}

		R.id.action_select_all -> {
			controller.addAll(viewModel.feedIds())
			true
		}

		else -> false
	}

	// endregion
}
