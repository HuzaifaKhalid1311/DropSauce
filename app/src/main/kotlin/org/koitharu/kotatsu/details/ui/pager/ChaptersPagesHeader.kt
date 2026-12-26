package org.koitharu.kotatsu.details.ui.pager

import android.graphics.Rect as AndroidRect
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.compose.RollingNumber
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.ui.util.syncedSliderState
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.settings.compose.asHero
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class SheetTab(
	val tabId: Int,
	@DrawableRes val iconRes: Int,
	@StringRes val labelRes: Int,
) {
	CHAPTERS(ChaptersPagesSheet.TAB_CHAPTERS, R.drawable.ic_list, R.string.chapters),
	PAGES(ChaptersPagesSheet.TAB_PAGES, R.drawable.ic_grid_outline, R.string.pages),
	BOOKMARKS(ChaptersPagesSheet.TAB_BOOKMARKS, R.drawable.ic_bookmark, R.string.bookmarks),
	HIGHLIGHTS(ChaptersPagesSheet.TAB_BOOKMARKS, R.drawable.ic_ink_highlighter, R.string.highlights),
}

@Immutable
internal data class SelectionAction(
	val id: String,
	@DrawableRes val iconRes: Int,
	@StringRes val labelRes: Int,
	val onClick: () -> Unit,
)

private enum class HeaderBarMode {
	NORMAL,
	GRID_SIZE,
	SELECTION,
}

private val HeaderHeight = 56.dp
private val InlineSearchEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private const val INLINE_SEARCH_ENTER_MS = 280
private const val INLINE_SEARCH_EXIT_MS = 220

@Composable
internal fun ChaptersPagesHeaderBar(
	surfaceColor: Color,
	isEmbedded: Boolean,
	tabs: List<SheetTab>,
	pagerState: PagerState,
	newChaptersCount: Int,
	isSearchOpen: Boolean,
	isSearchFocusReady: Boolean,
	searchQuery: String,
	isGridSizeOpen: Boolean,
	gridColumns: Int,
	maxGridColumns: Int,
	selectedCount: Int,
	selectionActions: List<SelectionAction>,
	showActions: Boolean,
	startInset: Dp,
	endInset: Dp,
	onTabClick: (index: Int, isReselect: Boolean) -> Unit,
	onOpenSearch: () -> Unit,
	onSearchQueryChange: (String) -> Unit,
	onCloseSearch: () -> Unit,
	onOpenOverflowMenu: (AndroidRect) -> Unit,
	onOpenSelectionOverflowMenu: (List<SelectionAction>, AndroidRect) -> Unit,
	onOpenGridSize: () -> Unit,
	onGridColumnsChange: (Int) -> Unit,
	onCloseGridSize: () -> Unit,
	onClearSelection: () -> Unit,
) {
	val currentTab = tabs.getOrElse(pagerState.currentPage) { SheetTab.CHAPTERS }
	val mode = when {
		selectedCount > 0 -> HeaderBarMode.SELECTION
		isGridSizeOpen -> HeaderBarMode.GRID_SIZE
		else -> HeaderBarMode.NORMAL
	}
	val motion = MaterialTheme.motionScheme

	Box(
		modifier = Modifier
			.fillMaxWidth()
			.background(surfaceColor)
			.padding(
				start = startInset + ListMarginStart,
				end = endInset + ListMarginEnd,
				top = if (isEmbedded) 10.dp else 6.dp,
				bottom = 6.dp,
			)
			.height(HeaderHeight),
		contentAlignment = Alignment.Center,
	) {
		AnimatedContent(
			targetState = mode,
			transitionSpec = {
				val enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(
					initialScale = 0.96f,
					animationSpec = motion.fastSpatialSpec(),
				)
				val exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(
					targetScale = 0.96f,
					animationSpec = motion.fastSpatialSpec(),
				)
				enter togetherWith exit
			},
			label = "sheetHeaderMode",
		) { activeMode ->
			when (activeMode) {
				HeaderBarMode.NORMAL -> NormalHeaderRow(
					tabs = tabs,
					pagerState = pagerState,
					currentTab = currentTab,
					newChaptersCount = newChaptersCount,
					isSearchOpen = isSearchOpen,
					isSearchFocusReady = isSearchFocusReady,
					searchQuery = searchQuery,
					showActions = showActions,
					onTabClick = onTabClick,
					onOpenSearch = onOpenSearch,
					onSearchQueryChange = onSearchQueryChange,
					onCloseSearch = onCloseSearch,
					onOpenOverflowMenu = onOpenOverflowMenu,
					onOpenGridSize = onOpenGridSize,
				)

				HeaderBarMode.GRID_SIZE -> GridSizeHeaderRow(
					columns = gridColumns,
					maxColumns = maxGridColumns,
					onColumnsChange = onGridColumnsChange,
					onClose = onCloseGridSize,
				)

				HeaderBarMode.SELECTION -> SelectionHeaderRow(
					count = selectedCount,
					actions = selectionActions,
					onOpenOverflow = onOpenSelectionOverflowMenu,
					onClose = onClearSelection,
				)
			}
		}
	}
}

