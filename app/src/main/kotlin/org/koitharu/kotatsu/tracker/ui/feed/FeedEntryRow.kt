package org.koitharu.kotatsu.tracker.ui.feed

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp as lerpFloat
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.coverCrossfade
import org.koitharu.kotatsu.core.util.ext.getQuantityStringSafe
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.core.util.ext.stableMangaCoverKey
import org.koitharu.kotatsu.list.ui.compose.CardOuterCorner
import org.koitharu.kotatsu.list.ui.compose.mergedRowSelection
import org.koitharu.kotatsu.list.ui.compose.pressedSeam
import org.koitharu.kotatsu.list.ui.compose.rememberSelectionDip
import org.koitharu.kotatsu.tracker.ui.feed.model.FeedItem
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.tanh
import androidx.appcompat.R as appcompatR

private val SwipeDeleteBg = Color(0xFFD32F2F)
private val SwipeReadBg = Color(0xFF1976D2)
private val SwipeDisabledBg = Color(0xFF757575)
private val SwipeDisabledIconTint = Color(0xFFE0E0E0)

private const val SWIPE_COMMIT_THRESHOLD = 0.38f
private const val SWIPE_REJECT_RUBBER_LIMIT = 0.18f

@Composable
internal fun FeedEntryRow(
	item: FeedItem,
	isSelected: Boolean,
	hasSelectedAbove: Boolean,
	hasSelectedBelow: Boolean,
	bottomGap: Dp,
	isSelecting: Boolean,
	isSwipeEnabled: Boolean,
	onSwipeDraggingChanged: (Boolean) -> Unit,
	undoEpoch: Int,
	imageLoader: ImageLoader,
	actions: FeedActions,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val view = LocalView.current
	val density = LocalDensity.current
	val colors = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	val scope = rememberCoroutineScope()
	val currentItem by rememberUpdatedState(item)
	val currentActions by rememberUpdatedState(actions)
	val currentOnSwipeDraggingChanged by rememberUpdatedState(onSwipeDraggingChanged)

	val errorDotColor = remember(context, LocalConfiguration.current.uiMode) {
		Color(context.getThemeColor(appcompatR.attr.colorError))
	}

	val selectDip = rememberSelectionDip(isSelected, depth = 0.95f)

	// Horizontal swipe state with crisp exit tween (zero spring-tail lag), cancel safety, and Undo slide-back
	var rowWidthPx by remember { mutableIntStateOf(0) }
	val swipeThreshold by remember(density) {
		derivedStateOf { minOf(rowWidthPx * SWIPE_COMMIT_THRESHOLD, with(density) { 160.dp.toPx() }) }
	}
	val rawDragX = remember { Animatable(0f) }
	var isDraggingSwipe by remember { mutableStateOf(false) }
	var wasUnreadAtDragStart by remember { mutableStateOf(item.isNew) }
	var isDismissed by remember { mutableStateOf(false) }
	val badgePop = remember { Animatable(0f) }
	val rejectShake = remember { Animatable(0f) }

	val swipeSettleSpec = remember {
		spring<Float>(dampingRatio = 0.76f, stiffness = 560f)
	}

	var seenUndoEpoch by remember { mutableIntStateOf(undoEpoch) }
	LaunchedEffect(undoEpoch) {
		if (undoEpoch != seenUndoEpoch) {
			seenUndoEpoch = undoEpoch
			if (isDismissed || rawDragX.value != 0f) {
				isDismissed = false
				rawDragX.animateTo(0f, swipeSettleSpec)
			}
		}
	}

	DisposableEffect(Unit) {
		onDispose {
			if (isDraggingSwipe) {
				currentOnSwipeDraggingChanged(false)
			}
		}
	}

	LaunchedEffect(isSwipeEnabled) {
		if (!isSwipeEnabled && (rawDragX.value != 0f || rejectShake.value != 0f) && !isDismissed) {
			rawDragX.snapTo(0f)
			badgePop.snapTo(0f)
			rejectShake.snapTo(0f)
		}
	}

	var confirmHapticFired by remember { mutableStateOf(false) }
	var rejectHapticFired by remember { mutableStateOf(false) }

	LaunchedEffect(isDraggingSwipe, rowWidthPx) {
		if (!isDraggingSwipe || rowWidthPx <= 0) return@LaunchedEffect
		val width = rowWidthPx
		snapshotFlow { rawDragX.value }.collect { dx ->
			val isReadSwipe = dx < 0f
			val isAlreadyRead = isReadSwipe && !wasUnreadAtDragStart
			if (isAlreadyRead) {
				val limit = width * SWIPE_REJECT_RUBBER_LIMIT
				if (abs(dx) > limit * 1.9f && !rejectHapticFired) {
					rejectHapticFired = true
					view.hapticFeedback(HapticEffect.REJECT)
					scope.launch {
						val amp = with(density) { 4.dp.toPx() }
						rejectShake.animateTo(amp, tween(45))
						rejectShake.animateTo(-amp * 0.7f, tween(45))
						rejectShake.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = 900f))
					}
				}
			} else if (dx != 0f) {
				val passed = abs(dx) >= swipeThreshold
				if (passed && !confirmHapticFired) {
					confirmHapticFired = true
					view.hapticFeedback(HapticEffect.CONFIRM)
					launch {
						badgePop.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 900f))
					}
				} else if (!passed && confirmHapticFired) {
					confirmHapticFired = false
					launch {
						badgePop.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 900f))
					}
				}
			}
		}
	}

	val deletePainter = painterResource(R.drawable.ic_delete)
	val readPainter = painterResource(R.drawable.ic_eye_check)

	val rowInteraction = remember { MutableInteractionSource() }
	val isRowPressed by rowInteraction.collectIsPressedAsState()
	val isSwiped by remember { derivedStateOf { rawDragX.value != 0f || isDismissed } }
	val detachThresholdPx = with(density) { 44.dp.toPx() }
	val detachFraction by remember(detachThresholdPx) {
		derivedStateOf {
			val dx = computeEffectiveDx(rawDragX.value, rowWidthPx, swipeThreshold, wasUnreadAtDragStart, isDismissed, rejectShake.value)
			if (rowWidthPx > 0) (abs(dx) / detachThresholdPx).coerceIn(0f, 1f) else 0f
		}
	}
	val rowPressScaleState = animateFloatAsState(
		targetValue = if (isRowPressed && !isSwiped) 0.985f else 1f,
		animationSpec = motion.fastSpatialSpec(),
		label = "rowPressScale",
	)
	val seamCorner = pressedSeam(rowInteraction)
	val detachedSeam = with(density) {
		lerpFloat(seamCorner.coerceAtLeast(0.dp).toPx(), CardOuterCorner.toPx(), detachFraction).toDp()
	}.coerceAtLeast(0.dp)

	val targetTopCorner = when {
		hasSelectedAbove -> 0.dp
		item.groupPosition == FeedItem.GroupPosition.SINGLE || item.groupPosition == FeedItem.GroupPosition.FIRST -> CardOuterCorner
		else -> detachedSeam
	}
	val targetBottomCorner = when {
		hasSelectedBelow -> 0.dp
		item.groupPosition == FeedItem.GroupPosition.SINGLE || item.groupPosition == FeedItem.GroupPosition.LAST -> CardOuterCorner
		else -> detachedSeam
	}
	val topCorner by animateDpAsState(targetTopCorner, motion.fastSpatialSpec(), label = "topRowCorner")
	val bottomCorner by animateDpAsState(targetBottomCorner, motion.fastSpatialSpec(), label = "bottomRowCorner")
	val safeTopCorner = topCorner.coerceAtLeast(0.dp)
	val safeBottomCorner = bottomCorner.coerceAtLeast(0.dp)
	val rowShape = RoundedCornerShape(
		topStart = safeTopCorner,
		topEnd = safeTopCorner,
		bottomStart = safeBottomCorner,
		bottomEnd = safeBottomCorner,
	)

	val selectorCorner = dimensionResource(R.dimen.list_selector_corner)
	val selectionFill = lerp(colors.surfaceContainer, colors.primary, 0.20f)
	val rowFill by animateColorAsState(
		targetValue = if (isSelected) selectionFill else colors.surfaceContainer,
		animationSpec = motion.fastEffectsSpec(),
		label = "rowFill",
	)

	Box(
		modifier = modifier
			.fillMaxWidth()
			.onSizeChanged { rowWidthPx = it.width }
			.drawBehind {
				val dx = computeEffectiveDx(
					dx = rawDragX.value,
					widthPx = rowWidthPx,
					thresholdPx = swipeThreshold,
					wasUnread = wasUnreadAtDragStart,
					dismissed = isDismissed,
					shake = rejectShake.value,
				)
				if (dx == 0f || isDismissed) return@drawBehind
				val isReadSwipe = dx < 0f
				val isAlreadyRead = isReadSwipe && !wasUnreadAtDragStart
				val bgColor = when {
					isAlreadyRead -> SwipeDisabledBg
					isReadSwipe -> SwipeReadBg
					else -> SwipeDeleteBg
				}
				val gapPx = 4.dp.toPx()
				val left = if (isReadSwipe) {
					(size.width + dx + gapPx).coerceAtMost(size.width)
				} else {
					0f
				}
				val right = if (isReadSwipe) {
					size.width
				} else {
					(dx - gapPx).coerceAtLeast(0f).coerceAtMost(size.width)
				}
				val revealedWidth = right - left
				if (revealedWidth <= 2f) return@drawBehind

				val pillRadius = minOf(size.height / 2f, revealedWidth / 2f)
				drawRoundRect(
					color = bgColor,
					topLeft = Offset(left, 0f),
					size = Size(revealedWidth, size.height),
					cornerRadius = CornerRadius(pillRadius, pillRadius),
				)

				val iconBasePx = 22.dp.toPx()
				if (revealedWidth >= iconBasePx * 0.9f) {
					val progress = (abs(dx) / swipeThreshold.coerceAtLeast(1f)).coerceIn(0f, 1f)
					val pop = badgePop.value.coerceAtLeast(0f)
					val cx = (left + right) / 2f
					val cy = size.height / 2f

					if (pop > 0.01f && !isAlreadyRead) {
						val badgeRadius = (20.dp.toPx() * pop).coerceAtMost(minOf(revealedWidth, size.height) * 0.44f)
						drawCircle(
							color = Color.White.copy(alpha = 0.22f * pop.coerceIn(0f, 1f)),
							radius = badgeRadius,
							center = Offset(cx, cy),
						)
					}

					val scale = lerpFloat(0.76f, 1f, progress) + pop * 0.14f
					val drawSize = iconBasePx * scale
					val alpha = (progress * 1.8f).coerceIn(0f, 1f)
					val tint = if (isAlreadyRead) SwipeDisabledIconTint else Color.White
					val painter = if (isReadSwipe) readPainter else deletePainter
					translate(left = cx - drawSize / 2f, top = cy - drawSize / 2f) {
						with(painter) {
							draw(
								size = Size(drawSize, drawSize),
								alpha = alpha,
								colorFilter = ColorFilter.tint(tint),
							)
						}
					}
				}
			}
			.then(
				if (isSwipeEnabled) {
					Modifier.pointerInput(Unit) {
						val velocityTracker = VelocityTracker()
						val touchSlop = viewConfiguration.touchSlop
						awaitEachGesture {
							val down = awaitFirstDown(requireUnconsumed = false)
							if (isDismissed) return@awaitEachGesture
							var totalDx = 0f
							var totalDy = 0f
							// rawDragX lags behind in its coroutine: a quick flick ended before it had moved at all
							var dragX = 0f
							var lockedHorizontal = false
							var cancelled = false
							var lastPos = down.position
							while (true) {
								val event = awaitPointerEvent()
								val change = event.changes.firstOrNull { it.id == down.id } ?: run {
									cancelled = true
									break
								}
								if (!change.pressed) {
									break
								}
								val step = change.position - lastPos
								lastPos = change.position
								totalDx += step.x
								totalDy += step.y
								val absX = abs(totalDx)
								val absY = abs(totalDy)
								if (absX >= touchSlop * 0.6f && absX > absY * 1.15f) {
									lockedHorizontal = true
									change.consume()
									velocityTracker.resetTracking()
									velocityTracker.addPosition(change.uptimeMillis, change.position)
									wasUnreadAtDragStart = currentItem.isNew
									confirmHapticFired = false
									rejectHapticFired = false
									isDraggingSwipe = true
									currentOnSwipeDraggingChanged(true)
									dragX = rawDragX.value + totalDx
									val target = dragX
									scope.launch {
										rawDragX.snapTo(target)
										badgePop.snapTo(0f)
										rejectShake.snapTo(0f)
									}
									break
								} else if (absY >= touchSlop && absY >= absX) {
									// Vertical scroll won: hand off cleanly to LazyColumn.
									return@awaitEachGesture
								}
							}
							if (!lockedHorizontal) return@awaitEachGesture
							try {
								while (true) {
									val event = awaitPointerEvent()
									val change = event.changes.firstOrNull { it.id == down.id } ?: run {
										cancelled = true
										break
									}
									if (!change.pressed) {
										change.consume()
										break
									}
									val dragAmount = change.position.x - lastPos.x
									lastPos = change.position
									change.consume()
									velocityTracker.addPosition(change.uptimeMillis, change.position)
									dragX += dragAmount
									val target = dragX
									scope.launch { rawDragX.snapTo(target) }
								}
							} finally {
								isDraggingSwipe = false
								currentOnSwipeDraggingChanged(false)
							}
							if (cancelled) {
								scope.launch {
									launch { badgePop.animateTo(0f, spring(stiffness = 900f)) }
									rawDragX.animateTo(0f, swipeSettleSpec)
								}
							} else {
								val width = rowWidthPx
								val dx = dragX
								val vx = velocityTracker.calculateVelocity().x.coerceIn(-5000f, 5000f)
								if (width > 0 && dx <= -swipeThreshold && wasUnreadAtDragStart) {
									currentActions.onSwipeMarkRead(currentItem)
									scope.launch {
										launch { badgePop.animateTo(0f, spring(stiffness = 700f)) }
										rawDragX.animateTo(0f, swipeSettleSpec, initialVelocity = vx * 0.35f)
									}
								} else if (width > 0 && dx >= swipeThreshold) {
									val remaining = (width - dx).coerceAtLeast(0f)
									val speedPxPerSec = maxOf(vx, width * 4.2f)
									val exitDurationMs = ((remaining / speedPxPerSec) * 1000f).roundToInt().coerceIn(70, 145)
									scope.launch {
										if (remaining > 1f) {
											rawDragX.animateTo(
												targetValue = width.toFloat(),
												animationSpec = tween(durationMillis = exitDurationMs, easing = FastOutLinearInEasing),
											)
										}
										isDismissed = true
										currentActions.onSwipeRemove(currentItem)
									}
								} else {
									scope.launch {
										launch { badgePop.animateTo(0f, spring(stiffness = 900f)) }
										rawDragX.animateTo(0f, swipeSettleSpec, initialVelocity = vx * 0.4f)
									}
								}
							}
						}
					}
				} else {
					Modifier
				},
			),
	) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.defaultMinSize(minHeight = 76.dp)
				.graphicsLayer {
					translationX = computeEffectiveDx(
						dx = rawDragX.value,
						widthPx = rowWidthPx,
						thresholdPx = swipeThreshold,
						wasUnread = wasUnreadAtDragStart,
						dismissed = isDismissed,
						shake = rejectShake.value,
					)
					val combinedScale = selectDip.value * rowPressScaleState.value
					scaleX = combinedScale
					scaleY = combinedScale
					alpha = if (isDismissed) 0f else 1f
				}
				.then(
					if (isSelected) {
						Modifier.mergedRowSelection(
							hasSelectedAbove = hasSelectedAbove,
							hasSelectedBelow = hasSelectedBelow,
							topCorner = if (safeTopCorner >= CardOuterCorner) safeTopCorner else selectorCorner,
							bottomCorner = if (safeBottomCorner >= CardOuterCorner) safeBottomCorner else selectorCorner,
							gap = bottomGap,
							fill = selectionFill,
							stroke = colors.primary,
						)
					} else {
						Modifier
					},
				)
				.clip(rowShape)
				.background(rowFill)
				.combinedClickable(
					interactionSource = rowInteraction,
					indication = LocalIndication.current,
					hapticFeedbackEnabled = false,
					onClickLabel = stringResource(R.string.read),
					onClick = { if (isSelecting) actions.onItemClick(item) else actions.onReadClick(item) },
					onLongClick = { actions.onItemLongClick(item) },
				)
				.padding(start = 12.dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
			verticalAlignment = Alignment.Top,
		) {
			// Cover and title open the details page (or toggle selection); the rest of the row reads.
			val openDetails = Modifier.combinedClickable(
				hapticFeedbackEnabled = false,
				onClick = { actions.onItemClick(item) },
				onLongClick = { actions.onItemLongClick(item) },
			)
			FeedCover(
				item = item,
				imageLoader = imageLoader,
				modifier = Modifier
					.clip(RoundedCornerShape(12.dp))
					.then(openDetails),
			)

			Column(
				modifier = Modifier
					.weight(1f)
					.padding(start = 14.dp, end = 10.dp)
					.align(Alignment.CenterVertically),
			) {
				Text(
					text = item.title,
					style = MaterialTheme.typography.titleSmall,
					color = colors.onSurface,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier
						.clip(RoundedCornerShape(4.dp))
						.then(openDetails),
				)
				Spacer(Modifier.height(3.dp))
				FeedChaptersBlock(
					item = item,
					isSelecting = isSelecting,
					errorDotColor = errorDotColor,
					onSummaryOrCollapseClick = {
						if (isSelecting) {
							actions.onItemClick(item)
						} else {
							actions.onToggleExpand(item)
						}
					},
					onLongPress = { actions.onItemLongClick(item) },
				)
			}

		}
	}
}

