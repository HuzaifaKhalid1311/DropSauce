package org.koitharu.kotatsu.history.ui

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.graphics.shapes.Morph
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.compose.RollingNumber
import org.koitharu.kotatsu.core.ui.compose.rememberCoordinatorBarScrollConnection
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.util.RoundedTopShape
import org.koitharu.kotatsu.core.util.ext.coverCrossfade
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.stableMangaCoverKey
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.ui.GridColumns
import org.koitharu.kotatsu.list.ui.compose.ExpressiveEmptyState
import org.koitharu.kotatsu.list.ui.compose.ExpressiveErrorState
import org.koitharu.kotatsu.list.ui.compose.ExpressiveQuickFilterRow
import org.koitharu.kotatsu.list.ui.compose.MangaCardJoinedGap
import org.koitharu.kotatsu.list.ui.compose.MangaItemActions
import org.koitharu.kotatsu.list.ui.compose.MangaListCell
import org.koitharu.kotatsu.list.ui.compose.rememberFilterChipHeightPx
import org.koitharu.kotatsu.list.ui.compose.selectionMask
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ErrorState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.layoutModeOf
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.list.ui.model.MangaGridModel
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.list.ui.model.QuickFilter
import org.koitharu.kotatsu.parsers.model.Manga

@Stable
interface HistoryPageActions : MangaItemActions {
	fun onSectionClick(section: HistorySection)
	fun onSectionLongClick(section: HistorySection)
	fun onFilterOptionClick(option: ListFilterOption)
	fun onClearFiltersClick()
	fun onRequestMoreItems()
	fun onRequestAllItems()
	fun onListScrolled(isUserDragging: Boolean)
}

private const val COMPACT_SPAN_COUNT = 2
private const val PAGINATION_PREFETCH_ITEMS = 10

private val ItemPlacementSpec = spring<androidx.compose.ui.unit.IntOffset>(
	dampingRatio = Spring.DampingRatioNoBouncy,
	stiffness = 900f,
)
private val ItemFadeInSpec = spring<Float>(stiffness = Spring.StiffnessMedium)
private val ItemFadeOutSpec = tween<Float>(durationMillis = 80)
private val SectionBouncySpring = spring<Float>(
	dampingRatio = Spring.DampingRatioMediumBouncy,
	stiffness = Spring.StiffnessMediumLow,
)

private class HistorySectionLayout(
	val mangaGroups: Map<Int, Pair<List<MangaListModel>, Int>>,
	val firstSectionIndex: Int,
)

/**
 * M3 Expressive Compose History surface: mirrors [org.koitharu.kotatsu.favourites.ui.list.FavouritesPageContent]
 * with collapsible date/progress sections, quick filters, joined list/grid cards, fast scroller,
 * checkpoint scroll integration, and pagination.
 *
 * Keeps a strict 1-to-1 index mapping with [items] inside a single `LazyVerticalGrid.items` interval
 * so `ListCheckpoint`, `ComposeFastScroller`, and selection taps all operate directly in O(1).
 */
