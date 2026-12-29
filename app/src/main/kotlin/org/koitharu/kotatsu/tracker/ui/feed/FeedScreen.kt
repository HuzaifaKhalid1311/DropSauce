package org.koitharu.kotatsu.tracker.ui.feed

import android.graphics.Rect as AndroidRect
import android.content.Context
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil3.ImageLoader
import kotlinx.coroutines.delay
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.compose.RollingNumber
import org.koitharu.kotatsu.core.ui.compose.rememberCoordinatorBarScrollConnection
import org.koitharu.kotatsu.core.ui.list.PinnedHeader
import org.koitharu.kotatsu.core.ui.list.PinnedSection
import org.koitharu.kotatsu.core.ui.list.clipBelowPinnedHeader
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.rememberPinnedHeaderState
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.ui.compose.CardJoinedGap
import org.koitharu.kotatsu.list.ui.compose.CardOuterCorner
import org.koitharu.kotatsu.list.ui.compose.ExpressiveEmptyState
import org.koitharu.kotatsu.list.ui.compose.ExpressiveErrorState
import org.koitharu.kotatsu.list.ui.compose.ExpressiveQuickFilterRow
import org.koitharu.kotatsu.list.ui.compose.ExpressiveTipCard
import org.koitharu.kotatsu.list.ui.compose.ItemFadeInSpec
import org.koitharu.kotatsu.list.ui.compose.ItemFadeOutSpec
import org.koitharu.kotatsu.list.ui.compose.SectionLabel
import org.koitharu.kotatsu.list.ui.compose.SectionTopGap
import org.koitharu.kotatsu.list.ui.compose.rememberFilterChipHeightPx
import org.koitharu.kotatsu.list.ui.compose.rememberRowPlacementSpec
import org.koitharu.kotatsu.list.ui.model.CategoryFilter
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ErrorState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.list.ui.model.QuickFilter
import org.koitharu.kotatsu.list.ui.model.TipModel
import org.koitharu.kotatsu.tracker.ui.feed.model.FeedItem
import org.koitharu.kotatsu.tracker.ui.feed.model.FeedSection
import org.koitharu.kotatsu.tracker.work.TrackerWorkState
import kotlin.math.tanh

interface FeedActions {
	fun onRefresh()
	fun onFilterOptionClick(option: ListFilterOption)
	fun onCategoryFilterClick(filter: CategoryFilter, anchorBounds: AndroidRect)
	fun onClearFiltersClick()
	fun onTipDismiss()
	fun onItemClick(item: FeedItem)
	fun onItemLongClick(item: FeedItem)
	fun onToggleExpand(item: FeedItem)
	fun onReadClick(item: FeedItem)
	fun onSwipeMarkRead(item: FeedItem)
	fun onSwipeRemove(item: FeedItem)
	fun onVisible(first: Int, last: Int)
}

private val PullActivationThreshold = 48.dp
private val PullIndicatorRestingBottom = 134.dp

