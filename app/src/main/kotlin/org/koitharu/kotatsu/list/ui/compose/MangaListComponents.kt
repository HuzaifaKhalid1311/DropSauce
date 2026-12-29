package org.koitharu.kotatsu.list.ui.compose

import android.text.format.DateUtils
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.CaptchaHandler.Companion.suppressCaptchaErrors
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.model.titleResId
import org.koitharu.kotatsu.core.parser.favicon.faviconUri
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.compose.onSecondaryClick
import org.koitharu.kotatsu.core.ui.image.FaviconDrawable
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.core.util.ext.coverCrossfade
import org.koitharu.kotatsu.core.util.ext.getQuantityStringSafe
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.stableMangaCoverKey
import org.koitharu.kotatsu.parsers.util.formatSimple
import org.koitharu.kotatsu.list.domain.ReadingProgress
import org.koitharu.kotatsu.list.ui.model.MangaCompactListModel
import org.koitharu.kotatsu.list.ui.model.MangaDetailedListModel
import org.koitharu.kotatsu.list.ui.model.MangaGridModel
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.main.ui.nav.DrawablePainter
import org.koitharu.kotatsu.parsers.model.Manga
import kotlin.math.ceil

/** Shared item interactions for Compose manga grids and lists (Favourites, History, etc.). */
@Stable
interface MangaItemActions {
	fun onItemClick(item: MangaListModel)
	fun onItemLongClick(item: MangaListModel)
	fun onReadClick(manga: Manga)
	fun onDragStart(lead: MangaListModel, windowPosition: Offset, alreadySelected: Boolean): Boolean = false
	fun onDragMove(windowPosition: Offset) = Unit
	fun onDragEnd() = Unit
	fun onDragCancel() = Unit
}

private val ListRowPadding = 10.dp
private val ListCoverCorner = CardOuterCorner - ListRowPadding
private val CompactCoverSize = 56.dp
/** As tall as the fullest text beside it: a two-line name, author, extension and genres. */
private val DetailedCoverSize = DpSize(70.dp, 102.dp)
private val CoverAspectRatio = 13f / 18f

/** Stands in for a card that isn't loaded yet; [sample] is any loaded grid card, to match its title space. */
@Composable
internal fun MangaPlaceholder(mode: ListMode, sample: MangaGridModel?, isCompact: Boolean) {
	val hasTitleBelow = sample != null && !sample.isTitleHidden && !sample.isTitleOverCover
	val size = when (mode) {
		ListMode.GRID, ListMode.COVER_ONLY -> Modifier
			.padding(
				// Two title lines plus the title's vertical padding, as in MangaGridCard.
				bottom = if (hasTitleBelow) {
					with(LocalDensity.current) { (if (isCompact) 30.sp else 36.sp).toDp() } + 12.dp
				} else {
					0.dp
				},
			)
			.aspectRatio(CoverAspectRatio)
		ListMode.LIST -> Modifier.height(compactRowHeight())
		ListMode.DETAILED_LIST -> Modifier.height(DetailedCoverSize.height + ListRowPadding * 2)
	}
	Spacer(Modifier.fillMaxWidth().then(size).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer))
}

@Composable
private fun compactRowHeight() = maxOf(76.dp, with(LocalDensity.current) { 54.sp.toDp() } + 18.dp)

