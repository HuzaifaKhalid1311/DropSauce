package org.koitharu.kotatsu.core.ui.list.fastscroll

import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.ancestors
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectIndexed
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.list.LocalScrollSections
import org.koitharu.kotatsu.core.ui.list.PinnedHeaderState
import org.koitharu.kotatsu.core.ui.list.ScrollSections
import org.koitharu.kotatsu.core.ui.list.statusBarOverlap
import org.koitharu.kotatsu.core.ui.util.SpringPopAnimator
import org.koitharu.kotatsu.core.util.ext.animatorDurationScale
import org.koitharu.kotatsu.core.util.ext.findActivity
import org.koitharu.kotatsu.main.ui.owners.BottomNavOwner
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val SCROLLBAR_HIDE_DELAY_MS = 1000L
private const val TRACK_SNAP_RANGE_PX = 5f
private const val SECTION_TICK_INTERVAL_MS = 80L

/** Side margins of every scrolling page (`list_margin_*`); the resting scrollbar just fits in the end one. */
val ListMarginStart = 8.dp
val ListMarginEnd = 8.dp

/**
 * Compose twin of [FastScroller], matching History's scrollbar (`e10b724a`) in metrics, colours,
 * springs, right-pivoted label pill, nav-pill clearance, and haptic ticks. Only grabs touches on
 * the thumb itself (± touch slop) so buttons and swipe gestures near the right edge stay clickable.
 */
@Composable
fun ComposeFastScroller(
	listState: LazyListState,
	totalItemsCount: Int = remember(listState) { derivedStateOf { listState.layoutInfo.totalItemsCount } }.value,
	sectionTitleAt: (Int) -> String? = { null },
	topContentPadding: Dp = 0.dp,
	endInset: Dp = 0.dp,
	pinnedHeader: PinnedHeaderState? = null,
	enabled: Boolean = true,
	onDragStateChanged: (Boolean) -> Unit = {},
	modifier: Modifier = Modifier,
) {
	val adapter = remember(listState) {
		object : FastScrollAdapter {
			override val key: Any get() = listState
			override val canScroll: Boolean get() = listState.canScrollForward || listState.canScrollBackward
			override val isScrolling: Boolean get() = listState.isScrollInProgress
			override val endPadding: Int get() = listState.layoutInfo.afterContentPadding
			override fun indexAt(y: Float) = with(listState.layoutInfo) {
				(visibleItemsInfo.lastOrNull { it.offset - viewportStartOffset <= y } ?: visibleItemsInfo.firstOrNull())?.index
			}
			override fun computeMetrics(totalCount: Int) = computeLazyScrollMetrics(listState, totalCount)
			override suspend fun scrollToProportion(proportion: Float, totalCount: Int) =
				scrollLazyListToProportion(listState, proportion, totalCount)
		}
	}
	ComposeFastScrollerImpl(
		adapter = adapter,
		totalItemsCount = totalItemsCount,
		sectionTitleAt = sectionTitleAt,
		topContentPadding = topContentPadding,
		endInset = endInset,
		pinnedHeader = pinnedHeader,
		enabled = enabled,
		onDragStateChanged = onDragStateChanged,
		modifier = modifier,
	)
}

@Composable
fun ComposeFastScroller(
	gridState: LazyGridState,
	totalItemsCount: Int,
	sectionTitleAt: (Int) -> String?,
	pinnedHeader: PinnedHeaderState,
	endInset: Dp = 0.dp,
	enabled: Boolean = true,
	onDragStateChanged: (Boolean) -> Unit = {},
	modifier: Modifier = Modifier,
) {
	val adapter = remember(gridState) {
		object : FastScrollAdapter {
			override val key: Any get() = gridState
			override val canScroll: Boolean get() = gridState.canScrollForward || gridState.canScrollBackward
			override val isScrolling: Boolean get() = gridState.isScrollInProgress
			override val endPadding: Int get() = gridState.layoutInfo.afterContentPadding
			override fun indexAt(y: Float) = with(gridState.layoutInfo) {
				(visibleItemsInfo.lastOrNull { it.offset.y - viewportStartOffset <= y } ?: visibleItemsInfo.firstOrNull())?.index
			}
			override fun computeMetrics(totalCount: Int) = computeLazyGridScrollMetrics(gridState, totalCount)
			override suspend fun scrollToProportion(proportion: Float, totalCount: Int) =
				scrollLazyGridToProportion(gridState, proportion, totalCount)
		}
	}
	ComposeFastScrollerImpl(
		adapter = adapter,
		totalItemsCount = totalItemsCount,
		sectionTitleAt = sectionTitleAt,
		endInset = endInset,
		pinnedHeader = pinnedHeader,
		enabled = enabled,
		onDragStateChanged = onDragStateChanged,
		modifier = modifier,
	)
}

