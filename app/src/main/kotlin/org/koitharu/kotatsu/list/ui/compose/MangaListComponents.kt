package org.koitharu.kotatsu.list.ui.compose

import android.content.res.Configuration
import android.text.format.DateUtils
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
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
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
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
import org.koitharu.kotatsu.core.prefs.ProgressIndicatorMode
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.compose.RollingNumber
import org.koitharu.kotatsu.core.ui.image.FaviconDrawable
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.core.util.ext.coverCrossfade
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.getQuantityStringSafe
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.stableMangaCoverKey
import org.koitharu.kotatsu.parsers.util.formatSimple
import org.koitharu.kotatsu.list.domain.ReadingProgress
import org.koitharu.kotatsu.list.ui.model.ButtonFooter
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ErrorFooter
import org.koitharu.kotatsu.list.ui.model.ErrorState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingFooter
import org.koitharu.kotatsu.list.ui.model.MangaCompactListModel
import org.koitharu.kotatsu.list.ui.model.MangaDetailedListModel
import org.koitharu.kotatsu.list.ui.model.MangaGridModel
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.list.ui.model.TipModel
import org.koitharu.kotatsu.main.ui.nav.DrawablePainter
import org.koitharu.kotatsu.parsers.model.Manga
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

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

internal val MangaCardOuterCorner = 24.dp
internal val MangaCardInnerCorner = 4.dp
internal val MangaCardJoinedGap = 2.dp
private val ListRowPadding = 10.dp
private val ListCoverCorner = MangaCardOuterCorner - ListRowPadding
private val CompactCoverSize = 56.dp
/** As tall as the fullest text beside it: a two-line name, author, extension and genres. */
private val DetailedCoverSize = DpSize(70.dp, 102.dp)
private val CoverAspectRatio = 13f / 18f
private val FrostedScrim = Color(0x99000000)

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
private fun rememberSelectionDipState(isSelected: Boolean): State<Float> {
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
	return scale.asState()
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
	val selectDipState = rememberSelectionDipState(isSelected)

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

/**
 * Mirrors `CoverCornersLayout`: places the favourite/saved pill at top-start and the end stack
 * (progress / new-chapters counter) at top-end when they fit side by side, and drops the status
 * pill below the end column on narrow covers so badges never collide.
 */
@Composable
fun CoverTopOverlays(
	isSaved: Boolean,
	isFavorite: Boolean,
	progress: ReadingProgress?,
	counter: Int,
	isSmall: Boolean,
) {
	val hasStart = isSaved || isFavorite
	val hasProgress = progress != null && progress.isValid()
	val hasEnd = hasProgress || counter > 0
	if (!hasStart && !hasEnd) return

	val pad = dimensionResource(R.dimen.card_indicator_offset)
	Layout(
		content = {
			Box {
				if (hasStart) {
					MangaStatusPill(isSaved = isSaved, isFavorite = isFavorite, isSmall = isSmall)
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

/**
 * Mirrors `IconsView`: frosted capsule matching [ReadingProgressPill] height, holding the
 * favourite heart and/or saved storage icon. Stays a clean circle when only one icon is shown.
 */
@Composable
fun MangaStatusPill(
	isSaved: Boolean,
	isFavorite: Boolean,
	isSmall: Boolean,
	modifier: Modifier = Modifier,
) {
	if (!isSaved && !isFavorite) return
	val savedColor = colorResource(R.color.list_badge_saved)
	val favouriteColor = colorResource(R.color.list_badge_favourite)
	val pillHeight = if (isSmall) 20.dp else 24.dp
	val iconSize = if (isSmall) 12.dp else 14.dp
	val bothShown = isSaved && isFavorite

	Row(
		modifier = modifier
			.defaultMinSize(minWidth = pillHeight)
			.height(pillHeight)
			.background(FrostedScrim, CircleShape)
			.then(if (bothShown) Modifier.padding(horizontal = if (isSmall) 5.dp else 6.dp) else Modifier),
		horizontalArrangement = Arrangement.spacedBy(if (isSmall) 3.dp else 4.dp, Alignment.CenterHorizontally),
		verticalAlignment = Alignment.CenterVertically,
	) {
		if (isFavorite) {
			Icon(
				painter = painterResource(R.drawable.ic_heart),
				contentDescription = null,
				tint = favouriteColor,
				modifier = Modifier.size(iconSize),
			)
		}
		if (isSaved) {
			Icon(
				painter = painterResource(R.drawable.ic_storage_filled),
				contentDescription = null,
				tint = savedColor,
				modifier = Modifier.size(iconSize),
			)
		}
	}
}

@Composable
fun ReadingProgressPill(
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
fun NewChaptersBadge(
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
	val shape = joinedGridShape(index, count, columns, pressedSeam(interactionSource), selection)
	val selectDipState = rememberSelectionDipState(isSelected)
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
			.then(if (isSelected) Modifier.mergedSelection(selection, shape, fill, colors.primary) else Modifier)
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
	val selectDipState = rememberSelectionDipState(isSelected)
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

/** Inner seam corner of a joined M3E card: rounds smoothly on press, matching Explore & Feed. */
@Composable
private fun pressedSeam(interactionSource: MutableInteractionSource): Dp {
	val isPressed by interactionSource.collectIsPressedAsState()
	return animateDpAsState(
		targetValue = if (isPressed) 14.dp else MangaCardInnerCorner,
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
		isOuter -> MangaCardOuterCorner
		else -> inner.coerceAtLeast(0.dp)
	}
	return RoundedCornerShape(
		topStart = corner(!hasAbove && !hasLeft, above || before),
		topEnd = corner(!hasAbove && !hasRight, above || after),
		bottomEnd = corner(!hasBelow && !hasRight, below || after),
		bottomStart = corner(!hasBelow && !hasLeft, below || before),
	)
}

internal inline fun selectionMask(size: Int, index: Int, columns: Int, selectedIds: Set<Long>, idAt: (Int) -> Long): Int {
	if (idAt(index) !in selectedIds) return 0
	val row = index / columns
	val column = index % columns
	var mask = 0
	for (dy in -1..1) {
		for (dx in -1..1) {
			val c = column + dx
			val i = (row + dy) * columns + c
			if (c in 0 until columns && i in 0 until size && idAt(i) in selectedIds) {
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
	val gap = MangaCardJoinedGap.roundToPx().toFloat()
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
fun ExpressiveTipCard(
	tip: TipModel,
	onDismiss: () -> Unit,
	modifier: Modifier = Modifier,
	onPrimaryClick: (() -> Unit)? = null,
	onSecondaryClick: (() -> Unit)? = null,
) {
	val colors = MaterialTheme.colorScheme
	val hasButtons = (tip.primaryButtonText != 0 && onPrimaryClick != null) ||
		(tip.secondaryButtonText != 0 && onSecondaryClick != null)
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
				bottom = if (hasButtons) 10.dp else 16.dp,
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
			if (hasButtons) {
				Spacer(Modifier.height(8.dp))
				Row(
					modifier = Modifier
						.fillMaxWidth()
						.padding(end = if (tip.isClosable) 8.dp else 0.dp),
					horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
					verticalAlignment = Alignment.CenterVertically,
				) {
					if (tip.secondaryButtonText != 0 && onSecondaryClick != null) {
						TextButton(onClick = onSecondaryClick) {
							Text(text = stringResource(tip.secondaryButtonText))
						}
					}
					if (tip.primaryButtonText != 0 && onPrimaryClick != null) {
						FilledTonalButton(onClick = onPrimaryClick) {
							Text(text = stringResource(tip.primaryButtonText))
						}
					}
				}
			}
		}
	}
}

@Composable
fun ExpressiveEmptyState(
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
fun ExpressiveErrorState(
	state: ErrorState,
	modifier: Modifier = Modifier,
	onRetryClick: (() -> Unit)? = null,
	onSecondaryClick: (() -> Unit)? = null,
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
		if (state.canRetry && state.buttonText != 0 && onRetryClick != null) {
			Spacer(Modifier.height(16.dp))
			FilledTonalButton(onClick = onRetryClick) {
				Text(text = stringResource(state.buttonText))
			}
		}
		if (state.secondaryButtonText != 0 && onSecondaryClick != null) {
			TextButton(onClick = onSecondaryClick) {
				Text(text = stringResource(state.secondaryButtonText))
			}
		}
	}
}

/** Same look as History's date headers, without the folding. */
@Composable
internal fun MangaSectionLabel(text: String, modifier: Modifier = Modifier) {
	Text(
		text = text,
		style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
		fontWeight = FontWeight.SemiBold,
		color = MaterialTheme.colorScheme.primary,
		maxLines = 1,
		overflow = TextOverflow.Ellipsis,
		modifier = modifier
			.fillMaxWidth()
			.padding(horizontal = 10.dp, vertical = 10.dp),
	)
}

/** What follows the last card: the next page loading, its error (tap to retry) or a button. */
@Composable
internal fun MangaListFooter(footer: ListModel, onRetryClick: () -> Unit, onButtonClick: () -> Unit) {
	val colors = MaterialTheme.colorScheme
	Box(
		modifier = Modifier
			.fillMaxWidth()
			.padding(top = 6.dp),
		contentAlignment = Alignment.Center,
	) {
		when (footer) {
			is LoadingFooter -> LoadingIndicator()

			is ErrorFooter -> Column(
				modifier = Modifier
					.fillMaxWidth()
					.clip(RoundedCornerShape(MangaCardOuterCorner))
					.clickable(onClick = onRetryClick)
					.padding(horizontal = 16.dp, vertical = 12.dp),
				horizontalAlignment = Alignment.CenterHorizontally,
			) {
				Text(
					text = footer.exception.getDisplayMessage(LocalContext.current.resources),
					style = MaterialTheme.typography.titleSmall,
					color = colors.onSurface,
					textAlign = TextAlign.Center,
				)
				Text(
					text = stringResource(R.string.tap_to_try_again),
					style = MaterialTheme.typography.bodySmall,
					color = colors.onSurfaceVariant,
				)
			}

			is ButtonFooter -> FilledTonalButton(onClick = onButtonClick, modifier = Modifier.fillMaxWidth()) {
				Text(text = stringResource(footer.textResId))
			}

			else -> Unit
		}
	}
}

// endregion