@Composable
fun HistoryScreen(
	host: MovingContainerComposeHost,
	gridState: LazyGridState,
	items: List<ListModel>,
	settingsListMode: ListMode,
	gridScale: Float,
	isTitleTapToReadEnabled: Boolean,
	canLoadMore: Boolean,
	selectedIds: Set<Long>,
	startInset: Dp,
	endInset: Dp,
	bottomInset: Dp,
	imageLoader: ImageLoader,
	actions: HistoryPageActions,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val density = LocalDensity.current
	val barScrollConnection = rememberCoordinatorBarScrollConnection(host)
	val chipHeightPx = rememberFilterChipHeightPx()
	val currentActions by rememberUpdatedState(actions)

	val listSpacingNormal = dimensionResource(R.dimen.list_spacing_normal)
	val gridSpacingOuter = dimensionResource(R.dimen.grid_spacing_outer)
	val gridSpacingOuterLarge = dimensionResource(R.dimen.grid_spacing_outer_large)
	val coverCornerLarge = dimensionResource(R.dimen.cover_corner_large)
	val cornerLarge = dimensionResource(R.dimen.corner_large)
	val smallGridWidthPx = with(density) { dimensionResource(R.dimen.small_grid_width).toPx() }

	val startPad = startInset + listSpacingNormal
	val endPad = endInset + listSpacingNormal
	val topPad = listSpacingNormal
	val bottomPad = bottomInset + listSpacingNormal

	val listMode = remember(items, settingsListMode) { layoutModeOf(items, settingsListMode) }
	val isGridMode = listMode == ListMode.GRID || listMode == ListMode.COVER_ONLY
	val preferredGridWidthPx = with(density) { dimensionResource(R.dimen.preferred_grid_width).toPx() }
	val gridSpacingPx = with(density) { dimensionResource(R.dimen.grid_spacing).toPx() }

	val isIncreasedSpacing = remember(items) {
		val sample = items.firstOrNull { it is MangaGridModel } as? MangaGridModel
		sample?.isGridSpacingIncreased == true
	}
	val coverOuterPad = if (isGridMode) {
		if (isIncreasedSpacing) gridSpacingOuterLarge else gridSpacingOuter
	} else {
		0.dp
	}
	val cellSpacing = if (isGridMode) coverOuterPad * 2 else MangaCardJoinedGap
	val horizontalGridPad = if (isGridMode) startPad + coverOuterPad else startPad
	val endGridPad = if (isGridMode) endPad + coverOuterPad else endPad

	val isSelecting = selectedIds.isNotEmpty()
	val topClipShape = if (isGridMode) {
		RoundedTopShape(radius = coverCornerLarge, startInset = horizontalGridPad, endInset = endGridPad)
	} else {
		RoundedTopShape(radius = cornerLarge, startInset = startPad, endInset = endPad)
	}

	var measuredWidthPx by remember { mutableIntStateOf(0) }
	var measuredHeightPx by remember { mutableIntStateOf(0) }
	val viewportWidthPx = if (measuredWidthPx > 0) measuredWidthPx else context.resources.displayMetrics.widthPixels

	// Feed the real width back to ListConfigBottomSheet's column-count picker.
	LaunchedEffect(viewportWidthPx) {
		if (viewportWidthPx * 2 >= context.resources.displayMetrics.widthPixels) {
			GridColumns.lastGridWidth = viewportWidthPx
		}
	}

	val resolvedColumns = remember(viewportWidthPx, listMode, gridScale, preferredGridWidthPx, gridSpacingPx) {
		when (listMode) {
			ListMode.DETAILED_LIST -> 1
			ListMode.LIST -> COMPACT_SPAN_COUNT
			ListMode.GRID, ListMode.COVER_ONLY -> {
				val cellWidth = (preferredGridWidthPx * gridScale) + gridSpacingPx
				GridColumns.spanCount(viewportWidthPx, cellWidth, gridScale)
			}
		}
	}

	val gridCoverWidthPx = remember(
		viewportWidthPx,
		resolvedColumns,
		horizontalGridPad,
		endGridPad,
		cellSpacing,
		density,
	) {
		val padPx = with(density) { (horizontalGridPad + endGridPad).roundToPx() }
		val gapPx = with(density) { cellSpacing.roundToPx() } * (resolvedColumns - 1).coerceAtLeast(0)
		((viewportWidthPx - padPx - gapPx) / resolvedColumns.coerceAtLeast(1)).coerceAtLeast(120)
	}
	val isCompactCover = gridCoverWidthPx < smallGridWidthPx

	val stateMinHeight = if (measuredHeightPx > 0) {
		with(density) { (measuredHeightPx * 0.68f).toDp() }
	} else {
		320.dp
	}

	// Group contiguous MangaListModel runs by section so joined list cards round per section.
	val sectionLayout = remember(items) {
		val groups = HashMap<Int, Pair<List<MangaListModel>, Int>>(items.size)
		var firstSection = -1
		var i = 0
		while (i < items.size) {
			val entry = items[i]
			if (entry is HistorySection && firstSection < 0) {
				firstSection = i
			}
			if (entry is MangaListModel) {
				val runStart = i
				while (i < items.size && items[i] is MangaListModel) i++
				val run = ArrayList<MangaListModel>(i - runStart)
				for (j in runStart until i) {
					run.add(items[j] as MangaListModel)
				}
				for (offset in run.indices) {
					groups[runStart + offset] = run to offset
				}
			} else {
				i++
			}
		}
		HistorySectionLayout(groups, firstSection)
	}

	// Prefetch next page when within PAGINATION_PREFETCH_ITEMS of the end, or if folded sections leave room.
	val shouldLoadMore by remember(gridState, items, canLoadMore) {
		derivedStateOf {
			if (!canLoadMore || items.isEmpty()) return@derivedStateOf false
			val layoutInfo = gridState.layoutInfo
			val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
			lastVisible >= layoutInfo.totalItemsCount - 1 - PAGINATION_PREFETCH_ITEMS || !gridState.canScrollForward
		}
	}
	LaunchedEffect(shouldLoadMore, items) {
		if (shouldLoadMore) {
			currentActions.onRequestMoreItems()
		}
	}

	// Notify ListCheckpoint when the user drags or scrolls the grid.
	LaunchedEffect(gridState) {
		gridState.interactionSource.interactions.collect { interaction ->
			if (interaction is DragInteraction.Start) {
				currentActions.onListScrolled(isUserDragging = true)
			}
		}
	}
	LaunchedEffect(gridState) {
		snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
			.distinctUntilChanged()
			.drop(1)
			.collect {
				currentActions.onListScrolled(isUserDragging = false)
			}
	}

	// Mirror RecyclerScrollKeeper: track whether the user was at (0, 0) before a layout-driven prepend
	// shifts LazyGridScrollPosition's lastKnownFirstItemKey downward, and snap back to (0, 0).
	val topAnchor = remember(items) {
		val firstKey = items.firstOrNull()?.let { historyItemKey(it, 0) }
		val firstMangaId = (items.firstOrNull { it is MangaListModel } as? MangaListModel)?.id
		firstKey to firstMangaId
	}
	val wasAtTop = remember { booleanArrayOf(true) }
	val lastTopAnchor = remember { arrayOf<Pair<Any?, Long?>?>(null) }
	LaunchedEffect(gridState) {
		snapshotFlow {
			val atTop = gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0
			Triple(gridState.isScrollInProgress, atTop, gridState.firstVisibleItemIndex)
		}.distinctUntilChanged().collect { (scrolling, atTop, index) ->
			// Ignore small non-user shifts (index 1–2) caused by a prepend at index 0 while at top.
			if (scrolling || atTop || index > 2) {
				wasAtTop[0] = atTop
			}
		}
	}
	LaunchedEffect(topAnchor) {
		val prev = lastTopAnchor[0]
		lastTopAnchor[0] = topAnchor
		if (prev != null && prev != topAnchor && topAnchor.second != null &&
			wasAtTop[0] && !gridState.isScrollInProgress
		) {
			gridState.requestScrollToItem(0, 0)
		}
	}

	val hasScrollableContent = remember(items) {
		items.any { it is MangaListModel || it is HistorySection }
	}

	Box(
		modifier = modifier
			.fillMaxSize()
			.onSizeChanged {
				measuredWidthPx = it.width
				measuredHeightPx = it.height
			}
			.nestedScroll(barScrollConnection),
	) {
		LazyVerticalGrid(
			columns = GridCells.Fixed(resolvedColumns),
			state = gridState,
			contentPadding = PaddingValues(
				start = horizontalGridPad,
				end = endGridPad,
				top = topPad,
				bottom = bottomPad,
			),
			horizontalArrangement = Arrangement.spacedBy(cellSpacing),
			verticalArrangement = Arrangement.spacedBy(cellSpacing),
			modifier = Modifier
				.fillMaxSize()
				.clip(topClipShape),
		) {
			items(
				count = items.size,
				key = { index -> historyItemKey(items[index], index) },
				span = { index ->
					if (items[index] is MangaListModel) GridItemSpan(1) else GridItemSpan(maxLineSpan)
				},
				contentType = { index -> historyContentType(items[index], listMode) },
			) { index ->
				when (val model = items[index]) {
					is LoadingState -> Box(
						modifier = Modifier
							.fillMaxWidth()
							.defaultMinSize(minHeight = stateMinHeight),
						contentAlignment = Alignment.Center,
					) {
						LoadingIndicator()
					}

					is ErrorState -> ExpressiveErrorState(
						state = model,
						modifier = Modifier
							.fillMaxWidth()
							.defaultMinSize(minHeight = stateMinHeight),
					)

					is EmptyState -> ExpressiveEmptyState(
						state = model,
						onActionClick = actions::onClearFiltersClick,
						modifier = Modifier
							.fillMaxWidth()
							.defaultMinSize(minHeight = stateMinHeight),
					)

					is QuickFilter -> {
						val chipStartPad = if (isGridMode) horizontalGridPad else horizontalGridPad + 4.dp
						val chipEndPad = if (isGridMode) endGridPad else endGridPad + 4.dp
						val bleedStartPx = with(density) { horizontalGridPad.roundToPx() }
						val bleedEndPx = with(density) { endGridPad.roundToPx() }
						ExpressiveQuickFilterRow(
							chips = model.items,
							imageLoader = imageLoader,
							onFilterOptionClick = actions::onFilterOptionClick,
							startPadding = chipStartPad,
							endPadding = chipEndPad,
							topPadding = if (isGridMode) 2.dp else 4.dp,
							bottomPadding = if (isGridMode) 4.dp else 6.dp,
							chipHeightPx = chipHeightPx,
							modifier = Modifier
								.layout { measurable, constraints ->
									val widened = constraints.copy(
										maxWidth = if (constraints.hasBoundedWidth) {
											constraints.maxWidth + bleedStartPx + bleedEndPx
										} else {
											constraints.maxWidth
										},
									)
									val placeable = measurable.measure(widened)
									layout(constraints.maxWidth, placeable.height) {
										placeable.placeRelative(-bleedStartPx, 0)
									}
								}
								.animateItem(ItemFadeInSpec, ItemPlacementSpec, ItemFadeOutSpec),
						)
					}

					is HistorySection -> {
						// Compensate for grid vertical spacing so section rhythm stays consistent across list,
						// normal grid, and increased-spacing grid modes (matching FavouritesScreen).
						val prevIsCollapsedSection = (items.getOrNull(index - 1) as? HistorySection)?.isCollapsed == true
						val targetTopGap = when {
							index == sectionLayout.firstSectionIndex -> 0.dp
							prevIsCollapsedSection -> 4.dp
							!isGridMode -> 16.dp
							isIncreasedSpacing -> 22.dp
							else -> 18.dp
						}
						val topGap = (targetTopGap - cellSpacing).coerceAtLeast(0.dp)
						val bottomGap = if (model.isCollapsed) {
							0.dp
						} else {
							((if (isGridMode) 6.dp else 4.dp) - cellSpacing).coerceAtLeast(0.dp)
						}
						val selectedCount = if (isSelecting) model.itemIds.count { it in selectedIds } else 0
						HistorySectionHeader(
							section = model,
							isSelecting = isSelecting,
							selectedCount = selectedCount,
							imageLoader = imageLoader,
							onClick = { actions.onSectionClick(model) },
							onLongClick = { actions.onSectionLongClick(model) },
							modifier = Modifier
								.padding(top = topGap, bottom = bottomGap)
								.animateItem(ItemFadeInSpec, ItemPlacementSpec, ItemFadeOutSpec),
						)
					}

					is MangaListModel -> {
						val (group, groupIndex) = sectionLayout.mangaGroups[index] ?: (listOf(model) to 0)
						val isSelected = isSelecting && model.id in selectedIds
						val mask = if (!isSelected || isGridMode) {
							0
						} else {
							selectionMask(group, groupIndex, if (listMode == ListMode.LIST) resolvedColumns else 1, selectedIds)
						}
						MangaListCell(
							host = host,
							item = model,
							index = groupIndex,
							sectionCount = group.size,
							columns = resolvedColumns,
							gridCoverWidthPx = gridCoverWidthPx,
							isCompactCover = isCompactCover,
							isSelected = isSelected,
							selectionMask = mask,
							isSelecting = isSelecting,
							canDragSelected = false,
							isTitleTapToReadEnabled = isTitleTapToReadEnabled,
							imageLoader = imageLoader,
							actions = actions,
							modifier = Modifier.animateItem(ItemFadeInSpec, ItemPlacementSpec, ItemFadeOutSpec),
						)
					}

					else -> Spacer(Modifier.fillMaxWidth())
				}
			}
		}

		ComposeFastScroller(
			gridState = gridState,
			totalItemsCount = items.size,
			sectionTitleAt = { targetIndex -> findHistorySectionTitle(items, targetIndex, context) },
			topContentPadding = topPad,
			bottomContentPadding = bottomPad,
			endInset = endInset,
			enabled = hasScrollableContent,
			onDragStateChanged = { dragging ->
				if (dragging) {
					actions.onListScrolled(isUserDragging = true)
					actions.onRequestAllItems()
				}
			},
		)
	}
}

