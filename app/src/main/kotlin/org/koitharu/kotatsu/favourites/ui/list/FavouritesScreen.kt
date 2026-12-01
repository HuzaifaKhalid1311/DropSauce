package org.koitharu.kotatsu.favourites.ui.list

import android.content.res.Configuration
import android.graphics.Rect as AndroidRect
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.integerResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.CaptchaHandler.Companion.suppressCaptchaErrors
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.parser.favicon.faviconUri
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.core.prefs.ProgressIndicatorMode
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.compose.RollingNumber
import org.koitharu.kotatsu.core.ui.compose.rememberCoordinatorBarScrollConnection
import org.koitharu.kotatsu.core.ui.image.FaviconDrawable
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.util.RoundedTopShape
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.core.util.ext.stableMangaCoverKey
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.list.domain.ReadingProgress
import org.koitharu.kotatsu.list.ui.GridColumns
import org.koitharu.kotatsu.list.ui.compose.ExpressiveQuickFilterRow
import org.koitharu.kotatsu.list.ui.compose.rememberFilterChipHeightPx
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ErrorState
import org.koitharu.kotatsu.list.ui.model.ExtensionFilter
import org.koitharu.kotatsu.list.ui.model.MangaCompactListModel
import org.koitharu.kotatsu.list.ui.model.MangaDetailedListModel
import org.koitharu.kotatsu.list.ui.model.MangaGridModel
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.list.ui.model.TipModel
import org.koitharu.kotatsu.main.ui.nav.DrawablePainter
import org.koitharu.kotatsu.parsers.model.Manga
import kotlin.math.max
import kotlin.math.roundToInt

@Stable
interface FavouritesPageActions {
	fun onItemClick(item: MangaListModel)
	fun onItemLongClick(item: MangaListModel)
	fun onReadClick(manga: Manga)
	fun onFilterOptionClick(option: ListFilterOption)
	fun onExtensionFilterClick(filter: ExtensionFilter, anchorBounds: AndroidRect)
	fun onClearFiltersClick()
	fun onTogglePinnedCollapsed()
	fun onTipDismiss()
	fun onDragStart(lead: MangaListModel, windowPosition: Offset, alreadySelected: Boolean): Boolean = false
	fun onDragMove(windowPosition: Offset) = Unit
	fun onDragEnd() = Unit
	fun onDragCancel() = Unit
}

private val OuterCorner = 24.dp
private val InnerCorner = 4.dp
private val JoinedGap = 2.dp
private val CoverAspectRatio = 13f / 18f
private val FrostedScrim = Color(0x99000000)

