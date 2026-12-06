package org.koitharu.kotatsu.favourites.ui.container

import android.graphics.Rect as AndroidRect
import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.compose.RollingNumber
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import kotlin.math.abs
import kotlin.math.roundToInt

private val TabHeightRegular = 44.dp
private val TabHeightCompact = 40.dp
private val TabHorizontalPadding = 14.dp
private val TabMaxLabelWidth = 200.dp
private val IndicatorHeight = 3.dp
private val DragHoverIndicatorHeight = 3.5.dp
private val AutoScrollEdgeZone = 48.dp
private val DragHitAbove = 16.dp
private val DragHitBelow = 24.dp

private val TabSlideSpec = tween<Float>(durationMillis = 240, easing = FastOutSlowInEasing)
private val TabWeightSpec = tween<Float>(durationMillis = 220, easing = FastOutSlowInEasing)

private const val TAB_WEIGHT_MIN = 600
private const val TAB_WEIGHT_MAX = 800
private const val TAB_WEIGHT_STEP = 10
private const val TAB_ROND_ROUNDED = 100f

/**
 * Pre-built variable-font weight steps for Google Sans Flex so tab labels morph smoothly between
 * regular and bold without per-frame typeface allocations.
 */
@OptIn(ExperimentalTextApi::class)
private val TabWeightFontFamilies: Array<FontFamily> by lazy(LazyThreadSafetyMode.NONE) {
	val count = (TAB_WEIGHT_MAX - TAB_WEIGHT_MIN) / TAB_WEIGHT_STEP + 1
	Array(count) { i ->
		val wght = TAB_WEIGHT_MIN + i * TAB_WEIGHT_STEP
		FontFamily(
			Font(
				resId = R.font.gflex_variable,
				weight = FontWeight.Normal,
				variationSettings = FontVariation.Settings(
					FontVariation.weight(wght),
					FontVariation.Setting("ROND", TAB_ROND_ROUNDED),
				),
			),
		)
	}
}

private data class TabSlotMetrics(
	val left: Float,
	val width: Float,
	val contentInset: Float,
)

/**
 * Flat, unrounded, ungrouped scrollable category tabs with inline favourite counts, animated
 * variable-weight labels (regular unselected → bold selected), smooth pager-synced underline
 * indicator and swipe transitions, long-press/right-click tab menus, and subtle drop-target feedback.
 */
