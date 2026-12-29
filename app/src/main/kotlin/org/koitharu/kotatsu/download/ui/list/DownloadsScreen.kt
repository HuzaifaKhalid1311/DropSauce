package org.koitharu.kotatsu.download.ui.list

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.list.PinnedHeader
import org.koitharu.kotatsu.core.ui.list.PinnedSection
import org.koitharu.kotatsu.core.ui.list.clipBelowPinnedHeader
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.ui.list.rememberPinnedHeaderState
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import org.koitharu.kotatsu.explore.ui.PagerSwitcherPill
import org.koitharu.kotatsu.list.ui.compose.CardJoinedGap
import org.koitharu.kotatsu.list.ui.compose.CardOuterCorner
import org.koitharu.kotatsu.list.ui.compose.ExpressiveEmptyState
import org.koitharu.kotatsu.list.ui.compose.ItemFadeInSpec
import org.koitharu.kotatsu.list.ui.compose.ItemFadeOutSpec
import org.koitharu.kotatsu.list.ui.compose.SectionLabel
import org.koitharu.kotatsu.list.ui.compose.SectionTopGap
import org.koitharu.kotatsu.list.ui.compose.rememberRowPlacementSpec
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ListHeader
import org.koitharu.kotatsu.list.ui.model.ListModel
import kotlin.math.roundToInt

@Stable
interface DownloadActions {
	fun onItemClick(item: DownloadItemModel)
	fun onItemLongClick(item: DownloadItemModel)
	fun onExpandClick(item: DownloadItemModel)
	fun onCancelClick(item: DownloadItemModel)
	fun onPauseClick(item: DownloadItemModel)
	fun onResumeClick(item: DownloadItemModel)
	fun onRetryClick(item: DownloadItemModel)
	fun onSolveCaptchaClick(item: DownloadItemModel)
	fun onSkipClick(item: DownloadItemModel)
	fun onSkipAllClick(item: DownloadItemModel)
}

private const val SCROLL_TO_TOP_DURATION_MS = 450L