@Composable
private fun NormalHeaderRow(
	tabs: List<SheetTab>,
	pagerState: PagerState,
	currentTab: SheetTab,
	newChaptersCount: Int,
	isSearchOpen: Boolean,
	isSearchFocusReady: Boolean,
	searchQuery: String,
	showActions: Boolean,
	onTabClick: (index: Int, isReselect: Boolean) -> Unit,
	onOpenSearch: () -> Unit,
	onSearchQueryChange: (String) -> Unit,
	onCloseSearch: () -> Unit,
	onOpenOverflowMenu: (AndroidRect) -> Unit,
	onOpenGridSize: () -> Unit,
) {
	val context = LocalContext.current
	val iconTint = remember(context) { Color(context.getThemeColor(R.attr.colorTopBarIcon)) }
	val colors = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	val controlHeight = dimensionResource(R.dimen.top_bar_navigation_button_size)
	val segmentWidth = dimensionResource(R.dimen.top_bar_action_segment_width)
	val segmentGap = dimensionResource(R.dimen.top_bar_action_segment_spacing)
	val innerCorner = dimensionResource(R.dimen.top_bar_action_segment_inner_corner)
	val searchSlidePx = with(LocalDensity.current) { 36.dp.roundToPx() }
	val rtlDir = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
	val overflowCoords = remember { arrayOf<LayoutCoordinates?>(null) }
	val hadSearchOpen = remember { booleanArrayOf(isSearchOpen) }
	val actionReturnProgress = remember { Animatable(1f) }
	LaunchedEffect(isSearchOpen) {
		val prev = hadSearchOpen[0]
		hadSearchOpen[0] = isSearchOpen
		if (prev && !isSearchOpen) {
			actionReturnProgress.snapTo(0f)
			actionReturnProgress.animateTo(1f, tween(INLINE_SEARCH_EXIT_MS, easing = InlineSearchEasing))
		} else {
			actionReturnProgress.snapTo(1f)
		}
	}

	BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
		val compactTabs = maxWidth < 290.dp
		Row(
			modifier = Modifier.fillMaxWidth(),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Box(
				modifier = Modifier
					.weight(1f)
					.height(controlHeight),
				contentAlignment = Alignment.CenterStart,
			) {
				// Tabs / title return smoothly when search closes, matching Toolbar's inline SearchView.
				androidx.compose.animation.AnimatedVisibility(
					visible = !isSearchOpen,
					enter = fadeIn(tween(INLINE_SEARCH_EXIT_MS, easing = InlineSearchEasing)),
					exit = fadeOut(tween(120, easing = InlineSearchEasing)),
				) {
					if (tabs.size > 1) {
						ChaptersTabPill(
							tabs = tabs,
							pagerState = pagerState,
							newChaptersCount = newChaptersCount,
							controlHeight = controlHeight,
							compact = compactTabs,
							onTabClick = onTabClick,
						)
					} else if (tabs.isNotEmpty()) {
						Text(
							text = stringResource(tabs[0].labelRes),
							style = MaterialTheme.typography.titleLarge,
							fontWeight = FontWeight.Bold,
							color = colors.onSurface,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
						)
					}
				}

				// Inline search matching Extension Manager / Settings: back button scales in place,
				// only the SearchView field (with its subtle neutral bottom line) slides in from right.
				if (isSearchOpen) {
					Row(
						modifier = Modifier.fillMaxWidth(),
						verticalAlignment = Alignment.CenterVertically,
					) {
						var appeared by remember { mutableStateOf(false) }
						LaunchedEffect(Unit) { appeared = true }
						AnimatedVisibility(
							visible = appeared,
							enter = fadeIn(tween(INLINE_SEARCH_ENTER_MS, easing = InlineSearchEasing)) +
								scaleIn(
									initialScale = 0.85f,
									animationSpec = tween(INLINE_SEARCH_ENTER_MS, easing = InlineSearchEasing),
								),
						) {
							TonalActionSegment(
								iconRes = R.drawable.ic_arrow_back,
								contentDescription = stringResource(R.string.close),
								tint = iconTint,
								shape = CircleShape,
								width = controlHeight,
								height = controlHeight,
								onClick = onCloseSearch,
							)
						}
						AnimatedVisibility(
							visible = appeared,
							enter = fadeIn(tween(INLINE_SEARCH_ENTER_MS, easing = InlineSearchEasing)) +
								slideInHorizontally(
									initialOffsetX = { searchSlidePx },
									animationSpec = tween(INLINE_SEARCH_ENTER_MS, easing = InlineSearchEasing),
								),
							modifier = Modifier.weight(1f),
						) {
							InlineSearchPlate(
								query = searchQuery,
								focusReady = isSearchFocusReady,
								onQueryChange = onSearchQueryChange,
							)
						}
					}
				}
			}

			if (showActions) {
				AnimatedContent(
					targetState = currentTab == SheetTab.CHAPTERS,
					transitionSpec = {
						fadeIn(motion.fastEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
					},
					label = "tabActions",
				) { isChapters ->
					if (isChapters) {
						// Match Extension Manager: ⋮ keeps its exact right-segment D-shape and width
						// so it never jumps or morphs when search opens; only 🔍 hides while searching.
						if (isSearchOpen) {
							TonalActionSegment(
								iconRes = R.drawable.ic_more_vert,
								contentDescription = stringResource(R.string.options),
								tint = iconTint,
								shape = RoundedCornerShape(
									topStart = innerCorner,
									bottomStart = innerCorner,
									topEnd = controlHeight / 2,
									bottomEnd = controlHeight / 2,
								),
								width = segmentWidth,
								height = controlHeight,
								modifier = Modifier.onGloballyPositioned { overflowCoords[0] = it },
								onClick = {
									val bounds = overflowCoords[0]?.takeIf { it.isAttached }?.toWindowRect()
										?: AndroidRect()
									onOpenOverflowMenu(bounds)
								},
							)
						} else {
							Row(
								horizontalArrangement = Arrangement.spacedBy(segmentGap),
								verticalAlignment = Alignment.CenterVertically,
								modifier = Modifier.graphicsLayer {
									val p = actionReturnProgress.value
									alpha = p
									translationX = -searchSlidePx * 0.4f * rtlDir * (1f - p)
								},
							) {
								TonalActionSegment(
									iconRes = R.drawable.ic_search,
									contentDescription = stringResource(R.string.search_chapters),
									tint = iconTint,
									shape = RoundedCornerShape(
										topStart = controlHeight / 2,
										bottomStart = controlHeight / 2,
										topEnd = innerCorner,
										bottomEnd = innerCorner,
									),
									width = segmentWidth,
									height = controlHeight,
									onClick = onOpenSearch,
								)
								TonalActionSegment(
									iconRes = R.drawable.ic_more_vert,
									contentDescription = stringResource(R.string.options),
									tint = iconTint,
									shape = RoundedCornerShape(
										topStart = innerCorner,
										bottomStart = innerCorner,
										topEnd = controlHeight / 2,
										bottomEnd = controlHeight / 2,
									),
									width = segmentWidth,
									height = controlHeight,
									modifier = Modifier.onGloballyPositioned { overflowCoords[0] = it },
									onClick = {
										val bounds = overflowCoords[0]?.takeIf { it.isAttached }?.toWindowRect()
											?: AndroidRect()
										onOpenOverflowMenu(bounds)
									},
								)
							}
						}
					} else {
						TonalActionSegment(
							iconRes = R.drawable.ic_size_large,
							contentDescription = stringResource(R.string.grid_size),
							tint = iconTint,
							shape = CircleShape,
							width = controlHeight,
							height = controlHeight,
							onClick = onOpenGridSize,
						)
					}
				}
			}
		}
	}
}

