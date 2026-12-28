package org.koitharu.kotatsu.core.ui.list

import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.core.ui.util.RoundedTopShape
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * Start of a section: the item at [index] is its header, below [topGap] of empty space inside that
 * item. Without a header ([hasHeader] false) it only ends the section above it. A folded one ([isFolded])
 * never sticks: it scrolls under the pinned header like the rows do.
 */
data class PinnedSection(
	val index: Int,
	val topGap: Dp = 0.dp,
	val hasHeader: Boolean = true,
	val isFolded: Boolean = false,
)

/** Which section header stays at the top of a list right now, and where the list is cut below it. */
@Stable
class PinnedHeaderState internal constructor(
	internal val scrollState: ScrollableState,
	private val density: Density,
	private val allSections: () -> List<PinnedSection>,
	private val firstVisibleIndex: () -> Int,
	private val contentTop: () -> Int,
	private val firstCard: () -> Int,
	internal val itemTop: (index: Int) -> Int?,
) {
	/** How much of the list is behind the status bar, once the bar above it has scrolled away. */
	internal var coveredPx by mutableIntStateOf(0)
	internal var headerHeightPx by mutableIntStateOf(0)

	private val sections by derivedStateOf { allSections().filterNot { it.isFolded } }
	private val position by derivedStateOf(::locate)

	/** The pinned section's [PinnedSection.index], or -1. */
	internal val index by derivedStateOf { position.index }
	internal val headerTop by derivedStateOf { position.headerTop }
	internal val clipTop by derivedStateOf { position.clipTop }

	/** Where the rows above the first section or card end: filter chips, which run to the screen edges. */
	internal val chipsBottom by derivedStateOf { position.chipsBottom }

	/** Level with the first card, then right below the pinned header. */
	internal val scrollbarTop by derivedStateOf { position.scrollbarTop }

	/** Fades the header while the end of its section, with no other header after it, pushes it out. */
	internal val headerAlpha: Float
		get() = if (headerHeightPx > 0) (position.headerTop + headerHeightPx - coveredPx).toFloat() / headerHeightPx else 1f

	/** The titles in the header right now; [PinnedHeader] keeps it up to date. */
	internal var roll by mutableStateOf(HeaderRoll(-1))

	/**
	 * What the header shows once [index] is pinned, after [last]. A roll that has started always finishes
	 * and then goes straight to the latest title, so flinging past many sections stays calm.
	 */
	internal fun nextRoll(last: HeaderRoll, index: Int): HeaderRoll {
		val ordinal = sections.indexOfFirst { it.index == index }
		val isLastKnown = sections.getOrNull(last.ordinal)?.index == last.to ||
			allSections().any { it.isFolded && it.index == last.to }
		return when {
			// The header comes and goes together with the list's own, and rows added above only move the index.
			index < 0 || last.to < 0 || !isLastKnown -> HeaderRoll(index, ordinal)
			last.isRunning -> last
			last.shown == index -> HeaderRoll(index, ordinal)
			else -> {
				// Picks the title up from where it is in the list, unless the scroll skipped past that.
				val distance = if (index > last.shown) (position.reachedTop - coveredPx).coerceIn(0, headerHeightPx) else 0
				HeaderRoll(
					to = index,
					ordinal = ordinal,
					from = last.shown,
					startAlpha = if (headerHeightPx > 0) distance.toFloat() / headerHeightPx else 0f,
					startOffset = when {
						distance > 0 -> distance
						index > last.shown -> headerHeightPx / 2
						else -> -headerHeightPx / 2
					},
				)
			}
		}
	}

	/** Where the list's own header is that fades back in while its title rolls out of the pinned one. */
	internal fun returningHeaderTop(): Int? {
		val roll = roll
		if (roll.from < 0 || !roll.isRunning) return null
		val lower = maxOf(roll.from, roll.to)
		if (lower == index) return null
		return sectionTop(lower)
	}

	/** Where the text of the header at [index] starts in the list. */
	internal fun sectionTop(index: Int): Int? {
		val section = allSections().firstOrNull { it.index == index } ?: return null
		return itemTop(index)?.plus(section.topGapPx())
	}

	/** How far the list's own header at [index] has scrolled away from the pinned one. */
	internal fun ownHeaderShift(index: Int): Int = sectionTop(index)?.minus(headerTop) ?: -headerHeightPx

	/** Where the pinned section ends, if that's on screen. */
	internal fun sectionEndTop(): Int? = allSections().firstOrNull { it.index > index }?.let { itemTop(it.index) }

	internal val returningHeaderAlpha: Float
		get() = roll.run { if (from > to) progress.value else 1f - progress.value }

	private fun locate(): Position {
		val list = sections
		val firstVisible = firstVisibleIndex()
		// The last section that starts above the screen, then on to the last one that reached the top.
		var active = list.binarySearchBy(firstVisible) { it.index }.let { if (it >= 0) it else -it - 1 } - 1
		var activeTop = Int.MIN_VALUE / 2
		var nextTop = Int.MAX_VALUE
		while (active < list.lastIndex) {
			val next = list[active + 1]
			val top = (itemTop(next.index) ?: break) + next.topGapPx()
			// Takes over as soon as it touches the pinned header, which rolls over to its title.
			val isTouching = next.hasHeader && list.getOrNull(active)?.hasHeader == true && top < coveredPx + headerHeightPx
			if (top > coveredPx && !isTouching) {
				nextTop = top
				break
			}
			active++
			activeTop = top
		}
		val section = list.getOrNull(active)
		val next = list.getOrNull(active + 1)
		val cardTop = itemTop(firstCard()) ?: 0
		val belowBar = coveredPx + contentTop()
		if (section?.hasHeader == true) {
			val top = if (next?.hasHeader == false) minOf(coveredPx, nextTop - headerHeightPx) else coveredPx
			val belowHeader = coveredPx + headerHeightPx
			return Position(
				index = section.index,
				headerTop = top,
				// Without the section's own header, while that is still on its way up.
				clipTop = maxOf(top, activeTop) + headerHeightPx,
				reachedTop = activeTop,
				chipsBottom = 0,
				// Only moves up when no other header follows.
				scrollbarTop = maxOf(
					cardTop,
					if (next?.hasHeader == false) minOf(belowHeader, maxOf(nextTop, belowBar)) else belowHeader,
				),
			)
		}
		// Behind the status bar the cut moves in along with the coming header instead of popping in.
		val approach = if (nextTop != Int.MAX_VALUE && next?.hasHeader == true) 2 * coveredPx - nextTop else 0
		val clipTop = maxOf(activeTop, approach, 0)
		return Position(
			index = -1,
			headerTop = 0,
			clipTop = clipTop,
			reachedTop = activeTop,
			chipsBottom = if (active >= 0) 0 else minOf(nextTop, itemTop(firstCard()) ?: nextTop).takeIf { it != Int.MAX_VALUE } ?: 0,
			scrollbarTop = maxOf(cardTop, clipTop, belowBar),
		)
	}

	private fun PinnedSection.topGapPx() = with(density) { topGap.roundToPx() }

	/** The scroll offset that puts the header of the section at [index] exactly where it is pinned. */
	fun scrollOffsetFor(index: Int): Int {
		val gap = allSections().firstOrNull { it.index == index }?.topGapPx() ?: 0
		return contentTop() + gap - coveredPx
	}

	/** The same for a section that has just been folded: below the header that is pinned instead of it, if any. */
	internal fun foldedScrollOffsetFor(index: Int): Int {
		val isBelowHeader = sections.lastOrNull { it.index < index }?.hasHeader == true
		return if (isBelowHeader) contentTop() - coveredPx - headerHeightPx else scrollOffsetFor(index)
	}

	private class Position(
		val index: Int,
		val headerTop: Int,
		val clipTop: Int,
		/** Where the active section's own header has scrolled to. */
		val reachedTop: Int,
		val chipsBottom: Int,
		val scrollbarTop: Int,
	)
}

