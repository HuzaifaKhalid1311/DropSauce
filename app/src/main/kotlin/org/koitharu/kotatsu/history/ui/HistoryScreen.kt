package org.koitharu.kotatsu.history.ui

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import coil3.ImageLoader
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.compose.rememberCoordinatorBarScrollConnection
import org.koitharu.kotatsu.core.ui.list.PinnedHeader
import org.koitharu.kotatsu.core.ui.list.PinnedSection
import org.koitharu.kotatsu.core.ui.list.clipBelowPinnedHeader
import org.koitharu.kotatsu.core.ui.list.animateSectionFold
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.list.rememberPinnedHeaderState
import org.koitharu.kotatsu.core.ui.list.rememberSectionFold
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.ui.compose.CoverStack
import org.koitharu.kotatsu.list.ui.compose.ExpressiveEmptyState
import org.koitharu.kotatsu.list.ui.compose.ExpressiveErrorState
import org.koitharu.kotatsu.list.ui.compose.ExpressiveQuickFilterRow
import org.koitharu.kotatsu.list.ui.compose.ItemFadeInSpec
import org.koitharu.kotatsu.list.ui.compose.ItemFadeOutSpec
import org.koitharu.kotatsu.list.ui.compose.ItemPlacementSpec
import org.koitharu.kotatsu.list.ui.compose.MangaItemActions
import org.koitharu.kotatsu.list.ui.compose.MangaListCell
import org.koitharu.kotatsu.list.ui.compose.MangaPlaceholder
import org.koitharu.kotatsu.list.ui.compose.MangaWindowEffect
import org.koitharu.kotatsu.list.ui.compose.SectionBouncySpring
import org.koitharu.kotatsu.list.ui.compose.SectionChevron
import org.koitharu.kotatsu.list.ui.compose.SectionLabel
import org.koitharu.kotatsu.list.ui.compose.SectionTopGap
import org.koitharu.kotatsu.list.ui.compose.hasWideEnd
import org.koitharu.kotatsu.list.ui.compose.mangaSpan
import org.koitharu.kotatsu.list.ui.compose.rememberFilterChipHeightPx
import org.koitharu.kotatsu.list.ui.compose.rememberMangaGridLayout
import org.koitharu.kotatsu.list.ui.compose.selectionMask
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ErrorState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.list.ui.model.MangaGridModel
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.list.ui.model.MangaSlot
import org.koitharu.kotatsu.list.ui.model.QuickFilter
import org.koitharu.kotatsu.list.ui.model.layoutModeOf
import org.koitharu.kotatsu.list.ui.model.rowId

@Stable
interface HistoryPageActions : MangaItemActions {
	fun onSectionClick(section: HistorySection)
	fun onSectionLongClick(section: HistorySection)
	fun onFilterOptionClick(option: ListFilterOption)
	fun onClearFiltersClick()
	fun onVisible(first: Int, last: Int)
	fun onListScrolled(isUserDragging: Boolean)
}

