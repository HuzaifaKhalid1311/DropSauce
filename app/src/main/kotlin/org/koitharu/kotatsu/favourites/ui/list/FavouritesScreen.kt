package org.koitharu.kotatsu.favourites.ui.list

import android.graphics.Rect as AndroidRect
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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import org.koitharu.kotatsu.core.ui.compose.RollingNumber
import org.koitharu.kotatsu.core.ui.compose.rememberCoordinatorBarScrollConnection
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.util.RoundedTopShape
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
import org.koitharu.kotatsu.list.ui.compose.MangaCardJoinedGap
import org.koitharu.kotatsu.list.ui.compose.MangaItemActions
import org.koitharu.kotatsu.list.ui.compose.MangaListCell
import org.koitharu.kotatsu.list.ui.compose.rememberFilterChipHeightPx
import org.koitharu.kotatsu.list.ui.compose.selectionMask
import org.koitharu.kotatsu.list.ui.model.ExtensionFilter
import org.koitharu.kotatsu.list.ui.model.MangaGridModel
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.list.ui.model.layoutModeOf

@Stable
interface FavouritesPageActions : MangaItemActions {
	fun onFilterOptionClick(option: ListFilterOption)
	fun onExtensionFilterClick(filter: ExtensionFilter, anchorBounds: AndroidRect)
	fun onClearFiltersClick()
	fun onTogglePinnedCollapsed()
	fun onRequestMoreItems()
	fun onRequestAllItems()
}

private const val COMPACT_SPAN_COUNT = 2
private const val PAGINATION_PREFETCH_ITEMS = 10

private val ItemPlacementSpec = spring<androidx.compose.ui.unit.IntOffset>(
	dampingRatio = Spring.DampingRatioNoBouncy,
	stiffness = 900f,
)
private val ItemFadeInSpec = spring<Float>(stiffness = Spring.StiffnessMedium)
private val ItemFadeOutSpec = tween<Float>(durationMillis = 80)