@Composable
internal fun DownloadsScreen(
	uiState: DownloadsUiState,
	selectedIds: Set<Long>,
	imageLoader: ImageLoader,
	bottomInset: Dp,
	actions: DownloadActions,
	onTabChanged: (Int) -> Unit,
	onScrollToTop: () -> Unit,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	val scope = rememberCoroutineScope()
	val pagerState = rememberPagerState(initialPage = 0, pageCount = { 2 })
	val activeListState = rememberLazyListState()
	val historyListState = rememberLazyListState()
	val isSelecting = selectedIds.isNotEmpty()
	var scrollTopJob by remember { mutableStateOf<Job?>(null) }

	LaunchedEffect(pagerState) {
		snapshotFlow { pagerState.currentPage }.collect { page ->
			onTabChanged(page)
		}
	}

	val currentItems = if (pagerState.currentPage == 0) uiState.activeItems else uiState.historyItems
	LaunchedEffect(uiState.isLoading, currentItems.singleOrNull()) {
		if (uiState.isLoading || currentItems.singleOrNull() is EmptyState) {
			onScrollToTop()
		}
	}

	fun scrollCurrentTabToTop() {
		val targetListState = if (pagerState.currentPage == 0) activeListState else historyListState
		scrollTopJob?.cancel()
		scrollTopJob = scope.launch {
			targetListState.stopScroll()
			onScrollToTop()
			targetListState.smoothScrollToTop(animated = context.isAnimationsEnabled)
		}
	}

	Box(Modifier.fillMaxSize()) {
		if (uiState.isLoading) {
			LoadingIndicator(
				modifier = Modifier
					.align(Alignment.Center)
					.padding(bottom = bottomInset),
			)
		} else {
			HorizontalPager(
				state = pagerState,
				beyondViewportPageCount = 1,
				userScrollEnabled = !isSelecting,
				modifier = Modifier.fillMaxSize(),
			) { page ->
				DownloadsTabPage(
					items = if (page == 0) uiState.activeItems else uiState.historyItems,
					listState = if (page == 0) activeListState else historyListState,
					selectedIds = selectedIds,
					isSelecting = isSelecting,
					imageLoader = imageLoader,
					bottomInset = bottomInset,
					actions = actions,
				)
			}

			val showTop by remember(pagerState, activeListState, historyListState) {
				derivedStateOf {
					val state = if (pagerState.currentPage == 0) activeListState else historyListState
					state.firstVisibleItemIndex >= 6
				}
			}

			Row(
				modifier = Modifier
					.align(Alignment.BottomCenter)
					.padding(start = 16.dp, end = 16.dp, bottom = bottomInset + 14.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				PagerSwitcherPill(
					titles = listOf(
						stringResource(R.string.downloads_tab_active),
						stringResource(R.string.history),
					),
					pagerState = pagerState,
					enabled = !isSelecting,
					containerColor = colors.surfaceContainer,
					border = BorderStroke(1.dp, colors.outlineVariant),
					shadowElevation = 6.dp,
					onTabReselected = { scrollCurrentTabToTop() },
				)
				AnimatedVisibility(
					visible = showTop,
					enter = expandHorizontally(motion.fastSpatialSpec()) +
						scaleIn(motion.fastSpatialSpec(), initialScale = 0.8f) +
						fadeIn(motion.fastEffectsSpec()),
					exit = shrinkHorizontally(motion.fastSpatialSpec()) +
						scaleOut(motion.fastSpatialSpec(), targetScale = 0.8f) +
						fadeOut(motion.fastEffectsSpec()),
				) {
					Box(modifier = Modifier.padding(start = 10.dp)) {
						SmallFloatingActionButton(
							onClick = ::scrollCurrentTabToTop,
							modifier = Modifier.size(46.dp),
							shape = CircleShape,
						) {
							Icon(painterResource(R.drawable.ic_arrow_up), stringResource(R.string.back_to_top))
						}
					}
				}
			}
		}
	}
}

@Composable
private fun DownloadsTabPage(
	items: List<ListModel>,
	listState: LazyListState,
	selectedIds: Set<Long>,
	isSelecting: Boolean,
	imageLoader: ImageLoader,
	bottomInset: Dp,
	actions: DownloadActions,
) {
	val context = LocalContext.current
	val single = items.singleOrNull()
	Box(Modifier.fillMaxSize()) {
		if (single is EmptyState) {
			ExpressiveEmptyState(
				state = single,
				onActionClick = {},
				modifier = Modifier
					.align(Alignment.Center)
					.padding(bottom = bottomInset + 56.dp),
			)
		} else {
			val itemKeys = remember(items, context) {
				val seen = HashSet<String>(items.size)
				items.mapIndexed { index, row ->
					val base = when (row) {
						is DownloadItemModel -> row.id.toString()
						is ListHeader -> "header_${row.getText(context)?.toString().orEmpty()}"
						else -> "${row::class.simpleName}_$index"
					}
					if (seen.add(base)) base else "${base}_$index"
				}
			}
			// Keep the top aligned when a new card is inserted at index 0 while already at the top.
			var wasAtTop by remember { mutableStateOf(true) }
			LaunchedEffect(listState) {
				snapshotFlow {
					listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
				}.collect { wasAtTop = it }
			}
			val firstKey = itemKeys.firstOrNull()
			var lastFirstKey by remember { mutableStateOf(firstKey) }
			LaunchedEffect(firstKey) {
				if (firstKey != null && firstKey != lastFirstKey) {
					if (wasAtTop) {
						listState.scrollToItem(0, 0)
					}
					lastFirstKey = firstKey
				}
			}
			val placementSpec = rememberRowPlacementSpec(
				ids = remember(items) { items.mapNotNullTo(HashSet()) { (it as? DownloadItemModel)?.id } },
				unfoldedIds = remember(items) {
					items.mapNotNullTo(HashSet()) { (it as? DownloadItemModel)?.takeIf { d -> d.isExpanded }?.id }
				},
				foldMillis = 420L,
			)
			val sections = remember(items) {
				items.mapIndexedNotNull { index, row ->
					if (row is ListHeader) PinnedSection(index, topGap = if (index == 0) 0.dp else SectionTopGap) else null
				}
			}
			val pinnedHeader = rememberPinnedHeaderState(listState, sections)

			Box(Modifier.fillMaxSize().nestedScroll(rememberNestedScrollInteropConnection())) {
				LazyColumn(
					state = listState,
					contentPadding = PaddingValues(
						top = if (items.firstOrNull() is ListHeader) 0.dp else 8.dp,
						bottom = bottomInset + 84.dp,
					),
					modifier = Modifier
						.fillMaxSize()
						.clipBelowPinnedHeader(pinnedHeader, radius = CardOuterCorner, ListMarginStart, ListMarginEnd),
				) {
					itemsIndexed(
						items = items,
						key = { index, _ -> itemKeys[index] },
						contentType = { _, row -> row::class },
					) { index, row ->
						when (row) {
							is ListHeader -> SectionLabel(
								title = row.getText(context)?.toString().orEmpty(),
								modifier = Modifier
									.animateItem(
										fadeInSpec = ItemFadeInSpec,
										placementSpec = placementSpec,
										fadeOutSpec = ItemFadeOutSpec,
									)
									.padding(start = ListMarginStart, top = if (index == 0) 0.dp else SectionTopGap, end = ListMarginEnd),
							)

							is DownloadItemModel -> {
								val prev = items.getOrNull(index - 1) as? DownloadItemModel
								val next = items.getOrNull(index + 1) as? DownloadItemModel
								val hasAbove = prev != null
								val hasBelow = next != null
								val isSelected = row.id.mostSignificantBits in selectedIds
								DownloadCard(
									item = row,
									hasAbove = hasAbove,
									hasBelow = hasBelow,
									isSelected = isSelected,
									hasSelectedAbove = isSelected && prev != null && prev.id.mostSignificantBits in selectedIds,
									hasSelectedBelow = isSelected && next != null && next.id.mostSignificantBits in selectedIds,
									isSelecting = isSelecting,
									imageLoader = imageLoader,
									actions = actions,
									modifier = Modifier
										.animateItem(
											fadeInSpec = ItemFadeInSpec,
											placementSpec = placementSpec,
											fadeOutSpec = ItemFadeOutSpec,
										)
										.padding(
											start = ListMarginStart,
											end = ListMarginEnd,
											bottom = if (hasBelow) CardJoinedGap else 0.dp,
										),
								)
							}
						}
					}
				}
				PinnedHeader(pinnedHeader, Modifier.padding(start = ListMarginStart, end = ListMarginEnd)) { index ->
					(items.getOrNull(index) as? ListHeader)?.let {
						SectionLabel(it.getText(context)?.toString().orEmpty())
					}
				}
				ComposeFastScroller(
					listState = listState,
					totalItemsCount = items.size,
					sectionTitleAt = { target ->
						(target.coerceAtMost(items.lastIndex) downTo 0)
							.firstNotNullOfOrNull { (items[it] as? ListHeader)?.getText(context)?.toString() }
							?: (items.getOrNull(target) as? DownloadItemModel)?.manga?.title
					},
					pinnedHeader = pinnedHeader,
				)
			}
		}
	}
}

/**
 * Single-curve scroll to item 0 that self-corrects against variable-height cards on every frame,
 * avoiding Compose's built-in `animateScrollToItem(0)` mid-flight stop when item 0 enters view.
 */
private suspend fun LazyListState.smoothScrollToTop(animated: Boolean) {
	if (!animated) {
		scrollToItem(0)
		return
	}
	if (firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0) return
	val durationNanos = SCROLL_TO_TOP_DURATION_MS * 1_000_000f
	coroutineScope {
		val job = coroutineContext[Job]
		val dragWatch = launch {
			interactionSource.interactions.first { it is DragInteraction.Start }
			job?.cancel()
		}
		try {
			val startNanos = withFrameNanos { it }
			var prevRemainingFraction = 1f
			while (true) {
				val elapsedNanos = (withFrameNanos { it } - startNanos).coerceAtLeast(0L)
				if (isScrollInProgress) return@coroutineScope
				if (firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0) break

				val t = (elapsedNanos / durationNanos).coerceIn(0f, 1f)
				val remainingFraction = (1f - FastOutSlowInEasing.transform(t)).coerceAtLeast(0f)
				val stepFraction = if (prevRemainingFraction > 0f) {
					((prevRemainingFraction - remainingFraction) / prevRemainingFraction).coerceIn(0f, 1f)
				} else {
					1f
				}
				prevRemainingFraction = remainingFraction

				val visible = layoutInfo.visibleItemsInfo
				if (visible.isEmpty()) {
					scrollToItem(0)
					break
				}
				val avgItemHeight = (visible.sumOf { it.size }.toFloat() / visible.size).coerceAtLeast(1f)
				val liveRemainingPx = if (firstVisibleItemIndex == 0) {
					firstVisibleItemScrollOffset.toFloat()
				} else {
					firstVisibleItemIndex * avgItemHeight + firstVisibleItemScrollOffset
				}
				val delta = liveRemainingPx * stepFraction
				if (delta > 0f) {
					if (firstVisibleItemIndex == 0 || delta <= avgItemHeight * 1.5f) {
						scrollBy(-delta)
					} else {
						val nextPx = (liveRemainingPx - delta).coerceAtLeast(0f)
						val nextIndex = (nextPx / avgItemHeight).toInt()
						val nextOffset = (nextPx - nextIndex * avgItemHeight).roundToInt().coerceAtLeast(0)
						scrollToItem(nextIndex, nextOffset)
					}
				}
				if (t >= 1f) {
					if (firstVisibleItemIndex > 0 || firstVisibleItemScrollOffset > 0) {
						scrollToItem(0, 0)
					}
					break
				}
			}
		} finally {
			dragWatch.cancel()
		}
	}
}