@Composable
private fun FeedCover(
	item: FeedItem,
	imageLoader: ImageLoader,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val sizePx = with(LocalDensity.current) { 52.dp.roundToPx() }
	AsyncImage(
		model = remember(item.manga.id, item.imageUrl) {
			ImageRequest.Builder(context)
				.data(item.imageUrl)
				.size(sizePx)
				.mangaSourceExtra(item.manga.source)
				.stableMangaCoverKey(item.manga, item.imageUrl)
				.coverCrossfade(context)
				.build()
		},
		imageLoader = imageLoader,
		contentDescription = null,
		contentScale = ContentScale.Crop,
		modifier = modifier
			.size(52.dp)
			.background(MaterialTheme.colorScheme.surfaceContainerHighest),
	)
}

@Composable
private fun FeedChaptersBlock(
	item: FeedItem,
	isSelecting: Boolean,
	errorDotColor: Color,
	onSummaryOrCollapseClick: () -> Unit,
	onLongPress: () -> Unit,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	val haptic = rememberHapticEffect()
	val chapters = item.chapters

	when {
		chapters.size == 1 -> {
			val single = chapters[0]
			Row(
				modifier = Modifier.padding(vertical = 2.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				AnimatedUnreadDotSlot(visible = item.isNew && single.isNew, color = errorDotColor)
				Text(
					text = single.name,
					style = MaterialTheme.typography.bodyMedium,
					color = colors.onSurfaceVariant,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
		}

		chapters.isEmpty() -> {
			val summaryText = remember(context, item.count) {
				context.resources.getQuantityStringSafe(R.plurals.new_chapters, item.count, item.count)
			}
			Text(
				text = summaryText,
				style = MaterialTheme.typography.bodyMedium,
				color = colors.primary,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier.padding(vertical = 2.dp),
			)
		}

		else -> {
			val summaryText = remember(context, item.count) {
				context.resources.getQuantityStringSafe(R.plurals.new_chapters, item.count, item.count)
			}
			val chevronRotation by animateFloatAsState(
				targetValue = if (item.isExpanded) 180f else 0f,
				animationSpec = spring(dampingRatio = 0.52f, stiffness = 520f),
				label = "expandChevron",
			)
			val pillBg by animateColorAsState(
				targetValue = if (item.isExpanded) colors.surfaceContainerHigh else Color.Transparent,
				animationSpec = motion.fastEffectsSpec(),
				label = "summaryPillBg",
			)
			val pillPadH by animateDpAsState(
				targetValue = if (item.isExpanded) 8.dp else 0.dp,
				animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
				label = "summaryPillPad",
			)

			Column(modifier = Modifier.fillMaxWidth()) {
				Row(
					modifier = Modifier
						.clip(CircleShape)
						.background(pillBg, CircleShape)
						.combinedClickable(
							interactionSource = remember { MutableInteractionSource() },
							indication = ripple(),
							hapticFeedbackEnabled = false,
							onClickLabel = stringResource(if (item.isExpanded) R.string.collapse else R.string.expand),
							onClick = {
								if (!isSelecting) {
									haptic(HapticEffect.LIGHT_CLICK)
								}
								onSummaryOrCollapseClick()
							},
							onLongClick = onLongPress,
						)
						.padding(horizontal = pillPadH.coerceAtLeast(0.dp), vertical = 2.dp),
					verticalAlignment = Alignment.CenterVertically,
				) {
					AnimatedUnreadDotSlot(visible = item.isNew, color = errorDotColor)
					Text(
						text = summaryText,
						style = MaterialTheme.typography.bodyMedium,
						fontWeight = if (item.isExpanded) FontWeight.Medium else FontWeight.Normal,
						color = colors.primary,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
						modifier = Modifier.weight(1f, fill = false),
					)
					Spacer(Modifier.width(2.dp))
					Icon(
						painter = painterResource(R.drawable.ic_expand_more),
						contentDescription = null,
						tint = colors.primary,
						modifier = Modifier
							.size(18.dp)
							.drawWithContent {
								rotate(chevronRotation) { this@drawWithContent.drawContent() }
							},
					)
				}

				AnimatedVisibility(
					visible = item.isExpanded,
					enter = expandVertically(
						animationSpec = spring(dampingRatio = 0.78f, stiffness = 520f),
						expandFrom = Alignment.Top,
					) + fadeIn(animationSpec = tween(durationMillis = 180)),
					exit = shrinkVertically(
						animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 680f),
						shrinkTowards = Alignment.Top,
					) + fadeOut(animationSpec = tween(durationMillis = 120)),
				) {
					val railColor = colors.outlineVariant
					Column(
						modifier = Modifier
							.fillMaxWidth()
							.padding(top = 4.dp)
							.clip(RoundedCornerShape(10.dp))
							.combinedClickable(
								interactionSource = remember { MutableInteractionSource() },
								indication = ripple(),
								hapticFeedbackEnabled = false,
								onClickLabel = stringResource(R.string.collapse),
								onClick = {
									if (!isSelecting) {
										haptic(HapticEffect.LIGHT_CLICK)
									}
									onSummaryOrCollapseClick()
								},
								onLongClick = onLongPress,
							)
							.drawBehind {
								val x = if (layoutDirection == LayoutDirection.Rtl) {
									size.width - 4.dp.toPx()
								} else {
									4.dp.toPx()
								}
								val strokeW = 2.dp.toPx()
								drawLine(
									color = railColor,
									start = Offset(x, 6.dp.toPx()),
									end = Offset(x, (size.height - 6.dp.toPx()).coerceAtLeast(6.dp.toPx())),
									strokeWidth = strokeW,
									cap = StrokeCap.Round,
								)
							}
							.padding(start = 14.dp, top = 2.dp, bottom = 2.dp),
						verticalArrangement = Arrangement.spacedBy(2.dp),
					) {
						chapters.forEachIndexed { idx, chapter ->
							ChapterCascadeRow(
								name = chapter.name,
								isUnread = item.isNew && chapter.isNew,
								showDotSlot = item.isNew,
								errorDotColor = errorDotColor,
								index = idx,
							)
						}
					}
				}
			}
		}
	}
}

@Composable
private fun ChapterCascadeRow(
	name: String,
	isUnread: Boolean,
	showDotSlot: Boolean,
	errorDotColor: Color,
	index: Int,
) {
	val colors = MaterialTheme.colorScheme
	val reveal = remember { Animatable(0f) }
	LaunchedEffect(Unit) {
		val staggerMs = (index * 16).coerceAtMost(96)
		if (staggerMs > 0) delay(staggerMs.toLong())
		reveal.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = 650f))
	}
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.graphicsLayer {
				alpha = reveal.value.coerceIn(0f, 1f)
				translationY = (1f - reveal.value) * -6.dp.toPx()
			}
			.padding(vertical = 2.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		if (showDotSlot) {
			if (isUnread) {
				Box(
					modifier = Modifier
						.size(7.dp)
						.background(errorDotColor, CircleShape),
				)
			} else {
				Spacer(Modifier.size(7.dp))
			}
			Spacer(Modifier.width(8.dp))
		}
		Text(
			text = name,
			style = MaterialTheme.typography.bodyMedium,
			color = colors.onSurfaceVariant,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
		)
	}
}

