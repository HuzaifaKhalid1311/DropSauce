package org.koitharu.kotatsu.details.ui.pager

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import org.koitharu.kotatsu.R
import androidx.compose.foundation.layout.BoxScope
import org.koitharu.kotatsu.core.ui.list.PinnedHeader
import org.koitharu.kotatsu.core.ui.list.PinnedHeaderState
import org.koitharu.kotatsu.core.ui.list.PinnedSection
import org.koitharu.kotatsu.core.ui.list.clipBelowPinnedHeader
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.ui.list.rememberPinnedHeaderState
import org.koitharu.kotatsu.core.ui.widgets.ChipsView
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.details.ui.model.ChapterListItem
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.ui.compose.ExpressiveQuickFilterRow
import org.koitharu.kotatsu.list.ui.model.ListHeader
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.MissingChapters
import kotlin.math.roundToInt

private val ChapterSelectionCorner = 16.dp
private val ChapterSelectionInset = 10.dp
private val ChapterGridTileCorner = 18.dp

@Composable
internal fun ChaptersTabContent(
	items: List<ListModel>,
	quickFilter: List<ChipsView.ChipModel>,
	isGridView: Boolean,
	isReversed: Boolean,
	isLoading: Boolean,
	emptyReason: EmptyMangaReason?,
	searchQuery: String,
	selectedIds: Set<Long>,
	scrollToTopTrigger: Int,
	startInset: Dp,
	endInset: Dp,
	bottomInset: Dp,
	imageLoader: ImageLoader,
	onChapterClick: (ChapterListItem) -> Unit,
	onChapterLongClick: (ChapterListItem) -> Unit,
	onBranchSelected: (String?) -> Unit,
) {
	val context = LocalContext.current
	val density = LocalDensity.current
	val nestedScrollInterop = rememberNestedScrollInteropConnection()
	val listState = rememberLazyListState()
	val gridState = rememberLazyGridState()
	val chapterRowHeightPx = with(density) { dimensionResource(R.dimen.chapter_list_item_height).toPx() }
	val chapterGridWidthPx = with(density) { dimensionResource(R.dimen.chapter_grid_width).toPx() }
	var measuredWidthPx by remember { mutableIntStateOf(0) }
	val gridColumns = remember(measuredWidthPx, chapterGridWidthPx) {
		if (measuredWidthPx <= 0 || chapterGridWidthPx <= 0f) {
			4
		} else {
			(measuredWidthPx / chapterGridWidthPx).roundToInt().coerceAtLeast(2)
		}
	}

	// Scroll once on initial load so the current chapter sits comfortably near the top.
	var hasInitialScrolled by rememberSaveable { mutableStateOf(false) }
	LaunchedEffect(items, isGridView) {
		if (!hasInitialScrolled && items.isNotEmpty()) {
			hasInitialScrolled = true
			val target = items.indexOfFirst { it is ChapterListItem && it.isCurrent } - 1
			if (target > 0) {
				val offset = (chapterRowHeightPx * 0.6f).roundToInt()
				if (isGridView) {
					gridState.scrollToItem(target, 0)
				} else {
					listState.scrollToItem(target, -offset)
				}
			}
		}
	}

	// Keep the scrollbar where it was when toggling reverse instead of chasing the anchor item
	// all the way to the opposite end of the list. Capture synchronously before layout reacts.
	val reverseTracker = remember {
		object {
			var lastReversed = isReversed
			var pendingScroll: Pair<Int, Int>? = null
		}
	}
	if (isReversed != reverseTracker.lastReversed) {
		reverseTracker.lastReversed = isReversed
		reverseTracker.pendingScroll = if (isGridView) {
			gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset
		} else {
			listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
		}
	}
	LaunchedEffect(items) {
		val saved = reverseTracker.pendingScroll
		if (saved != null && items.isNotEmpty()) {
			reverseTracker.pendingScroll = null
			val idx = saved.first.coerceIn(0, items.lastIndex)
			if (isGridView) {
				gridState.scrollToItem(idx, saved.second)
			} else {
				listState.scrollToItem(idx, saved.second)
			}
		}
	}

	// Tap active tab to smoothly return to top.
	var handledScrollTrigger by remember { mutableIntStateOf(scrollToTopTrigger) }
	LaunchedEffect(scrollToTopTrigger) {
		if (scrollToTopTrigger != handledScrollTrigger) {
			handledScrollTrigger = scrollToTopTrigger
			if (isGridView) {
				gridState.animateScrollToItem(0)
			} else {
				listState.animateScrollToItem(0)
			}
		}
	}

	val bottomPad = bottomInset + 16.dp
	val showEmptySearch = !isLoading && emptyReason == null && items.isEmpty() && searchQuery.isNotEmpty()
	val isSelecting = selectedIds.isNotEmpty()
	val motion = MaterialTheme.motionScheme

	Column(modifier = Modifier.fillMaxSize()) {
		AnimatedVisibility(
			visible = quickFilter.isNotEmpty() && !isSelecting,
			enter = fadeIn(motion.fastEffectsSpec()) + expandVertically(motion.fastSpatialSpec()),
			exit = fadeOut(motion.fastEffectsSpec()) + shrinkVertically(motion.fastSpatialSpec()),
		) {
			ExpressiveQuickFilterRow(
				chips = quickFilter,
				imageLoader = imageLoader,
				onFilterOptionClick = { option ->
					if (option is ListFilterOption.Branch) {
						onBranchSelected(option.titleText)
					}
				},
				startPadding = startInset + ListMarginStart,
				endPadding = endInset + ListMarginEnd,
				topPadding = 2.dp,
				bottomPadding = 8.dp,
			)
		}

		val sections = rememberSheetSections(items)
		Box(
			modifier = Modifier
				.weight(1f)
				.fillMaxWidth()
				.onSizeChanged { measuredWidthPx = it.width }
				.nestedScroll(nestedScrollInterop),
		) {
			if (isGridView) {
				val pinnedHeader = rememberPinnedHeaderState(gridState, sections)
				LazyVerticalGrid(
					columns = GridCells.Fixed(gridColumns),
					state = gridState,
					contentPadding = PaddingValues(
						start = startInset + ListMarginStart,
						end = endInset + ListMarginEnd,
						top = 4.dp,
						bottom = bottomPad,
					),
					horizontalArrangement = Arrangement.spacedBy(8.dp),
					verticalArrangement = Arrangement.spacedBy(8.dp),
					modifier = Modifier
						.fillMaxSize()
						.clipBelowPinnedHeader(pinnedHeader, ChapterGridTileCorner, startInset + ListMarginStart, endInset + ListMarginEnd),
				) {
					items(
						count = items.size,
						key = { index -> chapterModelKey(items[index], index) },
						span = { index ->
							if (items[index] is ChapterListItem) GridItemSpan(1) else GridItemSpan(maxLineSpan)
						},
						contentType = { index -> chapterModelType(items[index], isGrid = true) },
					) { index ->
						when (val model = items[index]) {
							is ListHeader -> SheetSectionHeader(
								title = model.getText(context).toString(),
								isFirst = index == 0,
								horizontalPadding = 4.dp,
							)

							is MissingChapters -> MissingChaptersRow(
								count = model.count,
								horizontalPadding = 4.dp,
							)

							is ChapterListItem -> ChapterGridTile(
								item = model,
								isSelected = model.chapter.id in selectedIds,
								isSelecting = isSelecting,
								onClick = { onChapterClick(model) },
								onLongClick = { onChapterLongClick(model) },
							)
						}
					}
				}

				PinnedSheetHeader(pinnedHeader, items, startInset + ListMarginStart + 4.dp, endInset + ListMarginEnd + 4.dp)
				ComposeFastScroller(
					gridState = gridState,
					totalItemsCount = items.size,
					sectionTitleAt = { targetIndex -> findChapterSectionTitle(items, targetIndex, context) },
					pinnedHeader = pinnedHeader,
					endInset = endInset,
					enabled = items.isNotEmpty(),
				)
			} else {
				val pinnedHeader = rememberPinnedHeaderState(listState, sections)
				LazyColumn(
					state = listState,
					contentPadding = PaddingValues(
						start = startInset,
						end = endInset,
						top = 4.dp,
						bottom = bottomPad,
					),
					modifier = Modifier
						.fillMaxSize()
						.clipBelowPinnedHeader(pinnedHeader, ChapterSelectionCorner, startInset + ListMarginStart, endInset + ListMarginEnd),
				) {
					items(
						count = items.size,
						key = { index -> chapterModelKey(items[index], index) },
						contentType = { index -> chapterModelType(items[index], isGrid = false) },
					) { index ->
						when (val model = items[index]) {
							is ListHeader -> SheetSectionHeader(
								title = model.getText(context).toString(),
								isFirst = index == 0,
								horizontalPadding = 20.dp,
							)

							is MissingChapters -> MissingChaptersRow(
								count = model.count,
								horizontalPadding = 20.dp,
							)

							is ChapterListItem -> {
								val isSelected = model.chapter.id in selectedIds
								val prevSelected = isSelected && (items.getOrNull(index - 1) as? ChapterListItem)
									?.let { it.chapter.id in selectedIds } == true
								val nextSelected = isSelected && (items.getOrNull(index + 1) as? ChapterListItem)
									?.let { it.chapter.id in selectedIds } == true
								ChapterListRow(
									item = model,
									isSelected = isSelected,
									isSelecting = isSelecting,
									hasSelectedAbove = prevSelected,
									hasSelectedBelow = nextSelected,
									onClick = { onChapterClick(model) },
									onLongClick = { onChapterLongClick(model) },
								)
							}
						}
					}
				}

				PinnedSheetHeader(pinnedHeader, items, startInset + 20.dp, endInset + 20.dp)
				ComposeFastScroller(
					listState = listState,
					totalItemsCount = items.size,
					sectionTitleAt = { targetIndex -> findChapterSectionTitle(items, targetIndex, context) },
					pinnedHeader = pinnedHeader,
					endInset = endInset,
					enabled = items.isNotEmpty(),
				)
			}

			if (isLoading && items.isEmpty()) {
				LoadingIndicator(modifier = Modifier.align(Alignment.Center))
			} else if (emptyReason != null) {
				SheetEmptyState(
					iconRes = R.drawable.ic_list,
					title = stringResource(emptyReason.msgResId),
					modifier = Modifier.align(Alignment.Center),
				)
			} else if (showEmptySearch) {
				SheetEmptyState(
					iconRes = R.drawable.ic_search,
					title = stringResource(R.string.nothing_found),
					modifier = Modifier.align(Alignment.Center),
				)
			}
		}
	}
}