/**
 * Pager-synced capsule tab switcher matching Explore's `PagerSwitcherPill`, generalized to 2–3 icon
 * tabs with a gliding primary pill, gentle mid-swipe stretch, and a live badge for new chapters.
 */
@Composable
private fun ChaptersTabPill(
	tabs: List<SheetTab>,
	pagerState: PagerState,
	newChaptersCount: Int,
	controlHeight: Dp,
	compact: Boolean,
	onTabClick: (index: Int, isReselect: Boolean) -> Unit,
) {
	val colors = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	val haptic = rememberHapticEffect()
	val stretchMaxPx = with(LocalDensity.current) { 5.dp.toPx() }
	val selectedTab by remember(pagerState, tabs.size) {
		derivedStateOf {
			(pagerState.currentPage + pagerState.currentPageOffsetFraction)
				.roundToInt()
				.coerceIn(0, (tabs.size - 1).coerceAtLeast(0))
		}
	}
	val slotLefts = remember(tabs.size) { IntArray(tabs.size) }
	val slotWidths = remember(tabs.size) { IntArray(tabs.size) }
	val tabMinWidth = if (compact) 44.dp else 56.dp

	Surface(
		shape = CircleShape,
		color = colors.surfaceContainer,
		modifier = Modifier.height(controlHeight),
	) {
		Layout(
			modifier = Modifier
				.padding(3.dp)
				.drawBehind {
					if (tabs.isEmpty()) return@drawBehind
					val maxIndex = (tabs.size - 1).coerceAtLeast(0)
					val pos = (pagerState.currentPage + pagerState.currentPageOffsetFraction)
						.coerceIn(0f, maxIndex.toFloat())
					val i0 = floor(pos).toInt().coerceIn(0, maxIndex)
					val i1 = (i0 + 1).coerceIn(0, maxIndex)
					val frac = (pos - i0).coerceIn(0f, 1f)
					val w0 = slotWidths[i0].toFloat()
					val w1 = slotWidths[i1].toFloat()
					if (w0 <= 0f) return@drawBehind
					val baseLeft = lerp(slotLefts[i0].toFloat(), slotLefts[i1].toFloat(), frac)
					val baseWidth = lerp(w0, if (w1 > 0f) w1 else w0, frac)
					val stretch = sin(frac * PI).toFloat() * stretchMaxPx
					val rawLeft = (baseLeft - stretch * 0.5f).coerceAtLeast(0f)
					val drawWidth = (baseWidth + stretch).coerceAtMost(size.width - rawLeft)
					val drawLeft = if (layoutDirection == LayoutDirection.Rtl) {
						size.width - rawLeft - drawWidth
					} else {
						rawLeft
					}
					val r = size.height * 0.5f
					drawRoundRect(
						color = colors.primary,
						topLeft = Offset(drawLeft, 0f),
						size = Size(drawWidth, size.height),
						cornerRadius = CornerRadius(r, r),
					)
				},
			content = {
				tabs.forEachIndexed { index, tab ->
					val isSelected = index == selectedTab
					val label = stringResource(tab.labelRes)
					val tint by animateColorAsState(
						targetValue = if (isSelected) colors.onPrimary else colors.onSurfaceVariant,
						animationSpec = motion.fastEffectsSpec(),
						label = "tabIconTint",
					)
					val badgeBg by animateColorAsState(
						targetValue = if (isSelected) {
							colors.onPrimary.copy(alpha = 0.22f)
						} else {
							colors.primaryContainer
						},
						animationSpec = motion.fastEffectsSpec(),
						label = "tabBadgeBg",
					)
					val badgeContent by animateColorAsState(
						targetValue = if (isSelected) colors.onPrimary else colors.onPrimaryContainer,
						animationSpec = motion.fastEffectsSpec(),
						label = "tabBadgeContent",
					)
					val showNewBadge = tab == SheetTab.CHAPTERS && newChaptersCount > 0
					val tabPadH = when {
						compact && showNewBadge -> 9.dp
						compact -> 12.dp
						showNewBadge -> 14.dp
						else -> 18.dp
					}
					val interactionSource = remember { MutableInteractionSource() }
					Row(
						modifier = Modifier
							.height(controlHeight - 6.dp)
							.defaultMinSize(minWidth = tabMinWidth)
							.clip(CircleShape)
							.semantics {
								role = Role.Tab
								selected = isSelected
								contentDescription = label
							}
							.clickable(
								interactionSource = interactionSource,
								indication = null,
								onClick = {
									haptic(HapticEffect.CLICK)
									onTabClick(index, index == pagerState.currentPage)
								},
							)
							.padding(horizontal = tabPadH),
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.Center,
					) {
						Icon(
							painter = painterResource(tab.iconRes),
							contentDescription = null,
							tint = tint,
							modifier = Modifier.size(20.dp),
						)
						if (showNewBadge) {
							Spacer(Modifier.width(5.dp))
							Box(
								modifier = Modifier
									.clip(CircleShape)
									.background(badgeBg)
									.padding(horizontal = 5.dp, vertical = 1.dp),
								contentAlignment = Alignment.Center,
							) {
								Text(
									text = newChaptersCount.toString(),
									style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
									fontWeight = FontWeight.Bold,
									color = badgeContent,
									maxLines = 1,
								)
							}
						}
					}
				}
			},
		) { measurables, constraints ->
			val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0)) }
			var x = 0
			placeables.forEachIndexed { index, placeable ->
				slotLefts[index] = x
				slotWidths[index] = placeable.width
				x += placeable.width
			}
			val totalHeight = placeables.maxOfOrNull { it.height } ?: 0
			layout(x, totalHeight) {
				var offsetX = 0
				placeables.forEach { placeable ->
					placeable.placeRelative(offsetX, (totalHeight - placeable.height) / 2)
					offsetX += placeable.width
				}
			}
		}
	}
}

