package org.koitharu.kotatsu.list.ui.compose

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.util.ext.coverCrossfade
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.stableMangaCoverKey
import org.koitharu.kotatsu.list.ui.GridColumns
import org.koitharu.kotatsu.list.ui.model.MangaGridModel
import org.koitharu.kotatsu.parsers.model.Manga

private const val COMPACT_SPAN_COUNT = 2

internal val ItemPlacementSpec = spring(
	dampingRatio = Spring.DampingRatioNoBouncy,
	stiffness = 620f,
	visibilityThreshold = IntOffset.VisibilityThreshold,
)
internal val ItemFadeInSpec = spring<Float>(stiffness = Spring.StiffnessMedium)
internal val ItemFadeOutSpec = tween<Float>(durationMillis = 120)

/** Press and unfold motion of a foldable section's header. */
internal val SectionBouncySpring = spring<Float>(
	dampingRatio = Spring.DampingRatioMediumBouncy,
	stiffness = Spring.StiffnessMediumLow,
)

/** How many columns the title at [index] in a group of [count] takes up. */
internal fun LazyGridItemSpanScope.mangaSpan(index: Int, count: Int, grid: MangaGridLayout) =
	GridItemSpan(if (index == count - 1 && hasWideEnd(count, grid.joinedColumns)) maxLineSpan else 1)

/** How a page of titles is laid out in its list mode, for the width it has. */
@Immutable
internal class MangaGridLayout(
	val listMode: ListMode,
	val isIncreasedSpacing: Boolean,
	val columns: Int,
	val cellSpacing: Dp,
	val startPad: Dp,
	val endPad: Dp,
	val topPad: Dp,
	val bottomPad: Dp,
	/** Of the list's rounded top edge. */
	val topCorner: Dp,
	val coverWidthPx: Int,
	/** Small covers get smaller badges. By their width, not the column count: a tablet's covers stay wide. */
	val isCompactCover: Boolean,
	/** Enough for a loading, empty or error state to sit in the middle of the page. */
	val stateMinHeight: Dp,
) {
	val isGrid: Boolean get() = listMode.isGrid

	// The filter chips stay clear of the list's rounded top corners, which are bigger outside of grids.
	val chipStartPad: Dp get() = if (isGrid) startPad else startPad + 4.dp
	val chipEndPad: Dp get() = if (isGrid) endPad else endPad + 4.dp
	val chipTopPad: Dp get() = if (isGrid) 2.dp else 4.dp
	val chipBottomPad: Dp get() = if (isGrid) 4.dp else 6.dp

	/** Cards joined side by side: only the compact list has more than one per row. */
	val joinedColumns: Int get() = if (listMode == ListMode.LIST) columns else 1

	/**
	 * Lets a row of the grid run to the edges of the screen, past the grid's own side padding.
	 * Kept here, as a new one on every recomposition would redraw the row each time.
	 */
	val bleedToEdges = Modifier.layout { measurable, constraints ->
		val startPx = startPad.roundToPx()
		val widened = if (constraints.hasBoundedWidth) {
			constraints.copy(maxWidth = constraints.maxWidth + startPx + endPad.roundToPx())
		} else {
			constraints
		}
		val placeable = measurable.measure(widened)
		layout(constraints.maxWidth, placeable.height) {
			placeable.placeRelative(-startPx, 0)
		}
	}
}

private val ListMode.isGrid: Boolean
	get() = this == ListMode.GRID || this == ListMode.COVER_ONLY

/**
 * @param sample any loaded card of a grid, for its spacing setting
 * @param widthPx,heightPx the page's size, 0 until it's known
 */