/**
 * For a plain scrolling column: [bottomContentPadding] is what the column has below its last card, and
 * [sectionTitleAt] gets a distance from the top of the content in px.
 */
@Composable
fun ComposeFastScroller(
	scrollState: ScrollState,
	bottomContentPadding: Dp,
	sectionTitleAt: (Int) -> String? = { null },
	topContentPadding: Dp = 0.dp,
	endInset: Dp = 0.dp,
	pinnedHeader: PinnedHeaderState? = null,
	modifier: Modifier = Modifier,
) {
	val endPaddingPx by rememberUpdatedState(with(LocalDensity.current) { bottomContentPadding.roundToPx() })
	val adapter = remember(scrollState) {
		object : FastScrollAdapter {
			override val key: Any get() = scrollState
			override fun indexAt(y: Float) = scrollState.value + y.roundToInt()
			override val canScroll: Boolean get() = scrollState.maxValue in 1..<Int.MAX_VALUE
			override val isScrolling: Boolean get() = scrollState.isScrollInProgress
			override val endPadding: Int get() = endPaddingPx
			override fun computeMetrics(totalCount: Int) =
				LazyScrollMetrics(scrollState.value.toFloat(), 0f, scrollState.maxValue.toFloat())

			override suspend fun scrollToProportion(proportion: Float, totalCount: Int) {
				scrollState.scrollTo((proportion * scrollState.maxValue).roundToInt())
			}
		}
	}
	ComposeFastScrollerImpl(
		adapter = adapter,
		totalItemsCount = scrollState.maxValue,
		sectionTitleAt = sectionTitleAt,
		topContentPadding = topContentPadding,
		endInset = endInset,
		pinnedHeader = pinnedHeader,
		modifier = modifier,
	)
}

/**
 * Adds the scrollbar to a [content] that scrolls with [state], keeping the content's own size. The
 * label comes from the content's [ScrollSections], and is [topTitle] above the first of them.
 */
@Composable
fun ScrollbarBox(
	state: ScrollState,
	bottomPadding: Dp,
	modifier: Modifier = Modifier,
	topTitle: String? = null,
	content: @Composable (ScrollSections) -> Unit,
) {
	val sections = remember { ScrollSections() }
	Box(modifier) {
		CompositionLocalProvider(LocalScrollSections provides sections) { content(sections) }
		ComposeFastScroller(
			scrollState = state,
			bottomContentPadding = bottomPadding,
			sectionTitleAt = { sections.titleAt(it) ?: topTitle },
			modifier = Modifier.matchParentSize(),
		)
	}
}

@Composable
fun ScrollbarBox(
	state: LazyListState,
	modifier: Modifier = Modifier,
	sectionTitleAt: (Int) -> String? = { null },
	content: @Composable () -> Unit,
) {
	Box(modifier) {
		content()
		ComposeFastScroller(
			listState = state,
			sectionTitleAt = sectionTitleAt,
			modifier = Modifier.matchParentSize(),
		)
	}
}

private interface FastScrollAdapter {
	val key: Any
	val canScroll: Boolean
	val isScrolling: Boolean

	/** Empty space the page keeps below its last card, in px. */
	val endPadding: Int

