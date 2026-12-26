package org.koitharu.kotatsu.details.ui.pager

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.transformations
import coil3.size.Size
import kotlinx.coroutines.flow.distinctUntilChanged
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.bookmarks.domain.Bookmark
import org.koitharu.kotatsu.bookmarks.domain.highlightText
import org.koitharu.kotatsu.core.ui.image.TrimTransformation
import org.koitharu.kotatsu.core.ui.list.clipBelowPinnedHeader
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.ui.list.rememberPinnedHeaderState
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.bookmarkExtra
import org.koitharu.kotatsu.core.util.ext.coverCrossfade
import org.koitharu.kotatsu.core.util.ext.decodeRegion
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.details.ui.pager.pages.PageThumbnail
import org.koitharu.kotatsu.list.ui.GridColumns
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ListHeader
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState
import kotlin.math.roundToInt

private const val PAGE_COVER_ASPECT_RATIO = 13f / 18f
private val ThumbnailCardCorner = 16.dp
private val HighlightCardCorner = 18.dp
private const val PAGINATION_THRESHOLD = 3

@Composable
internal fun PagesTabContent(
	items: List<ListModel>,
	gridScale: Float,
	isLoading: Boolean,
	isLoadingUp: Boolean,
	isLoadingDown: Boolean,
	emptyReason: EmptyMangaReason?,
	selectedIds: Set<Long>,
	scrollToTopTrigger: Int,
	startInset: Dp,
	endInset: Dp,
	bottomInset: Dp,
	imageLoader: ImageLoader,
	onGridWidthChanged: (Int) -> Unit,
	onPageClick: (PageThumbnail) -> Unit,
	onPageLongClick: (PageThumbnail) -> Unit,
	onLoadPrevChapter: () -> Unit,
	onLoadNextChapter: () -> Unit,
) {
	val context = LocalContext.current
	val density = LocalDensity.current
	val nestedScrollInterop = rememberNestedScrollInteropConnection()
	val gridState = rememberLazyGridState()
	val currentOnLoadPrev by rememberUpdatedState(onLoadPrevChapter)
	val currentOnLoadNext by rememberUpdatedState(onLoadNextChapter)

	var measuredWidthPx by remember { mutableIntStateOf(0) }
	val columns = remember(measuredWidthPx, gridScale) {
		val width = measuredWidthPx.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels
		GridColumns.columnsFor(context.resources, width, gridScale)
	}
	val preferredGridWidth = remember(context) {
		context.resources.getDimensionPixelSize(R.dimen.preferred_grid_width)
	}
	val thumbSize = remember(preferredGridWidth) {
		Size(preferredGridWidth, (preferredGridWidth / 13f * 18f).toInt())
	}
	val initialOffsetPx = with(density) {
		(dimensionResource(R.dimen.manga_list_details_item_height).toPx() * 0.6f).roundToInt()
	}

	// Scroll to the active reading page once thumbnails first load.
	var hasInitialScrolled by rememberSaveable { mutableStateOf(false) }
	LaunchedEffect(items, columns) {
		if (!hasInitialScrolled && items.isNotEmpty()) {
			hasInitialScrolled = true
			val pos = items.indexOfFirst { it is PageThumbnail && it.isCurrent }
			if (pos > columns + 1) {
				gridState.scrollToItem(pos, -initialOffsetPx)
			}
		}
	}

	// Bidirectional infinite scroll matching BoundsScrollListener(3, 3).
	LaunchedEffect(gridState, hasInitialScrolled) {
		if (!hasInitialScrolled) return@LaunchedEffect
		snapshotFlow {
			val info = gridState.layoutInfo
			val visible = info.visibleItemsInfo
			val first = visible.firstOrNull()?.index ?: -1
			val last = visible.lastOrNull()?.index ?: -1
			Triple(first, last, info.totalItemsCount)
		}.distinctUntilChanged().collect { (first, last, total) ->
			if (total <= 0 || first < 0 || last < 0) return@collect
			if (first <= PAGINATION_THRESHOLD) {
				currentOnLoadPrev()
			}
			if (last >= total - 1 - PAGINATION_THRESHOLD) {
				currentOnLoadNext()
			}
		}
	}

	var handledScrollTrigger by remember { mutableIntStateOf(scrollToTopTrigger) }
	LaunchedEffect(scrollToTopTrigger) {
		if (scrollToTopTrigger != handledScrollTrigger) {
			handledScrollTrigger = scrollToTopTrigger
			gridState.animateScrollToItem(0)
		}
	}

	val bottomPad = bottomInset + 16.dp
	val isSelecting = selectedIds.isNotEmpty()

	Box(
		modifier = Modifier
			.fillMaxSize()
			.onSizeChanged {
				measuredWidthPx = it.width
				if (it.width > 0) onGridWidthChanged(it.width)
			}
			.nestedScroll(nestedScrollInterop),
	) {
		if (emptyReason == null) {
			val pinnedHeader = rememberPinnedHeaderState(gridState, rememberSheetSections(items))
			LazyVerticalGrid(
				columns = GridCells.Fixed(columns),
				state = gridState,
				contentPadding = PaddingValues(
					start = startInset + ListMarginStart,
					end = endInset + ListMarginEnd,
					top = 4.dp,
					bottom = bottomPad,
				),
				horizontalArrangement = Arrangement.spacedBy(10.dp),
				verticalArrangement = Arrangement.spacedBy(10.dp),
				modifier = Modifier
					.fillMaxSize()
					.clipBelowPinnedHeader(pinnedHeader, ThumbnailCardCorner, startInset + ListMarginStart, endInset + ListMarginEnd),
			) {
				items(
					count = items.size,
					key = { index -> pageModelKey(items[index], index) },
					span = { index ->
						if (items[index] is PageThumbnail) GridItemSpan(1) else GridItemSpan(maxLineSpan)
					},
					contentType = { index -> pageModelType(items[index]) },
				) { index ->
					when (val model = items[index]) {
						is ListHeader -> SheetSectionHeader(
							title = model.getText(context).toString(),
							isFirst = index == 0,
							horizontalPadding = 4.dp,
						)

						is PageThumbnail -> PageThumbnailCard(
							item = model,
							isSelected = model.page.id in selectedIds,
							isSelecting = isSelecting,
							thumbSize = thumbSize,
							imageLoader = imageLoader,
							onClick = { onPageClick(model) },
							onLongClick = { onPageLongClick(model) },
						)
					}
				}
			}

			PinnedSheetHeader(pinnedHeader, items, startInset + ListMarginStart + 4.dp, endInset + ListMarginEnd + 4.dp)
			ComposeFastScroller(
				gridState = gridState,
				totalItemsCount = items.size,
				sectionTitleAt = { targetIndex -> findHeaderTitle(items, targetIndex, context) },
				pinnedHeader = pinnedHeader,
				endInset = endInset,
				enabled = items.isNotEmpty(),
			)
		}

		if (isLoading && items.isEmpty()) {
			LoadingIndicator(modifier = Modifier.align(Alignment.Center))
		} else if (emptyReason != null) {
			SheetEmptyState(
				iconRes = R.drawable.ic_grid_outline,
				title = stringResource(emptyReason.msgResId),
				modifier = Modifier.align(Alignment.Center),
			)
		}

		AnimatedVisibility(
			visible = isLoadingUp,
			enter = fadeIn(),
			exit = fadeOut(),
			modifier = Modifier
				.align(Alignment.TopCenter)
				.fillMaxWidth(),
		) {
			LinearProgressIndicator(
				modifier = Modifier.fillMaxWidth(),
				strokeCap = StrokeCap.Butt,
			)
		}

		AnimatedVisibility(
			visible = isLoadingDown,
			enter = fadeIn(),
			exit = fadeOut(),
			modifier = Modifier
				.align(Alignment.BottomCenter)
				.fillMaxWidth(),
		) {
			LinearProgressIndicator(
				modifier = Modifier.fillMaxWidth(),
				strokeCap = StrokeCap.Butt,
			)
		}
	}
}