@Composable
fun FavouritesCategoryTabStrip(
	tabs: List<FavouriteTabModel>,
	pagerState: PagerState,
	isSelecting: Boolean,
	dragController: FavouritesDragController,
	startInset: Dp,
	endInset: Dp,
	onTabSelected: (index: Int, reselected: Boolean) -> Unit,
	onTabLongClick: (tab: FavouriteTabModel, boundsInWindow: AndroidRect) -> Unit,
	modifier: Modifier = Modifier,
) {
	if (tabs.isEmpty()) return

	val colors = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	val density = LocalDensity.current
	val windowSize = LocalWindowInfo.current.containerSize
	val view = LocalView.current
	val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
	val haptic = rememberHapticEffect()
	val scrollState = rememberScrollState()
	val scope = rememberCoroutineScope()

	// Compact height on short landscape / split-screen windows recovers vertical space cleanly.
	val isShortLandscape = windowSize.width > windowSize.height && with(density) { windowSize.height.toDp() } < 480.dp
	val tabHeight = if (isShortLandscape) TabHeightCompact else TabHeightRegular
	val contentInsetPx = with(density) { TabHorizontalPadding.toPx() }
	// Align the first tab's label at 20dp from the start inset: matches `textView_title` in rail layouts
	// (16dp screen_padding + 4dp bar margin) and the search bar's leading visual edge in portrait.
	val rowStartPadding = (startInset + 6.dp).coerceAtLeast(6.dp)
	val rowEndPadding = (endInset + 6.dp).coerceAtLeast(6.dp)
	val rowStartPadPx = with(density) { rowStartPadding.toPx() }
	val tabHeightPx = with(density) { tabHeight.toPx() }
	val extraAbovePx = with(density) { DragHitAbove.toPx() }
	val extraBelowPx = with(density) { DragHitBelow.toPx() }

	var stripWidthPx by remember { mutableIntStateOf(0) }
	var rowContentWidthPx by remember { mutableIntStateOf(0) }
	// Keyed by category ID (not index) so SIZE-sorted reorders never scramble slot bounds.
	val slotMetrics = remember { mutableStateMapOf<Long, TabSlotMetrics>() }
	val currentTabs by rememberUpdatedState(tabs)
	val currentIsRtl by rememberUpdatedState(isRtl)
	val currentRowStartPadPx by rememberUpdatedState(rowStartPadPx)
	val currentTabHeightPx by rememberUpdatedState(tabHeightPx)
	val viewLocBuf = remember { IntArray(2) }

	// Smoothly glides the indicator directly across distant tabs when jumping >1 page via tap.
	val jumpIndicatorPos = remember { Animatable(0f) }
	var jumpTargetIndex by remember { mutableStateOf<Int?>(null) }
	var tabSwitchJob by remember { mutableStateOf<Job?>(null) }
	// Last pager position the strip scrolled for, so a manual strip scroll is left alone until the pager moves.
	val followedPosition = remember { floatArrayOf(Float.NaN) }

	fun computeLiveGeometry(): TabStripLiveGeometry? {
		if (!view.isAttachedToWindow || stripWidthPx <= 0) return null
		view.getLocationInWindow(viewLocBuf)
		val stripLeft = viewLocBuf[0].toFloat()
		val stripTop = viewLocBuf[1].toFloat()
		val stripRight = stripLeft + stripWidthPx
		val stripBottom = stripTop + currentTabHeightPx
		val stripRect = Rect(stripLeft, stripTop, stripRight, stripBottom)
		val scrollPx = scrollState.value.toFloat()
		val startPad = currentRowStartPadPx
		val contentW = rowContentWidthPx.toFloat()
		val rtl = currentIsRtl
		val tabsList = currentTabs
		val map = HashMap<Long, Rect>(tabsList.size)
		for (tab in tabsList) {
			val slot = slotMetrics[tab.id] ?: continue
			val tabLeft = if (rtl) {
				(stripRight - startPad - contentW + scrollPx) + slot.left
			} else {
				stripLeft + startPad + slot.left - scrollPx
			}
			map[tab.id] = Rect(tabLeft, stripTop, tabLeft + slot.width, stripBottom)
		}
		return TabStripLiveGeometry(
			stripWindowBounds = stripRect,
			tabWindowBounds = map,
			extraAbovePx = extraAbovePx,
			extraBelowPx = extraBelowPx,
		)
	}

	fun centeredScrollFor(slot: TabSlotMetrics, viewport: Int, contentW: Int): Float {
		val centerFromStart = if (currentIsRtl) {
			currentRowStartPadPx + (contentW - (slot.left + slot.width / 2f))
		} else {
			currentRowStartPadPx + slot.left + slot.width / 2f
		}
		return centerFromStart - viewport / 2f
	}

	// Like TabLayout: the strip scrolls along with the swipe (same position as the underline) instead of
	// sliding over on its own after the pager settles.
	fun followPager() {
		if (dragController.isDragging || tabs.isEmpty()) return
		val position = if (jumpTargetIndex != null) {
			jumpIndicatorPos.value
		} else {
			pagerState.currentPage + pagerState.currentPageOffsetFraction
		}.coerceIn(0f, tabs.lastIndex.toFloat())
		if (position == followedPosition[0]) return
		val viewport = scrollState.viewportSize
		val contentW = rowContentWidthPx
		val fromIdx = position.toInt()
		val fromSlot = slotMetrics[tabs[fromIdx].id]
		if (viewport <= 0 || contentW <= 0 || fromSlot == null) return
		val toSlot = slotMetrics[tabs[(fromIdx + 1).coerceAtMost(tabs.lastIndex)].id] ?: fromSlot
		val target = lerp(
			centeredScrollFor(fromSlot, viewport, contentW),
			centeredScrollFor(toSlot, viewport, contentW),
			position - fromIdx,
		).coerceIn(0f, scrollState.maxValue.toFloat())
		followedPosition[0] = position
		scrollState.dispatchRawDelta(target - scrollState.value)
	}

	DisposableEffect(dragController, view) {
		dragController.setGeometryProvider(::computeLiveGeometry)
		onDispose {
			dragController.setGeometryProvider(null)
		}
	}

	LaunchedEffect(tabs) {
		val validIds = tabs.mapTo(HashSet(tabs.size)) { it.id }
		slotMetrics.keys.retainAll(validIds)
	}

	val activeTabIndex by remember(pagerState, tabs.size) {
		derivedStateOf {
			jumpTargetIndex?.coerceIn(0, (tabs.size - 1).coerceAtLeast(0))
				?: (pagerState.currentPage + pagerState.currentPageOffsetFraction)
					.roundToInt()
					.coerceIn(0, (tabs.size - 1).coerceAtLeast(0))
		}
	}

	// Cancel any programmatic distant-jump transition if the user starts manually swiping.
	LaunchedEffect(pagerState) {
		pagerState.interactionSource.interactions.collect { interaction ->
			if (interaction is DragInteraction.Start && jumpTargetIndex != null) {
				tabSwitchJob?.cancel()
				jumpTargetIndex = null
			}
		}
	}

	// Auto-scroll the tab strip horizontally when dragging selected titles near either edge.
	val isDragging = dragController.isDragging
	LaunchedEffect(isDragging, isRtl) {
		if (!isDragging) return@LaunchedEffect
		val edgePx = with(density) { AutoScrollEdgeZone.toPx() }
		val stepPx = with(density) { 10.dp.toPx() }
		while (isActive && dragController.isDragging) {
			val bounds = dragController.liveTabStripBounds()
			val pointer = dragController.pointerWindowPos
			if (bounds != null && pointer.y in (bounds.top - extraAbovePx)..(bounds.bottom + extraBelowPx)) {
				val dir = when {
					pointer.x < bounds.left + edgePx -> -1f
					pointer.x > bounds.right - edgePx -> 1f
					else -> 0f
				}
				if (dir != 0f) {
					// In RTL, scrollState.value grows toward physical left (reversed from LTR).
					val scrollDelta = if (isRtl) -dir * stepPx else dir * stepPx
					val target = (scrollState.value + scrollDelta).roundToInt().coerceIn(0, scrollState.maxValue)
					if (target != scrollState.value) {
						scrollState.scrollTo(target)
						if (dragController.refreshHover() != null) {
							view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
						}
					}
				}
			}
			delay(16L)
		}
	}

	val indicatorColor = colors.primary
	val indicatorHeightPx = with(density) { IndicatorHeight.toPx() }
	val hoverIndicatorPx = with(density) { DragHoverIndicatorHeight.toPx() }
	val indicatorBottomGapPx = with(density) { 2.dp.toPx() }

	Box(
		modifier = modifier
			.fillMaxWidth()
			.height(tabHeight)
			.onSizeChanged { stripWidthPx = it.width },
	) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.height(tabHeight)
				.layout { measurable, constraints ->
					val placeable = measurable.measure(constraints)
					layout(placeable.width, placeable.height) {
						// Placement re-runs on every pager frame, right before the scroll below is applied.
						followPager()
						placeable.place(0, 0)
					}
				}
				.horizontalScroll(scrollState)
				.padding(start = rowStartPadding, end = rowEndPadding)
				.onSizeChanged { rowContentWidthPx = it.width }
				.drawBehind {
					if (isDragging || tabs.isEmpty()) return@drawBehind
					val rawPos = if (jumpTargetIndex != null) {
						jumpIndicatorPos.value
					} else {
						pagerState.currentPage + pagerState.currentPageOffsetFraction
					}
					val position = rawPos.coerceIn(0f, (tabs.size - 1).coerceAtLeast(0).toFloat())
					val fromIdx = position.toInt().coerceIn(0, tabs.lastIndex)
					val toIdx = (fromIdx + 1).coerceIn(0, tabs.lastIndex)
					val fraction = (position - fromIdx).coerceIn(0f, 1f)
					val fromSlot = slotMetrics[tabs[fromIdx].id] ?: return@drawBehind
					val toSlot = slotMetrics[tabs[toIdx].id] ?: fromSlot

					// slot.left is already in physical left-to-right coordinates for both LTR and RTL.
					val drawLeft = lerp(fromSlot.left + fromSlot.contentInset, toSlot.left + toSlot.contentInset, fraction)
					val drawWidth = lerp(
						(fromSlot.width - fromSlot.contentInset * 2f).coerceAtLeast(16f),
						(toSlot.width - toSlot.contentInset * 2f).coerceAtLeast(16f),
						fraction,
					)
					val top = size.height - indicatorHeightPx - indicatorBottomGapPx
					val radius = indicatorHeightPx / 2f
					drawRoundRect(
						color = indicatorColor,
						topLeft = Offset(drawLeft, top),
						size = Size(drawWidth, indicatorHeightPx),
						cornerRadius = CornerRadius(radius, radius),
					)
				},
			verticalAlignment = Alignment.CenterVertically,
		) {
			tabs.forEachIndexed { index, tab ->
				key(tab.id) {
					val isSelected = index == activeTabIndex
					val isValidDropTarget = dragController.isValidTarget(tab.id)
					val isDropHovered = isDragging && dragController.hoveredTab?.id == tab.id
					val tabEnabled = !isSelecting && !isDragging

					val tabAlpha by animateFloatAsState(
						targetValue = when {
							isDragging -> if (isValidDropTarget) 1f else 0.32f
							isSelecting -> if (isSelected) 0.88f else 0.72f
							else -> 1f
						},
						animationSpec = motion.fastEffectsSpec(),
						label = "tabAlpha",
					)
					val labelColor by animateColorAsState(
						targetValue = when {
							isDropHovered -> colors.primary
							!isDragging && isSelected -> colors.primary
							else -> colors.onSurfaceVariant
						},
						animationSpec = motion.fastEffectsSpec(),
						label = "tabLabelColor",
					)
					val hoverProgress by animateFloatAsState(
						targetValue = if (isDropHovered) 1f else 0f,
						animationSpec = motion.fastEffectsSpec(),
						label = "tabHoverProgress",
					)
					val isEmphasized = (!isDragging && isSelected) || isDropHovered
					val weightProgress by animateFloatAsState(
						targetValue = if (isEmphasized) 1f else 0f,
						animationSpec = TabWeightSpec,
						label = "tabWeight",
					)
					val animatedFamily = if (weightProgress > 0.01f && weightProgress < 0.99f) {
						TabWeightFontFamilies[
							(weightProgress * TabWeightFontFamilies.lastIndex).roundToInt()
								.coerceIn(0, TabWeightFontFamilies.lastIndex),
						]
					} else {
						null
					}
					val animatedWeight = when {
						animatedFamily != null -> FontWeight.Normal
						weightProgress >= 0.99f -> FontWeight.Bold
						else -> FontWeight.Medium
					}
					val countColor = labelColor.copy(alpha = if (isSelected || isDropHovered) 0.9f else 0.7f)
					// Same count pill as Explore's Manga / Novel switcher. Both colours opaque: fading from a solid
					// one to a see-through tint passes through a half-transparent dark mix that blinks.
					val countBg by animateColorAsState(
						targetValue = if (isEmphasized) {
							colors.secondaryContainer
						} else {
							colors.surfaceContainerHighest
						},
						animationSpec = motion.fastEffectsSpec(),
						label = "tabCountBg",
					)
					val title = tab.title ?: stringResource(R.string.all_favourites)

					fun openTabMenu() {
						val liveRect = computeLiveGeometry()?.tabWindowBounds?.get(tab.id) ?: return
						onTabLongClick(
							tab,
							AndroidRect(
								liveRect.left.roundToInt(),
								liveRect.top.roundToInt(),
								liveRect.right.roundToInt(),
								liveRect.bottom.roundToInt(),
							),
						)
					}

					Row(
						modifier = Modifier
							.height(tabHeight)
							.onGloballyPositioned { coords ->
								val parentPos = coords.positionInParent()
								val next = TabSlotMetrics(
									left = parentPos.x,
									width = coords.size.width.toFloat(),
									contentInset = contentInsetPx,
								)
								if (slotMetrics[tab.id] != next) {
									slotMetrics[tab.id] = next
								}
							}
							.alpha(tabAlpha)
							.drawBehind {
								val h = hoverProgress.coerceIn(0f, 1f)
								if (h > 0.01f) {
									// Soft bottom-anchored wash instead of a boxy tinted rectangle.
									drawRect(
										brush = Brush.verticalGradient(
											colorStops = arrayOf(
												0.0f to Color.Transparent,
												0.35f to indicatorColor.copy(alpha = 0.03f * h),
												1.0f to indicatorColor.copy(alpha = 0.11f * h),
											),
										),
									)
									val barW = lerp(
										(size.width - contentInsetPx * 2f).coerceAtLeast(16f),
										size.width,
										h,
									)
									val barLeft = (size.width - barW) / 2f
									val top = size.height - hoverIndicatorPx - indicatorBottomGapPx
									val radius = hoverIndicatorPx / 2f
									drawRoundRect(
										color = indicatorColor.copy(alpha = h),
										topLeft = Offset(barLeft, top),
										size = Size(barW, hoverIndicatorPx),
										cornerRadius = CornerRadius(radius, radius),
									)
								}
							}
							.semantics {
								role = Role.Tab
								selected = isSelected
							}
							.pointerInput(tab.id, tabEnabled) {
								if (!tabEnabled) return@pointerInput
								awaitPointerEventScope {
									while (true) {
										val event = awaitPointerEvent()
										if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
											event.changes.forEach { it.consume() }
											openTabMenu()
										}
									}
								}
							}
							.clip(RoundedCornerShape(12.dp))
							.combinedClickable(
								enabled = tabEnabled,
								interactionSource = remember { MutableInteractionSource() },
								indication = LocalIndication.current,
								onClick = {
									haptic(HapticEffect.LIGHT_CLICK)
									val reselected = jumpTargetIndex == null &&
										pagerState.currentPage == index &&
										pagerState.currentPageOffsetFraction == 0f
									onTabSelected(index, reselected)
									if (!reselected) {
										val currentVisual = if (jumpTargetIndex != null) {
											jumpIndicatorPos.value
										} else {
											pagerState.currentPage + pagerState.currentPageOffsetFraction
										}
										val isClose = jumpTargetIndex == null && abs(index - pagerState.currentPage) <= 2
										tabSwitchJob?.cancel()
										tabSwitchJob = if (isClose) {
											scope.launch {
												pagerState.animateScrollToPage(index, animationSpec = TabSlideSpec)
											}
										} else {
											// For distant tabs, glide the underline directly while sliding the pager
											// from the immediate neighbour so the transition animates without composing
											// every skipped page in between.
											scope.launch {
												try {
													jumpIndicatorPos.snapTo(currentVisual)
													jumpTargetIndex = index
													val nearPage = when {
														abs(index - pagerState.currentPage) <= 2 -> null
														index > pagerState.currentPage -> index - 1
														else -> index + 1
													}
													coroutineScope {
														launch {
															jumpIndicatorPos.animateTo(index.toFloat(), TabSlideSpec)
														}
														launch {
															if (nearPage != null) {
																pagerState.scrollToPage(nearPage)
															}
															pagerState.animateScrollToPage(index, animationSpec = TabSlideSpec)
														}
													}
												} finally {
													if (jumpTargetIndex == index) {
														jumpTargetIndex = null
													}
												}
											}
										}
									}
								},
								onLongClick = ::openTabMenu,
							)
							.padding(horizontal = TabHorizontalPadding),
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.spacedBy(5.dp),
					) {
						// Reserve the selected bold width with an invisible copy so neighbouring tabs
						// never shift horizontally as the variable font weight animates.
						Box(
							contentAlignment = Alignment.Center,
							modifier = Modifier.widthIn(max = TabMaxLabelWidth),
						) {
							Text(
								text = title,
								style = MaterialTheme.typography.titleSmall,
								fontWeight = FontWeight.Bold,
								maxLines = 1,
								softWrap = false,
								overflow = TextOverflow.Ellipsis,
								modifier = Modifier
									.alpha(0f)
									.clearAndSetSemantics {},
							)
							Text(
								text = title,
								style = MaterialTheme.typography.titleSmall,
								fontFamily = animatedFamily,
								fontWeight = animatedWeight,
								color = labelColor,
								maxLines = 1,
								softWrap = false,
								overflow = TextOverflow.Ellipsis,
							)
						}
						if (tab.count > 0) {
							RollingNumber(
								value = tab.count,
								style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
								fontWeight = if (isEmphasized) FontWeight.SemiBold else FontWeight.Medium,
								color = countColor,
								modifier = Modifier
									.background(countBg, CircleShape)
									.padding(horizontal = 6.dp, vertical = 1.dp),
							)
						}
					}
				}
			}
		}
	}
}