	/** What is [y] px below the top of the page. */
	fun indexAt(y: Float): Int?
	fun computeMetrics(totalCount: Int): LazyScrollMetrics?
	suspend fun scrollToProportion(proportion: Float, totalCount: Int)
}

@Composable
private fun ComposeFastScrollerImpl(
	adapter: FastScrollAdapter,
	totalItemsCount: Int,
	sectionTitleAt: (Int) -> String?,
	topContentPadding: Dp = 0.dp,
	endInset: Dp = 0.dp,
	pinnedHeader: PinnedHeaderState? = null,
	enabled: Boolean = true,
	onDragStateChanged: (Boolean) -> Unit = {},
	modifier: Modifier = Modifier,
) {
	if (!enabled) return

	val context = LocalContext.current
	val view = LocalView.current
	val density = LocalDensity.current
	val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
	val scope = rememberCoroutineScope()
	val currentSectionTitleAt by rememberUpdatedState(sectionTitleAt)
	val currentOnDragStateChanged by rememberUpdatedState(onDragStateChanged)
	val touchSlopPx = remember(context) { ViewConfiguration.get(context).scaledTouchSlop.toFloat() }

	val handleHeight = dimensionResource(R.dimen.fastscroll_handle_height)
	val thinWidth = dimensionResource(R.dimen.fastscroll_handle_width)
	val thickWidth = dimensionResource(R.dimen.fastscroll_handle_width_grabbed)
	val scrollbarPaddingStart = dimensionResource(R.dimen.fastscroll_scrollbar_padding_start)
	val scrollbarPaddingEnd = dimensionResource(R.dimen.fastscroll_scrollbar_padding_end)
	val scrollbarMarginEnd = dimensionResource(R.dimen.fastscroll_scrollbar_margin_end)
	val marginTop = dimensionResource(R.dimen.fastscroll_scrollbar_margin_top)
	val marginBottom = dimensionResource(R.dimen.fastscroll_scrollbar_margin_bottom)
	val bubbleMinSize = dimensionResource(R.dimen.fastscroll_bubble_height_small)
	val bubblePadHorizontal = dimensionResource(R.dimen.fastscroll_bubble_padding_small)

	val handleHeightPx = with(density) { handleHeight.toPx() }
	val thinWidthPx = with(density) { thinWidth.toPx() }
	val thickWidthPx = with(density) { thickWidth.toPx() }
	val thumbSlotWidthPx = ceil(thickWidthPx * 1.25f)
	val thumbSlotWidth = with(density) { thumbSlotWidthPx.toDp() }
	val scrollbarSlidePx = with(density) { scrollbarPaddingEnd.toPx() }
	val topPadPx by rememberUpdatedState(with(density) { maxOf(topContentPadding, marginTop).toPx() })
	val marginBottomPx = with(density) { marginBottom.toPx() }

	val colors = MaterialTheme.colorScheme
	val thumbColor = colors.primary
	val bubbleColor = colors.primary
	val bubbleTextColor = colors.onPrimary

	var containerHeightPx by remember { mutableIntStateOf(0) }
	var navOverlapInsetPx by remember { mutableIntStateOf(0) }
	var statusBarInsetPx by remember { mutableIntStateOf(0) }
	val containerTop = remember { intArrayOf(0) }

	// Re-measure live window coordinates every pre-draw so non-touch flings and programmatic app-bar
	// expansions keep the thumb below the status bar and above the system's, floating and legacy
	// bottom navigation bars.
	DisposableEffect(view, containerHeightPx) {
		val locationBuf = IntArray(2)
		val preDraw = ViewTreeObserver.OnPreDrawListener {
			if (containerHeightPx <= 0 || !view.isShown || !view.isAttachedToWindow) return@OnPreDrawListener true
			val tagged = view.ancestors.firstNotNullOfOrNull {
				(it as? View)?.getTag(R.id.tag_bottom_nav_overlap) as? Int
			}
			val navBarPx = tagged ?: run {
				val bar = (context.findActivity() as? BottomNavOwner)?.bottomNav
				if (bar != null && bar.isShown) {
					val parentHeight = (bar.parent as? View)?.height ?: 0
					(parentHeight - bar.top - bar.translationY).roundToInt().coerceAtLeast(0)
				} else {
					0
				}
			}
			val systemBarPx = ViewCompat.getRootWindowInsets(view)
				?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
			statusBarInsetPx = view.statusBarOverlap(containerTop[0], locationBuf)
			val windowTopPx = locationBuf[1] + containerTop[0]
			val rootHeight = view.rootView.height
			navOverlapInsetPx = (maxOf(navBarPx, systemBarPx) - (rootHeight - windowTopPx - containerHeightPx))
				.coerceAtLeast(0)
			true
		}
		view.viewTreeObserver.addOnPreDrawListener(preDraw)
		onDispose {
			view.viewTreeObserver.removeOnPreDrawListener(preDraw)
		}
	}

	// Follows the first card and the pinned header, so it's only read while placing and dragging the thumb.
	val insetTopPx by remember(pinnedHeader) {
		derivedStateOf {
			(pinnedHeader?.scrollbarTop?.toFloat() ?: (statusBarInsetPx + topPadPx))
				.coerceIn(0f, containerHeightPx.toFloat())
		}
	}
	val trackHeightPx by remember(adapter, pinnedHeader) {
		derivedStateOf {
			// Ends level with the last card, wherever the page's own bottom padding leaves it.
			(containerHeightPx - insetTopPx - maxOf(adapter.endPadding.toFloat(), navOverlapInsetPx.toFloat(), marginBottomPx))
				.coerceAtLeast(0f)
		}
	}
	val isTrackUsable by remember(adapter, pinnedHeader) { derivedStateOf { trackHeightPx >= handleHeightPx } }

	val canScroll by remember(adapter) {
		derivedStateOf { adapter.canScroll }
	}
	val isScrolling by remember(adapter) {
		derivedStateOf { adapter.isScrolling }
	}

	var isGrabbed by remember { mutableStateOf(false) }
	var isScrollbarShown by remember { mutableStateOf(false) }
	var isBubbleShown by remember { mutableStateOf(false) }
	var bubbleText by remember { mutableStateOf("") }
	var bubbleHeightPx by remember { mutableIntStateOf(with(density) { bubbleMinSize.roundToPx() }) }
	var dragThumbY by remember { mutableFloatStateOf(0f) }

	LaunchedEffect(isScrolling, isGrabbed, canScroll) {
		if (!canScroll && !isGrabbed) {
			isScrollbarShown = false
			return@LaunchedEffect
		}
		if (isScrolling || isGrabbed) {
			isScrollbarShown = true
		} else if (isScrollbarShown) {
			delay(SCROLLBAR_HIDE_DELAY_MS)
			isScrollbarShown = false
		}
	}

	val scrollbarAnimMs = remember(context) {
		(context.resources.getInteger(R.integer.config_defaultAnimTime) * context.animatorDurationScale)
			.toInt()
			.coerceAtLeast(0)
	}
	val scrollbarProgressState = animateFloatAsState(
		targetValue = if (isScrollbarShown) 1f else 0f,
		animationSpec = tween(durationMillis = scrollbarAnimMs),
		label = "scrollbarVisibility",
	)

	val thumbExpansion = remember { Animatable(0f) }
	LaunchedEffect(isGrabbed) {
		thumbExpansion.animateTo(
			targetValue = if (isGrabbed) 1f else 0f,
			animationSpec = spring(
				dampingRatio = SpringPopAnimator.FAST_SPATIAL_DAMPING,
				stiffness = SpringPopAnimator.FAST_SPATIAL_STIFFNESS,
				visibilityThreshold = 1f / 64f,
			),
		)
	}

	val bubbleScale = remember { Animatable(0.5f) }
	val bubbleAlpha = remember { Animatable(0f) }
	LaunchedEffect(isBubbleShown) {
		if (isBubbleShown) {
			launch {
				bubbleScale.animateTo(
					targetValue = 1f,
					animationSpec = spring(
						dampingRatio = SpringPopAnimator.FAST_SPATIAL_DAMPING,
						stiffness = SpringPopAnimator.FAST_SPATIAL_STIFFNESS,
					),
				)
			}
			launch {
				bubbleAlpha.animateTo(
					targetValue = 1f,
					animationSpec = spring(
						dampingRatio = Spring.DampingRatioNoBouncy,
						stiffness = SpringPopAnimator.FAST_EFFECTS_STIFFNESS,
					),
				)
			}
		} else {
			launch {
				bubbleScale.animateTo(
					targetValue = 0.5f,
					animationSpec = spring(
						dampingRatio = Spring.DampingRatioNoBouncy,
						stiffness = SpringPopAnimator.FAST_EFFECTS_STIFFNESS,
					),
				)
			}
			launch {
				bubbleAlpha.animateTo(
					targetValue = 0f,
					animationSpec = spring(
						dampingRatio = Spring.DampingRatioNoBouncy,
						stiffness = SpringPopAnimator.FAST_EFFECTS_STIFFNESS,
					),
				)
			}
		}
	}

	val listProportionState = remember(adapter, totalItemsCount) {
		derivedStateOf {
			adapter.computeMetrics(totalItemsCount)?.proportion ?: 0f
		}
	}

	fun computeThumbTopPx(): Float {
		val maxTravel = (trackHeightPx - handleHeightPx).coerceAtLeast(0f)
		// Under a finger the thumb stays there, even while the track's top follows the content.
		val thumbTop = if (isGrabbed) dragThumbY else insetTopPx + listProportionState.value * maxTravel
		return thumbTop.coerceIn(insetTopPx, insetTopPx + maxTravel)
	}

	val currentThumbTopPx by rememberUpdatedState(::computeThumbTopPx)
	// While held, the label names whatever is right beside the thumb, read from the page itself so it's never off.
	LaunchedEffect(adapter, isGrabbed) {
		if (!isGrabbed) {
			isBubbleShown = false
			return@LaunchedEffect
		}
		var lastTickAt = 0L
		snapshotFlow {
			adapter.indexAt(currentThumbTopPx() + handleHeightPx / 2f)?.let(currentSectionTitleAt).orEmpty()
		}.collectIndexed { i, section ->
			isBubbleShown = section.isNotEmpty()
			if (section.isEmpty()) return@collectIndexed
			bubbleText = section
			val now = SystemClock.uptimeMillis()
			if (i > 0 && now - lastTickAt >= SECTION_TICK_INTERVAL_MS) {
				lastTickAt = now
				view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
			}
		}
	}

	val renderBubble by remember { derivedStateOf { bubbleAlpha.value > 0.005f } }
	val renderThumb by remember { derivedStateOf { scrollbarProgressState.value > 0.005f } }

	Box(
		modifier = modifier
			.fillMaxSize()
			.padding(end = endInset)
			.onSizeChanged { containerHeightPx = it.height }
			.onGloballyPositioned { containerTop[0] = it.positionInRoot().y.roundToInt() },
	) {
		if (renderBubble && bubbleText.isNotEmpty()) {
			Box(
				modifier = Modifier
					.align(Alignment.TopEnd)
					.padding(end = scrollbarMarginEnd + thumbSlotWidth + scrollbarPaddingStart)
					.onSizeChanged { bubbleHeightPx = it.height }
					.offset {
						val thumbCenterY = computeThumbTopPx() + handleHeightPx / 2f
						val bubbleTop = if (trackHeightPx >= bubbleHeightPx) {
							(thumbCenterY - bubbleHeightPx / 2f).coerceIn(
								insetTopPx,
								(insetTopPx + trackHeightPx - bubbleHeightPx).coerceAtLeast(insetTopPx),
							)
						} else {
							insetTopPx
						}
						IntOffset(0, bubbleTop.roundToInt())
					}
					.graphicsLayer {
						scaleX = bubbleScale.value
						scaleY = bubbleScale.value
						alpha = bubbleAlpha.value.coerceIn(0f, 1f)
						transformOrigin = TransformOrigin(if (isRtl) 0f else 1f, 0.5f)
					}
					.defaultMinSize(minWidth = bubbleMinSize, minHeight = bubbleMinSize)
					.widthIn(max = 240.dp)
					.background(bubbleColor, CircleShape)
					.padding(horizontal = bubblePadHorizontal),
				contentAlignment = Alignment.Center,
			) {
				Text(
					text = bubbleText,
					style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp),
					color = bubbleTextColor,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
					textAlign = TextAlign.Center,
				)
			}
		}

		val touchZoneWidth = scrollbarPaddingStart + thumbSlotWidth + scrollbarMarginEnd
		val currentTotalItems by rememberUpdatedState(totalItemsCount)

		Box(
			modifier = Modifier
				.align(Alignment.TopEnd)
				.fillMaxHeight()
				.width(touchZoneWidth)
				.pointerInput(adapter.key) {
					var grabOffsetInThumb = handleHeightPx / 2f
					var activeScrollJob: Job? = null

					fun applyTouchY(localY: Float) {
						if (trackHeightPx <= 0f) return
						val maxTravel = (trackHeightPx - handleHeightPx).coerceAtLeast(0f)
						val clampedThumb = (localY - insetTopPx - grabOffsetInThumb).coerceIn(0f, maxTravel)
						dragThumbY = localY - grabOffsetInThumb

						val proportion = when {
							maxTravel <= 0f -> 0f
							clampedThumb <= 0f -> 0f
							clampedThumb >= maxTravel - TRACK_SNAP_RANGE_PX -> 1f
							else -> (clampedThumb / maxTravel).coerceIn(0f, 1f)
						}

						val count = currentTotalItems
						if (count > 0) {
							activeScrollJob?.cancel()
							activeScrollJob = scope.launch {
								adapter.scrollToProportion(proportion, count)
							}
						}
					}

					awaitEachGesture {
						val down = awaitFirstDown(requireUnconsumed = false)
						val isVisible = scrollbarProgressState.value > 0.05f
						val thumbTop = currentThumbTopPx()
						val thumbStart = thumbTop - touchSlopPx
						val thumbEnd = thumbTop + handleHeightPx + touchSlopPx
						// Only grab when pressing the thumb itself: taps on Read buttons, tip [X], or
						// swipe gestures elsewhere along the right edge pass through unconsumed.
						if (!isVisible || down.position.y !in thumbStart..thumbEnd) {
							return@awaitEachGesture
						}
						grabOffsetInThumb = (down.position.y - thumbTop).coerceIn(0f, handleHeightPx)
						val dragSlop = touchSlopPx * 0.5f
						var firstDragY: Float? = null
						// Null means the finger is still resting on the thumb: holding it shows where the list is.
						val isReleased = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
							var isReleased = true
							while (true) {
								val event = awaitPointerEvent()
								val change = event.changes.firstOrNull { it.id == down.id } ?: break
								if (!change.pressed) {
									break
								}
								if (kotlin.math.abs(change.position.y - down.position.y) >= dragSlop) {
									isReleased = false
									firstDragY = change.position.y
									change.consume()
									break
								}
							}
							isReleased
						}
						if (isReleased == true) {
							return@awaitEachGesture
						}
						dragThumbY = thumbTop
						view.parent?.requestDisallowInterceptTouchEvent(true)
						isGrabbed = true
						currentOnDragStateChanged(true)
						view.performHapticFeedback(
							if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
								HapticFeedbackConstants.GESTURE_START
							} else {
								HapticFeedbackConstants.VIRTUAL_KEY
							},
						)
						firstDragY?.let(::applyTouchY)

						try {
							while (true) {
								val event = awaitPointerEvent()
								val change = event.changes.firstOrNull { it.id == down.id } ?: break
								if (!change.pressed) {
									change.consume()
									break
								}
								change.consume()
								applyTouchY(change.position.y)
							}
						} finally {
							view.parent?.requestDisallowInterceptTouchEvent(false)
							isGrabbed = false
							currentOnDragStateChanged(false)
						}
					}
				},
		) {
			if (renderThumb && isTrackUsable) {
				// Use placement offset + direct draw alpha instead of graphicsLayer so the thumb's
				// scroll-driven translationY never collides with list rows on Compose's shared
				// ReusableGraphicsLayerScope during scroll.
				Box(
					modifier = Modifier
						.align(Alignment.TopEnd)
						.padding(end = scrollbarMarginEnd)
						.width(thumbSlotWidth)
						.height(handleHeight)
						.offset {
							val progress = scrollbarProgressState.value
							IntOffset(
								x = ((1f - progress) * scrollbarSlidePx).roundToInt(),
								y = computeThumbTopPx().roundToInt(),
							)
						}
						.drawBehind {
							val alpha = scrollbarProgressState.value.coerceIn(0f, 1f)
							if (alpha <= 0f) return@drawBehind
							val w = (thinWidthPx + (thickWidthPx - thinWidthPx) * thumbExpansion.value).coerceAtLeast(0f)
							// Grows away from the screen edge.
							val left = if (isRtl) 0f else size.width - w
							val r = w / 2f
							drawRoundRect(
								color = thumbColor,
								topLeft = Offset(left, 0f),
								size = Size(w, size.height),
								cornerRadius = CornerRadius(r, r),
								alpha = alpha,
							)
						},
				)
			}
		}
	}
}

