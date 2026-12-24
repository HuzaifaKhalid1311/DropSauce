package org.koitharu.kotatsu.download.ui.list

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.compose.topBarIconColor
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.util.RoundedTopShape
import org.koitharu.kotatsu.core.util.ext.coverCrossfade
import org.koitharu.kotatsu.core.util.ext.getQuantityStringSafe
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.stableMangaCoverKey
import org.koitharu.kotatsu.download.ui.list.chapters.DownloadChapter
import org.koitharu.kotatsu.explore.ui.PagerSwitcherPill
import org.koitharu.kotatsu.list.ui.compose.ExpressiveEmptyState
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ListHeader
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.parsers.util.format
import kotlin.math.roundToInt

@Stable
interface DownloadActions {
	fun onItemClick(item: DownloadItemModel)
	fun onItemLongClick(item: DownloadItemModel)
	fun onExpandClick(item: DownloadItemModel)
	fun onCancelClick(item: DownloadItemModel)
	fun onPauseClick(item: DownloadItemModel)
	fun onResumeClick(item: DownloadItemModel)
	fun onRetryClick(item: DownloadItemModel)
	fun onSolveCaptchaClick(item: DownloadItemModel)
	fun onSkipClick(item: DownloadItemModel)
	fun onSkipAllClick(item: DownloadItemModel)
}

private val ScreenHorizontalMargin = 16.dp
private val CardOuterCorner = 24.dp
private val CardInnerCorner = 4.dp
private val CardPressedSeamCorner = 14.dp
private val CardJoinedGap = 2.dp
private val CoverSize = 64.dp
private val CoverCorner = 14.dp
private val ExpandButtonSize = 30.dp
private val ActionButtonHeight = 38.dp
private val ActionButtonPillCorner = 19.dp
private val ActionButtonInnerCorner = 6.dp
private val ActionButtonPressedCorner = 12.dp
private val ChapterBoxCorner = 16.dp
private val ChapterListMaxHeight = 240.dp
private const val SCROLL_TO_TOP_DURATION_MS = 450L
private val DownloadPlacementSpec = spring<IntOffset>(
	dampingRatio = Spring.DampingRatioNoBouncy,
	stiffness = 620f,
	visibilityThreshold = IntOffset.VisibilityThreshold,
)
private val DownloadFadeInSpec = spring<Float>(stiffness = Spring.StiffnessMedium)
private val DownloadFadeOutSpec = tween<Float>(durationMillis = 120)

private class DownloadCardAction(
	@StringRes val labelRes: Int,
	@DrawableRes val iconRes: Int = 0,
	val isPrimary: Boolean = false,
	val onClick: () -> Unit,
)