/**
 * One title of the header, or a change from [from] to [to]: they move the way the list does, but at
 * their own pace. Starts with [to] [startOffset] px away from its place.
 */
internal class HeaderRoll(
	val to: Int,
	val ordinal: Int = -1,
	val from: Int = -1,
	val startAlpha: Float = 1f,
	val startOffset: Int = 0,
) {
	val progress = Animatable(if (from < 0) 1f else 0f)
	var isRunning = from >= 0

	/** The title it ended on: scrolling back halfway returns to the first one. */
	val shown get() = if (progress.targetValue < 1f) from else to
}

/** [firstCard] is the first item that isn't a header, filter chips or the like: the scrollbar starts there. */
@Composable
fun rememberPinnedHeaderState(
	listState: LazyListState,
	sections: List<PinnedSection>,
	firstCard: Int = if (sections.firstOrNull()?.index == 0) 1 else 0,
): PinnedHeaderState {
	val density = LocalDensity.current
	val currentSections by rememberUpdatedState(sections)
	val currentFirstCard by rememberUpdatedState(firstCard)
	return remember(listState, density) {
		PinnedHeaderState(
			scrollState = listState,
			density = density,
			allSections = { currentSections },
			firstVisibleIndex = { listState.layoutInfo.visibleItemsInfo.firstOrNull()?.index ?: 0 },
			contentTop = { listState.layoutInfo.beforeContentPadding },
			firstCard = { currentFirstCard },
			itemTop = { index ->
				val info = listState.layoutInfo
				info.visibleItemsInfo.firstOrNull { it.index == index }?.let { it.offset - info.viewportStartOffset }
			},
		)
	}
}