@Composable
fun FeedScreen(
	host: MovingContainerComposeHost,
	listState: LazyListState,
	items: List<ListModel>,
	selectedIds: Set<Long>,
	workState: TrackerWorkState,
	lastCheckTimeMillis: Long,
	undoEpoch: Int,
	isSwipeEnabled: Boolean,
	startInset: Dp,
	endInset: Dp,
	bottomInset: Dp,
	imageLoader: ImageLoader,
	actions: FeedActions,
) {
	val context = LocalContext.current
	val density = LocalDensity.current
	val haptic = rememberHapticEffect()
	val barScrollConnection = rememberCoordinatorBarScrollConnection(host)
	val chipHeightPx = rememberFilterChipHeightPx()
	val pullRefreshState = rememberPullToRefreshState()
	// Tightly cap visual stretch past 1.0f so pulling further doesn't drag the spinner halfway down the screen.
	val indicatorState = remember(pullRefreshState) {
		object : PullToRefreshState by pullRefreshState {
			override val distanceFraction: Float
				get() {
					val f = pullRefreshState.distanceFraction
					return if (f <= 1f) f else 1f + 0.24f * tanh((f - 1f) * 1.2f)
				}
		}
	}

	val listSpacingNormal = dimensionResource(R.dimen.list_spacing_normal)
	val gridSpacingOuter = dimensionResource(R.dimen.grid_spacing_outer)
	val cornerLarge = dimensionResource(R.dimen.corner_large)

	val isSelecting = selectedIds.isNotEmpty()
	val isTrackerRunning = workState.isRunning
	var isFastScrolling by remember { mutableStateOf(false) }
	var isSwipingRow by remember { mutableStateOf(false) }
	var viewportHeightPx by remember { mutableIntStateOf(0) }

	// If a slightly diagonal row swipe nudged pull-to-refresh before horizontal lock kicked in,
	// immediately snap the pull indicator back so lifting the finger can't trigger a refresh.
	LaunchedEffect(isSwipingRow) {
		if (isSwipingRow && !isTrackerRunning && pullRefreshState.distanceFraction > 0f) {
			pullRefreshState.snapTo(0f)
		}
	}

	// Prevent PullToRefreshBox from pulling while selecting, fast-scrolling, swiping a row, or while the top bar is still collapsed.
	val blockRefreshConnection = remember(host, isSelecting, isFastScrolling, isSwipingRow) {
		object : NestedScrollConnection {
			override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
				if (isSwipingRow && source == NestedScrollSource.UserInput) {
					return Offset(0f, available.y)
				}
				return Offset.Zero
			}

			override fun onPostScroll(
				consumed: Offset,
				available: Offset,
				source: NestedScrollSource,
			): Offset {
				if (source == NestedScrollSource.UserInput && available.y > 0f) {
					if (isSelecting || isFastScrolling || isSwipingRow || !host.isAppBarFullyExpanded()) {
						return Offset(0f, available.y)
					}
				}
				return Offset.Zero
			}

			override suspend fun onPreFling(available: Velocity): Velocity {
				if (isSwipingRow) {
					return available
				}
				return Velocity.Zero
			}
		}
	}

	LaunchedEffect(listState, actions) {
		snapshotFlow {
			val visible = listState.layoutInfo.visibleItemsInfo
			if (visible.isEmpty()) null else listState.firstVisibleItemIndex to visible.last().index
		}.collect { bounds -> bounds?.let { actions.onVisible(it.first, it.second) } }
	}

	val startPad = startInset + listSpacingNormal
	val endPad = endInset + ListMarginEnd
	val topPad = listSpacingNormal
	val bottomPad = bottomInset + listSpacingNormal
	val stateMinHeight = if (viewportHeightPx > 0) {
		with(density) { (viewportHeightPx * 0.68f).toDp() }
	} else {
		320.dp
	}

	val hasFeedEntries = remember(items) { items.any { it is FeedItem || it is FeedSlot } }
	val placementSpec = rememberRowPlacementSpec(
		ids = remember(items) { items.mapNotNullTo(HashSet()) { (it as? FeedItem)?.id } },
		unfoldedIds = remember(items) {
			items.mapNotNullTo(HashSet()) { (it as? FeedItem)?.takeIf { f -> f.isExpanded }?.id }
		},
		foldMillis = 380L,
	)

	fun isAfterUpdatedBar(index: Int) = items.getOrNull(index - 1) is FeedUpdatedBar
	val sections = remember(items) {
		items.mapIndexedNotNull { index, item ->
			if (item !is FeedSection) return@mapIndexedNotNull null
			PinnedSection(index, topGap = if (isAfterUpdatedBar(index)) FirstDateHeaderTopPadding - DateHeaderPadding else 0.dp)
		}
	}
	val firstCard = remember(items) { items.indexOfFirst { it is FeedItem || it is FeedSlot }.coerceAtLeast(0) }
	val pinnedHeader = rememberPinnedHeaderState(listState, sections, firstCard)

	PullToRefreshBox(
		isRefreshing = isTrackerRunning,
		onRefresh = {
			haptic(HapticEffect.GESTURE_END)
			actions.onRefresh()
		},
		state = pullRefreshState,
		threshold = PullActivationThreshold,
		indicator = {
			PullToRefreshDefaults.LoadingIndicator(
				state = indicatorState,
				isRefreshing = isTrackerRunning,
				maxDistance = PullIndicatorRestingBottom,
				modifier = Modifier.align(Alignment.TopCenter),
			)
		},
		modifier = Modifier.fillMaxSize(),
	) {
		Box(
			modifier = Modifier
				.fillMaxSize()
				.onSizeChanged { viewportHeightPx = it.height }
				.nestedScroll(blockRefreshConnection)
				.nestedScroll(barScrollConnection),
		) {
			LazyColumn(
				state = listState,
				contentPadding = PaddingValues(top = topPad, bottom = bottomPad),
				modifier = Modifier
					.fillMaxSize()
					.clipBelowPinnedHeader(pinnedHeader, radius = cornerLarge, startInset = startPad, endInset = endPad),
			) {
				items(
					count = items.size,
					key = { index -> feedItemKey(items[index], index) },
					contentType = { index -> feedContentType(items[index]) },
				) { index ->
					when (val model = items[index]) {
						is TipModel -> ExpressiveTipCard(
							tip = model,
							onDismiss = actions::onTipDismiss,
							modifier = Modifier
								.animateItem(ItemFadeInSpec, placementSpec, ItemFadeOutSpec)
								.padding(start = startPad, end = endPad, bottom = 8.dp),
						)

						is QuickFilter -> ExpressiveQuickFilterRow(
							chips = model.items,
							imageLoader = imageLoader,
							onFilterOptionClick = actions::onFilterOptionClick,
							onCategoryFilterClick = actions::onCategoryFilterClick,
							startPadding = startPad + gridSpacingOuter,
							endPadding = endPad + gridSpacingOuter,
							topPadding = 2.dp,
							bottomPadding = 6.dp,
							chipHeightPx = chipHeightPx,
							modifier = Modifier.animateItem(ItemFadeInSpec, placementSpec, ItemFadeOutSpec),
						)

						is FeedUpdatedBar -> Box(
							modifier = Modifier
								.animateItem(ItemFadeInSpec, placementSpec, ItemFadeOutSpec)
								.fillMaxWidth()
								.padding(start = startPad, end = endPad, top = 2.dp),
							contentAlignment = Alignment.Center,
						) {
							FeedUpdatedPill(
								workState = workState,
								lastCheckTimeMillis = lastCheckTimeMillis,
							)
						}

						is FeedSection -> FeedDateHeader(
							section = model,
							topPadding = if (isAfterUpdatedBar(index)) FirstDateHeaderTopPadding else DateHeaderPadding,
							modifier = Modifier
								.animateItem(ItemFadeInSpec, placementSpec, ItemFadeOutSpec)
								.padding(start = startPad, end = endPad),
						)

						is FeedSlot -> Spacer(
							Modifier
								.animateItem(ItemFadeInSpec, placementSpec, ItemFadeOutSpec)
								.fillMaxWidth()
								.padding(start = startPad, end = endPad, bottom = CardJoinedGap)
								.height(80.dp)
								.background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(CardOuterCorner)),
						)

						is FeedItem -> {
							val prevItem = items.getOrNull(index - 1) as? FeedItem
							val nextItem = items.getOrNull(index + 1) as? FeedItem
							val isSelected = isSelecting && model.id in selectedIds
							val hasSelectedAbove = isSelected && prevItem != null && prevItem.id in selectedIds
							val hasSelectedBelow = isSelected && nextItem != null && nextItem.id in selectedIds
							val bottomGap = when {
								index == items.lastIndex -> 0.dp
								model.groupPosition == FeedItem.GroupPosition.FIRST || model.groupPosition == FeedItem.GroupPosition.MIDDLE -> CardJoinedGap
								else -> SectionTopGap
							}
							FeedEntryRow(
								item = model,
								isSelected = isSelected,
								hasSelectedAbove = hasSelectedAbove,
								hasSelectedBelow = hasSelectedBelow,
								bottomGap = bottomGap,
								isSelecting = isSelecting,
								isSwipeEnabled = isSwipeEnabled && !isSelecting,
								onSwipeDraggingChanged = { isSwipingRow = it },
								undoEpoch = undoEpoch,
								imageLoader = imageLoader,
								actions = actions,
								modifier = Modifier
									.animateItem(ItemFadeInSpec, placementSpec, ItemFadeOutSpec)
									.padding(start = startPad, end = endPad, bottom = bottomGap),
							)
						}

						is LoadingState -> Box(
							modifier = Modifier
								.fillMaxWidth()
								.defaultMinSize(minHeight = stateMinHeight),
							contentAlignment = Alignment.Center,
						) {
							LoadingIndicator()
						}

						is EmptyState -> ExpressiveEmptyState(
							// No "Update" button while an update is already running.
							state = if (isTrackerRunning && model.actionStringRes == R.string.update) {
								model.copy(actionStringRes = 0)
							} else {
								model
							},
							onActionClick = {
								if (model.actionStringRes == R.string.show_all) {
									actions.onClearFiltersClick()
								} else if (model.actionStringRes == R.string.update) {
									actions.onRefresh()
								}
							},
							modifier = Modifier
								.fillMaxWidth()
								.defaultMinSize(minHeight = stateMinHeight)
								.padding(start = startPad, end = endPad),
						)

						is ErrorState -> ExpressiveErrorState(
							state = model,
							modifier = Modifier
								.fillMaxWidth()
								.defaultMinSize(minHeight = stateMinHeight)
								.padding(start = startPad, end = endPad),
						)
					}
				}
			}

			PinnedHeader(pinnedHeader, Modifier.padding(start = startPad, end = endPad)) { index ->
				(items.getOrNull(index) as? FeedSection)?.let { FeedDateHeader(it) }
			}

			ComposeFastScroller(
				listState = listState,
				totalItemsCount = items.size,
				sectionTitleAt = { targetIndex ->
					findSectionTitleAt(items, targetIndex, context)
				},
				pinnedHeader = pinnedHeader,
				endInset = endInset,
				enabled = hasFeedEntries,
				onDragStateChanged = { isFastScrolling = it },
			)
		}
	}
}

