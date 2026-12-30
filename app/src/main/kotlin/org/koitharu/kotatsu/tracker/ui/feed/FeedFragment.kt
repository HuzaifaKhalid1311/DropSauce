package org.koitharu.kotatsu.tracker.ui.feed

import android.graphics.Rect as AndroidRect
import android.os.Bundle
import android.view.View
import androidx.appcompat.R as appcompatR
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.compose.ComposePageFragment
import org.koitharu.kotatsu.core.ui.list.SelectionController
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.ui.topbar.addTopBarActions
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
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
import org.koitharu.kotatsu.tracker.ui.feed.model.FeedItem

@AndroidEntryPoint
class FeedFragment :
	ComposePageFragment(),
	FeedActions,
	BottomBlurFactorProvider {

	private val viewModel by viewModels<FeedViewModel>()
	private var lazyListState: LazyListState? = null

	override fun getBottomBlurFactor(screenBottomInContainer: Float, barOverlap: Float): Float {
		if (viewModel.content.value.none { it is FeedItem }) return 0f
		return lazyListState?.bottomBlurFactor(screenBottomInContainer, barOverlap) ?: 0f
	}

	override fun onPageCreated(host: MovingContainerComposeHost, savedInstanceState: Bundle?) {
		super.onPageCreated(host, savedInstanceState)
		setPageContent {
			val items by viewModel.content.collectAsStateWithLifecycle()
			val workState by viewModel.workState.collectAsStateWithLifecycle()
			val lastCheckTimeMillis by viewModel.lastCheckTimeMillis.collectAsStateWithLifecycle()
			val undoEpoch by viewModel.undoEpoch.collectAsStateWithLifecycle()
			val isSwipeEnabled by viewModel.isSwipeGesturesEnabled.collectAsStateWithLifecycle()
			val insets = pageInsets()
			FeedScreen(
				host = host,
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

		addTopBarActions(::menuActions)

		viewModel.content.observe(viewLifecycleOwner, Lifecycle.State.STARTED) { rows ->
			val controller = selectionController
			if (controller != null && controller.count > 0 && rows.none { it is LoadingState }) {
				controller.retainAll(viewModel.feedIds().toSet())
				controller.invalidate()
			}
		}
		viewModel.onError.observeEvent(viewLifecycleOwner, SnackbarErrorObserver(host.composeView, this))
		viewModel.onActionDone.observeEvent(viewLifecycleOwner, ReversibleActionObserver(host.composeView))
	}

	override fun scrollContentToTop(scope: CoroutineScope, smooth: Boolean) {
		val state = lazyListState ?: return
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
		val anchor = pageHost?.composeView ?: return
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

	override fun selectionActions(controller: SelectionController) = listOfNotNull(
		selectionAction(R.string.mark_as_read, R.drawable.ic_eye_check) { viewModel.markAsRead(controller.snapshot()) },
		selectionAction(R.string.delete, R.drawable.ic_delete) { viewModel.remove(controller.snapshot()) },
		MenuAction(getString(android.R.string.selectAll), appcompatR.drawable.abc_ic_menu_selectall_mtrl_alpha) {
			controller.addAll(viewModel.feedIds())
		}.takeIf { controller.count < viewModel.feedIds().size },
	)

	// endregion

	private fun menuActions() = buildList {
		if (viewModel.isRunning.value) {
			add(MenuAction(getString(R.string.stop_update), R.drawable.ic_stop, order = 50, onClick = viewModel::stopUpdate))
		} else {
			add(MenuAction(getString(R.string.update), R.drawable.ic_retry, order = 50, onClick = viewModel::update))
		}
		if (viewModel.unreadCount.value > 0) {
			add(
				MenuAction(
					title = getString(R.string.mark_all_as_read),
					icon = R.drawable.ic_mark_all_read,
					order = 55,
					onClick = viewModel::markAllAsRead,
				),
			)
		}
		add(
			MenuAction(
				title = getString(R.string.clear_feed),
				icon = R.drawable.ic_clear_all,
				isEnabled = viewModel.totalCount.value > 0,
				order = 65,
			) { showClearFeedDialog(requireContext(), viewModel) },
		)
		add(
			MenuAction(getString(R.string.feed_settings), R.drawable.ic_tracker_settings, order = 70) {
				startActivity(AppRouter.trackerSettingsIntent(requireContext()))
			},
		)
		add(MenuAction(getString(R.string.debug_logs), R.drawable.ic_script, order = 75, onClick = router::openTrackerDebug))
	}
}