@Composable
private fun InlineSearchPlate(
	query: String,
	focusReady: Boolean,
	onQueryChange: (String) -> Unit,
) {
	val colors = MaterialTheme.colorScheme
	val focusRequester = remember { FocusRequester() }
	val keyboard = LocalSoftwareKeyboardController.current
	val textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp)
	val underlineColor = colors.onSurfaceVariant.copy(alpha = 0.38f)

	LaunchedEffect(focusReady) {
		if (focusReady) {
			focusRequester.requestFocus()
		}
	}

	Row(
		modifier = Modifier
			.fillMaxWidth()
			.padding(start = 14.dp, end = 10.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Icon(
			painter = painterResource(R.drawable.ic_search),
			contentDescription = null,
			tint = colors.onSurfaceVariant,
			modifier = Modifier.size(22.dp),
		)
		Spacer(Modifier.width(12.dp))
		Row(
			modifier = Modifier
				.weight(1f)
				.height(40.dp)
				.drawBehind {
					val strokePx = 0.8.dp.toPx()
					val y = size.height - strokePx * 0.5f
					drawLine(
						color = underlineColor,
						start = Offset(0f, y),
						end = Offset(size.width, y),
						strokeWidth = strokePx,
					)
				},
			verticalAlignment = Alignment.CenterVertically,
		) {
			Box(
				modifier = Modifier
					.weight(1f)
					.padding(end = 4.dp),
				contentAlignment = Alignment.CenterStart,
			) {
				if (query.isEmpty()) {
					Text(
						text = stringResource(R.string.search_chapters),
						style = textStyle,
						color = colors.onSurfaceVariant.copy(alpha = 0.72f),
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
					)
				}
				BasicTextField(
					value = query,
					onValueChange = onQueryChange,
					singleLine = true,
					textStyle = textStyle.copy(color = colors.onSurface),
					cursorBrush = SolidColor(colors.primary),
					keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
					keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
					modifier = Modifier
						.fillMaxWidth()
						.focusRequester(focusRequester),
				)
			}
			if (query.isNotEmpty()) {
				val clearInteraction = remember { MutableInteractionSource() }
				Box(
					modifier = Modifier
						.size(36.dp)
						.clickable(
							interactionSource = clearInteraction,
							indication = ripple(bounded = false, radius = 20.dp),
							role = Role.Button,
							onClick = { onQueryChange("") },
						),
					contentAlignment = Alignment.Center,
				) {
					Icon(
						painter = painterResource(R.drawable.ic_close),
						contentDescription = stringResource(R.string.clear),
						tint = colors.onSurfaceVariant,
						modifier = Modifier.size(22.dp),
					)
				}
			}
		}
	}
}