private class LazyScrollMetrics(
	val offset: Float,
	val extent: Float,
	val range: Float,
) {
	val proportion: Float
		get() {
			val scrollable = range - extent
			return if (scrollable > 0f) (offset / scrollable).coerceIn(0f, 1f) else 0f
		}
}

/**
 * Accounts for `LazyColumn`'s content padding: item `0` starts at `offset == 0` at rest, and at the
 * bottom of the list the last item's bottom rests at `viewportEndOffset - afterContentPadding`.
 */
private fun computeLazyScrollMetrics(state: LazyListState, totalItemsCount: Int): LazyScrollMetrics? {
	if (totalItemsCount <= 0) return null
	if (!state.canScrollBackward && !state.canScrollForward) {
		return LazyScrollMetrics(offset = 0f, extent = 1f, range = 1f)
	}
	val layoutInfo = state.layoutInfo
	val visible = layoutInfo.visibleItemsInfo
	if (visible.isEmpty()) return null
	val first = visible.first()
	val last = visible.last()
	val itemSpan = (last.index - first.index + 1).coerceAtLeast(1)
	val laidOutArea = ((last.offset + last.size) - first.offset).coerceAtLeast(1)
	val avgRowPx = laidOutArea.toFloat() / itemSpan
	val offset = (first.index * avgRowPx - first.offset).coerceAtLeast(0f)
	val visibleSpanPx = (layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding).coerceAtLeast(1)
	val extent = visibleSpanPx.toFloat()
	val estimatedTotal = avgRowPx * totalItemsCount
	val range = if (!state.canScrollForward) {
		offset + extent
	} else {
		max(estimatedTotal, offset + extent + 1f)
	}
	return LazyScrollMetrics(offset = offset, extent = extent, range = range)
}