@Composable
internal fun DownloadsScreen(
	uiState: DownloadsUiState,
	selectedIds: Set<Long>,
	imageLoader: ImageLoader,
	bottomInset: Dp,
	actions: DownloadActions,
	onTabChanged: (Int) -> Unit,
	onScrollToTop: () -> Unit,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	val scope = rememberCoroutineScope()
	val pagerState = rememberPagerState(initialPage = 0, pageCount = { 2 })
	val activeListState = rememberLazyListState()
	val historyListState = rememberLazyListState()
	val isSelecting = selectedIds.isNotEmpty()
	var scrollTopJob by remember { mutableStateOf<Job?>(null) }

	LaunchedEffect(pagerState) {
		snapshotFlow { pagerState.currentPage }.collect { page ->
			onTabChanged(page)
		}
	}

	val currentItems = if (pagerState.currentPage == 0) uiState.activeItems else uiState.historyItems
	LaunchedEffect(uiState.isLoading, currentItems.singleOrNull()) {
		if (uiState.isLoading || currentItems.singleOrNull() is EmptyState) {
			onScrollToTop()
		}
	}

	fun scrollCurrentTabToTop() {
		val targetListState = if (pagerState.currentPage == 0) activeListState else historyListState
		scrollTopJob?.cancel()
		scrollTopJob = scope.launch {
			targetListState.stopScroll()
			onScrollToTop()
			targetListState.smoothScrollToTop(animated = context.isAnimationsEnabled)
		}
	}

	Box(Modifier.fillMaxSize()) {
		if (uiState.isLoading) {
			LoadingIndicator(
				modifier = Modifier
					.align(Alignment.Center)
					.padding(bottom = bottomInset),
			)
		} else {
			HorizontalPager(
				state = pagerState,
				beyondViewportPageCount = 1,
				userScrollEnabled = !isSelecting,
				modifier = Modifier.fillMaxSize(),
			) { page ->
				DownloadsTabPage(
					items = if (page == 0) uiState.activeItems else uiState.historyItems,
					listState = if (page == 0) activeListState else historyListState,
					selectedIds = selectedIds,
					isSelecting = isSelecting,
					imageLoader = imageLoader,
					bottomInset = bottomInset,
					actions = actions,
				)
			}

			val showTop by remember(pagerState, activeListState, historyListState) {
				derivedStateOf {
					val state = if (pagerState.currentPage == 0) activeListState else historyListState
					state.firstVisibleItemIndex >= 6
				}
			}

			Row(
				modifier = Modifier
					.align(Alignment.BottomCenter)
					.padding(start = 16.dp, end = 16.dp, bottom = bottomInset + 14.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				PagerSwitcherPill(
					titles = listOf(
						stringResource(R.string.downloads_tab_active),
						stringResource(R.string.history),
					),
					pagerState = pagerState,
					enabled = !isSelecting,
					containerColor = colors.surfaceContainer,
					border = BorderStroke(1.dp, colors.outlineVariant),
					shadowElevation = 6.dp,
					onTabReselected = { scrollCurrentTabToTop() },
				)
				AnimatedVisibility(
					visible = showTop,
					enter = expandHorizontally(motion.fastSpatialSpec()) +
						scaleIn(motion.fastSpatialSpec(), initialScale = 0.8f) +
						fadeIn(motion.fastEffectsSpec()),
					exit = shrinkHorizontally(motion.fastSpatialSpec()) +
						scaleOut(motion.fastSpatialSpec(), targetScale = 0.8f) +
						fadeOut(motion.fastEffectsSpec()),
				) {
					Box(modifier = Modifier.padding(start = 10.dp)) {
						SmallFloatingActionButton(
							onClick = ::scrollCurrentTabToTop,
							modifier = Modifier.size(46.dp),
							shape = CircleShape,
						) {
							Icon(painterResource(R.drawable.ic_arrow_up), stringResource(R.string.back_to_top))
						}
					}
				}
			}
		}
	}
}

@Composable
private fun DownloadsTabPage(
	items: List<ListModel>,
	listState: LazyListState,
	selectedIds: Set<Long>,
	isSelecting: Boolean,
	imageLoader: ImageLoader,
	bottomInset: Dp,
	actions: DownloadActions,
) {
	val context = LocalContext.current
	val single = items.singleOrNull()
	Box(Modifier.fillMaxSize()) {
		if (single is EmptyState) {
			ExpressiveEmptyState(
				state = single,
				onActionClick = {},
				modifier = Modifier
					.align(Alignment.Center)
					.padding(bottom = bottomInset + 56.dp),
			)
		} else {
			val firstHeaderTitle = (items.firstOrNull() as? ListHeader)?.getText(context)?.toString()
			val hasPersistentHeader = firstHeaderTitle != null
			// Omit the leading header from LazyColumn so index 0 is always a real card (never a 0dp Spacer).
			val listItems = remember(items, hasPersistentHeader) {
				if (hasPersistentHeader) items.drop(1) else items
			}
			val itemKeys = remember(listItems, context) {
				val seen = HashSet<String>(listItems.size)
				listItems.mapIndexed { index, row ->
					val base = when (row) {
						is DownloadItemModel -> row.id.toString()
						is ListHeader -> "header_${row.getText(context)?.toString().orEmpty()}"
						else -> "${row::class.simpleName}_$index"
					}
					if (seen.add(base)) base else "${base}_$index"
				}
			}
			// Keep the top aligned when a new card is inserted at index 0 while already at the top.
			var wasAtTop by remember { mutableStateOf(true) }
			LaunchedEffect(listState) {
				snapshotFlow {
					listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
				}.collect { wasAtTop = it }
			}
			val firstKey = itemKeys.firstOrNull()
			var lastFirstKey by remember { mutableStateOf(firstKey) }
			LaunchedEffect(firstKey) {
				if (firstKey != null && firstKey != lastFirstKey) {
					if (wasAtTop) {
						listState.scrollToItem(0, 0)
					}
					lastFirstKey = firstKey
				}
			}
			// Suppress placement springs only while an existing card is expanding/collapsing its chapters.
			val currentDownloadIds = remember(listItems) {
				listItems.mapNotNullTo(HashSet()) { (it as? DownloadItemModel)?.id }
			}
			val expandedDownloadIds = remember(listItems) {
				listItems.mapNotNullTo(HashSet()) { (it as? DownloadItemModel)?.takeIf { d -> d.isExpanded }?.id }
			}
			var lastExpandedDownloadIds by remember { mutableStateOf(expandedDownloadIds) }
			var isExpandAnimating by remember { mutableStateOf(false) }
			if (expandedDownloadIds != lastExpandedDownloadIds) {
				val toggled = (expandedDownloadIds - lastExpandedDownloadIds) + (lastExpandedDownloadIds - expandedDownloadIds)
				lastExpandedDownloadIds = expandedDownloadIds
				if (toggled.any { it in currentDownloadIds }) {
					isExpandAnimating = true
				}
			}
			LaunchedEffect(expandedDownloadIds) {
				if (isExpandAnimating) {
					delay(420L)
					isExpandAnimating = false
				}
			}
			val activePlacementSpec = if (isExpandAnimating) null else DownloadPlacementSpec
			val sectionHeaders = remember(listItems, firstHeaderTitle, context) {
				if (firstHeaderTitle == null) {
					emptyList()
				} else {
					buildList {
						add(-1 to firstHeaderTitle)
						listItems.forEachIndexed { index, row ->
							if (row is ListHeader) {
								add(index to row.getText(context)?.toString().orEmpty())
							}
						}
					}
				}
			}
			val activeHeaderPos by remember(listState, sectionHeaders) {
				derivedStateOf {
					if (sectionHeaders.isEmpty()) return@derivedStateOf -1
					val firstIndex = listState.firstVisibleItemIndex
					var active = 0
					for (i in 1 until sectionHeaders.size) {
						val headerIndex = sectionHeaders[i].first
						if (headerIndex < firstIndex) {
							active = i
						} else if (headerIndex == firstIndex) {
							if (listState.firstVisibleItemScrollOffset > 0) {
								active = i
							}
							break
						} else {
							val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == headerIndex }
							if (info != null && info.offset <= 0) {
								active = i
							}
							break
						}
					}
					active
				}
			}

			Column(Modifier.fillMaxSize()) {
				if (hasPersistentHeader) {
					val target = sectionHeaders.getOrElse(activeHeaderPos) { sectionHeaders.first() }
					PersistentDownloadSectionHeader(
						sectionIndex = activeHeaderPos.coerceAtLeast(0),
						title = target.second,
					)
				}
				Box(Modifier.weight(1f).fillMaxWidth()) {
					LazyColumn(
						state = listState,
						contentPadding = PaddingValues(
							top = if (hasPersistentHeader) 0.dp else 8.dp,
							bottom = bottomInset + 84.dp,
						),
						modifier = Modifier
							.fillMaxSize()
							.clip(RoundedTopShape(radius = CardOuterCorner, inset = ScreenHorizontalMargin))
							.nestedScroll(rememberNestedScrollInteropConnection()),
					) {
						itemsIndexed(
							items = listItems,
							key = { index, _ -> itemKeys[index] },
							contentType = { _, row -> row::class },
						) { index, row ->
							when (row) {
								is ListHeader -> DownloadSectionHeader(
									title = row.getText(context)?.toString().orEmpty(),
									modifier = Modifier.animateItem(
										fadeInSpec = DownloadFadeInSpec,
										placementSpec = activePlacementSpec,
										fadeOutSpec = DownloadFadeOutSpec,
									),
								)

								is DownloadItemModel -> {
									val prev = listItems.getOrNull(index - 1) as? DownloadItemModel
									val next = listItems.getOrNull(index + 1) as? DownloadItemModel
									val hasAbove = prev != null
									val hasBelow = next != null
									val isSelected = row.id.mostSignificantBits in selectedIds
									DownloadCard(
										item = row,
										hasAbove = hasAbove,
										hasBelow = hasBelow,
										isSelected = isSelected,
										hasSelectedAbove = isSelected && prev != null && prev.id.mostSignificantBits in selectedIds,
										hasSelectedBelow = isSelected && next != null && next.id.mostSignificantBits in selectedIds,
										isSelecting = isSelecting,
										imageLoader = imageLoader,
										actions = actions,
										modifier = Modifier
											.animateItem(
												fadeInSpec = DownloadFadeInSpec,
												placementSpec = activePlacementSpec,
												fadeOutSpec = DownloadFadeOutSpec,
											)
											.padding(
												start = ScreenHorizontalMargin,
												end = ScreenHorizontalMargin,
												bottom = if (hasBelow) CardJoinedGap else 0.dp,
											),
									)
								}
							}
						}
					}
					ComposeFastScroller(
						listState = listState,
						totalItemsCount = listItems.size,
						sectionTitleAt = { null },
						topContentPadding = 4.dp,
						bottomContentPadding = bottomInset + 72.dp,
					)
				}
			}
		}
	}
}

