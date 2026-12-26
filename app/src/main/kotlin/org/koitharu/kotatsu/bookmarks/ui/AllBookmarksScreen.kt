package org.koitharu.kotatsu.bookmarks.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.size.Size
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.bookmarks.domain.Bookmark
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.compose.rememberCoordinatorBarScrollConnection
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.list.PinnedHeader
import org.koitharu.kotatsu.core.ui.list.PinnedSection
import org.koitharu.kotatsu.core.ui.list.clipBelowPinnedHeader
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.rememberPinnedHeaderState
import org.koitharu.kotatsu.details.ui.pager.BookmarkCard
import org.koitharu.kotatsu.history.ui.SectionSelectMark
import org.koitharu.kotatsu.list.ui.GridColumns
import org.koitharu.kotatsu.list.ui.compose.ExpressiveEmptyState
import org.koitharu.kotatsu.list.ui.compose.ExpressiveErrorState
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ErrorState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState

interface AllBookmarksActions {
	fun onBookmarkClick(item: Bookmark)
	fun onBookmarkLongClick(item: Bookmark)
	fun onSectionClick(section: BookmarkSection)
	fun onSectionLongClick(section: BookmarkSection)
}

private val ItemPlacementSpec = spring(
	dampingRatio = Spring.DampingRatioNoBouncy,
	stiffness = 620f,
	visibilityThreshold = IntOffset.VisibilityThreshold,
)
private val ItemFadeInSpec = spring<Float>(stiffness = Spring.StiffnessMedium)
private val ItemFadeOutSpec = tween<Float>(durationMillis = 120)

/** Bookmarks of every title, using the chapters sheet's bookmark cards. */
@Composable
internal fun AllBookmarksScreen(
	host: MovingContainerComposeHost,
	gridState: LazyGridState,
	items: List<ListModel>,
	gridScale: Float,
	selectedIds: Set<Long>,
	startInset: Dp,
	endInset: Dp,
	bottomInset: Dp,
	imageLoader: ImageLoader,
	actions: AllBookmarksActions,
) {
	val resources = LocalResources.current
	val coverPad = dimensionResource(R.dimen.grid_spacing_outer)
	val listPad = dimensionResource(R.dimen.list_spacing_normal)
	val cellSpacing = coverPad * 2
	val startPad = startInset + listPad + coverPad
	val endPad = endInset + ListMarginEnd + coverPad
	val bottomPad = bottomInset + listPad
	val isSelecting = selectedIds.isNotEmpty()
	val sections = remember(items) {
		items.mapIndexedNotNull { index, item ->
			if (item is BookmarkSection) PinnedSection(index, topGap = if (index == 0) 0.dp else 14.dp) else null
		}
	}
	val pinnedHeader = rememberPinnedHeaderState(gridState, sections)
	val titleHeader = @Composable { item: BookmarkSection, headerModifier: Modifier ->
		TitleHeader(
			title = item.manga.title,
			count = item.ids.size,
			selectedCount = if (isSelecting) item.ids.count { it in selectedIds } else 0,
			isSelecting = isSelecting,
			onClick = { actions.onSectionClick(item) },
			onLongClick = { actions.onSectionLongClick(item) },
			modifier = headerModifier,
		)
	}

	var size by remember { mutableStateOf(IntSize.Zero) }
	val columns = remember(size.width, gridScale, resources) {
		val width = size.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
		GridColumns.columnsFor(resources, width, gridScale)
	}
	val thumbSize = remember(resources) {
		val width = resources.getDimensionPixelSize(R.dimen.preferred_grid_width)
		Size(width, width * 18 / 13)
	}

	Box(
		modifier = Modifier
			.fillMaxSize()
			.onSizeChanged { size = it }
			.nestedScroll(rememberCoordinatorBarScrollConnection(host)),
	) {
		LazyVerticalGrid(
			columns = GridCells.Fixed(columns),
			state = gridState,
			contentPadding = PaddingValues(start = startPad, end = endPad, top = listPad, bottom = bottomPad),
			horizontalArrangement = Arrangement.spacedBy(cellSpacing),
			verticalArrangement = Arrangement.spacedBy(cellSpacing),
			modifier = Modifier
				.fillMaxSize()
				.clipBelowPinnedHeader(pinnedHeader, dimensionResource(R.dimen.cover_corner_large), startPad, endPad),
		) {
			items(
				count = items.size,
				key = { index ->
					when (val item = items[index]) {
						is Bookmark -> "${item.manga.id}:${item.pageId}"
						is BookmarkSection -> "title:${item.manga.id}"
						else -> "state"
					}
				},
				span = { index -> GridItemSpan(if (items[index] is Bookmark) 1 else maxLineSpan) },
				contentType = { index -> items[index]::class },
			) { index ->
				val itemModifier = Modifier.animateItem(ItemFadeInSpec, ItemPlacementSpec, ItemFadeOutSpec)
				when (val item = items[index]) {
					is BookmarkSection -> titleHeader(
						item,
						Modifier
							.padding(top = if (index == 0) 0.dp else 14.dp, bottom = 2.dp)
							.then(itemModifier),
					)

					is Bookmark -> BookmarkCard(
						item = item,
						isSelected = item.pageId in selectedIds,
						isSelecting = isSelecting,
						thumbSize = thumbSize,
						imageLoader = imageLoader,
						onClick = { actions.onBookmarkClick(item) },
						onLongClick = { actions.onBookmarkLongClick(item) },
						modifier = itemModifier,
					)

					else -> Box(
						modifier = Modifier
							.fillMaxWidth()
							.defaultMinSize(minHeight = with(LocalDensity.current) { (size.height * 0.68f).toDp() }),
						contentAlignment = Alignment.Center,
					) {
						when (item) {
							is LoadingState -> LoadingIndicator()
							is EmptyState -> ExpressiveEmptyState(item, onActionClick = {})
							is ErrorState -> ExpressiveErrorState(item)
						}
					}
				}
			}
		}

		PinnedHeader(pinnedHeader, Modifier.padding(start = startPad, end = endPad, bottom = 2.dp)) { index ->
			(items.getOrNull(index) as? BookmarkSection)?.let { titleHeader(it, Modifier) }
		}

		ComposeFastScroller(
			gridState = gridState,
			totalItemsCount = items.size,
			sectionTitleAt = { target ->
				(target.coerceAtMost(items.lastIndex) downTo 0)
					.firstNotNullOfOrNull { (items[it] as? BookmarkSection)?.manga?.title }
			},
			pinnedHeader = pinnedHeader,
			endInset = endInset,
			enabled = items.firstOrNull() is BookmarkSection,
		)
	}
}