@Composable
private fun GridSizeHeaderRow(
	columns: Int,
	maxColumns: Int,
	onColumnsChange: (Int) -> Unit,
	onClose: () -> Unit,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val iconTint = remember(context) { Color(context.getThemeColor(R.attr.colorTopBarIcon)) }
	val controlHeight = dimensionResource(R.dimen.top_bar_navigation_button_size)
	val safeMax = maxColumns.coerceAtLeast(2)
	val clampedCols = columns.coerceIn(1, safeMax)
	// Bigger thumbnails to the right, matching display options & the previous slider.
	val sliderPos = (safeMax + 1 - clampedCols).toFloat()

	Row(
		modifier = Modifier.fillMaxWidth(),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		TonalActionSegment(
			iconRes = R.drawable.ic_arrow_back,
			contentDescription = stringResource(R.string.close),
			tint = iconTint,
			shape = CircleShape,
			width = controlHeight,
			height = controlHeight,
			onClick = onClose,
		)
		Slider(
			state = syncedSliderState(sliderPos, 1f..safeMax.toFloat(), steps = (safeMax - 2).coerceAtLeast(0)),
			onValueChange = { pos ->
				val newColumns = (safeMax + 1 - pos.roundToInt()).coerceIn(1, safeMax)
				if (newColumns != clampedCols) {
					onColumnsChange(newColumns)
				}
			},
			modifier = Modifier.weight(1f),
		)
		Surface(
			shape = CircleShape,
			color = colors.secondaryContainer,
		) {
			Text(
				text = pluralStringResource(R.plurals.items_per_row, clampedCols, clampedCols),
				style = MaterialTheme.typography.labelMedium,
				fontWeight = FontWeight.SemiBold,
				color = colors.onSecondaryContainer,
				maxLines = 1,
				modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
			)
		}
	}
}