private fun feedItemKey(model: ListModel, index: Int): Any = when (model) {
	is TipModel -> "tip:${model.key}"
	is QuickFilter -> "quick_filter"
	is FeedUpdatedBar -> "updated_pill"
	is FeedSection -> "sec:${model.key}"
	is FeedItem -> model.id
	is FeedSlot -> model.id
	is LoadingState -> "state_loading"
	is EmptyState -> "state_empty"
	is ErrorState -> "state_error"
	else -> "other:$index"
}

private fun feedContentType(model: ListModel): String = when (model) {
	is TipModel -> "tip"
	is QuickFilter -> "quick_filter"
	is FeedUpdatedBar -> "updated_pill"
	is FeedSection -> "section"
	is FeedItem -> "feed_item"
	is LoadingState, is EmptyState, is ErrorState -> "state"
	else -> "other"
}

private fun findSectionTitleAt(items: List<ListModel>, position: Int, context: Context): String? {
	if (items.isEmpty()) return null
	val start = position.coerceIn(0, items.lastIndex)
	for (i in start downTo 0) {
		val item = items[i]
		if (item is FeedSection) {
			return item.getTitle(context)
		}
	}
	for (i in (start + 1)..items.lastIndex) {
		val item = items[i]
		if (item is FeedSection) {
			return item.getTitle(context)
		}
	}
	return null
}