/**
 * Shared M3 Expressive Compose Favourites list/grid surface used inside each category page of
 * [org.koitharu.kotatsu.favourites.ui.container.FavouritesContainerFragment] and standalone in
 * [FavouritesListFragment].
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

	val listMode = remember(state.pinnedItems, state.items, settingsListMode) {
		layoutModeOf(state.pinnedItems.ifEmpty { state.items }, settingsListMode)
	}
	val isGridMode = listMode == ListMode.GRID || listMode == ListMode.COVER_ONLY
	val preferredGridWidthPx = with(density) { dimensionResource(R.dimen.preferred_grid_width).toPx() }
	val gridSpacingPx = with(density) { dimensionResource(R.dimen.grid_spacing).toPx() }

	val isIncreasedSpacing = remember(state.pinnedItems, state.items) {
		val sample = (state.pinnedItems.firstOrNull() ?: state.items.firstOrNull()) as? MangaGridModel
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
	// Match DynamicItemSizeResolver: compact sizing depends on actual cover width, not column count,
	// so 5–6 column tablets with wide covers keep full-sized badges and typography.
	val isCompactCover = gridCoverWidthPx < smallGridWidthPx

	val stateMinHeight = if (viewportHeightPx > 0) {
		with(density) { (viewportHeightPx * 0.68f).toDp() }
	} else {
		320.dp
	}

	// Build a lightweight index map for fast-scroll section bubbles and pagination count.
	val prefixSlotCount = if (state.quickFilter != null) 1 else 0
	val hasPinned = state.pinnedItems.isNotEmpty()
	val hasRegular = state.items.isNotEmpty()
	val visiblePinnedCount = if (hasPinned && !state.isPinnedCollapsed) state.pinnedItems.size else 0
	val pinnedHeaderIndex = if (hasPinned) prefixSlotCount else -1
	val pinnedStartIndex = if (hasPinned) pinnedHeaderIndex + 1 else -1
	val regularStartIndex = when {
		hasPinned && hasRegular -> pinnedStartIndex + visiblePinnedCount + 1 // +1 for section spacer
		hasRegular -> prefixSlotCount
		else -> -1
	}
	val totalGridItems = when {
		state.isLoading || state.error != null -> 1
		state.emptyState != null -> prefixSlotCount + 1
		else -> prefixSlotCount +
			(if (hasPinned) 1 + visiblePinnedCount else 0) +
			(if (hasPinned && hasRegular) 1 else 0) +
			state.items.size
	}

	// Load the next chunk smoothly as the user scrolls near the bottom (or when collapsed pinned items leave room).
	val shouldLoadMore by remember(gridState, state.canLoadMore, state.hasManga, totalGridItems) {
		derivedStateOf {
			if (!state.canLoadMore || !state.hasManga) return@derivedStateOf false
			val layoutInfo = gridState.layoutInfo
			val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
			lastVisible >= layoutInfo.totalItemsCount - 1 - PAGINATION_PREFETCH_ITEMS || !gridState.canScrollForward
		}
	}
	LaunchedEffect(shouldLoadMore, state.items.size, state.pinnedItems.size, state.canLoadMore) {
		if (shouldLoadMore) {
			currentActions.onRequestMoreItems()
		}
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
				.clip(topClipShape),
		) {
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
						modifier = Modifier
							.fillMaxWidth()
							.defaultMinSize(minHeight = stateMinHeight),
					)
				}
				return@LazyVerticalGrid
			}

			state.quickFilter?.let { filter ->
				item(key = "quick_filter", span = { GridItemSpan(maxLineSpan) }, contentType = "quick_filter") {
					// Stay clear of topClipShape's corner arc on both grid (16dp) and list (24dp) modes.
					val chipStartPad = if (isGridMode) horizontalGridPad else horizontalGridPad + 4.dp
					val chipEndPad = if (isGridMode) endGridPad else endGridPad + 4.dp
					val bleedStartPx = with(density) { horizontalGridPad.roundToPx() }
					val bleedEndPx = with(density) { endGridPad.roundToPx() }
					ExpressiveQuickFilterRow(
						chips = filter.items,
						imageLoader = imageLoader,
						onFilterOptionClick = actions::onFilterOptionClick,
						onExtensionFilterClick = actions::onExtensionFilterClick,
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
					val selectedPinnedCount = if (isSelecting) {
						state.pinnedItems.count { it.id in selectedIds }
					} else {
						0
					}
					val previews = remember(state.pinnedItems) { state.pinnedItems.take(4) }
					PinnedSectionHeader(
						count = state.pinnedItems.size,
						selectedCount = selectedPinnedCount,
						isCollapsed = state.isPinnedCollapsed,
						previews = previews,
						imageLoader = imageLoader,
						onClick = actions::onTogglePinnedCollapsed,
						modifier = Modifier
							.padding(bottom = if (state.isPinnedCollapsed) 0.dp else 2.dp)
							.animateItem(ItemFadeInSpec, ItemPlacementSpec, ItemFadeOutSpec),
					)
				}

				if (!state.isPinnedCollapsed) {
					items(
						count = state.pinnedItems.size,
						// Shared Long ID key across pinned & regular sections so pin/unpin glides smoothly.
						key = { i -> state.pinnedItems[i].id },
						contentType = { listMode.name },
					) { index ->
						val item = state.pinnedItems[index]
						val isSelected = isSelecting && item.id in selectedIds
						val mask = if (!isSelected || isGridMode) {
							0
						} else {
							selectionMask(state.pinnedItems, index, if (listMode == ListMode.LIST) resolvedColumns else 1, selectedIds)
						}
						MangaListCell(
							host = host,
							item = item,
							index = index,
							sectionCount = state.pinnedItems.size,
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
								.fillMaxWidth()
								.height(spacerHeight),
						)
					}
				}
			}

			if (hasRegular) {
				items(
					count = state.items.size,
					key = { i -> state.items[i].id },
					contentType = { listMode.name },
				) { index ->
					val item = state.items[index]
					val isSelected = isSelecting && item.id in selectedIds
					val mask = if (!isSelected || isGridMode) {
						0
					} else {
						selectionMask(state.items, index, if (listMode == ListMode.LIST) resolvedColumns else 1, selectedIds)
					}
					MangaListCell(
						host = host,
						item = item,
						index = index,
						sectionCount = state.items.size,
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
		}

		val pinnedLabel = stringResource(R.string.pinned)
		ComposeFastScroller(
			gridState = gridState,
			totalItemsCount = totalGridItems,
			sectionTitleAt = { targetIndex ->
				resolveFastScrollLabel(
					targetIndex = targetIndex,
					pinnedHeaderIndex = pinnedHeaderIndex,
					pinnedStartIndex = pinnedStartIndex,
					pinnedCount = visiblePinnedCount,
					regularStartIndex = regularStartIndex,
					regularItems = state.items,
					sortOrder = sortOrder,
					pinnedLabel = pinnedLabel,
				)
			},
			topContentPadding = topPad,
			bottomContentPadding = bottomPad,
			endInset = endInset,
			enabled = state.hasManga,
			onDragStateChanged = { dragging ->
				if (dragging) {
					currentActions.onRequestAllItems()
				}
			},
		)
	}
}

private fun resolveFastScrollLabel(
	targetIndex: Int,
	pinnedHeaderIndex: Int,
	pinnedStartIndex: Int,
	pinnedCount: Int,
	regularStartIndex: Int,
	regularItems: List<MangaListModel>,
	sortOrder: ListSortOrder?,
	pinnedLabel: String,
): String? {
	if (pinnedHeaderIndex >= 0 && targetIndex < pinnedStartIndex + pinnedCount) {
		return pinnedLabel
	}
	if (sortOrder?.type == ListSortOrder.Type.ALPHABETICAL && regularStartIndex >= 0 && regularItems.isNotEmpty()) {
		val idx = (targetIndex - regularStartIndex).coerceIn(0, regularItems.lastIndex)
		val firstChar = regularItems[idx].title.trimStart().firstOrNull() ?: return null
		return if (firstChar.isLetter()) firstChar.uppercaseChar().toString() else "#"
	}
	return null
}

// region Collapsible Pinned Header (matching HistorySectionHeader)

private val PinnedBouncySpring = spring<Float>(
	dampingRatio = Spring.DampingRatioMediumBouncy,
	stiffness = Spring.StiffnessMediumLow,
)

@Composable
private fun PinnedSectionHeader(
	count: Int,
	selectedCount: Int,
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
			PinnedCountBadge(count = count, selectedCount = selectedCount)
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
private fun PinnedCountBadge(count: Int, selectedCount: Int) {
	val colors = MaterialTheme.colorScheme
	val isActive = selectedCount > 0
	val container by animateColorAsState(
		targetValue = if (isActive) colors.primary else colors.secondaryContainer,
		label = "pinnedCountBg",
	)
	val content by animateColorAsState(
		targetValue = if (isActive) colors.onPrimary else colors.onSecondaryContainer,
		label = "pinnedCountText",
	)
	val style = MaterialTheme.typography.labelMedium
	Row(
		modifier = Modifier
			.clip(CircleShape)
			.background(container)
			.animateContentSize(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium))
			.padding(horizontal = 8.dp, vertical = 2.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		RollingNumber(
			value = if (isActive) selectedCount else count,
			style = style,
			fontWeight = FontWeight.SemiBold,
			color = content,
		)
		if (isActive) {
			Text(
				text = "/$count",
				style = style,
				fontWeight = FontWeight.SemiBold,
				color = content,
				maxLines = 1,
			)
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