private fun historyItemKey(model: ListModel, index: Int): Any = when (model) {
	is MangaListModel -> model.id
	is HistorySection -> "sec:${model.key}"
	is QuickFilter -> "quick_filter"
	is LoadingState -> "state_loading"
	is ErrorState -> "state_error"
	is EmptyState -> "state_empty"
	else -> "other:$index"
}

private fun historyContentType(model: ListModel, listMode: ListMode): String = when (model) {
	is MangaListModel -> listMode.name
	is HistorySection -> "section"
	is QuickFilter -> "quick_filter"
	is LoadingState, is ErrorState, is EmptyState -> "state"
	else -> "other"
}

private fun findHistorySectionTitle(items: List<ListModel>, position: Int, context: Context): String? {
	for (i in position.coerceAtMost(items.lastIndex) downTo 0) {
		(items.getOrNull(i) as? HistorySection)?.let { return it.getTitle(context) }
	}
	return null
}

// region Collapsible Date / Progress Section Header

@Composable
private fun HistorySectionHeader(
	section: HistorySection,
	isSelecting: Boolean,
	selectedCount: Int,
	imageLoader: ImageLoader,
	onClick: () -> Unit,
	onLongClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val config = LocalConfiguration.current
	val colors = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	val selected = selectedCount
	val isAllSelected = section.isFullyLoaded && section.count > 0 && selected >= section.count
	val isCollapsed = section.isCollapsed
	val interactionSource = remember { MutableInteractionSource() }
	val isPressed by interactionSource.collectIsPressedAsState()
	val scaleState = animateFloatAsState(
		targetValue = if (isPressed) 0.97f else 1f,
		animationSpec = SectionBouncySpring,
		label = "pressScale",
	)
	// A folded section becomes a tonal pill, so it still reads as "there's more in here".
	val container by animateColorAsState(
		targetValue = if (isCollapsed) colors.surfaceContainer else Color.Transparent,
		animationSpec = motion.defaultEffectsSpec(),
		label = "container",
	)
	val shape = RoundedCornerShape(24.dp)

	Row(
		modifier = modifier
			.fillMaxWidth()
			.graphicsLayer {
				val scale = scaleState.value
				scaleX = scale
				scaleY = scale
			}
			.clip(shape)
			.background(container)
			.combinedClickable(
				interactionSource = interactionSource,
				indication = ripple(),
				hapticFeedbackEnabled = false,
				onClickLabel = stringResource(
					when {
						isSelecting && isAllSelected -> R.string.deselect_all
						isSelecting -> android.R.string.selectAll
						isCollapsed -> R.string.expand
						else -> R.string.collapse
					},
				),
				onClick = onClick,
				onLongClickLabel = if (isSelecting) null else stringResource(android.R.string.selectAll),
				onLongClick = onLongClick,
			)
			.heightIn(min = 40.dp)
			.padding(start = 10.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Row(
			modifier = Modifier.weight(1f),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(
				text = remember(section.key, config) { section.getTitle(context) },
				style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
				fontWeight = FontWeight.SemiBold,
				color = colors.primary,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier.weight(1f, fill = false),
			)
			Spacer(Modifier.width(8.dp))
			HistoryCountBadge(section, selected)
		}
		AnimatedVisibility(
			visible = isCollapsed && section.previews.isNotEmpty(),
			enter = fadeIn() + expandHorizontally(spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow)) +
				scaleIn(SectionBouncySpring, initialScale = 0.6f),
			exit = fadeOut() + shrinkHorizontally() + scaleOut(targetScale = 0.6f),
		) {
			HistoryCoverStack(section.previews, container, imageLoader)
		}
		Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
			AnimatedContent(
				targetState = isSelecting,
				transitionSpec = {
					(scaleIn(SectionBouncySpring, initialScale = 0.4f) + fadeIn()) togetherWith
						(scaleOut(targetScale = 0.4f) + fadeOut())
				},
				label = "trailing",
			) { selecting ->
				if (selecting) {
					HistorySelectMark(selected = selected, total = section.count, isAll = isAllSelected)
				} else {
					HistoryChevron(isCollapsed)
				}
			}
		}
	}
}