@Composable
internal fun rememberMangaGridLayout(
	listMode: ListMode,
	sample: MangaGridModel?,
	gridScale: Float,
	widthPx: Int,
	heightPx: Int,
	startInset: Dp,
	endInset: Dp,
	bottomInset: Dp,
): MangaGridLayout {
	val context = LocalContext.current
	val density = LocalDensity.current
	val isGrid = listMode.isGrid
	val listSpacing = dimensionResource(R.dimen.list_spacing_normal)
	val isIncreasedSpacing = sample?.isGridSpacingIncreased == true
	val coverOuterPad = when {
		!isGrid -> 0.dp
		isIncreasedSpacing -> dimensionResource(R.dimen.grid_spacing_outer_large)
		else -> dimensionResource(R.dimen.grid_spacing_outer)
	}
	val cellSpacing = if (isGrid) coverOuterPad * 2 else CardJoinedGap
	val startPad = startInset + listSpacing + coverOuterPad
	val endPad = endInset + ListMarginEnd + coverOuterPad
	val topCorner = dimensionResource(if (isGrid) R.dimen.cover_corner_large else R.dimen.corner_large)
	val smallGridWidth = dimensionResource(R.dimen.small_grid_width)
	val preferredGridWidth = dimensionResource(R.dimen.preferred_grid_width)
	val gridSpacing = dimensionResource(R.dimen.grid_spacing)
	val viewportWidthPx = if (widthPx > 0) widthPx else context.resources.displayMetrics.widthPixels

	// Feed the real width back to ListConfigBottomSheet's column-count picker.
	LaunchedEffect(viewportWidthPx) {
		if (viewportWidthPx * 2 >= context.resources.displayMetrics.widthPixels) {
			GridColumns.lastGridWidth = viewportWidthPx
		}
	}

	return remember(
		listMode, isIncreasedSpacing, gridScale, viewportWidthPx, heightPx, startPad, endPad, bottomInset,
		listSpacing, cellSpacing, topCorner, smallGridWidth, preferredGridWidth, gridSpacing, density,
	) {
		with(density) {
			val columns = when (listMode) {
				ListMode.DETAILED_LIST -> 1
				ListMode.LIST -> COMPACT_SPAN_COUNT
				ListMode.GRID, ListMode.COVER_ONLY -> {
					val cellWidth = (preferredGridWidth.toPx() * gridScale) + gridSpacing.toPx()
					GridColumns.spanCount(viewportWidthPx, cellWidth, gridScale)
				}
			}
			// The exact cover width on the first frame (no SubcomposeLayout or double decode).
			val padPx = (startPad + endPad).roundToPx()
			val gapPx = cellSpacing.roundToPx() * (columns - 1)
			val coverWidthPx = ((viewportWidthPx - padPx - gapPx) / columns.coerceAtLeast(1)).coerceAtLeast(120)
			MangaGridLayout(
				listMode = listMode,
				isIncreasedSpacing = isIncreasedSpacing,
				columns = columns,
				cellSpacing = cellSpacing,
				startPad = startPad,
				endPad = endPad,
				topPad = listSpacing,
				bottomPad = bottomInset + listSpacing,
				topCorner = topCorner,
				coverWidthPx = coverWidthPx,
				isCompactCover = coverWidthPx < smallGridWidth.toPx(),
				stateMinHeight = if (heightPx > 0) (heightPx * 0.68f).toDp() else 320.dp,
			)
		}
	}
}

/** A few covers from a folded section, overlapping like a small stack. */
@Composable
internal fun <T> CoverStack(
	previews: List<T>,
	manga: (T) -> Manga,
	coverUrl: (T) -> String?,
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
			val itemManga = manga(item)
			val url = coverUrl(item)
			AsyncImage(
				model = remember(itemManga.id, url) {
					ImageRequest.Builder(context)
						.data(url)
						.size(sizePx)
						.mangaSourceExtra(itemManga.source)
						.stableMangaCoverKey(itemManga, url)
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

/** The arrow at the end of a foldable section's header. */
@Composable
internal fun SectionChevron(isCollapsed: Boolean, size: Dp, iconSize: Dp) {
	val rotation by animateFloatAsState(
		targetValue = if (isCollapsed) 0f else 180f,
		animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessLow),
		label = "chevron",
	)
	Box(
		modifier = Modifier
			.size(size)
			.clip(CircleShape)
			.background(MaterialTheme.colorScheme.surfaceContainerHigh),
		contentAlignment = Alignment.Center,
	) {
		Icon(
			painter = painterResource(R.drawable.ic_expand_more),
			contentDescription = null,
			tint = MaterialTheme.colorScheme.onSurfaceVariant,
			modifier = Modifier
				.size(iconSize)
				.drawWithContent { rotate(rotation) { this@drawWithContent.drawContent() } },
		)
	}
}
