package org.koitharu.kotatsu.favourites.ui.list

import android.content.Context
import android.graphics.Rect as AndroidRect
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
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
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.compose.rememberCoordinatorBarScrollConnection
import org.koitharu.kotatsu.core.ui.list.PinnedHeader
import org.koitharu.kotatsu.core.ui.list.PinnedSection
import org.koitharu.kotatsu.core.ui.list.clipBelowPinnedHeader
import org.koitharu.kotatsu.core.ui.list.animateSectionFold
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.rememberPinnedHeaderState
import org.koitharu.kotatsu.core.ui.list.rememberSectionFold
import org.koitharu.kotatsu.core.ui.widgets.ChipsView
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.coverCrossfade
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.core.util.ext.stableMangaCoverKey
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.list.ui.GridColumns
import org.koitharu.kotatsu.list.ui.compose.ExpressiveEmptyState
import org.koitharu.kotatsu.list.ui.compose.ExpressiveErrorState
import org.koitharu.kotatsu.list.ui.compose.ExpressiveQuickFilterRow
import org.koitharu.kotatsu.list.ui.compose.ExpressiveTipCard
import org.koitharu.kotatsu.list.ui.compose.MangaCardJoinedGap
import org.koitharu.kotatsu.list.ui.compose.MangaItemActions
import org.koitharu.kotatsu.list.ui.compose.MangaListCell
import org.koitharu.kotatsu.list.ui.compose.MangaListFooter
import org.koitharu.kotatsu.list.ui.compose.MangaPlaceholder
import org.koitharu.kotatsu.list.ui.compose.MangaSectionLabel
import org.koitharu.kotatsu.list.ui.compose.MangaWindowEffect
import org.koitharu.kotatsu.favourites.data.FavouriteIndexRow
import org.koitharu.kotatsu.list.ui.compose.rememberFilterChipHeightPx
import org.koitharu.kotatsu.list.ui.compose.selectionMask
import org.koitharu.kotatsu.list.ui.model.CategoryFilter
import org.koitharu.kotatsu.list.ui.model.ExtensionFilter
import org.koitharu.kotatsu.list.ui.model.ListHeader
import org.koitharu.kotatsu.list.ui.model.MangaGridModel
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.list.ui.model.layoutModeOf

@Stable
interface FavouritesPageActions : MangaItemActions {
	fun onFilterOptionClick(option: ListFilterOption)
	fun onExtensionFilterClick(filter: ExtensionFilter, anchorBounds: AndroidRect) = Unit
	fun onCategoryFilterClick(filter: CategoryFilter, anchorBounds: AndroidRect) = Unit
	fun onClearFiltersClick()
	fun onTogglePinnedCollapsed() = Unit
	fun onVisible(first: Int, last: Int) = Unit
	fun onRetryClick() = Unit
	fun onSecondaryErrorClick() = Unit
	fun onFooterButtonClick() = Unit
	fun onOtherChipClick(chip: ChipsView.ChipModel) = Unit
	fun onOtherChipLongClick(chip: ChipsView.ChipModel) = Unit
	fun onTipPrimaryClick() = Unit
	fun onTipSecondaryClick() = Unit
}

private const val COMPACT_SPAN_COUNT = 2

private val ItemPlacementSpec = spring<androidx.compose.ui.unit.IntOffset>(
	dampingRatio = Spring.DampingRatioNoBouncy,
	stiffness = 620f,
	visibilityThreshold = androidx.compose.ui.unit.IntOffset.VisibilityThreshold,
)
private val ItemFadeInSpec = spring<Float>(stiffness = Spring.StiffnessMedium)
private val ItemFadeOutSpec = tween<Float>(durationMillis = 120)

/**
 * Shared M3 Expressive Compose Favourites list/grid surface used inside each category page of
 * [org.koitharu.kotatsu.favourites.ui.container.FavouritesContainerFragment], standalone in
 * [FavouritesListFragment] and in every [org.koitharu.kotatsu.list.ui.MangaListFragment].
 */