@Composable
private fun PersistentDownloadSectionHeader(
	sectionIndex: Int,
	title: String,
) {
	val motion = MaterialTheme.motionScheme
	AnimatedContent(
		targetState = sectionIndex to title,
		contentKey = { it.second },
		transitionSpec = {
			val scrollingDown = targetState.first >= initialState.first
			val enterOffset: (Int) -> Int = { if (scrollingDown) it / 2 else -it / 2 }
			val exitOffset: (Int) -> Int = { if (scrollingDown) -it / 2 else it / 2 }
			(slideInVertically(motion.fastSpatialSpec(), enterOffset) + fadeIn(motion.fastEffectsSpec()))
				.togetherWith(slideOutVertically(motion.fastSpatialSpec(), exitOffset) + fadeOut(motion.fastEffectsSpec()))
		},
		label = "persistentDownloadSectionHeader",
		modifier = Modifier
			.fillMaxWidth()
			.padding(
				start = ScreenHorizontalMargin + 12.dp,
				end = ScreenHorizontalMargin + 8.dp,
				top = 8.dp,
				bottom = 8.dp,
			)
			.clipToBounds()
			.semantics { heading() },
	) { (_, label) ->
		Text(
			text = label,
			style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
			fontWeight = FontWeight.SemiBold,
			color = MaterialTheme.colorScheme.primary,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier.fillMaxWidth(),
		)
	}
}

/**
 * Single-curve scroll to item 0 that self-corrects against variable-height cards on every frame,
 * avoiding Compose's built-in `animateScrollToItem(0)` mid-flight stop when item 0 enters view.
 */
private suspend fun LazyListState.smoothScrollToTop(animated: Boolean) {
	if (!animated) {
		scrollToItem(0)
		return
	}
	if (firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0) return
	val durationNanos = SCROLL_TO_TOP_DURATION_MS * 1_000_000f
	coroutineScope {
		val job = coroutineContext[Job]
		val dragWatch = launch {
			interactionSource.interactions.first { it is DragInteraction.Start }
			job?.cancel()
		}
		try {
			val startNanos = withFrameNanos { it }
			var prevRemainingFraction = 1f
			while (true) {
				val elapsedNanos = (withFrameNanos { it } - startNanos).coerceAtLeast(0L)
				if (isScrollInProgress) return@coroutineScope
				if (firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0) break

				val t = (elapsedNanos / durationNanos).coerceIn(0f, 1f)
				val remainingFraction = (1f - FastOutSlowInEasing.transform(t)).coerceAtLeast(0f)
				val stepFraction = if (prevRemainingFraction > 0f) {
					((prevRemainingFraction - remainingFraction) / prevRemainingFraction).coerceIn(0f, 1f)
				} else {
					1f
				}
				prevRemainingFraction = remainingFraction

				val visible = layoutInfo.visibleItemsInfo
				if (visible.isEmpty()) {
					scrollToItem(0)
					break
				}
				val avgItemHeight = (visible.sumOf { it.size }.toFloat() / visible.size).coerceAtLeast(1f)
				val liveRemainingPx = if (firstVisibleItemIndex == 0) {
					firstVisibleItemScrollOffset.toFloat()
				} else {
					firstVisibleItemIndex * avgItemHeight + firstVisibleItemScrollOffset
				}
				val delta = liveRemainingPx * stepFraction
				if (delta > 0f) {
					if (firstVisibleItemIndex == 0 || delta <= avgItemHeight * 1.5f) {
						scrollBy(-delta)
					} else {
						val nextPx = (liveRemainingPx - delta).coerceAtLeast(0f)
						val nextIndex = (nextPx / avgItemHeight).toInt()
						val nextOffset = (nextPx - nextIndex * avgItemHeight).roundToInt().coerceAtLeast(0)
						scrollToItem(nextIndex, nextOffset)
					}
				}
				if (t >= 1f) {
					if (firstVisibleItemIndex > 0 || firstVisibleItemScrollOffset > 0) {
						scrollToItem(0, 0)
					}
					break
				}
			}
		} finally {
			dragWatch.cancel()
		}
	}
}