/**
 * Open-canvas chapter row sitting directly on the sheet surface (no per-chapter card/segment).
 * Current chapter gets a crisp vertical primary accent pill and emphasized typography; unread rows
 * stand out cleanly over muted read rows; multi-selection merges adjacent rows cleanly.
 */
@Composable
private fun ChapterListRow(
	item: ChapterListItem,
	isSelected: Boolean,
	isSelecting: Boolean,
	hasSelectedAbove: Boolean,
	hasSelectedBelow: Boolean,
	onClick: () -> Unit,
	onLongClick: () -> Unit,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val haptic = rememberHapticEffect()
	val currentOnLongClick by rememberUpdatedState(onLongClick)
	val interactionSource = remember { MutableInteractionSource() }

	val title = remember(item.chapter.id, item.chapter.title, item.chapter.number) {
		item.getTitle(context.resources)
	}
	val description = item.description

	val titleColor = when {
		item.isCurrent -> colors.primary
		item.isUnread -> colors.onSurface
		else -> colors.onSurfaceVariant.copy(alpha = 0.48f)
	}
	val subtitleColor = when {
		item.isCurrent -> colors.primary.copy(alpha = 0.85f)
		item.isUnread -> colors.onSurfaceVariant
		else -> colors.onSurfaceVariant.copy(alpha = 0.42f)
	}
	val downloadedTint = when {
		item.isCurrent -> colors.primary
		item.isUnread -> colors.onSurfaceVariant
		else -> colors.onSurfaceVariant.copy(alpha = 0.45f)
	}

	val selectionFill = colors.primaryContainer.copy(alpha = 0.45f)
	val selectionStroke = colors.primary

	Row(
		modifier = Modifier
			.fillMaxWidth()
			.heightIn(min = 60.dp)
			.drawMergedChapterSelection(
				isSelected = isSelected,
				hasSelectedAbove = hasSelectedAbove,
				hasSelectedBelow = hasSelectedBelow,
				fillColor = selectionFill,
				strokeColor = selectionStroke,
			)
			.pointerInput(item.chapter.id) {
				awaitPointerEventScope {
					while (true) {
						val event = awaitPointerEvent()
						if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
							event.changes.forEach { it.consume() }
							currentOnLongClick()
						}
					}
				}
			}
			.combinedClickable(
				interactionSource = interactionSource,
				indication = null,
				hapticFeedbackEnabled = false,
				onClick = onClick,
				onLongClick = {
					haptic(HapticEffect.LONG_PRESS)
					onLongClick()
				},
			)
			.then(
				if (!isSelecting && !isSelected) {
					Modifier.indication(interactionSource, LocalIndication.current)
				} else {
					Modifier
				},
			)
			.padding(horizontal = 20.dp, vertical = 10.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		if (item.isCurrent) {
			Box(
				modifier = Modifier
					.padding(end = 12.dp)
					.size(width = 4.dp, height = 28.dp)
					.clip(CircleShape)
					.background(colors.primary),
			)
		}

		Column(modifier = Modifier.weight(1f)) {
			Row(
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(8.dp),
			) {
				if (item.isNew && item.isUnread && !item.isCurrent) {
					Box(
						modifier = Modifier
							.size(7.dp)
							.clip(CircleShape)
							.background(colors.primary),
					)
				}
				Text(
					text = title,
					style = if (item.isCurrent) {
						MaterialTheme.typography.bodyLarge.copy(fontSize = 16.5.sp)
					} else {
						MaterialTheme.typography.bodyLarge
					},
					fontWeight = when {
						item.isCurrent -> FontWeight.Bold
						item.isUnread -> FontWeight.Medium
						else -> FontWeight.Normal
					},
					color = titleColor,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
			if (!description.isNullOrEmpty()) {
				Spacer(Modifier.height(2.dp))
				Text(
					text = description,
					style = MaterialTheme.typography.bodySmall,
					fontWeight = if (item.isCurrent) FontWeight.Medium else FontWeight.Normal,
					color = subtitleColor,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
		}

		if (item.isBookmarked) {
			Spacer(Modifier.width(10.dp))
			Icon(
				painter = painterResource(R.drawable.ic_bookmark),
				contentDescription = stringResource(R.string.bookmarks),
				tint = colors.primary,
				modifier = Modifier.size(18.dp),
			)
		}
		if (item.isDownloaded) {
			Spacer(Modifier.width(10.dp))
			Icon(
				painter = painterResource(R.drawable.ic_storage),
				contentDescription = stringResource(R.string.downloaded),
				tint = downloadedTint,
				modifier = Modifier.size(18.dp),
			)
		}
	}
}

private fun Modifier.drawMergedChapterSelection(
	isSelected: Boolean,
	hasSelectedAbove: Boolean,
	hasSelectedBelow: Boolean,
	fillColor: Color,
	strokeColor: Color,
): Modifier {
	if (!isSelected) return this
	return drawWithContent {
		val insetX = ChapterSelectionInset.toPx()
		val radius = ChapterSelectionCorner.toPx()
		val strokeW = 1.5.dp.toPx()
		val left = insetX
		val right = size.width - insetX
		val top = if (hasSelectedAbove) 0f else strokeW * 0.5f
		val bottom = if (hasSelectedBelow) size.height else size.height - strokeW * 0.5f
		val topR = if (hasSelectedAbove) CornerRadius.Zero else CornerRadius(radius, radius)
		val bottomR = if (hasSelectedBelow) CornerRadius.Zero else CornerRadius(radius, radius)

		val fillPath = Path().apply {
			addRoundRect(
				RoundRect(
					rect = Rect(left, top, right, bottom),
					topLeft = topR,
					topRight = topR,
					bottomRight = bottomR,
					bottomLeft = bottomR,
				),
			)
		}
		drawPath(fillPath, color = fillColor)

		drawContent()

		val strokePath = Path().apply {
			when {
				!hasSelectedAbove && !hasSelectedBelow -> {
					addRoundRect(
						RoundRect(
							rect = Rect(left, top, right, bottom),
							cornerRadius = CornerRadius(radius, radius),
						),
					)
				}

				!hasSelectedAbove && hasSelectedBelow -> {
					moveTo(left, bottom)
					lineTo(left, top + radius)
					arcTo(Rect(left, top, left + 2 * radius, top + 2 * radius), 180f, 90f, false)
					lineTo(right - radius, top)
					arcTo(Rect(right - 2 * radius, top, right, top + 2 * radius), 270f, 90f, false)
					lineTo(right, bottom)
				}

				hasSelectedAbove && !hasSelectedBelow -> {
					moveTo(left, top)
					lineTo(left, bottom - radius)
					arcTo(Rect(left, bottom - 2 * radius, left + 2 * radius, bottom), 180f, -90f, false)
					lineTo(right - radius, bottom)
					arcTo(Rect(right - 2 * radius, bottom - 2 * radius, right, bottom), 90f, -90f, false)
					lineTo(right, top)
				}

				else -> {
					moveTo(left, top)
					lineTo(left, bottom)
					moveTo(right, top)
					lineTo(right, bottom)
				}
			}
		}
		drawPath(strokePath, color = strokeColor, style = Stroke(width = strokeW))
	}
}

@Composable
private fun ChapterGridTile(
	item: ChapterListItem,
	isSelected: Boolean,
	isSelecting: Boolean,
	onClick: () -> Unit,
	onLongClick: () -> Unit,
) {
	val colors = MaterialTheme.colorScheme
	val haptic = rememberHapticEffect()
	val currentOnLongClick by rememberUpdatedState(onLongClick)
	val interactionSource = remember { MutableInteractionSource() }
	val shape = RoundedCornerShape(ChapterGridTileCorner)

	val containerColor = when {
		item.isCurrent && isSelected -> colors.primaryContainer
		item.isCurrent -> colors.primary
		item.isUnread -> colors.surfaceContainer
		else -> colors.surfaceContainer.copy(alpha = 0.55f)
	}
	val textColor = when {
		item.isCurrent && isSelected -> colors.onPrimaryContainer
		item.isCurrent -> colors.onPrimary
		item.isUnread -> colors.onSurface
		else -> colors.onSurfaceVariant.copy(alpha = 0.48f)
	}
	val bookmarkTint = if (item.isCurrent && !isSelected) colors.onPrimary else colors.primary
	val downloadedTint = when {
		item.isCurrent && isSelected -> colors.onPrimaryContainer.copy(alpha = 0.85f)
		item.isCurrent -> colors.onPrimary.copy(alpha = 0.85f)
		item.isUnread -> colors.onSurfaceVariant
		else -> colors.onSurfaceVariant.copy(alpha = 0.45f)
	}

	Box(
		modifier = Modifier
			.fillMaxWidth()
			.aspectRatio(1f)
			.clip(shape)
			.background(containerColor)
			.then(
				if (isSelected) {
					Modifier
						.then(
							if (item.isCurrent) Modifier else Modifier.background(colors.primary.copy(alpha = 0.22f)),
						)
						.border(2.dp, colors.primary, shape)
				} else {
					Modifier
				},
			)
			.pointerInput(item.chapter.id) {
				awaitPointerEventScope {
					while (true) {
						val event = awaitPointerEvent()
						if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
							event.changes.forEach { it.consume() }
							currentOnLongClick()
						}
					}
				}
			}
			.combinedClickable(
				interactionSource = interactionSource,
				indication = null,
				hapticFeedbackEnabled = false,
				onClick = onClick,
				onLongClick = {
					haptic(HapticEffect.LONG_PRESS)
					onLongClick()
				},
			)
			.then(
				if (!isSelecting && !isSelected) {
					Modifier.indication(interactionSource, LocalIndication.current)
				} else {
					Modifier
				},
			),
	) {
		Text(
			text = item.chapter.numberString() ?: "?",
			style = MaterialTheme.typography.titleMedium,
			fontWeight = if (item.isCurrent) FontWeight.Bold else FontWeight.SemiBold,
			color = textColor,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
			textAlign = TextAlign.Center,
			modifier = Modifier
				.align(Alignment.Center)
				.padding(horizontal = 6.dp),
		)

		if (item.isNew && item.isUnread && !item.isCurrent) {
			Box(
				modifier = Modifier
					.align(Alignment.TopEnd)
					.padding(8.dp)
					.size(7.dp)
					.clip(CircleShape)
					.background(colors.primary),
			)
		}

		if (item.isDownloaded || item.isBookmarked) {
			Row(
				modifier = Modifier
					.align(Alignment.BottomEnd)
					.padding(6.dp),
				horizontalArrangement = Arrangement.spacedBy(3.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				if (item.isDownloaded) {
					Icon(
						painter = painterResource(R.drawable.ic_save_ok),
						contentDescription = stringResource(R.string.downloaded),
						tint = downloadedTint,
						modifier = Modifier.size(13.dp),
					)
				}
				if (item.isBookmarked) {
					Icon(
						painter = painterResource(R.drawable.ic_bookmark),
						contentDescription = stringResource(R.string.bookmarks),
						tint = bookmarkTint,
						modifier = Modifier.size(13.dp),
					)
				}
			}
		}
	}
}

/** Where the volume and chapter titles of a sheet's list are, for [PinnedSheetHeader]. */
@Composable
internal fun rememberSheetSections(items: List<ListModel>): List<PinnedSection> = remember(items) {
	items.mapIndexedNotNull { index, item ->
		if (item is ListHeader) PinnedSection(index, topGap = if (index == 0) 0.dp else 10.dp) else null
	}
}

@Composable
internal fun BoxScope.PinnedSheetHeader(
	state: PinnedHeaderState,
	items: List<ListModel>,
	startPadding: Dp,
	endPadding: Dp,
) {
	val context = LocalContext.current
	PinnedHeader(state, Modifier.padding(start = startPadding, end = endPadding)) { index ->
		(items.getOrNull(index) as? ListHeader)?.let {
			SheetSectionHeader(title = it.getText(context).toString(), isFirst = true, horizontalPadding = 0.dp)
		}
	}
}

@Composable
internal fun SheetSectionHeader(
	title: String,
	isFirst: Boolean,
	horizontalPadding: Dp,
) {
	Text(
		text = title,
		style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp, lineHeight = 20.sp),
		fontWeight = FontWeight.SemiBold,
		color = MaterialTheme.colorScheme.primary,
		maxLines = 1,
		overflow = TextOverflow.Ellipsis,
		modifier = Modifier
			.fillMaxWidth()
			.padding(
				start = horizontalPadding,
				end = horizontalPadding,
				top = if (isFirst) 6.dp else 16.dp,
				bottom = 6.dp,
			),
	)
}

@Composable
private fun MissingChaptersRow(
	count: Int,
	horizontalPadding: Dp,
) {
	val colors = MaterialTheme.colorScheme
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.padding(horizontal = horizontalPadding, vertical = 10.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Box(
			modifier = Modifier
				.weight(1f)
				.height(1.dp)
				.background(colors.outlineVariant.copy(alpha = 0.6f)),
		)
		Surface(
			shape = CircleShape,
			color = colors.surfaceContainerHigh,
			modifier = Modifier.padding(horizontal = 12.dp),
		) {
			Text(
				text = pluralStringResource(R.plurals.missing_chapters, count, count),
				style = MaterialTheme.typography.labelMedium,
				fontWeight = FontWeight.SemiBold,
				color = colors.primary,
				maxLines = 1,
				modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
			)
		}
		Box(
			modifier = Modifier
				.weight(1f)
				.height(1.dp)
				.background(colors.outlineVariant.copy(alpha = 0.6f)),
		)
	}
}

@Composable
internal fun SheetEmptyState(
	iconRes: Int,
	title: String,
	subtitle: String? = null,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	Column(
		modifier = modifier.padding(horizontal = 32.dp, vertical = 24.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
		verticalArrangement = Arrangement.Center,
	) {
		Box(
			modifier = Modifier
				.size(56.dp)
				.clip(CircleShape)
				.background(colors.surfaceContainerHigh),
			contentAlignment = Alignment.Center,
		) {
			Icon(
				painter = painterResource(iconRes),
				contentDescription = null,
				tint = colors.onSurfaceVariant,
				modifier = Modifier.size(26.dp),
			)
		}
		Spacer(Modifier.height(14.dp))
		Text(
			text = title,
			style = MaterialTheme.typography.titleMedium,
			fontWeight = FontWeight.SemiBold,
			color = colors.onSurface,
			textAlign = TextAlign.Center,
		)
		if (!subtitle.isNullOrEmpty()) {
			Spacer(Modifier.height(6.dp))
			Text(
				text = subtitle,
				style = MaterialTheme.typography.bodyMedium,
				color = colors.onSurfaceVariant,
				textAlign = TextAlign.Center,
			)
		}
	}
}

private fun chapterModelKey(model: ListModel, index: Int): Any = when (model) {
	is ChapterListItem -> "ch:${model.chapter.id}"
	is ListHeader -> "hdr:${model.hashCode()}:$index"
	is MissingChapters -> model.id
	else -> "other:$index"
}

private fun chapterModelType(model: ListModel, isGrid: Boolean): String = when (model) {
	is ChapterListItem -> if (isGrid) "chapter_grid" else "chapter_list"
	is ListHeader -> "header"
	is MissingChapters -> "missing"
	else -> "other"
}

private fun findChapterSectionTitle(items: List<ListModel>, position: Int, context: Context): String? {
	val volume = (position downTo 0).firstNotNullOfOrNull { items.getOrNull(it) as? ListHeader }?.getText(context)
	val chapter = (items.getOrNull(position) as? ChapterListItem)?.chapter?.numberString()?.let { "#$it" }
	return listOfNotNull(volume, chapter).joinToString(" • ")
}