@Composable
private fun AnimatedUnreadDotSlot(visible: Boolean, color: Color) {
	val progress by animateFloatAsState(
		targetValue = if (visible) 1f else 0f,
		animationSpec = spring(dampingRatio = 0.6f, stiffness = 750f),
		label = "unreadDotProgress",
	)
	if (progress <= 0.005f) return
	Box(
		modifier = Modifier.layout { measurable, constraints ->
			val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
			val fullW = 15.dp.roundToPx()
			val w = (fullW * progress.coerceIn(0f, 1f)).roundToInt()
			layout(w, placeable.height) {
				placeable.placeRelative(0, 0)
			}
		},
		contentAlignment = Alignment.CenterStart,
	) {
		Box(
			modifier = Modifier
				.size(8.dp)
				.graphicsLayer {
					val s = progress.coerceAtLeast(0f)
					scaleX = s
					scaleY = s
					alpha = progress.coerceIn(0f, 1f)
				}
				.background(color, CircleShape),
		)
	}
}

private fun computeEffectiveDx(
	dx: Float,
	widthPx: Int,
	thresholdPx: Float,
	wasUnread: Boolean,
	dismissed: Boolean,
	shake: Float,
): Float = when {
	dismissed -> widthPx.toFloat()
	dx == 0f || widthPx <= 0 -> 0f
	dx < 0f && !wasUnread -> {
		val limit = widthPx * SWIPE_REJECT_RUBBER_LIMIT
		-(limit * tanh(abs(dx) / limit)) + shake
	}

	dx < 0f -> {
		val absDx = abs(dx)
		if (absDx <= thresholdPx) {
			dx
		} else {
			val extra = absDx - thresholdPx
			-(thresholdPx + extra * 0.34f)
		}
	}

	else -> dx
}