// region Subtle Non-Interactive "Updated N ago" Pill & Plain Date Header

/**
 * Quiet, non-interactive centered pill below the filter chips showing when the feed was last updated.
 */
@Composable
private fun FeedUpdatedPill(
	workState: TrackerWorkState,
	lastCheckTimeMillis: Long,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	val isRunning = workState.isRunning
	val lifecycleOwner = LocalLifecycleOwner.current

	var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
	LaunchedEffect(lifecycleOwner, lastCheckTimeMillis, isRunning) {
		lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
			nowMillis = System.currentTimeMillis()
			while (!isRunning && lastCheckTimeMillis > 0L) {
				delay(30_000L)
				nowMillis = System.currentTimeMillis()
			}
		}
	}

	val showProgress = isRunning && workState.max > 0
	// null = the live N/M label, which rolls its number in place instead of swapping the whole text
	val labelText = when {
		showProgress -> null
		isRunning -> stringResource(R.string.feed_updating)
		lastCheckTimeMillis > 0L -> {
			val diff = (nowMillis - lastCheckTimeMillis).coerceAtLeast(0L)
			when {
				diff < DateUtils.MINUTE_IN_MILLIS -> stringResource(R.string.feed_updated_just_now)
				diff < DateUtils.HOUR_IN_MILLIS -> stringResource(
					R.string.feed_updated_minutes_ago,
					(diff / DateUtils.MINUTE_IN_MILLIS).toInt(),
				)

				diff < DateUtils.DAY_IN_MILLIS -> stringResource(
					R.string.feed_updated_hours_ago,
					(diff / DateUtils.HOUR_IN_MILLIS).toInt(),
				)

				diff < 2 * DateUtils.DAY_IN_MILLIS -> stringResource(R.string.feed_updated_yesterday)
				else -> {
					val rel = remember(lastCheckTimeMillis, nowMillis) {
						DateUtils.getRelativeTimeSpanString(
							lastCheckTimeMillis,
							nowMillis,
							DateUtils.DAY_IN_MILLIS,
							DateUtils.FORMAT_ABBREV_RELATIVE,
						).toString()
					}
					stringResource(R.string.feed_updated_ago, rel)
				}
			}
		}

		else -> stringResource(R.string.feed_never_updated)
	}

	Box(
		modifier = modifier
			.background(colors.surfaceContainer, CircleShape)
			.animateContentSize(
				animationSpec = spring(
					dampingRatio = Spring.DampingRatioNoBouncy,
					stiffness = Spring.StiffnessMedium,
				),
			)
			.padding(horizontal = 12.dp, vertical = 5.dp),
		contentAlignment = Alignment.Center,
	) {
		AnimatedContent(
			targetState = labelText,
			transitionSpec = {
				fadeIn(tween(150)) togetherWith fadeOut(tween(100)) using SizeTransform(clip = false)
			},
			label = "pillUpdatedText",
		) { text ->
			val style = MaterialTheme.typography.labelMedium
			if (text == null) {
				val template = stringResource(R.string.feed_updating_progress)
				Row(verticalAlignment = Alignment.CenterVertically) {
					Text(
						text = template.substringBefore("%1\$d"),
						style = style,
						fontWeight = FontWeight.Medium,
						color = colors.onSurfaceVariant,
						maxLines = 1,
						softWrap = false,
					)
					RollingNumber(
						value = workState.progress.coerceAtLeast(1),
						style = style,
						fontWeight = FontWeight.Medium,
						color = colors.onSurfaceVariant,
					)
					Text(
						text = template.substringAfter("%1\$d").replace("%2\$d", workState.max.toString()),
						style = style,
						fontWeight = FontWeight.Medium,
						color = colors.onSurfaceVariant,
						maxLines = 1,
						softWrap = false,
					)
				}
			} else {
				Text(
					text = text,
					style = style,
					fontWeight = FontWeight.Medium,
					color = colors.onSurfaceVariant,
					maxLines = 1,
					softWrap = false,
				)
			}
		}
	}
}

private val DateHeaderPadding = 8.dp
/** Right below the "Updated N ago" pill. */
private val FirstDateHeaderTopPadding = 2.dp

@Composable
private fun FeedDateHeader(
	section: FeedSection,
	modifier: Modifier = Modifier,
	topPadding: Dp = DateHeaderPadding,
) {
	val context = LocalContext.current
	SectionLabel(
		title = remember(context, section.key, section.date) { section.getTitle(context) },
		modifier = modifier,
		topPadding = topPadding,
	)
}

// endregion