@Composable
private fun DownloadSectionHeader(
	title: String,
	modifier: Modifier = Modifier,
) {
	Text(
		text = title,
		style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
		fontWeight = FontWeight.SemiBold,
		color = MaterialTheme.colorScheme.primary,
		maxLines = 1,
		overflow = TextOverflow.Ellipsis,
		modifier = modifier
			.fillMaxWidth()
			.padding(
				start = ScreenHorizontalMargin + 12.dp,
				end = ScreenHorizontalMargin + 8.dp,
				top = 18.dp,
				bottom = 8.dp,
			)
			.semantics { heading() },
	)
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun DownloadCard(
	item: DownloadItemModel,
	hasAbove: Boolean,
	hasBelow: Boolean,
	isSelected: Boolean,
	hasSelectedAbove: Boolean,
	hasSelectedBelow: Boolean,
	isSelecting: Boolean,
	imageLoader: ImageLoader,
	actions: DownloadActions,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val density = LocalDensity.current
	val colors = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	val wide = LocalConfiguration.current.screenWidthDp >= 600
	val chapters by item.chapters.collectAsStateWithLifecycle()

	val currentItem by rememberUpdatedState(item)
	val currentActions by rememberUpdatedState(actions)
	val currentIsSelecting by rememberUpdatedState(isSelecting)

	val selectionStrokeWidth = dimensionResource(R.dimen.selection_stroke_width)
	val cardPad = if (wide) 16.dp else 14.dp

	val interactionSource = remember { MutableInteractionSource() }
	val isPressed by interactionSource.collectIsPressedAsState()
	val seamCorner by animateDpAsState(
		targetValue = if (isPressed) CardPressedSeamCorner else CardInnerCorner,
		animationSpec = motion.fastSpatialSpec(),
		label = "downloadSeamCorner",
	)
	val safeSeamCorner = seamCorner.coerceAtLeast(0.dp)
	val topCorner = when {
		hasSelectedAbove -> 0.dp
		hasAbove -> safeSeamCorner
		else -> CardOuterCorner
	}
	val bottomCorner = when {
		hasSelectedBelow -> 0.dp
		hasBelow -> safeSeamCorner
		else -> CardOuterCorner
	}
	val cardShape = RoundedCornerShape(
		topStart = topCorner,
		topEnd = topCorner,
		bottomEnd = bottomCorner,
		bottomStart = bottomCorner,
	)

	val selectDip = remember { Animatable(1f) }
	val isFirstSelectPass = remember { booleanArrayOf(true) }
	LaunchedEffect(isSelected) {
		if (isFirstSelectPass[0]) {
			isFirstSelectPass[0] = false
			return@LaunchedEffect
		}
		selectDip.animateTo(0.97f, spring(stiffness = Spring.StiffnessHigh))
		selectDip.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow))
	}

	val baseFill = colors.surfaceContainer
	val selectedFill = lerp(baseFill, colors.primary, 0.20f)
	val cardFill by animateColorAsState(
		targetValue = if (isSelected) selectedFill else baseFill,
		animationSpec = motion.fastEffectsSpec(),
		label = "downloadCardFill",
	)

	val isActivelyRunning = item.workState == WorkInfo.State.RUNNING && !item.isPaused
	val showIndeterminate = isActivelyRunning && (item.isIndeterminate || item.max <= 0)
	val showPercent = item.workState == WorkInfo.State.RUNNING && !showIndeterminate && item.max > 0
	val showProgress = item.workState == WorkInfo.State.RUNNING

	val statusText = when (item.workState) {
		WorkInfo.State.ENQUEUED,
		WorkInfo.State.BLOCKED -> stringResource(if (item.isPaused) R.string.paused else R.string.queued)
		WorkInfo.State.RUNNING -> stringResource(if (item.isPaused) R.string.paused else R.string.manga_downloading_)
		WorkInfo.State.SUCCEEDED -> stringResource(R.string.download_complete)
		WorkInfo.State.FAILED -> stringResource(R.string.error_occurred)
		WorkInfo.State.CANCELLED -> stringResource(R.string.canceled)
	}
	val statusColor = when {
		isActivelyRunning -> colors.primary
		item.workState == WorkInfo.State.FAILED -> colors.error
		else -> colors.onSurfaceVariant
	}

	val isErrorDetail = when (item.workState) {
		WorkInfo.State.RUNNING -> item.isPaused && item.error != null
		WorkInfo.State.FAILED -> item.error != null
		else -> false
	}
	val detailsText: String? = when (item.workState) {
		WorkInfo.State.RUNNING -> when {
			item.isPaused -> item.error
			item.isStuck -> stringResource(R.string.stuck)
			else -> item.getEtaString()?.toString()
		}

		WorkInfo.State.SUCCEEDED -> if (item.chaptersDownloaded > 0) {
			LocalResources.current.getQuantityStringSafe(R.plurals.chapters, item.chaptersDownloaded, item.chaptersDownloaded)
		} else {
			null
		}

		WorkInfo.State.FAILED -> item.error
		else -> null
	}

	val showSolve = (item.workState == WorkInfo.State.RUNNING && item.isPaused && item.isCaptchaError) ||
		(item.workState == WorkInfo.State.FAILED && item.isCaptchaError)
	val showPause = item.workState == WorkInfo.State.RUNNING && item.canPause
	val showResume = (item.workState == WorkInfo.State.ENQUEUED || item.workState == WorkInfo.State.BLOCKED) && item.canResume ||
		(item.workState == WorkInfo.State.RUNNING && item.isPaused) ||
		item.workState == WorkInfo.State.FAILED
	val showContinue = item.canContinue
	val resumeLabelRes = when (item.workState) {
		WorkInfo.State.RUNNING -> if (item.error == null) R.string.resume else R.string.retry
		WorkInfo.State.FAILED -> R.string.retry
		else -> R.string.resume
	}
	val showSkip = item.workState == WorkInfo.State.RUNNING && item.isPaused && item.error != null
	val showSkipAll = showSkip
	val showCancel = item.workState == WorkInfo.State.ENQUEUED ||
		item.workState == WorkInfo.State.BLOCKED ||
		item.workState == WorkInfo.State.RUNNING

	val coverPx = with(density) { CoverSize.roundToPx() }
	val manga = item.manga

	fun dispatchButtonAction(action: () -> Unit) {
		if (currentIsSelecting) {
			currentActions.onItemClick(currentItem)
		} else {
			action()
		}
	}

	val cardActions = buildList {
		if (showSolve) {
			add(
				DownloadCardAction(
					labelRes = R.string.captcha_solve,
					iconRes = R.drawable.ic_bot,
					isPrimary = true,
					onClick = { dispatchButtonAction { currentActions.onSolveCaptchaClick(currentItem) } },
				),
			)
		}
		if (showPause) {
			add(
				DownloadCardAction(
					labelRes = R.string.pause,
					iconRes = R.drawable.ic_action_pause,
					isPrimary = true,
					onClick = { dispatchButtonAction { currentActions.onPauseClick(currentItem) } },
				),
			)
		}
		if (showResume) {
			add(
				DownloadCardAction(
					labelRes = resumeLabelRes,
					iconRes = R.drawable.ic_play,
					isPrimary = !showSolve,
					onClick = {
						dispatchButtonAction {
							if (currentItem.canRetry) {
								currentActions.onRetryClick(currentItem)
							} else {
								currentActions.onResumeClick(currentItem)
							}
						}
					},
				),
			)
		}
		if (showContinue) {
			add(
				DownloadCardAction(
					labelRes = R.string._continue,
					iconRes = R.drawable.ic_play,
					isPrimary = true,
					onClick = { dispatchButtonAction { currentActions.onRetryClick(currentItem) } },
				),
			)
		}
		if (showSkip) {
			add(
				DownloadCardAction(
					labelRes = R.string.skip,
					onClick = { dispatchButtonAction { currentActions.onSkipClick(currentItem) } },
				),
			)
		}
		if (showSkipAll) {
			add(
				DownloadCardAction(
					labelRes = R.string.skip_all,
					onClick = { dispatchButtonAction { currentActions.onSkipAllClick(currentItem) } },
				),
			)
		}
		if (showCancel) {
			add(
				DownloadCardAction(
					labelRes = android.R.string.cancel,
					iconRes = R.drawable.ic_close,
					onClick = { dispatchButtonAction { currentActions.onCancelClick(currentItem) } },
				),
			)
		}
	}

	val selectionFillPath = remember { Path() }
	val selectionStrokePath = remember { Path() }
	val selectionStrokeColor = colors.primary

	Column(
		modifier = modifier
			.fillMaxWidth()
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
			.combinedClickable(
				interactionSource = interactionSource,
				indication = null,
				hapticFeedbackEnabled = false,
				onClick = { currentActions.onItemClick(currentItem) },
				onLongClick = { currentActions.onItemLongClick(currentItem) },
			)
			.graphicsLayer {
				val scale = selectDip.value
				scaleX = scale
				scaleY = scale
			}
			.drawWithContent {
				drawContent()
				if (isSelected) {
					val bridgePx = if (hasSelectedBelow) CardJoinedGap.toPx() else 0f
					val strokePx = selectionStrokeWidth.toPx()
					val halfStroke = strokePx / 2f
					val topR = if (hasSelectedAbove) 0f else (topCorner.toPx() - halfStroke).coerceAtLeast(0f)
					val bottomR = if (hasSelectedBelow) 0f else (bottomCorner.toPx() - halfStroke).coerceAtLeast(0f)
					val boxTop = if (hasSelectedAbove) 0f else halfStroke
					val boxBottom = if (hasSelectedBelow) size.height + bridgePx else size.height - halfStroke

					if (hasSelectedBelow && bridgePx > 0f) {
						selectionFillPath.rewind()
						selectionFillPath.addRect(Rect(0f, size.height, size.width, size.height + bridgePx))
						drawPath(selectionFillPath, color = cardFill)
					}

					selectionStrokePath.rewind()
					val bounds = Rect(halfStroke, boxTop, (size.width - halfStroke).coerceAtLeast(halfStroke), boxBottom)
					buildMergedSelectionStroke(
						path = selectionStrokePath,
						bounds = bounds,
						topRadius = topR,
						bottomRadius = bottomR,
						hasSelectedAbove = hasSelectedAbove,
						hasSelectedBelow = hasSelectedBelow,
					)
					drawPath(
						path = selectionStrokePath,
						color = selectionStrokeColor,
						style = Stroke(width = strokePx),
					)
				}
			}
			.clip(cardShape)
			.background(cardFill)
			.indication(interactionSource, LocalIndication.current)
			.padding(cardPad),
	) {
		Row(
			modifier = Modifier.fillMaxWidth(),
			verticalAlignment = Alignment.Top,
		) {
			AsyncImage(
				model = remember(manga?.id, manga?.coverUrl, coverPx) {
					ImageRequest.Builder(context)
						.data(manga?.coverUrl)
						.size(coverPx)
						.mangaSourceExtra(manga?.source)
						.apply {
							if (manga != null) {
								stableMangaCoverKey(manga, manga.coverUrl)
							}
						}
						.coverCrossfade(context)
						.build()
				},
				imageLoader = imageLoader,
				contentDescription = manga?.title,
				contentScale = ContentScale.Crop,
				modifier = Modifier
					.size(CoverSize)
					.clip(RoundedCornerShape(CoverCorner))
					.background(colors.surfaceContainerHighest),
			)

			Column(
				modifier = Modifier
					.weight(1f)
					.padding(start = 14.dp, end = 8.dp),
			) {
				Text(
					text = manga?.title ?: stringResource(R.string.unknown),
					style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, lineHeight = 21.sp),
					fontWeight = FontWeight.SemiBold,
					color = colors.onSurface,
					maxLines = 2,
					overflow = TextOverflow.Ellipsis,
				)
				Spacer(Modifier.height(4.dp))
				Row(verticalAlignment = Alignment.CenterVertically) {
					if (isActivelyRunning) {
						Box(
							modifier = Modifier
								.size(6.dp)
								.clip(CircleShape)
								.background(colors.primary),
						)
						Spacer(Modifier.width(6.dp))
					}
					Text(
						text = statusText,
						style = if (isActivelyRunning || item.workState == WorkInfo.State.FAILED) {
							MaterialTheme.typography.labelMedium
						} else {
							MaterialTheme.typography.bodySmall
						},
						fontWeight = if (isActivelyRunning || item.workState == WorkInfo.State.FAILED) {
							FontWeight.SemiBold
						} else {
							FontWeight.Medium
						},
						color = statusColor,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
					)
				}
				if (!detailsText.isNullOrEmpty()) {
					Spacer(Modifier.height(2.dp))
					Text(
						text = detailsText,
						style = MaterialTheme.typography.bodySmall.copy(
							fontFeatureSettings = if (!isErrorDetail) "tnum" else null,
						),
						fontWeight = if (isErrorDetail) FontWeight.Medium else FontWeight.Normal,
						color = if (isErrorDetail) colors.error else colors.onSurfaceVariant,
						maxLines = 4,
						overflow = TextOverflow.Ellipsis,
					)
				}
			}

			val hasChapters = !chapters.isNullOrEmpty()
			if (hasChapters || showPercent) {
				Column(
					horizontalAlignment = Alignment.End,
					verticalArrangement = Arrangement.spacedBy(6.dp),
				) {
					if (hasChapters) {
						val expandLabel = stringResource(if (item.isExpanded) R.string.collapse else R.string.expand)
						val rotation by animateFloatAsState(
							targetValue = if (item.isExpanded) 180f else 0f,
							animationSpec = motion.fastSpatialSpec(),
							label = "expandChevron",
						)
						val expandBg by animateColorAsState(
							targetValue = if (item.isExpanded) colors.primaryContainer else colors.surfaceContainerHighest,
							animationSpec = motion.fastEffectsSpec(),
							label = "expandBg",
						)
						val expandTint by animateColorAsState(
							targetValue = if (item.isExpanded) colors.onPrimaryContainer else topBarIconColor(),
							animationSpec = motion.fastEffectsSpec(),
							label = "expandTint",
						)
						TooltipBox(
							positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
							tooltip = { PlainTooltip { Text(expandLabel) } },
							state = rememberTooltipState(),
						) {
							Box(
								contentAlignment = Alignment.Center,
								modifier = Modifier
									.size(ExpandButtonSize)
									.clip(CircleShape)
									.background(expandBg)
									.clickable { currentActions.onExpandClick(currentItem) },
							) {
								Icon(
									painter = painterResource(R.drawable.ic_expand_more),
									contentDescription = expandLabel,
									tint = expandTint,
									modifier = Modifier
										.size(18.dp)
										.graphicsLayer { rotationZ = rotation },
								)
							}
						}
					}
					if (showPercent) {
						Text(
							text = stringResource(R.string.percent_string_pattern, (item.percent * 100f).format(1)),
							style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
							fontWeight = FontWeight.SemiBold,
							color = if (item.isPaused) colors.onSurfaceVariant else colors.primary,
							maxLines = 1,
							softWrap = false,
						)
					}
				}
			}
		}

		if (showProgress) {
			Spacer(Modifier.height(12.dp))
			val trackColor by animateColorAsState(
				targetValue = if (item.isPaused) colors.surfaceContainerHighest else colors.primary.copy(alpha = 0.18f),
				animationSpec = motion.fastEffectsSpec(),
				label = "downloadTrackColor",
			)
			if (showIndeterminate) {
				LinearWavyProgressIndicator(
					color = colors.primary,
					trackColor = trackColor,
					modifier = Modifier.fillMaxWidth(),
				)
			} else {
				val target = if (item.max > 0) item.percent else 0f
				val animatedProgress by animateFloatAsState(
					targetValue = target,
					animationSpec = motion.defaultEffectsSpec(),
					label = "downloadProgress",
				)
				val indicatorColor by animateColorAsState(
					targetValue = if (item.isPaused) colors.onSurfaceVariant.copy(alpha = 0.45f) else colors.primary,
					animationSpec = motion.fastEffectsSpec(),
					label = "downloadProgressColor",
				)
				LinearWavyProgressIndicator(
					progress = { animatedProgress.coerceIn(0f, 1f) },
					color = indicatorColor,
					trackColor = trackColor,
					amplitude = { progress ->
						if (item.isPaused || progress <= 0.1f || progress >= 0.95f) 0f else 1f
					},
					modifier = Modifier.fillMaxWidth(),
				)
			}
		}

		AnimatedVisibility(
			visible = item.isExpanded && !chapters.isNullOrEmpty(),
			enter = expandVertically(motion.defaultSpatialSpec(), expandFrom = Alignment.Top) +
				fadeIn(motion.fastEffectsSpec()),
			exit = shrinkVertically(motion.defaultSpatialSpec(), shrinkTowards = Alignment.Top) +
				fadeOut(motion.fastEffectsSpec()),
		) {
			val chapterItems = chapters.orEmpty()
			if (chapterItems.isNotEmpty()) {
				DownloadChaptersBox(
					chapters = chapterItems,
					chaptersDownloaded = item.chaptersDownloaded,
					modifier = Modifier.padding(top = 12.dp),
				)
			}
		}

		if (cardActions.isNotEmpty()) {
			Spacer(Modifier.height(12.dp))
			val actionsModifier = Modifier
				.fillMaxWidth()
				.alpha(if (isSelecting) 0.5f else 1f)
			if (cardActions.size <= 2) {
				Row(
					modifier = actionsModifier,
					horizontalArrangement = Arrangement.spacedBy(
						ButtonGroupDefaults.ConnectedSpaceBetween,
						Alignment.End,
					),
					verticalAlignment = Alignment.CenterVertically,
				) {
					cardActions.forEachIndexed { index, action ->
						DownloadActionButton(
							action = action,
							connectStart = index > 0,
							connectEnd = index < cardActions.lastIndex,
						)
					}
				}
			} else {
				FlowRow(
					modifier = actionsModifier,
					horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
					verticalArrangement = Arrangement.spacedBy(6.dp),
				) {
					cardActions.forEach { action ->
						DownloadActionButton(
							action = action,
							connectStart = false,
							connectEnd = false,
						)
					}
				}
			}
		}
	}
}

