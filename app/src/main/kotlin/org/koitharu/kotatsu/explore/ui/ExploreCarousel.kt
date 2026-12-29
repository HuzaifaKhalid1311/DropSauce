package org.koitharu.kotatsu.explore.ui

import android.graphics.Rect as AndroidRect
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.carousel.CarouselDefaults
import androidx.compose.material3.carousel.CarouselItemScope
import androidx.compose.material3.carousel.CarouselState
import androidx.compose.material3.carousel.HorizontalMultiBrowseCarousel
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.flow.distinctUntilChanged
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.compose.ChevronLink
import org.koitharu.kotatsu.core.ui.compose.onSecondaryClick
import org.koitharu.kotatsu.core.util.ext.coverCrossfade
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.stableMangaCoverKey
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.parsers.model.Manga
import kotlin.math.roundToInt

private val SUGGESTIONS_CAROUSEL_HEIGHT = 234.dp

@Composable
internal fun SuggestionsHeader(title: String, action: String, onAction: () -> Unit) {
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.padding(horizontal = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Text(
			text = title,
			style = MaterialTheme.typography.titleMedium,
			fontWeight = FontWeight.SemiBold,
			color = MaterialTheme.colorScheme.onSurface,
			modifier = Modifier.weight(1f),
		)
		ChevronLink(text = action, onClick = onAction)
	}
}

private const val CAROUSEL_LOOP_CYCLES = 200
private val CarouselTileShape = RoundedCornerShape(20.dp)
private val CarouselTitleScrim = Brush.verticalGradient(
	colorStops = arrayOf(
		0.0f to Color.Transparent,
		0.5f to Color(0x73000000),
		1.0f to Color(0xCC000000),
	),
)

private class CarouselPositionTracker {
	var lastItems: List<MangaListModel>? = null
	var lastCycle: List<MangaListModel?> = emptyList()
	var lastIsLooping: Boolean = false
}

/**
 * Material 3 multi-browse manga carousel (Explore's suggestions, details' related titles). Shows blank
 * skeleton tiles while loading, loops endlessly with a loop-restart marker when there are more titles
 * than fit on screen, preserves the snapped tile when a title is removed, and restores position across
 * rotation. [horizontalPadding] is where tiles stop at both edges.
 */