@Composable
private fun SelectionHeaderRow(
	count: Int,
	actions: List<SelectionAction>,
	onOpenOverflow: (List<SelectionAction>, AndroidRect) -> Unit,
	onClose: () -> Unit,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val iconTint = remember(context) { Color(context.getThemeColor(R.attr.colorTopBarIcon)) }
	val controlHeight = dimensionResource(R.dimen.top_bar_navigation_button_size)
	val segmentWidth = dimensionResource(R.dimen.top_bar_action_segment_width)
	val segmentGap = dimensionResource(R.dimen.top_bar_action_segment_spacing)
	val innerCorner = dimensionResource(R.dimen.top_bar_action_segment_inner_corner)
	val overflowCoords = remember { arrayOf<LayoutCoordinates?>(null) }

	BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
		val reservedLeading = controlHeight + 14.dp + 36.dp + 8.dp
		val maxSlots = (((maxWidth - reservedLeading) + segmentGap) / (segmentWidth + segmentGap))
			.toInt()
			.coerceAtLeast(1)
		val needsOverflow = actions.size > maxSlots
		val visibleActions = if (needsOverflow) {
			actions.take((maxSlots - 1).coerceAtLeast(0))
		} else {
			actions
		}
		val overflowActions = if (needsOverflow) {
			actions.drop(visibleActions.size)
		} else {
			emptyList()
		}
		val totalSegments = visibleActions.size + if (overflowActions.isNotEmpty()) 1 else 0

		Row(
			modifier = Modifier.fillMaxWidth(),
			verticalAlignment = Alignment.CenterVertically,
		) {
			TonalActionSegment(
				iconRes = R.drawable.ic_close,
				contentDescription = stringResource(R.string.close),
				tint = iconTint,
				shape = CircleShape,
				width = controlHeight,
				height = controlHeight,
				onClick = onClose,
			)
			Spacer(Modifier.width(14.dp))
			RollingNumber(
				value = count,
				style = MaterialTheme.typography.titleLarge.asHero(tabularNumbers = true),
				color = colors.onSurface,
			)
			Spacer(Modifier.weight(1f))
			if (totalSegments > 0) {
				Row(
					horizontalArrangement = Arrangement.spacedBy(segmentGap),
					verticalAlignment = Alignment.CenterVertically,
				) {
					visibleActions.forEachIndexed { index, action ->
						TonalActionSegment(
							iconRes = action.iconRes,
							contentDescription = stringResource(action.labelRes),
							tint = iconTint,
							shape = segmentShape(index, totalSegments, controlHeight, innerCorner),
							width = if (totalSegments == 1) controlHeight else segmentWidth,
							height = controlHeight,
							onClick = action.onClick,
						)
					}
					if (overflowActions.isNotEmpty()) {
						TonalActionSegment(
							iconRes = R.drawable.ic_more_vert,
							contentDescription = stringResource(R.string.options),
							tint = iconTint,
							shape = segmentShape(totalSegments - 1, totalSegments, controlHeight, innerCorner),
							width = if (totalSegments == 1) controlHeight else segmentWidth,
							height = controlHeight,
							modifier = Modifier.onGloballyPositioned { overflowCoords[0] = it },
							onClick = {
								val bounds = overflowCoords[0]?.takeIf { it.isAttached }?.toWindowRect()
									?: AndroidRect()
								onOpenOverflow(overflowActions, bounds)
							},
						)
					}
				}
			}
		}
	}
}