@Composable
fun rememberPinnedHeaderState(
	gridState: LazyGridState,
	sections: List<PinnedSection>,
	firstCard: Int = if (sections.firstOrNull()?.index == 0) 1 else 0,
): PinnedHeaderState {
	val density = LocalDensity.current
	val currentSections by rememberUpdatedState(sections)
	val currentFirstCard by rememberUpdatedState(firstCard)
	return remember(gridState, density) {
		PinnedHeaderState(
			scrollState = gridState,
			density = density,
			allSections = { currentSections },
			firstVisibleIndex = { gridState.layoutInfo.visibleItemsInfo.firstOrNull()?.index ?: 0 },
			contentTop = { gridState.layoutInfo.beforeContentPadding },
			firstCard = { currentFirstCard },
			itemTop = { index ->
				val info = gridState.layoutInfo
				info.visibleItemsInfo.firstOrNull { it.index == index }?.let { it.offset.y - info.viewportStartOffset }
			},
		)
	}
}

/** For a plain scrolling column, starting [contentTop] below its top and with [topGap] above its titles. */
@Composable
fun rememberPinnedHeaderState(
	scrollState: ScrollState,
	titles: ScrollSections,
	contentTop: Dp,
	topGap: Dp,
): PinnedHeaderState {
	val density = LocalDensity.current
	return remember(scrollState, titles, density) {
		val contentTopPx = with(density) { contentTop.roundToPx() }
		val sections by derivedStateOf { titles.sorted.indices.map { PinnedSection(it, topGap) } }
		PinnedHeaderState(
			scrollState = scrollState,
			density = density,
			allSections = { sections },
			firstVisibleIndex = { 0 },
			contentTop = { contentTopPx },
			firstCard = { -1 },
			itemTop = { index ->
				val top = if (index == -1) {
					// The first card is right at the top, or below the title that is.
					titles.sorted.firstOrNull()?.takeIf { it.top <= contentTopPx }?.bottom ?: contentTopPx.toFloat()
				} else {
					titles.sorted.getOrNull(index)?.top
				}
				top?.let { it.roundToInt() - scrollState.value }
			},
		)
	}
}

