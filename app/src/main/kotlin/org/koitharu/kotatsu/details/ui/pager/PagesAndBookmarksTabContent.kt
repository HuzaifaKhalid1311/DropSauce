package org.koitharu.kotatsu.details.ui.pager

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.nestedscroll.nestedScroll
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
import org.koitharu.kotatsu.core.os.NetworkState
import org.koitharu.kotatsu.core.ui.image.TrimTransformation
import org.koitharu.kotatsu.core.ui.list.clipBelowPinnedHeader
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.ui.list.rememberPinnedHeaderState
import org.koitharu.kotatsu.core.util.ext.bookmarkExtra
import org.koitharu.kotatsu.core.util.ext.coverCrossfade
import org.koitharu.kotatsu.core.util.ext.decodeRegion
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.details.ui.pager.pages.PageThumbnail
import org.koitharu.kotatsu.image.ui.StatusImage
import org.koitharu.kotatsu.list.ui.GridColumns
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ListHeader
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState
import kotlin.math.roundToInt

private const val PAGE_COVER_ASPECT_RATIO = 13f / 18f
private val ThumbnailCardCorner = 16.dp
private val HighlightCardCorner = 18.dp
private val SheetCardSpacing = 10.dp
private const val PAGINATION_THRESHOLD = 3

/** Shared by the chapters sheet's Pages tab and the page picker for covers, which also shows why a page didn't load. */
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
	onPageLongClick: ((PageThumbnail) -> Unit)?,
	onLoadPrevChapter: () -> Unit,
	onLoadNextChapter: () -> Unit,
	cardSpacing: Dp = SheetCardSpacing,
	networkState: NetworkState? = null,
) {
	val gridState = rememberLazyGridState()
	val currentOnLoadPrev by rememberUpdatedState(onLoadPrevChapter)
	val currentOnLoadNext by rememberUpdatedState(onLoadNextChapter)
	val initialOffsetPx = with(LocalDensity.current) {
		(dimensionResource(R.dimen.manga_list_details_item_height).toPx() * 0.6f).roundToInt()
	}
	var hasInitialScrolled by rememberSaveable { mutableStateOf(false) }

	// Loads more chapters near either end, also when the pages loaded so far don't fill the screen.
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

	SheetGridTab(gridState, gridScale, scrollToTopTrigger, onGridWidthChanged) { columns, thumbSize ->
		// Scroll to the active reading page once thumbnails first load.
		LaunchedEffect(items, columns) {
			if (!hasInitialScrolled && items.isNotEmpty()) {
				hasInitialScrolled = true
				val pos = items.indexOfFirst { it is PageThumbnail && it.isCurrent }
				if (pos > columns + 1) {
					gridState.scrollToItem(pos, -initialOffsetPx)
				}
			}
		}

		if (emptyReason == null) {
			SheetCardGrid(items, gridState, columns, startInset, endInset, bottomInset, cardSpacing) { model ->
				if (model is PageThumbnail) {
					PageThumbnailCard(
						item = model,
						isSelected = model.page.id in selectedIds,
						isSelecting = selectedIds.isNotEmpty(),
						thumbSize = thumbSize,
						imageLoader = imageLoader,
						networkState = networkState,
						onClick = { onPageClick(model) },
						onLongClick = onPageLongClick?.let { { it(model) } },
					)
				}
			}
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
	networkState: NetworkState?,
	onClick: () -> Unit,
	onLongClick: (() -> Unit)?,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme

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

	SheetGridCard(
		key = item.page.id,
		shape = RoundedCornerShape(ThumbnailCardCorner),
		isSelected = isSelected,
		isSelecting = isSelecting,
		onClick = onClick,
		onLongClick = onLongClick,
		modifier = Modifier.aspectRatio(PAGE_COVER_ASPECT_RATIO),
	) {
		if (networkState != null) {
			StatusImage(request, imageLoader, networkState, item.number.toString(), Modifier.fillMaxSize())
		} else {
			AsyncImage(
				model = request,
				imageLoader = imageLoader,
				contentDescription = item.number.toString(),
				contentScale = ContentScale.Crop,
				modifier = Modifier.fillMaxSize(),
			)
		}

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
	}
}

/** A card of the Pages and Bookmarks grids: its taps, and its look when picked. */
@Composable
private fun SheetGridCard(
	key: Any,
	shape: Shape,
	isSelected: Boolean,
	isSelecting: Boolean,
	onClick: () -> Unit,
	onLongClick: (() -> Unit)?,
	modifier: Modifier,
	content: @Composable BoxScope.() -> Unit,
) {
	val colors = MaterialTheme.colorScheme
	Box(
		modifier = Modifier
			.fillMaxWidth()
			.then(modifier)
			.clip(shape)
			.background(colors.surfaceContainer)
			.sheetItemClick(key, isSelecting || isSelected, onClick, onLongClick),
	) {
		content()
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
	val gridState = rememberLazyGridState()
	val isLoadingOnly = items.size == 1 && items[0] is LoadingState
	val emptyState = items.firstOrNull() as? EmptyState

	SheetGridTab(gridState, gridScale, scrollToTopTrigger, onGridWidthChanged) { columns, thumbSize ->
		if (!isLoadingOnly && emptyState == null) {
			SheetCardGrid(items, gridState, columns, startInset, endInset, bottomInset) { model ->
				if (model is Bookmark) {
					BookmarkCard(
						item = model,
						isSelected = model.pageId in selectedIds,
						isSelecting = selectedIds.isNotEmpty(),
						thumbSize = thumbSize,
						imageLoader = imageLoader,
						onClick = { onBookmarkClick(model) },
						onLongClick = { onBookmarkLongClick(model) },
					)
				}
			}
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

/** Frame of the Pages and Bookmarks tabs: works out how many cards fit in a row and scrolls to the top on request. */
@Composable
private fun SheetGridTab(
	gridState: LazyGridState,
	gridScale: Float,
	scrollToTopTrigger: Int,
	onGridWidthChanged: (Int) -> Unit,
	content: @Composable BoxScope.(columns: Int, thumbSize: Size) -> Unit,
) {
	val context = LocalContext.current
	var measuredWidthPx by remember { mutableIntStateOf(0) }
	val columns = remember(measuredWidthPx, gridScale) {
		val width = measuredWidthPx.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels
		GridColumns.columnsFor(context.resources, width, gridScale)
	}
	val thumbSize = remember(context) {
		val width = context.resources.getDimensionPixelSize(R.dimen.preferred_grid_width)
		Size(width, (width / 13f * 18f).toInt())
	}

	var handledScrollTrigger by remember { mutableIntStateOf(scrollToTopTrigger) }
	LaunchedEffect(scrollToTopTrigger) {
		if (scrollToTopTrigger != handledScrollTrigger) {
			handledScrollTrigger = scrollToTopTrigger
			gridState.animateScrollToItem(0)
		}
	}

	Box(
		modifier = Modifier
			.fillMaxSize()
			.onSizeChanged {
				measuredWidthPx = it.width
				if (it.width > 0) onGridWidthChanged(it.width)
			}
			.nestedScroll(rememberNestedScrollInteropConnection()),
	) {
		content(columns, thumbSize)
	}
}

/** The grid itself: a [card] for every page or bookmark, chapter titles that pin to the top, and the scrollbar. */
@Composable
private fun BoxScope.SheetCardGrid(
	items: List<ListModel>,
	gridState: LazyGridState,
	columns: Int,
	startInset: Dp,
	endInset: Dp,
	bottomInset: Dp,
	cardSpacing: Dp = SheetCardSpacing,
	card: @Composable (ListModel) -> Unit,
) {
	val context = LocalContext.current
	val startPad = startInset + ListMarginStart
	val endPad = endInset + ListMarginEnd
	val pinnedHeader = rememberPinnedHeaderState(gridState, rememberSheetSections(items))
	LazyVerticalGrid(
		columns = GridCells.Fixed(columns),
		state = gridState,
		contentPadding = PaddingValues(start = startPad, end = endPad, top = 4.dp, bottom = bottomInset + 16.dp),
		horizontalArrangement = Arrangement.spacedBy(cardSpacing),
		verticalArrangement = Arrangement.spacedBy(cardSpacing),
		modifier = Modifier
			.fillMaxSize()
			.clipBelowPinnedHeader(pinnedHeader, ThumbnailCardCorner, startPad, endPad),
	) {
		items(
			count = items.size,
			key = { index -> sheetModelKey(items[index], index) },
			span = { index -> GridItemSpan(if (items[index].isSheetCard) 1 else maxLineSpan) },
			contentType = { index -> sheetModelType(items[index]) },
		) { index ->
			when (val model = items[index]) {
				is ListHeader -> SheetSectionHeader(
					title = model.getText(context).toString(),
					isFirst = index == 0,
					horizontalPadding = 4.dp,
				)

				else -> card(model)
			}
		}
	}

	PinnedSheetHeader(pinnedHeader, items, startPad + 4.dp, endPad + 4.dp)
	ComposeFastScroller(
		gridState = gridState,
		totalItemsCount = items.size,
		sectionTitleAt = { targetIndex -> findHeaderTitle(items, targetIndex, context) },
		pinnedHeader = pinnedHeader,
		endInset = endInset,
		enabled = items.any { it.isSheetCard },
	)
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

	val request = remember(item.pageId, item.imageUrl, item.scroll, thumbSize) {
		ImageRequest.Builder(context)
			.data(item.toMangaPage())
			.decodeRegion(item.scroll)
			.bookmarkExtra(item)
			.size(thumbSize)
			.coverCrossfade(context)
			.build()
	}

	SheetGridCard(
		key = item.pageId,
		shape = RoundedCornerShape(ThumbnailCardCorner),
		isSelected = isSelected,
		isSelecting = isSelecting,
		onClick = onClick,
		onLongClick = onLongClick,
		modifier = Modifier.aspectRatio(PAGE_COVER_ASPECT_RATIO),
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
	SheetGridCard(
		key = pageId,
		shape = RoundedCornerShape(HighlightCardCorner),
		isSelected = isSelected,
		isSelecting = isSelecting,
		onClick = onClick,
		onLongClick = onLongClick,
		modifier = Modifier.height(160.dp),
	) {
		Text(
			text = text,
			style = MaterialTheme.typography.bodyMedium,
			color = MaterialTheme.colorScheme.onSurface,
			maxLines = 6,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier.padding(14.dp),
		)
	}
}

private val ListModel.isSheetCard: Boolean
	get() = this is PageThumbnail || this is Bookmark

private fun sheetModelKey(model: ListModel, index: Int): Any = when (model) {
	is PageThumbnail -> "pg:${model.page.id}"
	is Bookmark -> "bm:${model.pageId}"
	is ListHeader -> "hdr:${model.hashCode()}"
	else -> "other:$index"
}

private fun sheetModelType(model: ListModel): String = when (model) {
	is PageThumbnail -> "page_thumb"
	is Bookmark -> if (model.highlightText != null) "highlight" else "bookmark"
	is ListHeader -> "header"
	else -> "other"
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