/** Dispatches a [MangaListModel] to its matching Compose card (Grid, Compact List, or Detailed List). */
@Composable
fun MangaListCell(
	host: MovingContainerComposeHost,
	item: MangaListModel,
	index: Int,
	sectionCount: Int,
	columns: Int,
	gridCoverWidthPx: Int,
	isCompactCover: Boolean,
	isSelected: Boolean,
	selectionMask: Int,
	isSelecting: Boolean,
	canDragSelected: Boolean,
	isTitleTapToReadEnabled: Boolean,
	imageLoader: ImageLoader,
	actions: MangaItemActions,
	modifier: Modifier = Modifier,
) {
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
			count = sectionCount,
			columns = columns,
			selection = selectionMask,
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
			count = sectionCount,
			selection = selectionMask,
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
 * Shared click / long-click / right-click / optional direct-drag interaction modifier.
 * Placed BEFORE any `graphicsLayer` scale so pointer coordinates stay unscaled and exact.
 * Ripple indication is applied by the caller AFTER `.clip(shape)` so taps never bleed square corners.
 */
@Composable
private fun Modifier.mangaItemInteraction(
	host: MovingContainerComposeHost?,
	item: MangaListModel,
	isSelected: Boolean,
	canDrag: Boolean,
	interactionSource: MutableInteractionSource,
	actions: MangaItemActions,
): Modifier {
	val dragEnabled = canDrag && host != null
	val currentItem by rememberUpdatedState(item)
	val currentIsSelected by rememberUpdatedState(isSelected)
	val currentActions by rememberUpdatedState(actions)
	val coordsHolder = remember { arrayOf<LayoutCoordinates?>(null) }
	val hostLocBuf = remember { IntArray(2) }
	val suppressNextClick = remember { booleanArrayOf(false) }

	return this
		.then(if (dragEnabled) Modifier.onGloballyPositioned { coordsHolder[0] = it } else Modifier)
		.onSecondaryClick(item.id) { currentActions.onItemLongClick(currentItem) }
		.then(
			if (dragEnabled) {
				val dragHost = checkNotNull(host)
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
					.pointerInput(item.id, dragEnabled) {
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
							dragHost.getLocationInWindow(hostLocBuf)
							val hostShiftY = (hostLocBuf[1] - dragHost.downWindowY).toFloat()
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
fun MangaGridCard(
	host: MovingContainerComposeHost?,
	item: MangaGridModel,
	coverWidthPx: Int,
	isCompact: Boolean,
	isSelected: Boolean,
	isSelecting: Boolean,
	canDrag: Boolean,
	isTitleTapToReadEnabled: Boolean,
	imageLoader: ImageLoader,
	actions: MangaItemActions,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	val interactionSource = remember { MutableInteractionSource() }
	val isPressed by interactionSource.collectIsPressedAsState()
	val pressScaleState = animateFloatAsState(
		targetValue = if (isPressed) 0.97f else 1f,
		animationSpec = motion.fastSpatialSpec(),
		label = "coverPressScale",
	)
	val selectDipState = rememberSelectionDip(isSelected)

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

	val darkAccent = remember(colors.primary) { lerp(colors.primary, Color.Black, 0.86f) }
	val scrimBrush = remember(darkAccent) {
		Brush.verticalGradient(
			colorStops = arrayOf(
				0.00f to darkAccent.copy(alpha = 0.00f),
				0.16f to darkAccent.copy(alpha = 0.12f),
				0.32f to darkAccent.copy(alpha = 0.32f),
				0.48f to darkAccent.copy(alpha = 0.56f),
				0.64f to darkAccent.copy(alpha = 0.72f),
				0.78f to darkAccent.copy(alpha = 0.80f),
				0.90f to darkAccent.copy(alpha = 0.83f),
				1.00f to darkAccent.copy(alpha = 0.84f),
			),
		)
	}
	val selectionWash = remember(colors.primary, colors.surface) {
		lerp(colors.primary, colors.surface, 0.80f).copy(alpha = 0.45f)
	}

	val titleTapModifier = if (isTitleTapToReadEnabled && !isSelecting) {
		Modifier
			.clip(RoundedCornerShape(6.dp))
			.combinedClickable(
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
			.mangaItemInteraction(host, item, isSelected, canDrag, interactionSource, actions)
			.graphicsLayer {
				val combinedScale = pressScaleState.value * selectDipState.value
				scaleX = combinedScale
				scaleY = combinedScale
			}
			.clip(outerShape),
	) {
		Box(
			modifier = Modifier
				.fillMaxWidth()
				.aspectRatio(CoverAspectRatio)
				.clip(coverShape)
				.background(colors.surfaceContainer)
				.indication(interactionSource, ripple(color = Color.White)),
		) {
			// Bucket decode width to 64px steps rounded up so smooth width resizes (e.g. nav rail expand)
			// don't cancel and re-decode every visible cover on every animation frame.
			val targetW = ((coverWidthPx.coerceAtLeast(120) + 63) / 64) * 64
			val targetH = (targetW * 18 / 13).coerceAtLeast(1)
			AsyncImage(
				model = remember(item.manga.id, item.coverUrl, targetW) {
					ImageRequest.Builder(context)
						.data(item.coverUrl)
						.size(targetW, targetH)
						.mangaSourceExtra(item.manga.source)
						.stableMangaCoverKey(item.manga, item.coverUrl)
						.coverCrossfade(context)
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
						.height(if (isCompact) 76.dp else 92.dp)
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

			// Top cover badges (favourite/saved pill at start; progress + new chapters at end).
			CoverTopOverlays(
				isSaved = item.isSaved,
				isFavorite = item.isFavorite,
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

// region M3E Joined Cards (Compact List & Detailed List)

@Composable
fun MangaCompactCard(
	host: MovingContainerComposeHost?,
	item: MangaCompactListModel,
	index: Int,
	count: Int,
	columns: Int,
	selection: Int,
	isSelecting: Boolean,
	canDrag: Boolean,
	isTitleTapToReadEnabled: Boolean,
	imageLoader: ImageLoader,
	actions: MangaItemActions,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val density = LocalDensity.current
	val colors = MaterialTheme.colorScheme
	val interactionSource = remember { MutableInteractionSource() }
	val isSelected = selection != 0
	val hasWideEnd = hasWideEnd(count, columns)
	val shape = joinedGridShape(index, count, columns, pressedSeam(interactionSource), selection, hasWideEnd)
	val selectDipState = rememberSelectionDip(isSelected)
	val fill by listRowFill(isSelected)
	val coverPx = with(density) { CompactCoverSize.roundToPx() }
	// Font-scale-aware uniform height keeps 2-column rows level for mergedSelection without clipping.
	val rowHeight = compactRowHeight()

	Row(
		modifier = modifier
			.fillMaxWidth()
			.height(rowHeight)
			.mangaItemInteraction(host, item, isSelected, canDrag, interactionSource, actions)
			.graphicsLayer {
				val scale = selectDipState.value
				scaleX = scale
				scaleY = scale
			}
			.then(
				if (isSelected) {
					Modifier.mergedSelection(selection, shape, fill, colors.primary, isWide = hasWideEnd && index == count - 1)
				} else {
					Modifier
				},
			)
			.clip(shape)
			.background(fill)
			.indication(interactionSource, LocalIndication.current)
			.padding(horizontal = ListRowPadding),
		verticalAlignment = Alignment.CenterVertically,
	) {
		AsyncImage(
			model = remember(item.manga.id, item.coverUrl, coverPx) {
				ImageRequest.Builder(context)
					.data(item.coverUrl)
					.size(coverPx)
					.mangaSourceExtra(item.manga.source)
					.stableMangaCoverKey(item.manga, item.coverUrl)
					.coverCrossfade(context)
					.build()
			},
			imageLoader = imageLoader,
			contentDescription = item.title,
			contentScale = ContentScale.Crop,
			modifier = Modifier
				.size(CompactCoverSize)
				.clip(RoundedCornerShape(ListCoverCorner))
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
				maxLines = 2,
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
			item.progress?.let { progress ->
				val total = progress.totalChapters
				Spacer(Modifier.height(2.dp))
				Text(
					text = when {
						total > 0 -> "${ceil(progress.percent * total - 0.01f).toInt()} / $total"
						progress.percent > 0f -> stringResource(
							R.string.percent_string_pattern,
							ReadingProgress.percentToString(progress.percent),
						)
						// Never opened, so its chapters aren't known yet.
						else -> "0 / ?"
					},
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
fun MangaDetailedCard(
	host: MovingContainerComposeHost?,
	item: MangaDetailedListModel,
	index: Int,
	count: Int,
	selection: Int,
	isSelecting: Boolean,
	canDrag: Boolean,
	isTitleTapToReadEnabled: Boolean,
	imageLoader: ImageLoader,
	actions: MangaItemActions,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val uiMode = LocalConfiguration.current.uiMode
	val colors = MaterialTheme.colorScheme
	val interactionSource = remember { MutableInteractionSource() }
	val isSelected = selection != 0
	val shape = joinedGridShape(index, count, 1, pressedSeam(interactionSource), selection)
	val selectDipState = rememberSelectionDip(isSelected)
	val fill by listRowFill(isSelected)
	val density = LocalDensity.current
	val coverWPx = with(density) { DetailedCoverSize.width.roundToPx() }
	val coverHPx = with(density) { DetailedCoverSize.height.roundToPx() }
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
			.mangaItemInteraction(host, item, isSelected, canDrag, interactionSource, actions)
			.graphicsLayer {
				val scale = selectDipState.value
				scaleX = scale
				scaleY = scale
			}
			.then(if (isSelected) Modifier.mergedSelection(selection, shape, fill, colors.primary) else Modifier)
			.clip(shape)
			.background(fill)
			.indication(interactionSource, LocalIndication.current)
			.padding(ListRowPadding),
	) {
		Box(
			modifier = Modifier
				.size(DetailedCoverSize)
				.clip(RoundedCornerShape(ListCoverCorner))
				.background(colors.surfaceContainerHighest),
		) {
			AsyncImage(
				model = remember(item.manga.id, item.coverUrl) {
					ImageRequest.Builder(context)
						.data(item.coverUrl)
						.size(coverWPx, coverHPx)
						.mangaSourceExtra(item.manga.source)
						.stableMangaCoverKey(item.manga, item.coverUrl)
						.coverCrossfade(context)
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

			if (item.isSaved || item.isFavorite) {
				MangaStatusPill(
					isSaved = item.isSaved,
					isFavorite = item.isFavorite,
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
				.padding(start = 14.dp, end = 4.dp),
			verticalArrangement = Arrangement.spacedBy(4.dp),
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
					modifier = Modifier.weight(1f, fill = false),
				)
				item.manga.state?.let { state ->
					Text(
						text = "• " + stringResource(state.titleResId),
						style = MaterialTheme.typography.labelSmall,
						color = colors.onSurfaceVariant,
						maxLines = 1,
					)
				}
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

			val lastReadChapterLabel = when {
				item.lastReadChapterNumber != null -> stringResource(
					R.string.chapter_short,
					item.lastReadChapterNumber.formatSimple(),
				)
				item.lastReadChapterName != null -> item.lastReadChapterName
				else -> null
			}
			val lastReadTimeLabel = if (item.lastReadAt > 0L) {
				val now = System.currentTimeMillis()
				if (now - item.lastReadAt < DateUtils.MINUTE_IN_MILLIS) {
					stringResource(R.string.just_now)
				} else {
					DateUtils.getRelativeTimeSpanString(
						item.lastReadAt,
						now,
						DateUtils.MINUTE_IN_MILLIS,
						DateUtils.FORMAT_ABBREV_RELATIVE,
					).toString()
				}
			} else {
				null
			}
			if (lastReadChapterLabel != null || lastReadTimeLabel != null) {
				Row(verticalAlignment = Alignment.CenterVertically) {
					if (lastReadChapterLabel != null) {
						Text(
							text = lastReadChapterLabel,
							style = MaterialTheme.typography.labelSmall,
							color = colors.onSurfaceVariant,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
							modifier = Modifier.weight(1f, fill = false),
						)
					}
					if (lastReadTimeLabel != null) {
						Text(
							text = if (lastReadChapterLabel != null) " • $lastReadTimeLabel" else lastReadTimeLabel,
							style = MaterialTheme.typography.labelSmall,
							color = colors.onSurfaceVariant,
							maxLines = 1,
						)
					}
				}
			} else if (item.totalChapters > 0) {
				Text(
					text = context.resources.getQuantityStringSafe(R.plurals.chapters, item.totalChapters, item.totalChapters),
					style = MaterialTheme.typography.labelSmall,
					color = colors.onSurfaceVariant,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
		}
	}
}

@Composable
private fun listRowFill(isSelected: Boolean): State<Color> {
	val colors = MaterialTheme.colorScheme
	return animateColorAsState(
		targetValue = if (isSelected) lerp(colors.surfaceContainer, colors.primary, 0.20f) else colors.surfaceContainer,
		animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
		label = "listRowFill",
	)
}

// endregion