@Composable
private fun HistoryCountBadge(section: HistorySection, selected: Int) {
	val colors = MaterialTheme.colorScheme
	val isActive = selected > 0
	val container by animateColorAsState(if (isActive) colors.primary else colors.secondaryContainer, label = "badge")
	val content by animateColorAsState(if (isActive) colors.onPrimary else colors.onSecondaryContainer, label = "badgeText")
	val total = if (section.isCountExact) section.count.toString() else "${section.count}+"
	val style = MaterialTheme.typography.labelMedium
	// Only the selected number rolls; the total after the slash stays put.
	Row(
		modifier = Modifier
			.clip(CircleShape)
			.background(container)
			.animateContentSize(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium))
			.padding(horizontal = 8.dp, vertical = 2.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		RollingNumber(
			value = selected,
			text = if (selected > 0) selected.toString() else total,
			style = style,
			fontWeight = FontWeight.SemiBold,
			color = content,
		)
		if (selected > 0) {
			Text(
				text = "/$total",
				style = style,
				fontWeight = FontWeight.SemiBold,
				color = content,
				maxLines = 1,
			)
		}
	}
}

/** A few covers from the folded section, overlapping like a small stack. */
@Composable
private fun HistoryCoverStack(previews: List<Manga>, ring: Color, imageLoader: ImageLoader) {
	val context = LocalContext.current
	val sizePx = with(LocalDensity.current) { 28.dp.roundToPx() }
	Row(
		horizontalArrangement = Arrangement.spacedBy((-10).dp),
		modifier = Modifier.padding(end = 6.dp),
	) {
		previews.forEachIndexed { index, manga ->
			AsyncImage(
				model = remember(manga.id, manga.coverUrl) {
					ImageRequest.Builder(context)
						.data(manga.coverUrl)
						.size(sizePx)
						.mangaSourceExtra(manga.source)
						.stableMangaCoverKey(manga, manga.coverUrl)
						.coverCrossfade(context)
						.build()
				},
				imageLoader = imageLoader,
				contentDescription = null,
				contentScale = ContentScale.Crop,
				modifier = Modifier
					.graphicsLayer { translationY = if (index % 2 == 0) 0f else 2.dp.toPx() }
					.size(28.dp)
					.clip(CircleShape)
					.border(2.dp, ring, CircleShape)
					.background(MaterialTheme.colorScheme.surfaceContainerHighest),
			)
		}
	}
}