/** Cuts the list off below its pinned header, rounded like the cards ([radius], between the insets). */
fun Modifier.clipBelowPinnedHeader(
	state: PinnedHeaderState,
	radius: Dp,
	startInset: Dp = 0.dp,
	endInset: Dp = 0.dp,
	/** The end of the headers that never pins, so it doesn't fade back in with the title either. */
	steadyEnd: Dp = 0.dp,
): Modifier = drawWithCache {
	val steadyWidth = if (steadyEnd > 0.dp) (steadyEnd + endInset).toPx() else 0f
	val steadyLeft = if (layoutDirection == LayoutDirection.Rtl) 0f else size.width - steadyWidth
	val outline = RoundedTopShape(radius, startInset, endInset).createOutline(size, layoutDirection, this)
	val cards = Path().apply { addOutline(outline) }
	val clip = Path()
	onDrawWithContent {
		val top = state.clipTop.toFloat()
		val chipsBottom = state.chipsBottom.toFloat()
		clip.rewind()
		clip.addPath(cards, Offset(0f, top))
		if (chipsBottom > top) clip.addRect(Rect(0f, top, size.width, chipsBottom))
		val returningTop = state.returningHeaderTop()?.toFloat()
		clipPath(clip) {
			if (returningTop == null) {
				this@onDrawWithContent.drawContent()
			} else {
				val header = Rect(0f, returningTop, size.width, returningTop + state.headerHeightPx)
				clipRect(top = header.top, bottom = header.bottom, clipOp = ClipOp.Difference) {
					this@onDrawWithContent.drawContent()
				}
				clipRect(top = header.top, bottom = header.bottom) {
					clipRect(left = steadyLeft, right = steadyLeft + steadyWidth, clipOp = ClipOp.Difference) {
						drawFaded(state.returningHeaderAlpha, header) { this@onDrawWithContent.drawContent() }
					}
					if (steadyWidth > 0f) {
						clipRect(left = steadyLeft, right = steadyLeft + steadyWidth) { this@onDrawWithContent.drawContent() }
					}
				}
			}
		}
	}
}

/** How much of what starts at [topInRoot] in this Compose view is behind the status bar. */
internal fun View.statusBarOverlap(topInRoot: Int, locationBuf: IntArray): Int {
	getLocationInWindow(locationBuf)
	val statusBar = ViewCompat.getRootWindowInsets(this)
		?.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout())
		?.top ?: 0
	return (statusBar - locationBuf[1] - topInRoot).coerceAtLeast(0)
}

/** Not graphicsLayer: a layer that changes on scroll frames leaks its values onto the list's new rows. */
private inline fun DrawScope.drawFaded(alpha: Float, bounds: Rect = Rect(Offset.Zero, size), draw: () -> Unit) {
	if (alpha >= 1f) {
		draw()
	} else if (alpha > 0f) {
		drawContext.canvas.saveLayer(bounds, Paint().apply { this.alpha = alpha })
		draw()
		drawContext.canvas.restore()
	}
}

private val HeaderRollSpec = tween<Float>(durationMillis = 240, easing = LinearOutSlowInEasing)

/**
 * The header of the section being scrolled through, kept at the top of the list. It stays in place and
 * its title rolls over to the next section's. Goes after the list in the same [Box]; the list needs [clipBelowPinnedHeader].
 * Any nested scroll connection belongs on that Box, so dragging the header scrolls like the list does.
 * [trailing] is what every header has at its end: it stays put while the titles roll, so [content] leaves it out.
 */