@Composable
internal fun MangaCarousel(
	items: List<MangaListModel>,
	containerWidthDp: Dp,
	imageLoader: ImageLoader,
	onItemClick: (Manga) -> Unit,
	onItemLongClick: ((Manga, AndroidRect) -> Unit)? = null,
	horizontalPadding: Dp,
) {
	val context = LocalContext.current
	val density = LocalDensity.current
	val colors = MaterialTheme.colorScheme
	val currentOnItemClick by rememberUpdatedState(onItemClick)
	val currentOnItemLongClick by rememberUpdatedState(onItemLongClick)

	val tileWidth = dimensionResource(R.dimen.carousel_tile_width)
	val tileSpacing = dimensionResource(R.dimen.grid_spacing_outer_double)
	val coverWidthPx = with(density) { tileWidth.roundToPx() }
	val coverHeightPx = with(density) { SUGGESTIONS_CAROUSEL_HEIGHT.roundToPx() }

	val isSkeleton = items.isEmpty()
	// Big tiles that fit, plus the narrower peeking ones: fewer titles than that can't loop without repeats.
	val maxVisibleTiles = (containerWidthDp / tileWidth).toInt().coerceAtLeast(1) + 2
	val isLooping = !isSkeleton && items.size >= maxVisibleTiles
	val cycle: List<MangaListModel?> = remember(items, isLooping) {
		when {
			items.isEmpty() -> emptyList()
			isLooping -> items + null
			else -> items
		}
	}
	val cycleSize = if (isSkeleton) ExploreViewModel.SUGGESTIONS_COUNT else cycle.size
	val totalCount = if (isLooping) cycleSize * CAROUSEL_LOOP_CYCLES else cycleSize
	val startPosition = if (isLooping) cycleSize * (CAROUSEL_LOOP_CYCLES / 2) else 0

	// The snapped title's place in the cycle, so rotating doesn't send the carousel back to the start.
	val savedCycleIndex = rememberSaveable { intArrayOf(-1) }
	val tracker = remember { CarouselPositionTracker() }

	val currentTotalCount by rememberUpdatedState(totalCount)
	val initialItem = remember {
		if (isSkeleton) {
			0
		} else {
			val restored = savedCycleIndex[0]
			if (restored in 0 until cycleSize) startPosition + restored else startPosition
		}
	}
	// Plain remember (not rememberCarouselState) so savedCycleIndex is the single source of truth
	// across rotation, even when portrait <-> landscape changes isLooping / cycleSize.
	val carouselState = remember {
		CarouselState(currentItem = initialItem) { currentTotalCount }
	}

	// Keep the anchored title in place when a suggestion is hidden or when transitioning from skeleton -> data.
	LaunchedEffect(items, isLooping) {
		val oldItems = tracker.lastItems
		val oldCycle = tracker.lastCycle
		val oldIsLooping = tracker.lastIsLooping
		tracker.lastItems = items
		tracker.lastCycle = cycle
		tracker.lastIsLooping = isLooping

		if (items.isEmpty()) {
			if (carouselState.currentItem != 0) carouselState.scrollToItem(0)
			return@LaunchedEffect
		}
		if (oldItems == items && oldIsLooping == isLooping) return@LaunchedEffect

		val target = when {
			oldItems.isNullOrEmpty() -> {
				val restored = savedCycleIndex[0]
				if (restored in 0 until cycleSize) startPosition + restored else startPosition
			}

			oldCycle.isEmpty() -> startPosition

			else -> {
				val anchorIdx = carouselState.currentItem.coerceAtLeast(0) % oldCycle.size
				val anchor = oldCycle[anchorIdx]
				when {
					anchor == null -> (startPosition - 1).coerceAtLeast(0)
					else -> {
						val newIdx = items.indexOfFirst { it.id == anchor.id }
						when {
							newIdx >= 0 -> startPosition + newIdx
							items.none { next -> oldItems.any { it.id == next.id } } -> startPosition
							else -> startPosition + anchorIdx.coerceAtMost(items.size)
						}
					}
				}
			}
		}.coerceIn(0, (totalCount - 1).coerceAtLeast(0))

		if (carouselState.currentItem != target) {
			carouselState.scrollToItem(target)
		}
		if (cycleSize > 0) {
			savedCycleIndex[0] = target % cycleSize
		}
	}

	// Persist the snapped cycle index only after an actual user scroll settles (never on initial composition).
	val currentIsSkeleton by rememberUpdatedState(isSkeleton)
	val currentCycleSize by rememberUpdatedState(cycleSize)
	LaunchedEffect(carouselState) {
		var wasScrolling = false
		snapshotFlow { carouselState.isScrollInProgress }
			.distinctUntilChanged()
			.collect { scrolling ->
				if (wasScrolling && !scrolling && !currentIsSkeleton && currentCycleSize > 0) {
					savedCycleIndex[0] = carouselState.currentItem % currentCycleSize
				}
				wasScrolling = scrolling
			}
	}

	val carouselCoordsHolder = remember { arrayOf<LayoutCoordinates?>(null) }

	// Padding on the carousel itself (with contentPadding = 0) aligns tiles with the cards around it in
	// both looping and non-looping modes, since Material3 only applies contentPadding at list ends.
	HorizontalMultiBrowseCarousel(
		state = carouselState,
		preferredItemWidth = tileWidth,
		itemSpacing = tileSpacing,
		flingBehavior = CarouselDefaults.multiBrowseFlingBehavior(state = carouselState),
		contentPadding = PaddingValues(0.dp),
		modifier = Modifier
			.fillMaxWidth()
			.padding(horizontal = horizontalPadding)
			.height(SUGGESTIONS_CAROUSEL_HEIGHT)
			.onGloballyPositioned { carouselCoordsHolder[0] = it },
	) { index ->
		val coordsHolder = remember { arrayOf<LayoutCoordinates?>(null) }
		val tileLeftInCarousel = remember { mutableFloatStateOf(Float.NaN) }
		val edgeClipShape = rememberEdgeClampedMaskShape(
			carouselCoordsHolder = carouselCoordsHolder,
			tileLeftInCarousel = tileLeftInCarousel,
		)
		val trackPosition = Modifier.onGloballyPositioned { coords ->
			coordsHolder[0] = coords
			val parent = carouselCoordsHolder[0]
			if (parent != null && parent.isAttached && coords.isAttached) {
				val x = parent.localPositionOf(coords, Offset.Zero).x
				if (x != tileLeftInCarousel.floatValue) {
					tileLeftInCarousel.floatValue = x
				}
			}
		}

		if (isSkeleton) {
			Box(
				modifier = Modifier
					.fillMaxSize()
					.then(trackPosition)
					.clip(edgeClipShape)
					.background(colors.surfaceContainer),
			)
			return@HorizontalMultiBrowseCarousel
		}

		val entry = cycle.getOrNull(index % cycle.size)
		if (entry == null) {
			// Loop restart marker between the last suggestion and the first one again.
			Box(
				modifier = Modifier
					.fillMaxSize()
					.then(trackPosition)
					.clip(edgeClipShape),
				contentAlignment = Alignment.Center,
			) {
				Icon(
					painter = painterResource(R.drawable.ic_carousel_loop),
					contentDescription = stringResource(R.string.suggestions_loop),
					tint = colors.onSurfaceVariant,
					modifier = Modifier.size(24.dp),
				)
			}
			return@HorizontalMultiBrowseCarousel
		}

		val currentEntry by rememberUpdatedState(entry)
		fun anchorBounds(): AndroidRect {
			val coords = coordsHolder[0] ?: return AndroidRect()
			if (!coords.isAttached) return AndroidRect()
			val pos = coords.positionInWindow()
			val mask = carouselItemDrawInfo.maskRect
			return AndroidRect(
				(pos.x + mask.left).roundToInt(),
				(pos.y + mask.top).roundToInt(),
				(pos.x + mask.right).roundToInt(),
				(pos.y + mask.bottom).roundToInt(),
			)
		}

		Box(
			modifier = Modifier
				.fillMaxSize()
				.then(trackPosition)
				.clip(edgeClipShape)
				.background(colors.surfaceContainer)
				.then(
					currentOnItemLongClick?.let { onLongClick ->
						Modifier.onSecondaryClick(entry.id) { onLongClick(currentEntry.toMangaWithOverride(), anchorBounds()) }
					} ?: Modifier,
				)
				.combinedClickable(
					interactionSource = remember { MutableInteractionSource() },
					indication = ripple(color = Color.White),
					hapticFeedbackEnabled = false,
					onClick = { currentOnItemClick(currentEntry.toMangaWithOverride()) },
					onLongClick = currentOnItemLongClick?.let { onLongClick ->
						{ onLongClick(currentEntry.toMangaWithOverride(), anchorBounds()) }
					},
				),
		) {
			AsyncImage(
				model = remember(entry.manga.id, entry.coverUrl, coverWidthPx, coverHeightPx) {
					ImageRequest.Builder(context)
						.data(entry.coverUrl)
						.size(coverWidthPx, coverHeightPx)
						.mangaSourceExtra(entry.manga.source)
						.stableMangaCoverKey(entry.manga, entry.coverUrl)
						.coverCrossfade(context)
						.build()
				},
				imageLoader = imageLoader,
				contentDescription = entry.title,
				contentScale = ContentScale.Crop,
				modifier = Modifier.fillMaxSize(),
			)
			Text(
				text = entry.title,
				style = MaterialTheme.typography.labelMedium.copy(
					shadow = Shadow(
						color = Color(0x66000000),
						blurRadius = 4f,
					),
				),
				color = Color.White,
				maxLines = 2,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier
					.align(Alignment.BottomStart)
					.fillMaxWidth()
					// Fade out as the tile narrows (evaluated during draw, zero recompositions on scroll).
					.graphicsLayer {
						val maxSize = carouselItemDrawInfo.maxSize
						alpha = if (maxSize > 0f) {
							((carouselItemDrawInfo.maskRect.width / maxSize - 0.74f) / 0.16f).coerceIn(0f, 1f)
						} else {
							1f
						}
					}
					.background(CarouselTitleScrim)
					.padding(start = 10.dp, top = 28.dp, end = 8.dp, bottom = 10.dp),
			)
		}
	}
}