@Composable
private fun HistoryChevron(isCollapsed: Boolean) {
	val rotation by animateFloatAsState(
		targetValue = if (isCollapsed) 0f else 180f,
		animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessLow),
		label = "chevron",
	)
	Box(
		modifier = Modifier
			.size(28.dp)
			.clip(CircleShape)
			.background(MaterialTheme.colorScheme.surfaceContainerHigh),
		contentAlignment = Alignment.Center,
	) {
		Icon(
			painter = painterResource(R.drawable.ic_expand_more),
			contentDescription = null,
			tint = MaterialTheme.colorScheme.onSurfaceVariant,
			modifier = Modifier
				.size(20.dp)
				.drawWithContent { rotate(rotation) { this@drawWithContent.drawContent() } },
		)
	}
}

@Composable
private fun HistorySelectMark(selected: Int, total: Int, isAll: Boolean) {
	val colors = MaterialTheme.colorScheme
	val sweep by animateFloatAsState(
		targetValue = if (total > 0) selected.coerceAtMost(total) / total.toFloat() else 0f,
		animationSpec = spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow),
		label = "sweep",
	)
	val bloom by animateFloatAsState(
		targetValue = if (isAll) 1f else 0f,
		animationSpec = spring(0.4f, Spring.StiffnessMediumLow),
		label = "bloom",
	)
	val morph = remember { Morph(MaterialShapes.Circle, MaterialShapes.Cookie9Sided) }
	val path = remember { Path() }
	val matrix = remember { Matrix() }
	Box(
		modifier = Modifier
			.size(28.dp)
			.drawBehind {
				val ring = 2.5.dp.toPx()
				val inset = ring / 2f + 2.dp.toPx()
				val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
				val fade = 1f - bloom.coerceIn(0f, 1f)
				if (fade > 0f) {
					drawCircle(
						colors.outlineVariant.copy(alpha = fade),
						radius = arcSize.minDimension / 2f,
						style = Stroke(ring),
					)
					drawArc(
						color = colors.primary.copy(alpha = fade),
						startAngle = -90f,
						sweepAngle = 360f * sweep.coerceIn(0f, 1f),
						useCenter = false,
						topLeft = Offset(inset, inset),
						size = arcSize,
						style = Stroke(ring, cap = StrokeCap.Round),
					)
				}
				if (bloom > 0f) {
					path.rewind()
					morph.toPath(bloom.coerceIn(0f, 1f), path)
					matrix.reset()
					val s = size.minDimension * bloom.coerceAtLeast(0f)
					matrix.scale(s, s)
					path.transform(matrix)
					val offset = (size.minDimension - s) / 2f
					path.translate(Offset(offset, offset))
					rotate(bloom * 40f) { drawPath(path, colors.primary) }
				}
			},
		contentAlignment = Alignment.Center,
	) {
		Icon(
			painter = painterResource(R.drawable.ic_check),
			contentDescription = null,
			tint = colors.onPrimary,
			modifier = Modifier
				.size(16.dp)
				.graphicsLayer {
					scaleX = bloom.coerceAtLeast(0f)
					scaleY = bloom.coerceAtLeast(0f)
					alpha = bloom.coerceIn(0f, 1f)
				},
		)
	}
}

// endregion