private suspend fun scrollLazyListToProportion(
	state: LazyListState,
	proportion: Float,
	totalItemsCount: Int,
) {
	if (totalItemsCount <= 0) return
	if (proportion <= 0f) {
		state.scrollToItem(0, 0)
		return
	}
	if (proportion >= 1f) {
		state.scrollToItem(totalItemsCount - 1, Int.MAX_VALUE / 4)
		return
	}
	val metrics = computeLazyScrollMetrics(state, totalItemsCount)
	if (metrics != null && metrics.range > metrics.extent) {
		val targetOffset = proportion * (metrics.range - metrics.extent)
		val delta = targetOffset - metrics.offset
		val viewportHeight = (state.layoutInfo.viewportEndOffset - state.layoutInfo.viewportStartOffset).coerceAtLeast(1)
		if (abs(delta) <= viewportHeight * 2f) {
			state.scroll { scrollBy(delta) }
			return
		}
		val pos = ((targetOffset / metrics.range) * totalItemsCount).toInt().coerceIn(0, totalItemsCount - 1)
		state.scrollToItem(pos, 0)
	} else {
		val pos = (proportion * (totalItemsCount - 1)).roundToInt().coerceIn(0, totalItemsCount - 1)
		state.scrollToItem(pos, 0)
	}
}