/**
 * Clamps the carousel item's mask to the carousel's visible
 * horizontal bounds so tiles scrolling off either side keep their 20dp rounded corners instead of
 * being flat-cut by the pager viewport. Evaluated only in the draw/layer phase.
 */
@Composable
private fun CarouselItemScope.rememberEdgeClampedMaskShape(
	carouselCoordsHolder: Array<LayoutCoordinates?>,
	tileLeftInCarousel: androidx.compose.runtime.FloatState,
): Shape {
	val density = LocalDensity.current
	return remember(carouselItemDrawInfo, density) {
		GenericShape { size, direction ->
			val raw = carouselItemDrawInfo.maskRect.intersect(size.toRect())
			val x = tileLeftInCarousel.floatValue
			val carouselWidth = carouselCoordsHolder[0]?.takeIf { it.isAttached }?.size?.width
			val rect = if (!x.isNaN() && carouselWidth != null && carouselWidth > 0) {
				val left = raw.left.coerceAtLeast(-x)
				val right = raw.right.coerceAtMost(carouselWidth - x).coerceAtLeast(left)
				Rect(left, raw.top, right, raw.bottom)
			} else {
				raw
			}
			if (rect.width > 0.5f && rect.height > 0.5f) {
				addOutline(CarouselTileShape.createOutline(rect.size, direction, density))
				translate(Offset(rect.left, rect.top))
			}
		}
	}
}