private const val COMPACT_SPAN_COUNT = 2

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
	listMode: ListMode,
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
	val endPad = endInset + listSpacingNormal
	val topPad = listSpacingNormal
	val bottomPad = bottomInset + listSpacingNormal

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
	val cellSpacing = if (isGridMode) coverOuterPad * 2 else JoinedGap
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
	val prefixSlotCount = (if (state.tip != null) 1 else 0) + (if (state.quickFilter != null) 1 else 0)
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
					FavouritesErrorState(
						state = errorState,
						modifier = Modifier
							.fillMaxWidth()
							.defaultMinSize(minHeight = stateMinHeight),
					)
				}
				return@LazyVerticalGrid
			}

			state.tip?.let { tip ->
				item(key = "tip:${tip.key}", span = { GridItemSpan(maxLineSpan) }, contentType = "tip") {
					FavouritesTipCard(
						tip = tip,
						onDismiss = actions::onTipDismiss,
						modifier = Modifier
							.padding(bottom = 6.dp)
							.animateItem(ItemFadeInSpec, ItemPlacementSpec, ItemFadeOutSpec),
					)
				}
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
					FavouritesEmptyState(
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
						FavouritesMangaCell(
							host = host,
							item = item,
							index = index,
							sectionItems = state.pinnedItems,
							columns = resolvedColumns,
							gridCoverWidthPx = gridCoverWidthPx,
							isCompactCover = isCompactCover,
							selectedIds = selectedIds,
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
					FavouritesMangaCell(
						host = host,
						item = item,
						index = index,
						sectionItems = state.items,
						columns = resolvedColumns,
						gridCoverWidthPx = gridCoverWidthPx,
						isCompactCover = isCompactCover,
						selectedIds = selectedIds,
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

// region Collapsible Pinned Header (matching HistorySectionAD)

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
	val scale by animateFloatAsState(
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

// region Manga Cells (Grid / Compact List / Detailed List)

@Composable
private fun FavouritesMangaCell(
	host: MovingContainerComposeHost,
	item: MangaListModel,
	index: Int,
	sectionItems: List<MangaListModel>,
	columns: Int,
	gridCoverWidthPx: Int,
	isCompactCover: Boolean,
	selectedIds: Set<Long>,
	isSelecting: Boolean,
	canDragSelected: Boolean,
	isTitleTapToReadEnabled: Boolean,
	imageLoader: ImageLoader,
	actions: FavouritesPageActions,
	modifier: Modifier = Modifier,
) {
	val isSelected = item.id in selectedIds

	when (item) {
		is MangaGridModel -> MangaGridCard(
			host = host,
			item = item,
			coverWidthPx = gridCoverWidthPx,
			isCompact = isCompactCover,
			isSelected = isSelected,
			isSelecting = isSelecting,
			canDrag = canDragSelected,
			isTitleTapToReadEnabled = isTitleTapToReadEnabled,
			imageLoader = imageLoader,
			actions = actions,
			modifier = modifier,
		)

		is MangaCompactListModel -> MangaCompactCard(
			host = host,
			item = item,
			index = index,
			count = sectionItems.size,
			columns = columns,
			selection = selectionMask(sectionItems, index, columns, selectedIds),
			isSelecting = isSelecting,
			canDrag = canDragSelected,
			isTitleTapToReadEnabled = isTitleTapToReadEnabled,
			imageLoader = imageLoader,
			actions = actions,
			modifier = modifier,
		)

		is MangaDetailedListModel -> MangaDetailedCard(
			host = host,
			item = item,
			index = index,
			count = sectionItems.size,
			selection = selectionMask(sectionItems, index, 1, selectedIds),
			isSelecting = isSelecting,
			canDrag = canDragSelected,
			isTitleTapToReadEnabled = isTitleTapToReadEnabled,
			imageLoader = imageLoader,
			actions = actions,
			modifier = modifier,
		)
	}
}

/**
 * Shared click / long-click / right-click / direct-drag interaction modifier.
 * Placed BEFORE any `graphicsLayer` scale so pointer coordinates stay unscaled and exact.
 * Ripple indication is applied by the caller AFTER `.clip(shape)` so taps never bleed square corners.
 *
 * When [canDrag] is true, holding an unselected title selects it and lets the user keep holding and
 * drag it directly onto a category tab in one motion (or lift immediately to leave it selected).
 * Holding an already-selected title lifts the entire selected stack immediately.
 */
@Composable
private fun Modifier.favouriteItemInteraction(
	host: MovingContainerComposeHost,
	item: MangaListModel,
	isSelected: Boolean,
	canDrag: Boolean,
	interactionSource: MutableInteractionSource,
	actions: FavouritesPageActions,
): Modifier {
	val currentItem by rememberUpdatedState(item)
	val currentIsSelected by rememberUpdatedState(isSelected)
	val currentActions by rememberUpdatedState(actions)
	val coordsHolder = remember { arrayOf<LayoutCoordinates?>(null) }
	val hostLocBuf = remember { IntArray(2) }
	val suppressNextClick = remember { booleanArrayOf(false) }

	return this
		.onGloballyPositioned { coordsHolder[0] = it }
		.pointerInput(item.id) {
			awaitPointerEventScope {
				while (true) {
					val event = awaitPointerEvent()
					if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
						event.changes.forEach { it.consume() }
						currentActions.onItemLongClick(currentItem)
					}
				}
			}
		}
		.then(
			if (canDrag) {
				Modifier
					.clickable(
						interactionSource = interactionSource,
						indication = null,
						onClick = {
							if (suppressNextClick[0]) {
								suppressNextClick[0] = false
								return@clickable
							}
							currentActions.onItemClick(currentItem)
						},
					)
					.pointerInput(item.id, canDrag) {
						awaitEachGesture {
							val down = awaitFirstDown(requireUnconsumed = false)
							suppressNextClick[0] = false
							val longPress = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
							// Long-press fired: prevent lifting without movement from firing clickable's onClick.
							suppressNextClick[0] = true
							val wasSelected = currentIsSelected
							if (!wasSelected) {
								currentActions.onItemLongClick(currentItem)
							}
							val coords = coordsHolder[0] ?: return@awaitEachGesture
							// Recover the card's window Y at ACTION_DOWN so `dragOriginWindow + change.position`
							// stays exact even while AppBarLayout expands mid-drag.
							host.getLocationInWindow(hostLocBuf)
							val hostShiftY = (hostLocBuf[1] - host.downWindowY).toFloat()
							val liveOrigin = coords.positionInWindow()
							val dragOriginWindow = Offset(liveOrigin.x, liveOrigin.y - hostShiftY)

							var dragStarted = false
							if (wasSelected) {
								dragStarted = currentActions.onDragStart(
									currentItem,
									dragOriginWindow + longPress.position,
									true,
								)
							}
							val touchSlopSq = viewConfiguration.touchSlop * viewConfiguration.touchSlop
							val startPos = longPress.position
							val completed = drag(longPress.id) { change ->
								change.consume()
								if (!dragStarted) {
									val delta = change.position - startPos
									if (delta.x * delta.x + delta.y * delta.y >= touchSlopSq) {
										dragStarted = currentActions.onDragStart(
											currentItem,
											dragOriginWindow + change.position,
											false,
										)
									}
								}
								if (dragStarted) {
									currentActions.onDragMove(dragOriginWindow + change.position)
								}
							}
							currentEvent.changes.forEach { if (!it.pressed) it.consume() }
							if (dragStarted) {
								if (completed) {
									currentActions.onDragEnd()
								} else {
									currentActions.onDragCancel()
								}
							}
						}
					}
			} else {
				Modifier.combinedClickable(
					interactionSource = interactionSource,
					indication = null,
					hapticFeedbackEnabled = false,
					onClick = { currentActions.onItemClick(currentItem) },
					onLongClick = { currentActions.onItemLongClick(currentItem) },
				)
			},
		)
}

@Composable
private fun rememberSelectionDip(isSelected: Boolean): Float {
	val scale = remember { Animatable(1f) }
	val isFirst = remember { booleanArrayOf(true) }
	LaunchedEffect(isSelected) {
		if (isFirst[0]) {
			isFirst[0] = false
			return@LaunchedEffect
		}
		scale.animateTo(0.94f, spring(stiffness = Spring.StiffnessHigh))
		scale.animateTo(
			1f,
			spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
		)
	}
	return scale.value
}

@Composable
private fun MangaGridCard(
	host: MovingContainerComposeHost,
	item: MangaGridModel,
	coverWidthPx: Int,
	isCompact: Boolean,
	isSelected: Boolean,
	isSelecting: Boolean,
	canDrag: Boolean,
	isTitleTapToReadEnabled: Boolean,
	imageLoader: ImageLoader,
	actions: FavouritesPageActions,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	val interactionSource = remember { MutableInteractionSource() }
	val isPressed by interactionSource.collectIsPressedAsState()
	val pressScale by animateFloatAsState(
		targetValue = if (isPressed) 0.97f else 1f,
		animationSpec = motion.fastSpatialSpec(),
		label = "coverPressScale",
	)
	val selectDip = rememberSelectionDip(isSelected)
	val combinedScale = pressScale * selectDip

	val coverRadius = dimensionResource(R.dimen.cover_corner_large)
	val coverShape = RoundedCornerShape(coverRadius)
	val isTitleOverCover = item.isTitleOverCover && !item.isTitleHidden
	val showTitleBelow = !item.isTitleHidden && !isTitleOverCover
	// Keep 8dp bottom corners when the title sits below the cover so text is never clipped by a 16dp arc.
	val outerShape = if (showTitleBelow) {
		RoundedCornerShape(
			topStart = coverRadius,
			topEnd = coverRadius,
			bottomStart = 8.dp,
			bottomEnd = 8.dp,
		)
	} else {
		coverShape
	}

	val darkAccent = remember(colors.primary) { lerp(colors.primary, Color.Black, 0.78f) }
	val scrimBrush = remember(darkAccent) {
		Brush.verticalGradient(
			colorStops = arrayOf(
				0.00f to darkAccent.copy(alpha = 0.00f),
				0.18f to darkAccent.copy(alpha = 0.04f),
				0.34f to darkAccent.copy(alpha = 0.15f),
				0.50f to darkAccent.copy(alpha = 0.31f),
				0.64f to darkAccent.copy(alpha = 0.49f),
				0.76f to darkAccent.copy(alpha = 0.64f),
				0.86f to darkAccent.copy(alpha = 0.77f),
				0.94f to darkAccent.copy(alpha = 0.86f),
				1.00f to darkAccent.copy(alpha = 0.95f),
			),
		)
	}
	val selectionWash = remember(colors.primary, colors.surface) {
		lerp(colors.primary, colors.surface, 0.80f).copy(alpha = 0.45f)
	}

	val titleTapModifier = if (isTitleTapToReadEnabled && !isSelecting) {
		Modifier.combinedClickable(
			hapticFeedbackEnabled = false,
			onClick = { actions.onReadClick(item.toMangaWithOverride()) },
			onLongClick = { actions.onItemLongClick(item) },
		)
	} else {
		Modifier
	}

	Column(
		modifier = modifier
			.fillMaxWidth()
			.favouriteItemInteraction(host, item, isSelected, canDrag, interactionSource, actions)
			.graphicsLayer {
				scaleX = combinedScale
				scaleY = combinedScale
			}
			.clip(outerShape)
			.indication(interactionSource, LocalIndication.current),
	) {
		Box(
			modifier = Modifier
				.fillMaxWidth()
				.aspectRatio(CoverAspectRatio)
				.clip(coverShape)
				.background(colors.surfaceContainer),
		) {
			val targetW = coverWidthPx.coerceAtLeast(120)
			val targetH = (targetW * 18 / 13).coerceAtLeast(1)
			AsyncImage(
				model = remember(item.manga.id, item.coverUrl, targetW) {
					ImageRequest.Builder(context)
						.data(item.coverUrl)
						.size(targetW, targetH)
						.mangaSourceExtra(item.manga.source)
						.stableMangaCoverKey(item.manga, item.coverUrl)
						.build()
				},
				imageLoader = imageLoader,
				contentDescription = item.title,
				contentScale = ContentScale.Crop,
				modifier = Modifier.fillMaxSize(),
			)

			if (isTitleOverCover) {
				Box(
					modifier = Modifier
						.align(Alignment.BottomCenter)
						.fillMaxWidth()
						.height(if (isCompact) 60.dp else 72.dp)
						.background(scrimBrush),
				)
				Text(
					text = item.title,
					style = (if (isCompact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleSmall).copy(
						fontSize = if (isCompact) 12.sp else 14.sp,
						lineHeight = if (isCompact) 14.sp else 18.sp,
						shadow = Shadow(
							color = Color(0x80000000),
							offset = Offset(0f, 1f),
							blurRadius = 3f,
						),
					),
					color = Color.White,
					maxLines = 2,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier
						.align(Alignment.BottomStart)
						.fillMaxWidth()
						.then(titleTapModifier)
						.padding(
							horizontal = if (isCompact) 8.dp else 12.dp,
							vertical = if (isCompact) 7.dp else 8.dp,
						),
				)
			}

			if (isSelected) {
				Box(
					modifier = Modifier
						.fillMaxSize()
						.background(selectionWash, coverShape)
						.border(dimensionResource(R.dimen.selection_stroke_width), colors.primary, coverShape),
				)
			}

			// Top cover badges (saved pill at start; progress + new chapters at end).
			CoverTopOverlays(
				isSaved = item.isSaved,
				progress = item.progress,
				counter = item.counter,
				isSmall = isCompact,
			)
		}

		if (showTitleBelow) {
			Text(
				text = item.title,
				style = if (isCompact) {
					MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, lineHeight = 15.sp)
				} else {
					MaterialTheme.typography.titleSmall.copy(lineHeight = 18.sp)
				},
				color = colors.onSurface,
				maxLines = 2,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier
					.fillMaxWidth()
					.then(titleTapModifier)
					.padding(horizontal = 2.dp, vertical = 6.dp),
			)
		}
	}
}

/**
 * Mirrors `CoverCornersLayout`: places the saved indicator at top-start and the end stack
 * (progress / new-chapters counter) at top-end when they fit side by side, and drops the saved
 * indicator below the end column on narrow covers so badges never collide.
 */
@Composable
private fun CoverTopOverlays(
	isSaved: Boolean,
	progress: ReadingProgress?,
	counter: Int,
	isSmall: Boolean,
) {
	val hasStart = isSaved
	val hasProgress = progress != null && progress.isValid()
	val hasEnd = hasProgress || counter > 0
	if (!hasStart && !hasEnd) return

	val pad = dimensionResource(R.dimen.card_indicator_offset)
	Layout(
		content = {
			Box {
				if (isSaved) {
					SavedPillBadge(isSmall = isSmall)
				}
			}
			Box {
				if (hasEnd) {
					Column(
						horizontalAlignment = Alignment.End,
						verticalArrangement = Arrangement.spacedBy(4.dp),
					) {
						if (hasProgress) {
							ReadingProgressPill(progress = progress, isSmall = isSmall)
						}
						if (counter > 0) {
							NewChaptersBadge(counter = counter, isSmall = isSmall)
						}
					}
				}
			}
		},
		modifier = Modifier
			.fillMaxWidth()
			.padding(pad),
	) { measurables, constraints ->
		val gapPx = 4.dp.roundToPx()
		val childConstraints = Constraints(minWidth = 0, maxWidth = constraints.maxWidth)
		val startPlaceable = measurables[0].measure(childConstraints)
		val endPlaceable = measurables[1].measure(childConstraints)
		val sideBySide = !hasStart || !hasEnd || (startPlaceable.width + gapPx + endPlaceable.width <= constraints.maxWidth)
		val totalHeight = if (sideBySide) {
			max(startPlaceable.height, endPlaceable.height)
		} else {
			endPlaceable.height + gapPx + startPlaceable.height
		}
		layout(constraints.maxWidth, totalHeight) {
			if (hasEnd) {
				endPlaceable.placeRelative(constraints.maxWidth - endPlaceable.width, 0)
			}
			if (hasStart) {
				if (sideBySide) {
					startPlaceable.placeRelative(0, 0)
				} else {
					startPlaceable.placeRelative(
						constraints.maxWidth - startPlaceable.width,
						endPlaceable.height + gapPx,
					)
				}
			}
		}
	}
}

@Composable
private fun SavedPillBadge(
	isSmall: Boolean,
	modifier: Modifier = Modifier,
) {
	val savedColor = colorResource(R.color.list_badge_saved)
	val pillSize = if (isSmall) 20.dp else 24.dp
	val iconSize = if (isSmall) 12.dp else 14.dp
	Box(
		modifier = modifier
			.size(pillSize)
			.background(FrostedScrim, CircleShape),
		contentAlignment = Alignment.Center,
	) {
		Icon(
			painter = painterResource(R.drawable.ic_storage_filled),
			contentDescription = null,
			tint = savedColor,
			modifier = Modifier.size(iconSize),
		)
	}
}

@Composable
private fun ReadingProgressPill(
	progress: ReadingProgress,
	isSmall: Boolean,
	modifier: Modifier = Modifier,
) {
	val isCompleted = progress.isCompleted() || (
		progress.mode == ProgressIndicatorMode.CHAPTERS_READ &&
			progress.totalChapters > 0 &&
			(progress.percent * progress.totalChapters).roundToInt() >= progress.totalChapters
		)
	val pillHeight = if (isSmall) 20.dp else 24.dp

	if (isCompleted) {
		Box(
			modifier = modifier
				.size(pillHeight)
				.background(FrostedScrim, CircleShape),
			contentAlignment = Alignment.Center,
		) {
			Icon(
				painter = painterResource(R.drawable.ic_check),
				contentDescription = null,
				tint = Color.White,
				modifier = Modifier.size(if (isSmall) 13.dp else 15.dp),
			)
		}
		return
	}

	val label = when (progress.mode) {
		ProgressIndicatorMode.NONE -> ""
		ProgressIndicatorMode.PERCENT_READ -> stringResource(
			R.string.percent_string_pattern,
			ReadingProgress.percentToString(progress.percent),
		)

		ProgressIndicatorMode.CHAPTERS_READ -> {
			val read = (progress.percent * progress.totalChapters).roundToInt()
			"$read/${progress.totalChapters}"
		}
	}
	if (label.isEmpty()) return

	Box(
		modifier = modifier
			.height(pillHeight)
			.background(FrostedScrim, CircleShape)
			.padding(horizontal = if (isSmall) 7.dp else 8.dp),
		contentAlignment = Alignment.Center,
	) {
		Text(
			text = label,
			style = MaterialTheme.typography.labelSmall.copy(
				fontSize = if (isSmall) 10.sp else 11.5.sp,
				lineHeight = if (isSmall) 12.sp else 14.sp,
				fontWeight = FontWeight.Bold,
				fontFeatureSettings = "tnum",
			),
			color = Color.White,
			maxLines = 1,
			softWrap = false,
		)
	}
}

@Composable
private fun NewChaptersBadge(
	counter: Int,
	isSmall: Boolean,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	val maxChars = integerResource(R.integer.manga_badge_max_character_count)
	val formatted = remember(counter, maxChars) {
		val raw = counter.toString()
		if (raw.length > maxChars) {
			buildString(maxChars) {
				repeat((maxChars - 1).coerceAtLeast(1)) { append('9') }
				append('+')
			}
		} else {
			raw
		}
	}
	Box(
		modifier = modifier
			.defaultMinSize(
				minWidth = if (isSmall) 18.dp else 20.dp,
				minHeight = if (isSmall) 18.dp else 20.dp,
			)
			.background(colors.error, CircleShape)
			.padding(horizontal = if (isSmall) 5.dp else 6.dp, vertical = 1.dp),
		contentAlignment = Alignment.Center,
	) {
		RollingNumber(
			value = counter,
			text = formatted,
			style = MaterialTheme.typography.labelSmall.copy(
				fontSize = if (isSmall) 10.sp else 11.sp,
				lineHeight = if (isSmall) 12.sp else 14.sp,
				fontFeatureSettings = "tnum",
			),
			fontWeight = FontWeight.Bold,
			color = colors.onError,
		)
	}
}

// endregion

// region M3E Joined Cards (Compact List & Detailed List)

@Composable
private fun MangaCompactCard(
	host: MovingContainerComposeHost,
	item: MangaCompactListModel,
	index: Int,
	count: Int,
	columns: Int,
	selection: Int,
	isSelecting: Boolean,
	canDrag: Boolean,
	isTitleTapToReadEnabled: Boolean,
	imageLoader: ImageLoader,
	actions: FavouritesPageActions,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val density = LocalDensity.current
	val colors = MaterialTheme.colorScheme
	val interactionSource = remember { MutableInteractionSource() }
	val isSelected = selection != 0
	val shape = joinedGridShape(index, count, columns, pressedSeam(interactionSource), selection)
	val selectDip = rememberSelectionDip(isSelected)
	val baseContainer = colors.surfaceContainer
	val selectedContainer = lerp(baseContainer, colors.primary, 0.20f)
	val fill by animateColorAsState(
		targetValue = if (isSelected) selectedContainer else baseContainer,
		animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
		label = "compactFill",
	)
	val coverSize = 52.dp
	val coverPx = with(density) { coverSize.roundToPx() }
	// Font-scale-aware uniform height keeps 2-column rows level for mergedSelection without clipping.
	val rowHeight = maxOf(76.dp, with(density) { 42.sp.toDp() } + 24.dp)

	Row(
		modifier = modifier
			.fillMaxWidth()
			.height(rowHeight)
			.favouriteItemInteraction(host, item, isSelected, canDrag, interactionSource, actions)
			.graphicsLayer {
				scaleX = selectDip
				scaleY = selectDip
			}
			.then(if (isSelected) Modifier.mergedSelection(selection, shape, fill, colors.primary) else Modifier)
			.clip(shape)
			.background(fill)
			.indication(interactionSource, LocalIndication.current)
			.padding(horizontal = 12.dp, vertical = 10.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		AsyncImage(
			model = remember(item.manga.id, item.coverUrl, coverPx) {
				ImageRequest.Builder(context)
					.data(item.coverUrl)
					.size(coverPx)
					.mangaSourceExtra(item.manga.source)
					.stableMangaCoverKey(item.manga, item.coverUrl)
					.build()
			},
			imageLoader = imageLoader,
			contentDescription = item.title,
			contentScale = ContentScale.Crop,
			modifier = Modifier
				.size(coverSize)
				.clip(RoundedCornerShape(12.dp))
				.background(colors.surfaceContainerHighest),
		)

		Column(
			modifier = Modifier
				.weight(1f)
				.padding(start = 12.dp),
			verticalArrangement = Arrangement.Center,
		) {
			Text(
				text = item.title,
				style = MaterialTheme.typography.titleSmall.copy(lineHeight = 18.sp),
				color = colors.onSurface,
				maxLines = if (item.subtitle.isNotEmpty()) 1 else 2,
				overflow = TextOverflow.Ellipsis,
				modifier = if (isTitleTapToReadEnabled && !isSelecting) {
					Modifier
						.clip(RoundedCornerShape(4.dp))
						.combinedClickable(
							hapticFeedbackEnabled = false,
							onClick = { actions.onReadClick(item.toMangaWithOverride()) },
							onLongClick = { actions.onItemLongClick(item) },
						)
				} else {
					Modifier
				},
			)
			if (item.subtitle.isNotEmpty()) {
				Spacer(Modifier.height(2.dp))
				Text(
					text = item.subtitle,
					style = MaterialTheme.typography.bodySmall,
					color = colors.onSurfaceVariant,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
		}

		if (item.counter > 0) {
			Spacer(Modifier.width(8.dp))
			NewChaptersBadge(counter = item.counter, isSmall = true)
		}
	}
}

@Composable
private fun MangaDetailedCard(
	host: MovingContainerComposeHost,
	item: MangaDetailedListModel,
	index: Int,
	count: Int,
	selection: Int,
	isSelecting: Boolean,
	canDrag: Boolean,
	isTitleTapToReadEnabled: Boolean,
	imageLoader: ImageLoader,
	actions: FavouritesPageActions,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val uiMode = LocalConfiguration.current.uiMode
	val colors = MaterialTheme.colorScheme
	val interactionSource = remember { MutableInteractionSource() }
	val isSelected = selection != 0
	val shape = joinedGridShape(index, count, 1, pressedSeam(interactionSource), selection)
	val selectDip = rememberSelectionDip(isSelected)
	val baseContainer = colors.surfaceContainer
	val selectedContainer = lerp(baseContainer, colors.primary, 0.20f)
	val fill by animateColorAsState(
		targetValue = if (isSelected) selectedContainer else baseContainer,
		animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
		label = "detailedFill",
	)
	val density = LocalDensity.current
	val coverWidth = 78.dp
	val coverHeight = 116.dp
	val coverWPx = with(density) { coverWidth.roundToPx() }
	val coverHPx = with(density) { coverHeight.roundToPx() }
	val faviconPx = with(density) { 14.dp.roundToPx() }
	val sourceTitle = remember(context, item.source) { item.source.getTitle(context) }
	val authors = remember(item.manga.authors) { item.manga.authors.joinToString(", ") }
	val tagsText = remember(item.tags) { item.tags.joinToString(", ") { it.title?.toString().orEmpty() } }
	val faviconFallback = remember(context, uiMode, sourceTitle) {
		DrawablePainter(FaviconDrawable(context, R.style.FaviconDrawable_Small, sourceTitle))
	}

	Row(
		modifier = modifier
			.fillMaxWidth()
			.favouriteItemInteraction(host, item, isSelected, canDrag, interactionSource, actions)
			.graphicsLayer {
				scaleX = selectDip
				scaleY = selectDip
			}
			.then(if (isSelected) Modifier.mergedSelection(selection, shape, fill, colors.primary) else Modifier)
			.clip(shape)
			.background(fill)
			.indication(interactionSource, LocalIndication.current)
			.padding(12.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Box(
			modifier = Modifier
				.size(coverWidth, coverHeight)
				.clip(RoundedCornerShape(12.dp))
				.background(colors.surfaceContainerHighest),
		) {
			AsyncImage(
				model = remember(item.manga.id, item.coverUrl) {
					ImageRequest.Builder(context)
						.data(item.coverUrl)
						.size(coverWPx, coverHPx)
						.mangaSourceExtra(item.manga.source)
						.stableMangaCoverKey(item.manga, item.coverUrl)
						.build()
				},
				imageLoader = imageLoader,
				contentDescription = item.title,
				contentScale = ContentScale.Crop,
				modifier = Modifier.fillMaxSize(),
			)

			if (item.progress != null && item.progress.isValid()) {
				ReadingProgressPill(
					progress = item.progress,
					isSmall = true,
					modifier = Modifier
						.align(Alignment.TopEnd)
						.padding(4.dp),
				)
			}

			if (item.isSaved) {
				SavedPillBadge(
					isSmall = true,
					modifier = Modifier
						.align(Alignment.BottomStart)
						.padding(4.dp),
				)
			}
		}

		Column(
			modifier = Modifier
				.weight(1f)
				.heightIn(min = coverHeight)
				.padding(start = 14.dp, end = 4.dp),
			verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
		) {
			Row(
				modifier = Modifier.fillMaxWidth(),
				verticalAlignment = Alignment.Top,
				horizontalArrangement = Arrangement.spacedBy(8.dp),
			) {
				Text(
					text = item.title,
					style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 19.sp),
					fontWeight = FontWeight.SemiBold,
					color = colors.onSurface,
					maxLines = 2,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier
						.weight(1f)
						.then(
							if (isTitleTapToReadEnabled && !isSelecting) {
								Modifier
									.clip(RoundedCornerShape(4.dp))
									.combinedClickable(
										hapticFeedbackEnabled = false,
										onClick = { actions.onReadClick(item.toMangaWithOverride()) },
										onLongClick = { actions.onItemLongClick(item) },
									)
							} else {
								Modifier
							},
						),
				)
				if (item.counter > 0) {
					NewChaptersBadge(counter = item.counter, isSmall = true)
				}
			}

			if (authors.isNotEmpty()) {
				Text(
					text = authors,
					style = MaterialTheme.typography.bodySmall,
					color = colors.onSurfaceVariant,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}

			Row(
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(6.dp),
			) {
				AsyncImage(
					model = remember(context, item.source) {
						ImageRequest.Builder(context)
							.data(item.source.faviconUri())
							.size(faviconPx)
							.mangaSourceExtra(item.source)
							.suppressCaptchaErrors()
							.build()
					},
					imageLoader = imageLoader,
					contentDescription = null,
					error = faviconFallback,
					fallback = faviconFallback,
					contentScale = ContentScale.Crop,
					modifier = Modifier
						.size(14.dp)
						.clip(RoundedCornerShape(3.dp)),
				)
				Text(
					text = sourceTitle,
					style = MaterialTheme.typography.labelSmall,
					fontWeight = FontWeight.Medium,
					color = colors.primary,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}

			if (tagsText.isNotEmpty()) {
				Text(
					text = tagsText,
					style = MaterialTheme.typography.bodySmall,
					color = colors.onSurfaceVariant,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
		}
	}
}

/** Inner seam corner of a joined M3E card: rounds smoothly on press, matching Explore & Feed. */
@Composable
private fun pressedSeam(interactionSource: MutableInteractionSource): Dp {
	val isPressed by interactionSource.collectIsPressedAsState()
	return animateDpAsState(
		targetValue = if (isPressed) 14.dp else InnerCorner,
		animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
		label = "cardSeam",
	).value
}

private fun joinedGridShape(index: Int, count: Int, columns: Int, inner: Dp, selection: Int): Shape {
	val column = index % columns
	val hasAbove = index >= columns
	val hasBelow = index + columns < count
	val hasLeft = column > 0
	val hasRight = column < columns - 1 && index + 1 < count
	val above = selection.isSelectedAt(0, -1)
	val below = selection.isSelectedAt(0, 1)
	val before = selection.isSelectedAt(-1, 0)
	val after = selection.isSelectedAt(1, 0)
	fun corner(isOuter: Boolean, isMerged: Boolean) = when {
		isMerged -> 0.dp
		isOuter -> OuterCorner
		else -> inner.coerceAtLeast(0.dp)
	}
	return RoundedCornerShape(
		topStart = corner(!hasAbove && !hasLeft, above || before),
		topEnd = corner(!hasAbove && !hasRight, above || after),
		bottomEnd = corner(!hasBelow && !hasRight, below || after),
		bottomStart = corner(!hasBelow && !hasLeft, below || before),
	)
}

private fun selectionMask(items: List<MangaListModel>, index: Int, columns: Int, selectedIds: Set<Long>): Int {
	if (items[index].id !in selectedIds) return 0
	val row = index / columns
	val column = index % columns
	var mask = 0
	for (dy in -1..1) {
		for (dx in -1..1) {
			val c = column + dx
			val i = (row + dy) * columns + c
			if (c in 0 until columns && i in items.indices && items[i].id in selectedIds) {
				mask = mask or selectionBit(dx, dy)
			}
		}
	}
	return mask
}

private fun selectionBit(dx: Int, dy: Int) = 1 shl ((dy + 1) * 3 + dx + 1)
private fun Int.isSelectedAt(dx: Int, dy: Int) = (this and selectionBit(dx, dy)) != 0

/** Touching selected cards share one continuous primary outline, matching ExploreScreen. */
private fun Modifier.mergedSelection(selection: Int, shape: Shape, fill: Color, stroke: Color) = drawWithCache {
	val gap = JoinedGap.roundToPx().toFloat()
	val strokeWidth = 2.dp.toPx()
	val isRtl = layoutDirection == LayoutDirection.Rtl
	fun isSelected(dx: Int, dy: Int) = selection.isSelectedAt(if (isRtl) -dx else dx, dy)
	fun cell(dx: Int, dy: Int) = Rect(
		left = dx * (size.width + gap),
		top = dy * (size.height + gap),
		right = dx * (size.width + gap) + size.width,
		bottom = dy * (size.height + gap) + size.height,
	)
	val pieces = ArrayList<Rect>()
	val bridges = ArrayList<Rect>(3)
	for (dy in -1..1) {
		for (dx in -1..1) {
			if (!isSelected(dx, dy)) continue
			val c = cell(dx, dy)
			if (dx != 0 || dy != 0) pieces += c
			val hasRight = dx < 1 && isSelected(dx + 1, dy)
			val hasBelow = dy < 1 && isSelected(dx, dy + 1)
			val gaps = listOfNotNull(
				if (hasRight) Rect(c.right, c.top, c.right + gap, c.bottom) else null,
				if (hasBelow) Rect(c.left, c.bottom, c.right, c.bottom + gap) else null,
				if (hasRight && hasBelow && isSelected(dx + 1, dy + 1)) Rect(c.right, c.bottom, c.right + gap, c.bottom + gap) else null,
			)
			pieces += gaps
			if (dx == 0 && dy == 0) bridges += gaps
		}
	}
	val outline = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
	for (piece in pieces) {
		outline.op(outline, Path().apply { addRect(piece) }, PathOperation.Union)
	}
	val owned = Rect(
		left = 0f,
		top = 0f,
		right = size.width + if (isSelected(1, 0)) gap else 0f,
		bottom = size.height + if (isSelected(0, 1)) gap else 0f,
	)
	onDrawWithContent {
		drawContent()
		bridges.forEach { drawRect(fill, it.topLeft, it.size) }
		clipRect(owned.left, owned.top, owned.right, owned.bottom) {
			clipPath(outline) {
				drawPath(outline, stroke, style = Stroke(strokeWidth * 2f))
			}
		}
	}
}

// endregion

// region Tip, Empty & Error States

@Composable
private fun FavouritesTipCard(
	tip: TipModel,
	onDismiss: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	Surface(
		shape = MaterialTheme.shapes.extraLarge,
		color = colors.surfaceContainerHigh,
		modifier = modifier.fillMaxWidth(),
	) {
		Column(
			modifier = Modifier.padding(
				start = 16.dp,
				end = if (tip.isClosable) 8.dp else 16.dp,
				top = if (tip.isClosable) 8.dp else 16.dp,
				bottom = 16.dp,
			),
		) {
			Row(
				modifier = Modifier.fillMaxWidth(),
				verticalAlignment = Alignment.CenterVertically,
			) {
				if (tip.icon != 0) {
					Icon(
						painter = painterResource(tip.icon),
						contentDescription = null,
						tint = colors.onSurface,
						modifier = Modifier.size(24.dp),
					)
					Spacer(Modifier.width(12.dp))
				}
				Text(
					text = stringResource(tip.title),
					style = MaterialTheme.typography.titleMedium,
					fontWeight = FontWeight.SemiBold,
					color = colors.onSurface,
					modifier = Modifier.weight(1f),
				)
				if (tip.isClosable) {
					IconButton(
						onClick = onDismiss,
						modifier = Modifier.size(40.dp),
					) {
						Icon(
							painter = painterResource(R.drawable.ic_close),
							contentDescription = stringResource(R.string.close),
							tint = colors.onSurfaceVariant,
							modifier = Modifier.size(20.dp),
						)
					}
				}
			}
			Spacer(Modifier.height(if (tip.isClosable) 2.dp else 6.dp))
			Text(
				text = stringResource(tip.text),
				style = MaterialTheme.typography.bodyMedium,
				color = colors.onSurfaceVariant,
				modifier = Modifier.padding(end = if (tip.isClosable) 8.dp else 0.dp),
			)
		}
	}
}

@Composable
fun FavouritesEmptyState(
	state: EmptyState,
	onActionClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
	val showButton = state.actionStringRes != 0

	if (isLandscape) {
		Row(
			modifier = modifier.padding(horizontal = 24.dp, vertical = 16.dp),
			horizontalArrangement = Arrangement.Center,
			verticalAlignment = Alignment.CenterVertically,
		) {
			if (state.icon != 0) {
				Image(
					painter = painterResource(state.icon),
					contentDescription = null,
					modifier = Modifier.size(168.dp),
				)
				Spacer(Modifier.width(24.dp))
			}
			Column(modifier = Modifier.widthIn(max = 320.dp)) {
				Text(
					text = stringResource(state.textPrimary),
					style = MaterialTheme.typography.titleLarge,
					color = colors.onSurface,
				)
				if (state.textSecondary != 0) {
					Spacer(Modifier.height(12.dp))
					Text(
						text = stringResource(state.textSecondary),
						style = MaterialTheme.typography.bodyMedium,
						color = colors.onSurfaceVariant,
					)
				}
				if (showButton) {
					Spacer(Modifier.height(16.dp))
					FilledTonalButton(onClick = onActionClick) {
						Text(text = stringResource(state.actionStringRes))
					}
				}
			}
		}
	} else {
		Column(
			modifier = modifier.padding(horizontal = 32.dp, vertical = 24.dp),
			horizontalAlignment = Alignment.CenterHorizontally,
			verticalArrangement = Arrangement.Center,
		) {
			if (state.icon != 0) {
				Image(
					painter = painterResource(state.icon),
					contentDescription = null,
					modifier = Modifier.size(192.dp),
				)
				Spacer(Modifier.height(16.dp))
			}
			Text(
				text = stringResource(state.textPrimary),
				style = MaterialTheme.typography.titleLarge,
				color = colors.onSurface,
				textAlign = TextAlign.Center,
			)
			if (state.textSecondary != 0) {
				Spacer(Modifier.height(16.dp))
				Text(
					text = stringResource(state.textSecondary),
					style = MaterialTheme.typography.bodyMedium,
					color = colors.onSurfaceVariant,
					textAlign = TextAlign.Center,
				)
			}
			if (showButton) {
				Spacer(Modifier.height(20.dp))
				FilledTonalButton(onClick = onActionClick) {
					Text(text = stringResource(state.actionStringRes))
				}
			}
		}
	}
}

@Composable
private fun FavouritesErrorState(
	state: ErrorState,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	Column(
		modifier = modifier.padding(horizontal = 32.dp, vertical = 24.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
		verticalArrangement = Arrangement.Center,
	) {
		if (state.icon != 0) {
			Icon(
				painter = painterResource(state.icon),
				contentDescription = null,
				tint = colors.onSurfaceVariant,
				modifier = Modifier.size(64.dp),
			)
			Spacer(Modifier.height(16.dp))
		}
		Text(
			text = state.exception.getDisplayMessage(context.resources),
			style = MaterialTheme.typography.bodyLarge,
			color = colors.onSurface,
			textAlign = TextAlign.Center,
		)
	}
}

// endregion