private fun segmentShape(index: Int, total: Int, height: Dp, innerCorner: Dp): Shape = when {
	total <= 1 -> CircleShape
	index == 0 -> RoundedCornerShape(
		topStart = height / 2,
		bottomStart = height / 2,
		topEnd = innerCorner,
		bottomEnd = innerCorner,
	)
	index == total - 1 -> RoundedCornerShape(
		topStart = innerCorner,
		bottomStart = innerCorner,
		topEnd = height / 2,
		bottomEnd = height / 2,
	)
	else -> RoundedCornerShape(innerCorner)
}

@Composable
private fun TonalActionSegment(
	@DrawableRes iconRes: Int,
	contentDescription: String,
	tint: Color,
	shape: Shape,
	width: Dp,
	height: Dp,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val interactionSource = remember { MutableInteractionSource() }
	Box(
		modifier = modifier
			.size(width = width, height = height)
			.clip(shape)
			.background(MaterialTheme.colorScheme.surfaceContainer)
			.clickable(
				interactionSource = interactionSource,
				indication = LocalIndication.current,
				role = Role.Button,
				onClick = onClick,
			),
		contentAlignment = Alignment.Center,
	) {
		Icon(
			painter = painterResource(iconRes),
			contentDescription = contentDescription,
			tint = tint,
			modifier = Modifier.size(22.dp),
		)
	}
}

private fun LayoutCoordinates.toWindowRect(): AndroidRect {
	val pos = positionInWindow()
	val left = pos.x.roundToInt()
	val top = pos.y.roundToInt()
	return AndroidRect(left, top, left + size.width, top + size.height)
}