@Composable
private fun DownloadActionButton(
	action: DownloadCardAction,
	connectStart: Boolean,
	connectEnd: Boolean,
) {
	val colors = MaterialTheme.colorScheme
	val interactionSource = remember { MutableInteractionSource() }
	val isPressed by interactionSource.collectIsPressedAsState()
	val startCorner by animateDpAsState(
		targetValue = when {
			isPressed -> ActionButtonPressedCorner
			connectStart -> ActionButtonInnerCorner
			else -> ActionButtonPillCorner
		},
		animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
		label = "actionStartCorner",
	)
	val endCorner by animateDpAsState(
		targetValue = when {
			isPressed -> ActionButtonPressedCorner
			connectEnd -> ActionButtonInnerCorner
			else -> ActionButtonPillCorner
		},
		animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
		label = "actionEndCorner",
	)
	val safeStart = startCorner.coerceAtLeast(0.dp)
	val safeEnd = endCorner.coerceAtLeast(0.dp)
	val shape = RoundedCornerShape(
		topStart = safeStart,
		bottomStart = safeStart,
		topEnd = safeEnd,
		bottomEnd = safeEnd,
	)
	val containerColor = if (action.isPrimary) colors.primaryContainer else colors.surfaceContainerHighest
	val contentColor = if (action.isPrimary) colors.onPrimaryContainer else colors.onSurface

	Row(
		modifier = Modifier
			.height(ActionButtonHeight)
			.clip(shape)
			.background(containerColor)
			.clickable(
				interactionSource = interactionSource,
				indication = LocalIndication.current,
				onClick = action.onClick,
			)
			.padding(horizontal = 14.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.Center,
	) {
		if (action.iconRes != 0) {
			Icon(
				painter = painterResource(action.iconRes),
				contentDescription = null,
				tint = contentColor,
				modifier = Modifier.size(18.dp),
			)
			Spacer(Modifier.width(6.dp))
		}
		Text(
			text = stringResource(action.labelRes),
			style = MaterialTheme.typography.labelLarge,
			fontWeight = if (action.isPrimary) FontWeight.SemiBold else FontWeight.Medium,
			color = contentColor,
			maxLines = 1,
			softWrap = false,
		)
	}
}

@Composable
private fun DownloadChaptersBox(
	chapters: List<DownloadChapter>,
	chaptersDownloaded: Int,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	val layoutDirection = LocalLayoutDirection.current
	val listState = rememberLazyListState()
	val consumeParentVerticalScroll = remember(listState) {
		object : NestedScrollConnection {
			override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
				return if (listState.canScrollForward || listState.canScrollBackward) {
					Offset(0f, available.y)
				} else {
					Offset.Zero
				}
			}

			override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
				return if (listState.canScrollForward || listState.canScrollBackward) {
					Velocity(0f, available.y)
				} else {
					Velocity.Zero
				}
			}
		}
	}
	LaunchedEffect(chaptersDownloaded, chapters.size) {
		if (chapters.isEmpty()) return@LaunchedEffect
		val viewportHeight = snapshotFlow { listState.layoutInfo.viewportSize.height }.first { it > 0 }
		val targetPos = chaptersDownloaded.coerceIn(chapters.indices)
		listState.scrollToItem(targetPos, -(viewportHeight / 3))
	}
	val scrollbarColor = colors.onSurfaceVariant.copy(alpha = 0.35f)
	Surface(
		shape = RoundedCornerShape(ChapterBoxCorner),
		color = colors.surfaceContainerLow,
		modifier = modifier.fillMaxWidth(),
	) {
		LazyColumn(
			state = listState,
			contentPadding = PaddingValues(vertical = 8.dp),
			modifier = Modifier
				.fillMaxWidth()
				.heightIn(max = ChapterListMaxHeight)
				.nestedScroll(consumeParentVerticalScroll)
				.drawWithContent {
					drawContent()
					val layout = listState.layoutInfo
					val total = layout.totalItemsCount
					val visible = layout.visibleItemsInfo
					if (total > 0 && visible.size < total) {
						val padY = 8.dp.toPx()
						val trackHeight = (size.height - padY * 2).coerceAtLeast(1f)
						val thumbWidth = 3.dp.toPx()
						val thumbHeight = (trackHeight * visible.size / total).coerceIn(20.dp.toPx(), trackHeight)
						val fraction = listState.firstVisibleItemIndex.toFloat() / (total - visible.size).coerceAtLeast(1)
						val top = padY + (trackHeight - thumbHeight) * fraction.coerceIn(0f, 1f)
						val x = if (layoutDirection == LayoutDirection.Rtl) {
							4.dp.toPx()
						} else {
							size.width - thumbWidth - 4.dp.toPx()
						}
						drawRoundRect(
							color = scrollbarColor,
							topLeft = Offset(x, top),
							size = Size(thumbWidth, thumbHeight),
							cornerRadius = CornerRadius(thumbWidth / 2f, thumbWidth / 2f),
						)
					}
				},
		) {
			itemsIndexed(
				items = chapters,
				key = { index, chapter -> "${chapter.id}_$index" },
			) { _, chapter ->
				DownloadChapterRow(chapter)
			}
		}
	}
}