private inline fun LazyGridState.forEachVisibleRow(
	action: (startIndex: Int, size: Int, top: Int, height: Int) -> Unit,
) {
	val visible = layoutInfo.visibleItemsInfo
	val count = visible.size
	if (count == 0) return
	var i = 0
	while (i < count) {
		val first = visible[i]
		val rowId = first.row
		var startIndex = first.index
		var top = first.offset.y
		var height = first.size.height
		var rowSize = 1
		var j = i + 1
		while (j < count && visible[j].row == rowId) {
			val item = visible[j]
			if (item.index < startIndex) startIndex = item.index
			if (item.offset.y < top) top = item.offset.y
			if (item.size.height > height) height = item.size.height
			rowSize++
			j++
		}
		action(startIndex, rowSize, top, height.coerceAtLeast(1))
		i = j
	}
}

/**
 * Measured in items, not pixels: `offset` is how many items have scrolled past the top (fractional
 * inside a row) and `extent` how many fit on screen. Both change smoothly as rows of any height
 * (chips, headers, covers) enter and leave, and `offset + extent == total` exactly at the bottom,
 * so the thumb never jumps when a short row goes by or the end is reached.
 */
private fun computeLazyGridScrollMetrics(state: LazyGridState, totalItemsCount: Int): LazyScrollMetrics? {
	if (totalItemsCount <= 0) return null
	if (!state.canScrollBackward && !state.canScrollForward) {
		return LazyScrollMetrics(offset = 0f, extent = 1f, range = 1f)
	}
	val layoutInfo = state.layoutInfo
	val viewportEnd = (layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding).toFloat()
	var offset = -1f
	var extent = 0f
	state.forEachVisibleRow { startIndex, size, top, height ->
		val bottom = (top + height).toFloat()
		if (offset < 0f && bottom > 0f) {
			offset = startIndex + (-top / height.toFloat()).coerceIn(0f, 1f) * size
		}
		val shown = (min(bottom, viewportEnd) - max(top.toFloat(), 0f)) / height
		extent += shown.coerceIn(0f, 1f) * size
	}
	if (offset < 0f) return null
	return LazyScrollMetrics(offset = offset, extent = extent, range = max(totalItemsCount.toFloat(), offset + extent))
}