@Composable
private fun PageThumbnailCard(
	item: PageThumbnail,
	isSelected: Boolean,
	isSelecting: Boolean,
	thumbSize: Size,
	imageLoader: ImageLoader,
	onClick: () -> Unit,
	onLongClick: () -> Unit,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val haptic = rememberHapticEffect()
	val currentOnLongClick by rememberUpdatedState(onLongClick)
	val interactionSource = remember { MutableInteractionSource() }
	val shape = RoundedCornerShape(ThumbnailCardCorner)

	val request = remember(item.page.id, item.page.url, thumbSize) {
		ImageRequest.Builder(context)
			.data(item.page.toMangaPage())
			.mangaSourceExtra(item.page.source)
			.decodeRegion(0)
			.transformations(TrimTransformation())
			.size(thumbSize)
			.coverCrossfade(context)
			.build()
	}

	Box(
		modifier = Modifier
			.fillMaxWidth()
			.aspectRatio(PAGE_COVER_ASPECT_RATIO)
			.clip(shape)
			.background(colors.surfaceContainer)
			.pointerInput(item.page.id) {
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
		AsyncImage(
			model = request,
			imageLoader = imageLoader,
			contentDescription = item.number.toString(),
			contentScale = ContentScale.Crop,
			modifier = Modifier.fillMaxSize(),
		)

		Surface(
			shape = CircleShape,
			color = if (item.isCurrent) {
				colors.primary
			} else {
				colors.surfaceContainerHighest.copy(alpha = 0.88f)
			},
			modifier = Modifier
				.align(Alignment.BottomEnd)
				.padding(6.dp)
				.defaultMinSize(minWidth = 26.dp, minHeight = 24.dp),
		) {
			Box(
				contentAlignment = Alignment.Center,
				modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
			) {
				Text(
					text = item.number.toString(),
					style = MaterialTheme.typography.labelMedium,
					fontWeight = if (item.isCurrent) FontWeight.Bold else FontWeight.SemiBold,
					color = if (item.isCurrent) colors.onPrimary else colors.onSurface,
					maxLines = 1,
					textAlign = TextAlign.Center,
				)
			}
		}

		if (isSelected) {
			Box(
				modifier = Modifier
					.fillMaxSize()
					.background(colors.primary.copy(alpha = 0.22f))
					.border(2.5.dp, colors.primary, shape),
			)
		}
	}
}

@Composable
internal fun BookmarksTabContent(
	items: List<ListModel>,
	gridScale: Float,
	isEpub: Boolean,
	selectedIds: Set<Long>,
	scrollToTopTrigger: Int,
	startInset: Dp,
	endInset: Dp,
	bottomInset: Dp,
	imageLoader: ImageLoader,
	onGridWidthChanged: (Int) -> Unit,
	onBookmarkClick: (Bookmark) -> Unit,
	onBookmarkLongClick: (Bookmark) -> Unit,
) {
	val context = LocalContext.current
	val nestedScrollInterop = rememberNestedScrollInteropConnection()
	val gridState = rememberLazyGridState()

	var measuredWidthPx by remember { mutableIntStateOf(0) }
	val columns = remember(measuredWidthPx, gridScale) {
		val width = measuredWidthPx.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels
		GridColumns.columnsFor(context.resources, width, gridScale)
	}
	val preferredGridWidth = remember(context) {
		context.resources.getDimensionPixelSize(R.dimen.preferred_grid_width)
	}
	val thumbSize = remember(preferredGridWidth) {
		Size(preferredGridWidth, (preferredGridWidth / 13f * 18f).toInt())
	}

	var handledScrollTrigger by remember { mutableIntStateOf(scrollToTopTrigger) }
	LaunchedEffect(scrollToTopTrigger) {
		if (scrollToTopTrigger != handledScrollTrigger) {
			handledScrollTrigger = scrollToTopTrigger
			gridState.animateScrollToItem(0)
		}
	}

	val isLoadingOnly = items.size == 1 && items[0] is LoadingState
	val emptyState = items.firstOrNull() as? EmptyState
	val hasContent = items.any { it is Bookmark }
	val bottomPad = bottomInset + 16.dp
	val isSelecting = selectedIds.isNotEmpty()

	Box(
		modifier = Modifier
			.fillMaxSize()
			.onSizeChanged {
				measuredWidthPx = it.width
				if (it.width > 0) onGridWidthChanged(it.width)
			}
			.nestedScroll(nestedScrollInterop),
	) {
		if (!isLoadingOnly && emptyState == null) {
			val pinnedHeader = rememberPinnedHeaderState(gridState, rememberSheetSections(items))
			LazyVerticalGrid(
				columns = GridCells.Fixed(columns),
				state = gridState,
				contentPadding = PaddingValues(
					start = startInset + ListMarginStart,
					end = endInset + ListMarginEnd,
					top = 4.dp,
					bottom = bottomPad,
				),
				horizontalArrangement = Arrangement.spacedBy(10.dp),
				verticalArrangement = Arrangement.spacedBy(10.dp),
				modifier = Modifier
					.fillMaxSize()
					.clipBelowPinnedHeader(pinnedHeader, ThumbnailCardCorner, startInset + ListMarginStart, endInset + ListMarginEnd),
			) {
				items(
					count = items.size,
					key = { index -> bookmarkModelKey(items[index], index) },
					span = { index ->
						if (items[index] is Bookmark) GridItemSpan(1) else GridItemSpan(maxLineSpan)
					},
					contentType = { index -> bookmarkModelType(items[index]) },
				) { index ->
					when (val model = items[index]) {
						is ListHeader -> SheetSectionHeader(
							title = model.getText(context).toString(),
							isFirst = index == 0,
							horizontalPadding = 4.dp,
						)

						is Bookmark -> BookmarkCard(
							item = model,
							isSelected = model.pageId in selectedIds,
							isSelecting = isSelecting,
							thumbSize = thumbSize,
							imageLoader = imageLoader,
							onClick = { onBookmarkClick(model) },
							onLongClick = { onBookmarkLongClick(model) },
						)
					}
				}
			}

			PinnedSheetHeader(pinnedHeader, items, startInset + ListMarginStart + 4.dp, endInset + ListMarginEnd + 4.dp)
			ComposeFastScroller(
				gridState = gridState,
				totalItemsCount = items.size,
				sectionTitleAt = { targetIndex -> findHeaderTitle(items, targetIndex, context) },
				pinnedHeader = pinnedHeader,
				endInset = endInset,
				enabled = hasContent,
			)
		}

		if (isLoadingOnly) {
			LoadingIndicator(modifier = Modifier.align(Alignment.Center))
		} else if (emptyState != null) {
			SheetEmptyState(
				iconRes = if (isEpub) R.drawable.ic_ink_highlighter else R.drawable.ic_bookmark,
				title = stringResource(emptyState.textPrimary),
				subtitle = if (emptyState.textSecondary != 0) stringResource(emptyState.textSecondary) else null,
				modifier = Modifier.align(Alignment.Center),
			)
		}
	}
}

/** Shared by the chapters sheet's Bookmarks tab and the Bookmarks page. */
@Composable
internal fun BookmarkCard(
	item: Bookmark,
	isSelected: Boolean,
	isSelecting: Boolean,
	thumbSize: Size,
	imageLoader: ImageLoader,
	onClick: () -> Unit,
	onLongClick: () -> Unit,
	modifier: Modifier = Modifier,
) = Box(modifier) {
	val highlight = item.highlightText
	if (highlight != null) {
		HighlightCard(highlight, item.pageId, isSelected, isSelecting, onClick, onLongClick)
	} else {
		BookmarkThumbCard(item, isSelected, isSelecting, thumbSize, imageLoader, onClick, onLongClick)
	}
}

@Composable
private fun BookmarkThumbCard(
	item: Bookmark,
	isSelected: Boolean,
	isSelecting: Boolean,
	thumbSize: Size,
	imageLoader: ImageLoader,
	onClick: () -> Unit,
	onLongClick: () -> Unit,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val haptic = rememberHapticEffect()
	val currentOnLongClick by rememberUpdatedState(onLongClick)
	val interactionSource = remember { MutableInteractionSource() }
	val shape = RoundedCornerShape(ThumbnailCardCorner)

	val request = remember(item.pageId, item.imageUrl, item.scroll, thumbSize) {
		ImageRequest.Builder(context)
			.data(item.toMangaPage())
			.decodeRegion(item.scroll)
			.bookmarkExtra(item)
			.size(thumbSize)
			.coverCrossfade(context)
			.build()
	}

	Box(
		modifier = Modifier
			.fillMaxWidth()
			.aspectRatio(PAGE_COVER_ASPECT_RATIO)
			.clip(shape)
			.background(colors.surfaceContainer)
			.pointerInput(item.pageId) {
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
		AsyncImage(
			model = request,
			imageLoader = imageLoader,
			contentDescription = null,
			contentScale = ContentScale.Crop,
			modifier = Modifier.fillMaxSize(),
		)

		val percentLabel = "${(item.percent.coerceIn(0f, 1f) * 100f).roundToInt()}%"
		Surface(
			shape = CircleShape,
			color = colors.surfaceContainerHighest.copy(alpha = 0.88f),
			modifier = Modifier
				.align(Alignment.BottomEnd)
				.padding(6.dp),
		) {
			Text(
				text = percentLabel,
				style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
				fontWeight = FontWeight.SemiBold,
				color = colors.onSurface,
				maxLines = 1,
				modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
			)
		}

		if (isSelected) {
			Box(
				modifier = Modifier
					.fillMaxSize()
					.background(colors.primary.copy(alpha = 0.22f))
					.border(2.5.dp, colors.primary, shape),
			)
		}
	}
}

@Composable
private fun HighlightCard(
	text: String,
	pageId: Long,
	isSelected: Boolean,
	isSelecting: Boolean,
	onClick: () -> Unit,
	onLongClick: () -> Unit,
) {
	val colors = MaterialTheme.colorScheme
	val haptic = rememberHapticEffect()
	val currentOnLongClick by rememberUpdatedState(onLongClick)
	val interactionSource = remember { MutableInteractionSource() }
	val shape = RoundedCornerShape(HighlightCardCorner)

	Box(
		modifier = Modifier
			.fillMaxWidth()
			.height(160.dp)
			.clip(shape)
			.background(colors.surfaceContainer)
			.pointerInput(pageId) {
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
			text = text,
			style = MaterialTheme.typography.bodyMedium,
			color = colors.onSurface,
			maxLines = 6,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier.padding(14.dp),
		)

		if (isSelected) {
			Box(
				modifier = Modifier
					.fillMaxSize()
					.background(colors.primary.copy(alpha = 0.22f))
					.border(2.5.dp, colors.primary, shape),
			)
		}
	}
}

private fun pageModelKey(model: ListModel, index: Int): Any = when (model) {
	is PageThumbnail -> "pg:${model.page.id}"
	is ListHeader -> "hdr:${model.hashCode()}"
	else -> "other:$index"
}

private fun pageModelType(model: ListModel): String = when (model) {
	is PageThumbnail -> "page_thumb"
	is ListHeader -> "header"
	else -> "other"
}

private fun bookmarkModelKey(model: ListModel, index: Int): Any = when (model) {
	is Bookmark -> "bm:${model.pageId}"
	is ListHeader -> "hdr:${model.hashCode()}"
	is LoadingState -> "loading"
	is EmptyState -> "empty"
	else -> "other:$index"
}

private fun bookmarkModelType(model: ListModel): String = when (model) {
	is Bookmark -> if (model.highlightText != null) "highlight" else "bookmark"
	is ListHeader -> "header"
	else -> "state"
}

private fun findHeaderTitle(items: List<ListModel>, position: Int, context: Context): String? {
	val clamped = position.coerceIn(0, items.lastIndex.coerceAtLeast(0))
	for (i in clamped downTo 0) {
		val item = items.getOrNull(i)
		if (item is ListHeader) {
			return item.getText(context)?.toString()
		}
	}
	return null
}