@Composable
private fun DownloadChapterRow(chapter: DownloadChapter) {
	val colors = MaterialTheme.colorScheme
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.padding(horizontal = 12.dp, vertical = 4.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		if (!chapter.number.isNullOrEmpty()) {
			Box(
				modifier = Modifier
					.widthIn(min = 28.dp)
					.height(26.dp)
					.clip(RoundedCornerShape(8.dp))
					.background(if (chapter.isDownloaded) colors.primaryContainer else colors.surfaceContainerHighest)
					.padding(horizontal = 6.dp),
				contentAlignment = Alignment.Center,
			) {
				Text(
					text = chapter.number,
					style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
					color = if (chapter.isDownloaded) colors.onPrimaryContainer else colors.onSurfaceVariant,
					maxLines = 1,
					softWrap = false,
				)
			}
			Spacer(Modifier.width(12.dp))
		}
		Text(
			text = chapter.name,
			style = MaterialTheme.typography.bodySmall,
			color = if (chapter.isDownloaded) colors.onSurface else colors.onSurfaceVariant,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier.weight(1f),
		)
		if (chapter.isDownloaded) {
			Spacer(Modifier.width(8.dp))
			Icon(
				painter = painterResource(R.drawable.ic_check),
				contentDescription = null,
				tint = colors.primary,
				modifier = Modifier.size(16.dp),
			)
		}
	}
}