/** Exact inverse of [computeLazyGridScrollMetrics], so the content always sits where the thumb is. */
private suspend fun scrollLazyGridToProportion(
	state: LazyGridState,
	proportion: Float,
	totalItemsCount: Int,
) {
	if (totalItemsCount <= 0) return
	if (proportion <= 0f) {
		state.scrollToItem(0, 0)
		return
	}
	if (proportion >= 1f) {
		state.scrollToItem(totalItemsCount - 1, Int.MAX_VALUE / 4)
		return
	}
	// Second pass corrects the small change in `extent` caused by the first scroll.
	repeat(2) {
		val metrics = computeLazyGridScrollMetrics(state, totalItemsCount) ?: return
		val target = proportion * (metrics.range - metrics.extent)
		var found = false
		var rowStartIndex = 0
		var rowSize = 0
		var rowTop = 0
		var rowHeight = 1
		state.forEachVisibleRow { startIndex, size, top, height ->
			if (!found && target >= startIndex && target < startIndex + size) {
				found = true
				rowStartIndex = startIndex
				rowSize = size
				rowTop = top
				rowHeight = height
			}
		}
		if (!found) {
			// Far away: land on that item first, the next pass refines the offset inside its row.
			state.scrollToItem(target.toInt().coerceIn(0, totalItemsCount - 1))
		} else {
			val delta = rowTop + (target - rowStartIndex) / rowSize * rowHeight
			if (abs(delta) < 0.5f) return
			state.scroll { scrollBy(delta) }
		}
	}
}