@Composable
fun FavouritesPageContent(
	host: MovingContainerComposeHost,
	gridState: LazyGridState,
	state: FavouritesPageState,
	settingsListMode: ListMode,
	sortOrder: ListSortOrder?,
	gridScale: Float,
	isTitleTapToReadEnabled: Boolean,
	selectedIds: Set<Long>,
	canDragSelected: Boolean,
	startInset: Dp,
	endInset: Dp,
	bottomInset: Dp,
	imageLoader: ImageLoader,
	actions: FavouritesPageActions,
	modifier: Modifier = Modifier,
	barScrollConnection: NestedScrollConnection = rememberCoordinatorBarScrollConnection(host),
	hostWidthPx: Int = 0,
	hostHeightPx: Int = 0,
	chipHeightPx: Int = rememberFilterChipHeightPx(),
) {
	val context = LocalContext.current
	val density = LocalDensity.current

	val listSpacingNormal = dimensionResource(R.dimen.list_spacing_normal)
	val gridSpacingOuter = dimensionResource(R.dimen.grid_spacing_outer)
	val gridSpacingOuterLarge = dimensionResource(R.dimen.grid_spacing_outer_large)
	val coverCornerLarge = dimensionResource(R.dimen.cover_corner_large)
	val cornerLarge = dimensionResource(R.dimen.corner_large)
	val smallGridWidthPx = with(density) { dimensionResource(R.dimen.small_grid_width).toPx() }

	val startPad = startInset + listSpacingNormal
	val endPad = endInset + ListMarginEnd
	val topPad = listSpacingNormal
	val bottomPad = bottomInset + listSpacingNormal

	val listMode = remember(state.pinnedItems, state.items, settingsListMode) {
		layoutModeOf(state.pinnedItems.ifEmpty { state.items }, settingsListMode)
	}
	val isGridMode = listMode == ListMode.GRID || listMode == ListMode.COVER_ONLY
	val preferredGridWidthPx = with(density) { dimensionResource(R.dimen.preferred_grid_width).toPx() }
	val gridSpacingPx = with(density) { dimensionResource(R.dimen.grid_spacing).toPx() }

	val gridSample = (state.pinnedItems.firstOrNull() ?: state.items.firstOrNull()) as? MangaGridModel
	val isIncreasedSpacing = gridSample?.isGridSpacingIncreased == true
	val coverOuterPad = if (isGridMode) {
		if (isIncreasedSpacing) gridSpacingOuterLarge else gridSpacingOuter
	} else {
		0.dp
	}
	val cellSpacing = if (isGridMode) coverOuterPad * 2 else MangaCardJoinedGap
	val horizontalGridPad = if (isGridMode) startPad + coverOuterPad else startPad
	val endGridPad = if (isGridMode) endPad + coverOuterPad else endPad

	val isSelecting = selectedIds.isNotEmpty()

	var measuredWidthPx by remember { mutableIntStateOf(0) }
	var measuredHeightPx by remember { mutableIntStateOf(0) }
	val viewportWidthPx = when {
		hostWidthPx > 0 -> hostWidthPx
		measuredWidthPx > 0 -> measuredWidthPx
		else -> context.resources.displayMetrics.widthPixels
	}
	val viewportHeightPx = if (hostHeightPx > 0) hostHeightPx else measuredHeightPx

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

	// Compute the exact grid cover pixel width once on frame 1 (no SubcomposeLayout or double decode).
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
	// Compact sizing depends on actual cover width, not column count,
	// so 5–6 column tablets with wide covers keep full-sized badges and typography.
	val isCompactCover = gridCoverWidthPx < smallGridWidthPx

	val stateMinHeight = if (viewportHeightPx > 0) {
		with(density) { (viewportHeightPx * 0.68f).toDp() }
	} else {
		320.dp
	}

	// Build a lightweight index map for fast-scroll section bubbles and pagination count.
	val prefixSlotCount = listOfNotNull(state.tip, state.quickFilter).size
	val loaded = remember(state.pinnedItems, state.items) { state.allMangaModels().associateBy { it.id } }
	val hasPinned = state.pins.isNotEmpty()
	val hasRegular = state.regular.isNotEmpty()
	val visiblePinnedCount = if (hasPinned && !state.isPinnedCollapsed) state.pins.size else 0
	val pinnedHeaderIndex = if (hasPinned) prefixSlotCount else -1
	val pinnedStartIndex = if (hasPinned) pinnedHeaderIndex + 1 else -1
	val regularStartIndex = when {
		hasPinned && hasRegular -> pinnedStartIndex + visiblePinnedCount + 1 // +1 for section spacer
		hasRegular -> prefixSlotCount
		else -> -1
	}
	val totalGridItems = when {
		state.isLoading || state.error != null || state.emptyState != null -> prefixSlotCount + 1
		else -> prefixSlotCount +
			(if (hasPinned) 1 + visiblePinnedCount else 0) +
			(if (hasPinned && hasRegular) 1 else 0) +
			state.headers.size +
			state.regular.size +
			(if (state.footer != null) 1 else 0)
	}
	// Each titled group is a joined block of its own; a list without titles is one block.
	val sectionStarts = remember(state.headers) { (state.headers.keys + 0).sorted() }

	val headersByIndex = remember(regularStartIndex, state.headers) {
		state.headers.entries.sortedBy { it.key }
			.mapIndexed { i, (start, header) -> regularStartIndex + start + i to header }
			.toMap()
	}
	val sections = remember(pinnedHeaderIndex, regularStartIndex, headersByIndex) {
		buildList {
			if (pinnedHeaderIndex >= 0) add(PinnedSection(pinnedHeaderIndex))
			// "Pinned" ends with its titles; the rest of the list has no name of its own.
			if (pinnedHeaderIndex >= 0 && regularStartIndex >= 0) add(PinnedSection(regularStartIndex - 1, hasHeader = false))
			headersByIndex.keys.mapTo(this) { PinnedSection(it) }
		}
	}
	val firstCard = when {
		hasPinned -> if (state.isPinnedCollapsed) pinnedHeaderIndex else pinnedStartIndex
		hasRegular && 0 in state.headers -> regularStartIndex + 1
		else -> prefixSlotCount
	}
	val stickyHeader = rememberPinnedHeaderState(gridState, sections, firstCard)
	val fold = rememberSectionFold(gridState, stickyHeader) { if (state.isPinnedCollapsed) pinnedHeaderIndex else -1 }
	val pinnedSectionHeader = @Composable { headerModifier: Modifier, onClick: () -> Unit ->
		PinnedSectionHeader(
			isCollapsed = state.isPinnedCollapsed,
			previews = remember(state.pinnedItems) { state.pinnedItems.take(4) },
			imageLoader = imageLoader,
			onClick = onClick,
			modifier = headerModifier.padding(bottom = if (state.isPinnedCollapsed) 0.dp else 2.dp),
		)
	}

	MangaWindowEffect(gridState, actions::onVisible)

	// The grid holds on to its first title, so chips or a tip arriving above it would stay out of sight.
	val shownPrefixSlots = remember { intArrayOf(prefixSlotCount) }
	SideEffect {
		if (prefixSlotCount > shownPrefixSlots[0] &&
			gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0
		) {
			gridState.requestScrollToItem(0)
		}
		shownPrefixSlots[0] = prefixSlotCount
	}

	Box(
		modifier = modifier
			.fillMaxSize()
			.then(
				if (hostWidthPx <= 0 || hostHeightPx <= 0) {
					Modifier.onSizeChanged {
						measuredWidthPx = it.width
						measuredHeightPx = it.height
					}
				} else {
					Modifier
				},
			)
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
				.clipBelowPinnedHeader(
					state = stickyHeader,
					radius = if (isGridMode) coverCornerLarge else cornerLarge,
					startInset = horizontalGridPad,
					endInset = endGridPad,
				)
				.animateSectionFold(fold),
		) {
			state.tip?.let { tip ->
				item(key = "tip", span = { GridItemSpan(maxLineSpan) }, contentType = "tip") {
					ExpressiveTipCard(
						tip = tip,
						onDismiss = {},
						onPrimaryClick = actions::onTipPrimaryClick,
						onSecondaryClick = actions::onTipSecondaryClick,
						modifier = Modifier
							.padding(bottom = 6.dp)
							.animateItem(ItemFadeInSpec, ItemPlacementSpec, ItemFadeOutSpec),
					)
				}
			}

			state.quickFilter?.let { filter ->
				item(key = "quick_filter", span = { GridItemSpan(maxLineSpan) }, contentType = "quick_filter") {
					// Stay clear of the list's rounded top corners on both grid (16dp) and list (24dp) modes.
					val chipStartPad = if (isGridMode) horizontalGridPad else horizontalGridPad + 4.dp
					val chipEndPad = if (isGridMode) endGridPad else endGridPad + 4.dp
					val bleedStartPx = with(density) { horizontalGridPad.roundToPx() }
					val bleedEndPx = with(density) { endGridPad.roundToPx() }
					ExpressiveQuickFilterRow(
						chips = filter.items,
						imageLoader = imageLoader,
						onFilterOptionClick = actions::onFilterOptionClick,
						onExtensionFilterClick = actions::onExtensionFilterClick,
						onCategoryFilterClick = actions::onCategoryFilterClick,
						onOtherChipClick = { chip, _ -> actions.onOtherChipClick(chip) },
						onOtherChipLongClick = actions::onOtherChipLongClick,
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
			}

			// Below the chips, so a filter can still be changed while its results load or fail.
			if (state.isLoading) {
				item(key = "state_loading", span = { GridItemSpan(maxLineSpan) }, contentType = "state") {
					Box(
						modifier = Modifier
							.fillMaxWidth()
							.defaultMinSize(minHeight = stateMinHeight),
						contentAlignment = Alignment.Center,
					) {
						LoadingIndicator()
					}
				}
				return@LazyVerticalGrid
			}

			val errorState = state.error
			if (errorState != null) {
				item(key = "state_error", span = { GridItemSpan(maxLineSpan) }, contentType = "state") {
					ExpressiveErrorState(
						state = errorState,
						onRetryClick = actions::onRetryClick,
						onSecondaryClick = actions::onSecondaryErrorClick,
						modifier = Modifier
							.fillMaxWidth()
							.defaultMinSize(minHeight = stateMinHeight),
					)
				}
				return@LazyVerticalGrid
			}

			val emptyState = state.emptyState
			if (emptyState != null) {
				item(key = "state_empty", span = { GridItemSpan(maxLineSpan) }, contentType = "state") {
					ExpressiveEmptyState(
						state = emptyState,
						onActionClick = actions::onClearFiltersClick,
						modifier = Modifier
							.fillMaxWidth()
							.defaultMinSize(minHeight = stateMinHeight),
					)
				}
				return@LazyVerticalGrid
			}

			if (hasPinned) {
				item(key = "pinned_header", span = { GridItemSpan(maxLineSpan) }, contentType = "pinned_header") {
					pinnedSectionHeader(
						Modifier.animateItem(ItemFadeInSpec, ItemPlacementSpec, ItemFadeOutSpec),
						actions::onTogglePinnedCollapsed,
					)
				}

				if (!state.isPinnedCollapsed) {
					items(
						count = state.pins.size,
						// Shared Long ID key across pinned & regular sections so pin/unpin glides smoothly.
						key = { i -> state.pins[i].id },
						contentType = { listMode.name },
					) { index ->
						val item = loaded[state.pins[index].id]
						if (item == null) {
							MangaPlaceholder(listMode, gridSample, isCompactCover)
							return@items
						}
						val isSelected = isSelecting && item.id in selectedIds
						val mask = if (!isSelected || isGridMode) {
							0
						} else {
							selectionMask(state.pins.size, index, if (listMode == ListMode.LIST) resolvedColumns else 1, selectedIds) { state.pins[it].id }
						}
						MangaListCell(
							host = host,
							item = item,
							index = index,
							sectionCount = state.pins.size,
							columns = resolvedColumns,
							gridCoverWidthPx = gridCoverWidthPx,
							isCompactCover = isCompactCover,
							isSelected = isSelected,
							selectionMask = mask,
							isSelecting = isSelecting,
							canDragSelected = canDragSelected,
							isTitleTapToReadEnabled = isTitleTapToReadEnabled,
							imageLoader = imageLoader,
							actions = actions,
							modifier = Modifier.animateItem(ItemFadeInSpec, ItemPlacementSpec, ItemFadeOutSpec),
						)
					}
				}

				if (hasRegular) {
					// Generous separation between Pinned and regular items (compensated for grid vertical spacing).
					val targetGap = when {
						state.isPinnedCollapsed -> 12.dp
						!isGridMode -> 24.dp
						isIncreasedSpacing -> 32.dp
						else -> 28.dp
					}
					val spacerHeight = (targetGap - cellSpacing * 2).coerceAtLeast(4.dp)
					item(key = "pinned_gap", span = { GridItemSpan(maxLineSpan) }, contentType = "section_gap") {
						Spacer(
							modifier = Modifier
								.animateItem(ItemFadeInSpec, ItemPlacementSpec, ItemFadeOutSpec)
								.fillMaxWidth()
								.height(spacerHeight),
						)
					}
				}
			}

			if (hasRegular) sectionStarts.forEachIndexed { section, start ->
				val count = (sectionStarts.getOrNull(section + 1) ?: state.regular.size) - start
				val header = state.headers[start]
				if (header != null) {
					item(key = "header_$section", span = { GridItemSpan(maxLineSpan) }, contentType = "header") {
						MangaSectionLabel(
							text = header.getText(context)?.toString().orEmpty(),
							modifier = Modifier.animateItem(ItemFadeInSpec, ItemPlacementSpec, ItemFadeOutSpec),
						)
					}
				}
				items(
					count = count,
					// The same title can be in several groups, e.g. history and a favourite category.
					key = { i -> state.regular[start + i].id.let { if (header == null) it else "$section:$it" } },
					contentType = { listMode.name },
				) { index ->
					val item = loaded[state.regular[start + index].id]
					if (item == null) {
						MangaPlaceholder(listMode, gridSample, isCompactCover)
						return@items
					}
					val isSelected = isSelecting && item.id in selectedIds
					val mask = if (!isSelected || isGridMode) {
						0
					} else {
						selectionMask(count, index, if (listMode == ListMode.LIST) resolvedColumns else 1, selectedIds) { state.regular[start + it].id }
					}
					MangaListCell(
						host = host,
						item = item,
						index = index,
						sectionCount = count,
						columns = resolvedColumns,
						gridCoverWidthPx = gridCoverWidthPx,
						isCompactCover = isCompactCover,
						isSelected = isSelected,
						selectionMask = mask,
						isSelecting = isSelecting,
						canDragSelected = canDragSelected,
						isTitleTapToReadEnabled = isTitleTapToReadEnabled,
						imageLoader = imageLoader,
						actions = actions,
						modifier = Modifier.animateItem(ItemFadeInSpec, ItemPlacementSpec, ItemFadeOutSpec),
					)
				}
			}

			state.footer?.let { footer ->
				item(key = "footer", span = { GridItemSpan(maxLineSpan) }, contentType = "footer") {
					MangaListFooter(
						footer = footer,
						onRetryClick = actions::onRetryClick,
						onButtonClick = actions::onFooterButtonClick,
					)
				}
			}
		}

		PinnedHeader(stickyHeader, Modifier.padding(start = horizontalGridPad, end = endGridPad)) { index ->
			if (index == pinnedHeaderIndex) {
				pinnedSectionHeader(Modifier) {
					if (state.isPinnedCollapsed) {
						gridState.requestScrollToItem(index, stickyHeader.scrollOffsetFor(index))
						actions.onTogglePinnedCollapsed()
					} else {
						fold.start(Unit, actions::onTogglePinnedCollapsed)
					}
				}
			} else {
				headersByIndex[index]?.let { MangaSectionLabel(it.getText(context)?.toString().orEmpty()) }
			}
		}

		val pinnedLabel = stringResource(R.string.pinned)
		ComposeFastScroller(
			gridState = gridState,
			totalItemsCount = totalGridItems,
			sectionTitleAt = { targetIndex ->
				resolveFastScrollLabel(
					context = context,
					targetIndex = targetIndex,
					headers = headersByIndex,
					hasMore = state.footer != null,
					pinnedHeaderIndex = pinnedHeaderIndex,
					pinnedStartIndex = pinnedStartIndex,
					pinnedCount = visiblePinnedCount,
					regularStartIndex = regularStartIndex,
					regularItems = state.regular,
					sortOrder = sortOrder,
					pinnedLabel = pinnedLabel,
				)
			},
			pinnedHeader = stickyHeader,
			endInset = endInset,
			enabled = state.hasManga,
		)
	}
}

private fun resolveFastScrollLabel(
	context: Context,
	targetIndex: Int,
	headers: Map<Int, ListHeader>,
	hasMore: Boolean,
	pinnedHeaderIndex: Int,
	pinnedStartIndex: Int,
	pinnedCount: Int,
	regularStartIndex: Int,
	regularItems: List<FavouriteIndexRow>,
	sortOrder: ListSortOrder?,
	pinnedLabel: String,
): String? {
	if (pinnedHeaderIndex >= 0 && targetIndex < pinnedStartIndex + pinnedCount) {
		return pinnedLabel
	}
	if (regularStartIndex < 0 || regularItems.isEmpty()) return null
	val header = headers.entries.lastOrNull { it.key <= targetIndex }?.value
	if (header != null) return header.getText(context)?.toString()
	val idx = (targetIndex - regularStartIndex).coerceIn(0, regularItems.lastIndex)
	if (sortOrder?.type == ListSortOrder.Type.ALPHABETICAL) {
		val firstChar = regularItems[idx].initial?.firstOrNull() ?: return null
		return if (firstChar.isLetter()) firstChar.uppercaseChar().toString() else "#"
	}
	// Other orders have nothing short to go by, so it's how far down the list this is.
	return if (hasMore) "${idx + 1}" else "${idx + 1} / ${regularItems.size}"
}

// region Collapsible Pinned Header (matching HistorySectionHeader)

private val PinnedBouncySpring = spring<Float>(
	dampingRatio = Spring.DampingRatioMediumBouncy,
	stiffness = Spring.StiffnessMediumLow,
)

@Composable
private fun PinnedSectionHeader(
	isCollapsed: Boolean,
	previews: List<MangaListModel>,
	imageLoader: ImageLoader,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	val haptic = rememberHapticEffect()
	val interactionSource = remember { MutableInteractionSource() }
	val isPressed by interactionSource.collectIsPressedAsState()
	val scaleState = animateFloatAsState(
		targetValue = if (isPressed) 0.97f else 1f,
		animationSpec = PinnedBouncySpring,
		label = "pinnedPressScale",
	)
	// Folded Pinned morphs into a tonal pill with overlapping circular cover previews, matching History.
	val container by animateColorAsState(
		targetValue = if (isCollapsed) colors.surfaceContainer else Color.Transparent,
		animationSpec = motion.defaultEffectsSpec(),
		label = "pinnedContainer",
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
			.clickable(
				interactionSource = interactionSource,
				indication = ripple(),
				onClickLabel = stringResource(if (isCollapsed) R.string.expand else R.string.collapse),
				onClick = {
					haptic(HapticEffect.LIGHT_CLICK)
					onClick()
				},
			)
			.heightIn(min = 40.dp)
			.padding(start = 10.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Row(
			modifier = Modifier.weight(1f),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(6.dp),
		) {
			Icon(
				painter = painterResource(R.drawable.ic_pin_small),
				contentDescription = null,
				tint = colors.primary,
				modifier = Modifier.size(15.dp),
			)
			Text(
				text = stringResource(R.string.pinned),
				style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
				fontWeight = FontWeight.SemiBold,
				color = colors.primary,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
		}

		AnimatedVisibility(
			visible = isCollapsed && previews.isNotEmpty(),
			enter = fadeIn() +
				expandHorizontally(spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow)) +
				scaleIn(PinnedBouncySpring, initialScale = 0.6f),
			exit = fadeOut() + shrinkHorizontally() + scaleOut(targetScale = 0.6f),
		) {
			PinnedCoverStack(previews = previews, ringColor = container, imageLoader = imageLoader)
		}

		Box(modifier = Modifier.size(34.dp), contentAlignment = Alignment.Center) {
			PinnedChevron(isCollapsed = isCollapsed)
		}
	}
}

@Composable
private fun PinnedCoverStack(
	previews: List<MangaListModel>,
	ringColor: Color,
	imageLoader: ImageLoader,
) {
	val context = LocalContext.current
	val sizePx = with(LocalDensity.current) { 28.dp.roundToPx() }
	Row(
		horizontalArrangement = Arrangement.spacedBy((-10).dp),
		modifier = Modifier.padding(end = 6.dp),
	) {
		previews.forEachIndexed { index, item ->
			AsyncImage(
				model = remember(item.manga.id, item.coverUrl) {
					ImageRequest.Builder(context)
						.data(item.coverUrl)
						.size(sizePx)
						.mangaSourceExtra(item.manga.source)
						.stableMangaCoverKey(item.manga, item.coverUrl)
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
					.border(2.dp, ringColor, CircleShape)
					.background(MaterialTheme.colorScheme.surfaceContainerHighest),
			)
		}
	}
}

@Composable
private fun PinnedChevron(isCollapsed: Boolean) {
	val rotation by animateFloatAsState(
		targetValue = if (isCollapsed) 0f else 180f,
		animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessLow),
		label = "pinnedChevron",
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

// endregion