private class HistorySectionLayout(
	val mangaGroups: Map<Int, IntRange>,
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
	selectedIds: Set<Long>,
	startInset: Dp,
	endInset: Dp,
	bottomInset: Dp,
	imageLoader: ImageLoader,
	actions: HistoryPageActions,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val barScrollConnection = rememberCoordinatorBarScrollConnection(host)
	val chipHeightPx = rememberFilterChipHeightPx()
	val currentActions by rememberUpdatedState(actions)

	val listMode = remember(items, settingsListMode) { layoutModeOf(items, settingsListMode) }
	val gridSample = remember(items) { items.firstOrNull { it is MangaGridModel } as? MangaGridModel }
	val isSelecting = selectedIds.isNotEmpty()

	var measuredWidthPx by remember { mutableIntStateOf(0) }
	var measuredHeightPx by remember { mutableIntStateOf(0) }
	val grid = rememberMangaGridLayout(
		listMode = listMode,
		sample = gridSample,
		gridScale = gridScale,
		widthPx = measuredWidthPx,
		heightPx = measuredHeightPx,
		startInset = startInset,
		endInset = endInset,
		bottomInset = bottomInset,
	)

	// Keep row positions stable when only part of a date section is in memory.
	val sectionLayout = remember(items) {
		val groups = HashMap<Int, IntRange>()
		val firstSection = items.indexOfFirst { it is HistorySection }
		var i = 0
		while (i < items.size) {
			if (items[i].rowId == null) {
				i++
				continue
			}
			val start = i
			while (i < items.size && items[i].rowId != null) i++
			val range = start until i
			for (j in range) groups[j] = range
		}
		HistorySectionLayout(groups, firstSection)
	}

	val sections = remember(items, grid.cellSpacing) {
		items.mapIndexedNotNull { index, item ->
			if (item !is HistorySection) return@mapIndexedNotNull null
			// Without the grid's own spacing, so the gap is the same in every list mode.
			val targetTopGap = when {
				index == sectionLayout.firstSectionIndex -> 0.dp
				(items.getOrNull(index - 1) as? HistorySection)?.isCollapsed == true -> 4.dp
				else -> SectionTopGap
			}
			PinnedSection(index, topGap = (targetTopGap - grid.cellSpacing).coerceAtLeast(0.dp), isFolded = item.isCollapsed)
		}
	}
	val firstCard = remember(items) {
		items.indexOfFirst { it.rowId != null || (it as? HistorySection)?.isCollapsed == true }.coerceAtLeast(0)
	}
	val pinnedHeader = rememberPinnedHeaderState(gridState, sections, firstCard)
	val fold = rememberSectionFold(gridState, pinnedHeader) { key ->
		items.indexOfFirst { it is HistorySection && it.isCollapsed && it.key == key }
	}
	fun selectedCountOf(section: HistorySection) = if (isSelecting) section.itemIds.count { it in selectedIds } else 0
	val sectionHeader = @Composable { section: HistorySection, index: Int, isPinned: Boolean, headerModifier: Modifier ->
		HistorySectionHeader(
			section = section,
			isPinned = isPinned,
			isTakingOver = isPinned || fold.isLanding(index),
			isSelecting = isSelecting,
			selectedCount = selectedCountOf(section),
			imageLoader = imageLoader,
			onClick = {
				if (isPinned && !isSelecting) {
					fold.start(section.key) { actions.onSectionClick(section) }
				} else {
					actions.onSectionClick(section)
				}
			},
			onLongClick = { actions.onSectionLongClick(section) },
			modifier = headerModifier,
		)
	}

	MangaWindowEffect(gridState, actions::onVisible)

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
		val firstMangaId = items.firstNotNullOfOrNull { it.rowId }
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
		items.any { it.rowId != null || it is HistorySection }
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
			columns = GridCells.Fixed(grid.columns),
			state = gridState,
			contentPadding = PaddingValues(
				start = grid.startPad,
				end = grid.endPad,
				top = grid.topPad,
				bottom = grid.bottomPad,
			),
			horizontalArrangement = Arrangement.spacedBy(grid.cellSpacing),
			verticalArrangement = Arrangement.spacedBy(grid.cellSpacing),
			modifier = Modifier
				.fillMaxSize()
				.clipBelowPinnedHeader(
					state = pinnedHeader,
					radius = grid.topCorner,
					startInset = grid.startPad,
					endInset = grid.endPad,
					steadyEnd = if (isSelecting) 0.dp else HeaderTrailingSize + HeaderEndPadding,
				)
				.animateSectionFold(fold),
		) {
			items(
				count = items.size,
				key = { index -> historyItemKey(items[index], index) },
				span = { index ->
					val group = sectionLayout.mangaGroups[index]
					if (group != null) {
						mangaSpan(index - group.first, group.last - group.first + 1, grid)
					} else {
						GridItemSpan(maxLineSpan)
					}
				},
				contentType = { index -> historyContentType(items[index], listMode) },
			) { index ->
				when (val model = items[index]) {
					is MangaSlot -> MangaPlaceholder(listMode, gridSample, grid.isCompactCover)

					is LoadingState -> Box(
						modifier = Modifier
							.fillMaxWidth()
							.defaultMinSize(minHeight = grid.stateMinHeight),
						contentAlignment = Alignment.Center,
					) {
						LoadingIndicator()
					}

					is ErrorState -> ExpressiveErrorState(
						state = model,
						modifier = Modifier
							.fillMaxWidth()
							.defaultMinSize(minHeight = grid.stateMinHeight),
					)

					is EmptyState -> ExpressiveEmptyState(
						state = model,
						onActionClick = actions::onClearFiltersClick,
						modifier = Modifier
							.fillMaxWidth()
							.defaultMinSize(minHeight = grid.stateMinHeight),
					)

					is QuickFilter -> ExpressiveQuickFilterRow(
						chips = model.items,
						imageLoader = imageLoader,
						onFilterOptionClick = actions::onFilterOptionClick,
						startPadding = grid.chipStartPad,
						endPadding = grid.chipEndPad,
						topPadding = grid.chipTopPad,
						bottomPadding = grid.chipBottomPad,
						chipHeightPx = chipHeightPx,
						modifier = grid.bleedToEdges
							.animateItem(ItemFadeInSpec, ItemPlacementSpec, ItemFadeOutSpec),
					)

					is HistorySection -> sectionHeader(
						model,
						index,
						false,
						Modifier
							.padding(top = sections.firstOrNull { it.index == index }?.topGap ?: 0.dp)
							.animateItem(ItemFadeInSpec, ItemPlacementSpec, ItemFadeOutSpec),
					)

					is MangaListModel -> {
						val group = sectionLayout.mangaGroups.getValue(index)
						val groupIndex = index - group.first
						val groupSize = group.last - group.first + 1
						val isSelected = isSelecting && model.id in selectedIds
						val mask = if (!isSelected || grid.isGrid) {
							0
						} else {
							selectionMask(groupSize, groupIndex, grid.joinedColumns, selectedIds, hasWideEnd(groupSize, grid.joinedColumns)) {
								checkNotNull(items[group.first + it].rowId)
							}
						}
						MangaListCell(
							host = host,
							item = model,
							index = groupIndex,
							sectionCount = groupSize,
							columns = grid.columns,
							gridCoverWidthPx = grid.coverWidthPx,
							isCompactCover = grid.isCompactCover,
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

		PinnedHeader(
			state = pinnedHeader,
			modifier = Modifier.padding(start = grid.startPad, end = grid.endPad),
			trailing = { index ->
				(items.getOrNull(index) as? HistorySection)?.let {
					HistoryHeaderTrailing(
						section = it,
						isCollapsed = false,
						isSelecting = isSelecting,
						selectedCount = selectedCountOf(it),
						// The arrow scrolls away with the list, only the selection mark stays
						modifier = Modifier
							.padding(end = HeaderEndPadding)
							.offset { IntOffset(0, if (isSelecting) 0 else pinnedHeader.ownHeaderShift(index)) },
					)
				}
			},
		) { index ->
			(items.getOrNull(index) as? HistorySection)?.let { sectionHeader(it, index, true, Modifier) }
		}

		ComposeFastScroller(
			gridState = gridState,
			totalItemsCount = items.size,
			sectionTitleAt = { targetIndex -> findHistorySectionTitle(items, targetIndex, context) },
			pinnedHeader = pinnedHeader,
			endInset = endInset,
			enabled = hasScrollableContent,
			onDragStateChanged = { dragging ->
				if (dragging) {
					actions.onListScrolled(isUserDragging = true)
				}
			},
		)
	}
}

private fun historyItemKey(model: ListModel, index: Int): Any = when (model) {
	is MangaListModel -> model.id
	is MangaSlot -> model.id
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
	isPinned: Boolean,
	isTakingOver: Boolean,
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
	val isAllSelected = section.isAllSelected(selectedCount)
	// One that takes over from the pinned header starts out open like it, and then folds in sight.
	var isCollapsed by remember { mutableStateOf(section.isCollapsed && !isTakingOver) }
	LaunchedEffect(section.isCollapsed) { isCollapsed = section.isCollapsed && !isPinned }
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
			.padding(end = HeaderEndPadding),
		verticalAlignment = Alignment.CenterVertically,
	) {
		SectionLabel(
			title = remember(section.key, config) { section.getTitle(context) },
			color = colors.primary,
			modifier = Modifier.weight(1f),
		)
		AnimatedVisibility(
			visible = isCollapsed && section.previews.isNotEmpty(),
			enter = fadeIn() + expandHorizontally(spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow)) +
				scaleIn(SectionBouncySpring, initialScale = 0.6f),
			exit = fadeOut() + shrinkHorizontally() + scaleOut(targetScale = 0.6f),
		) {
			CoverStack(section.previews, { it }, { it.coverUrl }, container, imageLoader)
		}
		if (isPinned) {
			Spacer(Modifier.size(HeaderTrailingSize))
		} else {
			HistoryHeaderTrailing(section, isCollapsed, isSelecting, selectedCount)
		}
	}
}

private val HeaderTrailingSize = 34.dp
private val HeaderEndPadding = 6.dp

private fun HistorySection.isAllSelected(selected: Int) = isFullyLoaded && count > 0 && selected >= count

/** The arrow at the end of a header, or how much of the section is selected. */
@Composable
private fun HistoryHeaderTrailing(
	section: HistorySection,
	isCollapsed: Boolean,
	isSelecting: Boolean,
	selectedCount: Int,
	modifier: Modifier = Modifier,
) {
	Box(modifier.size(HeaderTrailingSize), contentAlignment = Alignment.Center) {
		AnimatedContent(
			targetState = isSelecting,
			transitionSpec = {
				(scaleIn(SectionBouncySpring, initialScale = 0.4f) + fadeIn()) togetherWith
					(scaleOut(targetScale = 0.4f) + fadeOut())
			},
			label = "trailing",
		) { selecting ->
			if (selecting) {
				SectionSelectMark(selected = selectedCount, total = section.count, isAll = section.isAllSelected(selectedCount))
			} else {
				SectionChevron(isCollapsed, size = 24.dp, iconSize = 18.dp)
			}
		}
	}
}

@Composable
internal fun SectionSelectMark(selected: Int, total: Int, isAll: Boolean) {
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