@Composable
fun BoxScope.PinnedHeader(
	state: PinnedHeaderState,
	modifier: Modifier = Modifier,
	trailing: @Composable (index: Int) -> Unit = {},
	content: @Composable (index: Int) -> Unit,
) {
	val view = LocalView.current
	val topInRoot = remember { intArrayOf(0) }
	// The top bar moves the whole view without a new layout, so its position is read before each draw.
	DisposableEffect(view, state) {
		val location = IntArray(2)
		val listener = ViewTreeObserver.OnPreDrawListener {
			if (view.isShown) {
				val covered = view.statusBarOverlap(topInRoot[0], location)
				if (covered != state.coveredPx) {
					state.coveredPx = covered
					// In time for this very frame, or the header would trail behind the moving list.
					Snapshot.sendApplyNotifications()
				}
			}
			true
		}
		view.viewTreeObserver.addOnPreDrawListener(listener)
		onDispose { view.viewTreeObserver.removeOnPreDrawListener(listener) }
	}
	Box(
		Modifier
			.align(Alignment.TopCenter)
			.fillMaxWidth()
			.onGloballyPositioned { topInRoot[0] = it.positionInRoot().y.roundToInt() },
	) {
		val index = state.index
		var finishedRolls by remember(state) { mutableIntStateOf(0) }
		val last = remember(state) { arrayOf(HeaderRoll(-1)) }
		val roll = remember(state, index, finishedRolls) {
			Snapshot.withoutReadObservation { state.nextRoll(last[0], index) }
		}
		SideEffect {
			last[0] = roll
			state.roll = roll
		}
		val isGoingBack = index == roll.from
		LaunchedEffect(roll, isGoingBack) {
			if (!roll.isRunning) return@LaunchedEffect
			roll.progress.animateTo(if (isGoingBack) 0f else 1f, HeaderRollSpec)
			roll.isRunning = false
			finishedRolls++
		}
		if (index >= 0) {
			// Until the pinned one is laid out again, the list must not be cut where its own header still shows.
			DisposableEffect(state) {
				onDispose { state.headerHeightPx = 0 }
			}
			Box(
				Modifier
					.offset { IntOffset(0, state.headerTop) }
					.onSizeChanged { state.headerHeightPx = it.height }
					.drawWithContent {
						// Titles leave under the status bar and the first card rather than over them.
						clipRect(
							top = (state.coveredPx - state.headerTop).toFloat().coerceAtLeast(0f),
							bottom = (state.clipTop - state.headerTop).toFloat(),
						) {
							this@drawWithContent.drawContent()
						}
					}
					.scrollable(state.scrollState, Orientation.Vertical, reverseDirection = true),
			) {
				if (roll.from >= 0) {
					Box(
						Modifier
							.matchParentSize()
							.offset { IntOffset(0, (-roll.startOffset.sign * state.headerHeightPx / 2 * roll.progress.value).roundToInt()) }
							.drawWithContent { drawFaded(1f - 2f * roll.progress.value) { drawContent() } }
							.clearAndSetSemantics {}
							.then(modifier),
					) {
						key(roll.from) { content(roll.from) }
					}
				}
				Box(
					Modifier
						.offset { IntOffset(0, (roll.startOffset * (1f - roll.progress.value)).roundToInt()) }
						.drawWithContent {
							val alpha = roll.startAlpha + (1f - roll.startAlpha) * roll.progress.value
							drawFaded(alpha * state.headerAlpha) { drawContent() }
						}
						.then(modifier),
				) {
					key(roll.to) { content(roll.to) }
				}
				Box(
					Modifier
						.matchParentSize()
						.drawWithContent { drawFaded(state.headerAlpha) { drawContent() } }
						.then(modifier),
					contentAlignment = Alignment.CenterEnd,
				) {
					trailing(roll.to)
				}
			}
		}
	}
}

/**
 * Folding a section from its pinned header, further down than where it starts. The list has to jump to that
 * start, which drops its own animations, so this moves everything the way it does when folding at the start.
 */