/** Same look as History's date headers, but it opens the title instead of folding. */
@Composable
private fun TitleHeader(
	title: String,
	count: Int,
	selectedCount: Int,
	isSelecting: Boolean,
	onClick: () -> Unit,
	onLongClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	Row(
		modifier = modifier
			.fillMaxWidth()
			.clip(CircleShape)
			.combinedClickable(
				hapticFeedbackEnabled = false,
				onClickLabel = stringResource(if (isSelecting) android.R.string.selectAll else R.string.details),
				onClick = onClick,
				onLongClickLabel = stringResource(android.R.string.selectAll),
				onLongClick = onLongClick,
			)
			.heightIn(min = 40.dp)
			.padding(start = 10.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Text(
			text = title,
			style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
			fontWeight = FontWeight.SemiBold,
			color = colors.primary,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier.weight(1f),
		)
		AnimatedContent(
			targetState = isSelecting,
			transitionSpec = {
				(scaleIn(initialScale = 0.4f) + fadeIn()) togetherWith (scaleOut(targetScale = 0.4f) + fadeOut())
			},
			contentAlignment = Alignment.Center,
			label = "titleTrailing",
			modifier = Modifier.padding(start = 8.dp),
		) { selecting ->
			if (selecting) {
				SectionSelectMark(selected = selectedCount, total = count, isAll = selectedCount >= count)
			} else {
				Icon(
					painter = painterResource(R.drawable.ic_arrow_forward),
					contentDescription = null,
					tint = colors.onSurfaceVariant,
					modifier = Modifier
						.size(28.dp)
						.background(colors.surfaceContainerHigh, CircleShape)
						.padding(5.dp),
				)
			}
		}
	}
}