private fun buildMergedSelectionStroke(
	path: Path,
	bounds: Rect,
	topRadius: Float,
	bottomRadius: Float,
	hasSelectedAbove: Boolean,
	hasSelectedBelow: Boolean,
) {
	when {
		!hasSelectedAbove && !hasSelectedBelow -> {
			path.addRoundRect(
				RoundRect(
					rect = bounds,
					topLeft = CornerRadius(topRadius, topRadius),
					topRight = CornerRadius(topRadius, topRadius),
					bottomRight = CornerRadius(bottomRadius, bottomRadius),
					bottomLeft = CornerRadius(bottomRadius, bottomRadius),
				),
			)
		}

		!hasSelectedAbove -> {
			val r = topRadius
			path.moveTo(bounds.left, bounds.bottom)
			path.lineTo(bounds.left, bounds.top + r)
			if (r > 0f) {
				path.arcTo(Rect(bounds.left, bounds.top, bounds.left + 2 * r, bounds.top + 2 * r), 180f, 90f, false)
			}
			path.lineTo(bounds.right - r, bounds.top)
			if (r > 0f) {
				path.arcTo(Rect(bounds.right - 2 * r, bounds.top, bounds.right, bounds.top + 2 * r), 270f, 90f, false)
			}
			path.lineTo(bounds.right, bounds.bottom)
		}

		!hasSelectedBelow -> {
			val r = bottomRadius
			path.moveTo(bounds.left, bounds.top)
			path.lineTo(bounds.left, bounds.bottom - r)
			if (r > 0f) {
				path.arcTo(Rect(bounds.left, bounds.bottom - 2 * r, bounds.left + 2 * r, bounds.bottom), 180f, -90f, false)
			}
			path.lineTo(bounds.right - r, bounds.bottom)
			if (r > 0f) {
				path.arcTo(Rect(bounds.right - 2 * r, bounds.bottom - 2 * r, bounds.right, bounds.bottom), 90f, -90f, false)
			}
			path.lineTo(bounds.right, bounds.top)
		}

		else -> {
			path.moveTo(bounds.left, bounds.top)
			path.lineTo(bounds.left, bounds.bottom)
			path.moveTo(bounds.right, bounds.top)
			path.lineTo(bounds.right, bounds.bottom)
		}
	}
}