@Stable
class SectionFold internal constructor(
	internal val header: PinnedHeaderState,
	private val gridState: LazyGridState,
	private val scope: CoroutineScope,
) {
	internal var pendingKey by mutableStateOf<Any?>(null)
		private set
	internal val rowsAlpha = Animatable(1f)
	internal var landing by mutableStateOf<FoldLanding?>(null)
	private var headerTop = 0
	private var endTop = 0
	private var job: Job? = null

	/** Folds the pinned section [key] with [onFold], once its rows have faded out. */
	fun start(key: Any, onFold: () -> Unit) {
		if (pendingKey != null) return
		val index = header.index
		if (gridState.firstVisibleItemIndex == index && gridState.firstVisibleItemScrollOffset == header.foldedScrollOffsetFor(index)) {
			// Already where it ends up: the list doesn't have to jump and animates by itself.
			onFold()
			return
		}
		pendingKey = key
		job = scope.launch {
			rowsAlpha.snapTo(1f)
			rowsAlpha.animateTo(0f, tween(FOLD_FADE_OUT_MS))
			headerTop = header.headerTop
			endTop = header.sectionEndTop() ?: gridState.layoutInfo.viewportSize.height
			onFold()
			// Never leaves the rows hidden if the fold doesn't come.
			delay(FOLD_TIMEOUT_MS)
			pendingKey = null
		}
	}

	/** The folded rows are here: goes to the header at [index] in the same frame, or its first rows would flash by. */
	internal fun land(index: Int) {
		job?.cancel()
		pendingKey = null
		landing = FoldLanding(index, headerTop, endTop)
		gridState.requestScrollToItem(index, header.foldedScrollOffsetFor(index))
	}

	/** Whether the header at [index] just replaced the pinned one. */
	fun isLanding(index: Int) = landing?.index == index
}

/** Slides the header at [index] and everything below it from where they were ([headerTop], [endTop]) to their new places. */
internal class FoldLanding(val index: Int, private val headerTop: Int, private val endTop: Int) {
	val slide = Animatable(1f)
	var headerShift = 0
		private set
	var bodyShift = 0
		private set
	private var isMeasured = false

	fun measure(header: PinnedHeaderState) {
		if (isMeasured) return
		isMeasured = true
		// With another header pinned, this one fades in below it while the titles roll.
		if (header.index < 0) header.sectionTop(index)?.let { headerShift = headerTop - it }
		header.itemTop(index + 1)?.let { bodyShift = endTop - it }
	}
}

private const val FOLD_FADE_OUT_MS = 100
private const val FOLD_TIMEOUT_MS = 500L
private val FoldSlideSpec = spring(Spring.DampingRatioNoBouncy, stiffness = 620f, visibilityThreshold = 0.0005f)

/** [foldedIndex] is where the header of a section is once it's folded, or -1. */
@Composable
fun rememberSectionFold(
	gridState: LazyGridState,
	header: PinnedHeaderState,
	foldedIndex: (key: Any) -> Int,
): SectionFold {
	val scope = rememberCoroutineScope()
	val fold = remember(gridState, header) { SectionFold(header, gridState, scope) }
	val pendingKey = fold.pendingKey
	SideEffect {
		val index = pendingKey?.let(foldedIndex) ?: -1
		if (index >= 0) fold.land(index)
	}
	val landing = fold.landing
	LaunchedEffect(landing) {
		landing?.slide?.animateTo(0f, FoldSlideSpec)
		fold.landing = null
	}
	return fold
}

/** Goes on the list, after [clipBelowPinnedHeader]. */
fun Modifier.animateSectionFold(fold: SectionFold): Modifier = drawWithContent {
	val landing = fold.landing
	if (fold.pendingKey != null) {
		// Only the rows being folded: what comes after them stays in sight.
		val end = fold.header.sectionEndTop()?.toFloat() ?: size.height
		clipRect(bottom = end) { drawFaded(fold.rowsAlpha.value) { this@drawWithContent.drawContent() } }
		clipRect(top = end) { this@drawWithContent.drawContent() }
	} else if (landing != null) {
		landing.measure(fold.header)
		val split = fold.header.itemTop(landing.index + 1)?.toFloat() ?: size.height
		val slide = landing.slide.value
		translate(top = landing.headerShift * slide) {
			clipRect(bottom = split) { this@drawWithContent.drawContent() }
		}
		translate(top = landing.bodyShift * slide) {
			clipRect(top = split) { this@drawWithContent.drawContent() }
		}
	} else {
		drawContent()
	}
}
