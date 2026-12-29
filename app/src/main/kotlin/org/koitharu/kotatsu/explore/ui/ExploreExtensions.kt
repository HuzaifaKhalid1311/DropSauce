package org.koitharu.kotatsu.explore.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp as lerpValue
import androidx.core.content.ContextCompat
import coil3.ImageLoader
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.getSummary
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.ui.compose.ChevronLink
import org.koitharu.kotatsu.core.ui.compose.RowActionButton
import org.koitharu.kotatsu.core.ui.compose.drawGlidingPill
import org.koitharu.kotatsu.core.ui.compose.topBarIconColor
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.explore.data.ExtensionLayout
import org.koitharu.kotatsu.explore.ui.model.ExploreSources
import org.koitharu.kotatsu.explore.ui.model.MangaSourceItem
import org.koitharu.kotatsu.list.ui.compose.CardJoinedGap
import org.koitharu.kotatsu.list.ui.compose.joinedGridShape
import org.koitharu.kotatsu.list.ui.compose.mergedSelection
import org.koitharu.kotatsu.list.ui.compose.pressedSeam
import org.koitharu.kotatsu.list.ui.compose.rememberSelectionDip
import org.koitharu.kotatsu.list.ui.compose.selectionMask
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.list.ui.model.TipModel
import org.koitharu.kotatsu.mihon.model.MihonMangaSource
import org.koitharu.kotatsu.search.ui.SourceFavicon
import kotlin.math.ceil
import kotlin.math.roundToInt

@Composable
internal fun ExtensionsSection(
	sources: ExploreSources,
	layout: ExtensionLayout,
	gridColumns: Int,
	containerWidthDp: Dp,
	isWide: Boolean,
	isNovelFirst: Boolean,
	isSingleKind: Boolean,
	hasExtensionUpdates: Boolean,
	selectedIds: Set<Long>,
	imageLoader: ImageLoader,
	actions: ExploreActions,
) {
	val kinds = remember(isNovelFirst, isSingleKind) {
		listOf(isNovelFirst, !isNovelFirst).take(if (isSingleKind) 1 else 2)
	}
	val pagerState = rememberPagerState { kinds.size }
	// Back to the first tab only when the tab setup changes, not when the screen is recreated (rotation)
	val kindsSetup = (if (isNovelFirst) 1 else 0) + (if (isSingleKind) 2 else 0)
	var shownSetup by rememberSaveable { mutableIntStateOf(kindsSetup) }
	LaunchedEffect(kindsSetup) {
		if (kindsSetup != shownSetup) {
			shownSetup = kindsSetup
			pagerState.scrollToPage(0)
		}
	}
	val isSelecting = selectedIds.isNotEmpty()
	ExtensionsToolbar(
		kinds = kinds,
		pagerState = pagerState,
		layout = layout,
		isWide = isWide,
		enabled = !isSelecting,
		hasExtensionUpdates = hasExtensionUpdates,
		actions = actions,
	)
	Spacer(Modifier.height(10.dp))
	val heights = remember(kinds) { mutableStateMapOf<Int, Int>() }
	val tallestPx = kinds.indices.maxOfOrNull { heights[it] ?: 0 } ?: 0
	val density = LocalDensity.current
	// Both pages share the taller tab's height (at least 260dp): swiping never resizes the scroll container
	// mid-gesture, and the empty area below the shorter tab remains swipable back and forth.
	val minPagerHeightDp = maxOf(with(density) { tallestPx.toDp() }, 260.dp)

	HorizontalPager(
		state = pagerState,
		modifier = Modifier
			.fillMaxWidth()
			.heightIn(min = minPagerHeightDp),
		pageSpacing = 16.dp,
		verticalAlignment = Alignment.Top,
		beyondViewportPageCount = 1,
		userScrollEnabled = kinds.size > 1 && !isSelecting,
	) { page ->
		Box(
			modifier = Modifier
				.fillMaxWidth()
				.heightIn(min = minPagerHeightDp),
			contentAlignment = Alignment.TopCenter,
		) {
			Box(
				Modifier
					.fillMaxWidth()
					.wrapContentHeight(Alignment.Top, unbounded = true),
			) {
				SourcesPage(
					items = sources[kinds[page]],
					layout = layout,
					gridColumns = gridColumns,
					maxWidth = containerWidthDp,
					selectedIds = selectedIds,
					imageLoader = imageLoader,
					actions = actions,
					modifier = Modifier.onSizeChanged { heights[page] = it.height },
				)
			}
		}
	}
}

/**
 * Extensions section header: "Extensions" title, the pager-synced Manga / Novels pill and the connected
 * [Layout | Manage] pair. Phones put the pill and the pair on a second row under the title; wide screens
 * keep everything on one row. In single-kind mode a compact chip next to "Extensions" replaces the pill.
 */
@Composable
private fun ExtensionsToolbar(
	kinds: List<Boolean>,
	pagerState: PagerState,
	layout: ExtensionLayout,
	isWide: Boolean,
	enabled: Boolean,
	hasExtensionUpdates: Boolean,
	actions: ExploreActions,
) {
	val isMultiKind = kinds.size > 1
	val switcher = @Composable {
		PagerSwitcherPill(
			titles = kinds.map { stringResource(if (it) R.string.store_kind_novel else R.string.store_kind_manga) },
			pagerState = pagerState,
			enabled = enabled,
			onLongClick = actions::onKindLongClick,
		)
	}
	val layoutButton = @Composable {
		ExtensionLayoutButton(
			layout = layout,
			onCycleLayout = actions::onCycleLayoutClick,
		)
	}
	val switcherWithLayout = @Composable {
		Row(
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(8.dp),
		) {
			switcher()
			layoutButton()
		}
	}
	val manageAction = @Composable {
		ManageExtensionsButton(
			hasUpdates = hasExtensionUpdates,
			onManage = actions::onManageClick,
		)
	}
	Column(Modifier.fillMaxWidth()) {
		Row(
			modifier = Modifier.fillMaxWidth(),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Row(
				modifier = Modifier
					.weight(1f)
					.padding(start = 8.dp),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(8.dp),
			) {
				Text(
					text = stringResource(R.string.extensions),
					style = MaterialTheme.typography.titleMedium,
					fontWeight = FontWeight.SemiBold,
					color = MaterialTheme.colorScheme.onSurface,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
				if (!isMultiKind) {
					SingleKindBadge(
						isNovel = kinds.firstOrNull() == true,
						enabled = enabled,
						onClick = actions::onKindLongClick,
					)
					layoutButton()
				}
			}
			if (isMultiKind && isWide) {
				// Equal-weight sides keep the switcher + layout button balanced in the row.
				switcherWithLayout()
				Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { manageAction() }
			} else if (!isMultiKind) {
				Spacer(Modifier.width(8.dp))
				manageAction()
			}
		}
		if (isMultiKind && !isWide) {
			Spacer(Modifier.height(10.dp))
			Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
				switcherWithLayout()
				Spacer(Modifier.weight(1f).widthIn(min = 8.dp))
				manageAction()
			}
		}
	}
}

@Composable
private fun SingleKindBadge(
	isNovel: Boolean,
	enabled: Boolean,
	onClick: () -> Unit,
) {
	val title = stringResource(if (isNovel) R.string.store_kind_novel else R.string.store_kind_manga)
	val colors = MaterialTheme.colorScheme
	Row(
		modifier = Modifier
			.clip(CircleShape)
			.alpha(if (enabled) 1f else 0.45f)
			.background(colors.surfaceContainerHigh, CircleShape)
			.combinedClickable(
				enabled = enabled,
				onClick = onClick,
				onLongClick = onClick,
			)
			.padding(horizontal = 10.dp, vertical = 4.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(5.dp),
	) {
		Text(
			text = title,
			style = MaterialTheme.typography.labelSmall,
			fontWeight = FontWeight.SemiBold,
			color = colors.onSurfaceVariant,
			maxLines = 1,
			softWrap = false,
		)
		Icon(
			painter = painterResource(R.drawable.ic_swap),
			contentDescription = stringResource(R.string.explore_tabs),
			tint = colors.onSurfaceVariant,
			modifier = Modifier.size(13.dp),
		)
	}
}

/** Two pager-synced tabs in a capsule with a gliding highlight; also used by Link your library's results. */
@Composable
internal fun PagerSwitcherPill(
	titles: List<String>,
	pagerState: PagerState,
	modifier: Modifier = Modifier,
	counts: List<Int> = emptyList(),
	enabled: Boolean = true,
	containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
	border: BorderStroke? = null,
	shadowElevation: Dp = 0.dp,
	onTabReselected: ((Int) -> Unit)? = null,
	onLongClick: (() -> Unit)? = null,
) {
	val scope = rememberCoroutineScope()
	val scrollJobHolder = remember { arrayOf<Job?>(null) }
	val haptic = rememberHapticEffect()
	val colors = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	// Only flip composition state once at the halfway point; the capsule itself glides in drawBehind.
	val selectedTab by remember(pagerState, titles.size) {
		derivedStateOf {
			(pagerState.currentPage + pagerState.currentPageOffsetFraction)
				.roundToInt()
				.coerceIn(0, (titles.size - 1).coerceAtLeast(0))
		}
	}
	val tabWidths = remember { intArrayOf(0, 0) }
	val stretchMaxPx = with(LocalDensity.current) { 6.dp.toPx() }

	Surface(
		shape = CircleShape,
		color = containerColor,
		border = border,
		shadowElevation = shadowElevation,
		modifier = modifier.alpha(if (enabled) 1f else 0.45f),
	) {
		Layout(
			modifier = Modifier
				.padding(3.dp)
				.drawBehind {
					val w0 = tabWidths[0].toFloat()
					val w1 = tabWidths[1].toFloat()
					if (w0 <= 0f || w1 <= 0f) return@drawBehind
					val f = (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(0f, 1f)
					val baseLeft = lerpValue(0f, w0, f)
					val baseWidth = lerpValue(w0, w1, f)
					drawGlidingPill(baseLeft, baseWidth, f, stretchMaxPx, colors.primary)
				},
			content = {
				titles.forEachIndexed { index, title ->
					val isSelected = index == selectedTab
					val textColor by animateColorAsState(
						targetValue = if (isSelected) colors.onPrimary else colors.onSurfaceVariant,
						animationSpec = motion.fastEffectsSpec(),
						label = "tabTextColor",
					)
					val countBg by animateColorAsState(
						targetValue = if (isSelected) colors.onPrimary.copy(alpha = 0.20f) else colors.surfaceContainerHighest,
						animationSpec = motion.fastEffectsSpec(),
						label = "tabCountBg",
					)
					val count = counts.getOrElse(index) { 0 }
					Row(
						modifier = Modifier
							.height(40.dp)
							.clip(CircleShape)
							.semantics {
								role = Role.Tab
								selected = isSelected
							}
							.combinedClickable(
								enabled = enabled,
								indication = LocalIndication.current,
								interactionSource = remember { MutableInteractionSource() },
								onLongClick = onLongClick,
								onClick = {
									if (pagerState.currentPage != index || pagerState.currentPageOffsetFraction != 0f) {
										haptic(HapticEffect.LIGHT_CLICK)
										scrollJobHolder[0]?.cancel()
										scrollJobHolder[0] = scope.launch {
											pagerState.animateScrollToPage(
												page = index,
												animationSpec = spring(
													dampingRatio = Spring.DampingRatioNoBouncy,
													stiffness = Spring.StiffnessMedium,
												),
											)
										}
									} else {
										onTabReselected?.invoke(index)
									}
								},
							)
							.padding(horizontal = 14.dp),
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
					) {
						Text(
							text = title,
							style = MaterialTheme.typography.labelMedium,
							fontWeight = FontWeight.SemiBold,
							color = textColor,
							maxLines = 1,
							softWrap = false,
						)
						if (count > 0) {
							Text(
								text = count.toString(),
								style = MaterialTheme.typography.labelSmall,
								fontWeight = FontWeight.SemiBold,
								color = textColor,
								maxLines = 1,
								softWrap = false,
								modifier = Modifier
									.background(countBg, CircleShape)
									.padding(horizontal = 6.dp, vertical = 1.dp),
							)
						}
					}
				}
			},
		) { measurables, constraints ->
			val p0 = measurables[0].measure(Constraints(minWidth = 0, maxWidth = constraints.maxWidth))
			val rem = (constraints.maxWidth - p0.width).coerceAtLeast(0)
			val p1 = measurables[1].measure(Constraints(minWidth = 0, maxWidth = rem))
			tabWidths[0] = p0.width
			tabWidths[1] = p1.width
			val totalW = p0.width + p1.width
			val totalH = maxOf(p0.height, p1.height)
			layout(totalW, totalH) {
				p0.placeRelative(0, (totalH - p0.height) / 2)
				p1.placeRelative(p0.width, (totalH - p1.height) / 2)
			}
		}
	}
}

@Composable
private fun ExtensionLayoutButton(
	layout: ExtensionLayout,
	onCycleLayout: () -> Unit,
) {
	val colors = MaterialTheme.colorScheme
	val layoutLabel = stringResource(
		when (layout) {
			ExtensionLayout.CHIPS -> R.string.chips
			ExtensionLayout.GRID -> R.string.grid
			ExtensionLayout.LIST -> R.string.list
		},
	)
	val layoutDescription = stringResource(R.string.extension_layout) + ": " + layoutLabel

	Surface(
		onClick = onCycleLayout,
		shape = CircleShape,
		color = colors.surfaceContainerHigh,
		modifier = Modifier.size(40.dp),
	) {
		Box(contentAlignment = Alignment.Center) {
			AnimatedContent(
				targetState = layout,
				transitionSpec = {
					(scaleIn(initialScale = 0.75f) + fadeIn()) togetherWith
						(scaleOut(targetScale = 0.75f) + fadeOut())
				},
				label = "layoutIcon",
			) { mode ->
				Icon(
					painter = painterResource(
						when (mode) {
							ExtensionLayout.CHIPS -> R.drawable.ic_explore_layout_chips
							ExtensionLayout.GRID -> R.drawable.ic_explore_layout_grid
							ExtensionLayout.LIST -> R.drawable.ic_explore_layout_list
						},
					),
					contentDescription = layoutDescription,
					tint = topBarIconColor(),
					modifier = Modifier.size(19.dp),
				)
			}
		}
	}
}

@Composable
private fun ManageExtensionsButton(
	hasUpdates: Boolean,
	onManage: () -> Unit,
) {
	Box {
		ChevronLink(text = stringResource(R.string.manage), onClick = onManage)
		if (hasUpdates) {
			UpdateDot(
				Modifier
					.align(Alignment.TopEnd)
					.padding(top = 4.dp, end = 2.dp),
			)
		}
	}
}

@Composable
private fun SourcesPage(
	items: List<ListModel>,
	layout: ExtensionLayout,
	gridColumns: Int,
	maxWidth: Dp,
	selectedIds: Set<Long>,
	imageLoader: ImageLoader,
	actions: ExploreActions,
	modifier: Modifier = Modifier,
) {
	val sourceItems = remember(items) { items.filterIsInstance<MangaSourceItem>() }
	val (pinned, unpinned) = remember(sourceItems) { sourceItems.partition { it.source.isPinned } }
	val isSelecting = selectedIds.isNotEmpty()
	val pinnedSelectedIds = remember(selectedIds, pinned) {
		if (selectedIds.isEmpty() || pinned.isEmpty()) emptySet()
		else selectedIds.filterTo(HashSet()) { id -> pinned.any { it.id == id } }
	}
	val unpinnedSelectedIds = remember(selectedIds, unpinned) {
		if (selectedIds.isEmpty() || unpinned.isEmpty()) emptySet()
		else selectedIds.filterTo(HashSet()) { id -> unpinned.any { it.id == id } }
	}

	Column(modifier.fillMaxWidth()) {
		// Pinned extensions are their own section at the top of the tab, under their own heading.
		if (pinned.isNotEmpty()) {
			PinnedGroupLabel()
			SourcesGroupBlock(
				sourceItems = pinned,
				layout = layout,
				gridColumns = gridColumns,
				maxWidth = maxWidth,
				selectedIds = pinnedSelectedIds,
				isSelecting = isSelecting,
				imageLoader = imageLoader,
				actions = actions,
			)
			if (unpinned.isNotEmpty()) {
				Spacer(Modifier.height(16.dp))
			}
		}
		if (unpinned.isNotEmpty()) {
			SourcesGroupBlock(
				sourceItems = unpinned,
				layout = layout,
				gridColumns = gridColumns,
				maxWidth = maxWidth,
				selectedIds = unpinnedSelectedIds,
				isSelecting = isSelecting,
				imageLoader = imageLoader,
				actions = actions,
			)
		}
		for (item in items) {
			when (item) {
				is LoadingState -> Box(
					modifier = Modifier
						.fillMaxWidth()
						.padding(vertical = 40.dp),
					contentAlignment = Alignment.Center,
				) {
					LoadingIndicator()
				}

				is EmptyState -> EmptyStateBlock(item)
				is TipModel -> TipBlock(item, actions::onTipClose)
				else -> Unit
			}
		}
	}
}

@Composable
private fun PinnedGroupLabel() {
	Row(
		modifier = Modifier.padding(start = 8.dp, bottom = 6.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(4.dp),
	) {
		Icon(
			painter = painterResource(R.drawable.ic_pin_small),
			contentDescription = null,
			tint = MaterialTheme.colorScheme.primary,
			modifier = Modifier.size(14.dp),
		)
		Text(
			text = stringResource(R.string.pinned),
			style = MaterialTheme.typography.labelMedium,
			fontWeight = FontWeight.SemiBold,
			color = MaterialTheme.colorScheme.primary,
		)
	}
}

@Composable
private fun SourcesGroupBlock(
	sourceItems: List<MangaSourceItem>,
	layout: ExtensionLayout,
	gridColumns: Int,
	maxWidth: Dp,
	selectedIds: Set<Long>,
	isSelecting: Boolean,
	imageLoader: ImageLoader,
	actions: ExploreActions,
) {
	when (layout) {
		ExtensionLayout.CHIPS -> {
			val columns = (maxWidth / 170.dp).toInt().coerceAtLeast(2)
			SimpleGrid(sourceItems, columns, CardJoinedGap, MangaSourceItem::id) { index, item ->
				SourceChip(
					item = item,
					index = index,
					count = sourceItems.size,
					columns = columns,
					selection = selectionMask(sourceItems.size, index, columns, selectedIds) { sourceItems[it].id },
					imageLoader = imageLoader,
					actions = actions,
				)
			}
		}

		ExtensionLayout.GRID -> {
			val minColumns = gridColumns.coerceIn(3, 5)
			val cellWidth = when (minColumns) {
				3 -> 150.dp
				5 -> 84.dp
				else -> 108.dp
			}
			val columns = ceil(maxWidth / cellWidth).toInt().coerceAtLeast(minColumns)
			SimpleGrid(sourceItems, columns, CardJoinedGap, MangaSourceItem::id) { index, item ->
				SourceTile(
					item = item,
					index = index,
					count = sourceItems.size,
					columns = columns,
					selection = selectionMask(sourceItems.size, index, columns, selectedIds) { sourceItems[it].id },
					isDense = gridColumns >= 5,
					imageLoader = imageLoader,
					actions = actions,
				)
			}
		}

		ExtensionLayout.LIST -> Column(verticalArrangement = Arrangement.spacedBy(CardJoinedGap)) {
			sourceItems.forEachIndexed { index, item ->
				key(item.id) {
					SourceRow(
						item = item,
						index = index,
						count = sourceItems.size,
						selection = selectionMask(sourceItems.size, index, 1, selectedIds) { sourceItems[it].id },
						isSelecting = isSelecting,
						imageLoader = imageLoader,
						actions = actions,
					)
				}
			}
		}
	}
}

/** A non-lazy grid: the whole Explore page is one scroll, so every extension is laid out anyway. */
@Composable
private fun <T> SimpleGrid(
	items: List<T>,
	columns: Int,
	spacing: Dp,
	key: (T) -> Any,
	content: @Composable (index: Int, item: T) -> Unit,
) {
	val rows = remember(items, columns) { items.chunked(columns) }
	Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
		for ((rowIndex, row) in rows.withIndex()) {
			Row(horizontalArrangement = Arrangement.spacedBy(spacing)) {
				for ((column, item) in row.withIndex()) {
					key(key(item)) {
						Box(Modifier.weight(1f)) { content(rowIndex * columns + column, item) }
					}
				}
				repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
			}
		}
	}
}

/** Clickable + long-click (selection) + the selected outline and the little dip when it toggles. */
@Composable
private fun Modifier.sourceItem(
	item: MangaSourceItem,
	selection: Int,
	shape: Shape,
	actions: ExploreActions,
	interactionSource: MutableInteractionSource? = null,
): Modifier {
	val isSelected = selection != 0
	val scale = rememberSelectionDip(isSelected)
	val colors = MaterialTheme.colorScheme
	val baseContainer = colors.surfaceContainer
	val selectedContainer = lerp(baseContainer, colors.primary, 0.20f)
	return this
		.graphicsLayer {
			scaleX = scale.value
			scaleY = scale.value
		}
		.then(if (isSelected) Modifier.mergedSelection(selection, shape, selectedContainer, colors.primary) else Modifier)
		.clip(shape)
		.background(if (isSelected) selectedContainer else baseContainer)
		.combinedClickable(
			interactionSource = interactionSource,
			indication = LocalIndication.current,
			hapticFeedbackEnabled = false,
			onLongClick = { actions.onSourceLongClick(item) },
			onClick = { actions.onSourceClick(item) },
		)
}

@Composable
private fun SourceChip(
	item: MangaSourceItem,
	index: Int,
	count: Int,
	columns: Int,
	selection: Int,
	imageLoader: ImageLoader,
	actions: ExploreActions,
) {
	val context = LocalContext.current
	val interactionSource = remember { MutableInteractionSource() }
	val shape = joinedGridShape(index, count, columns, pressedSeam(interactionSource), selection)
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.height(56.dp)
			.sourceItem(item, selection, shape, actions, interactionSource)
			.padding(start = 8.dp, end = 12.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		SourceIcon(item, imageLoader, RoundedCornerShape(12.dp), Modifier.size(40.dp))
		Spacer(Modifier.width(10.dp))
		SourceTitle(
			title = item.source.getTitle(context),
			style = MaterialTheme.typography.titleSmall,
			modifier = Modifier.weight(1f),
		)
	}
}

@Composable
private fun SourceTile(
	item: MangaSourceItem,
	index: Int,
	count: Int,
	columns: Int,
	selection: Int,
	isDense: Boolean,
	imageLoader: ImageLoader,
	actions: ExploreActions,
) {
	val context = LocalContext.current
	val title = item.source.getTitle(context)
	val interactionSource = remember { MutableInteractionSource() }
	val shape = joinedGridShape(index, count, columns, pressedSeam(interactionSource), selection)
	val iconSize = if (isDense) 44.dp else 56.dp
	Column(
		modifier = Modifier
			.fillMaxWidth()
			.sourceItem(item, selection, shape, actions, interactionSource)
			.padding(horizontal = if (isDense) 4.dp else 8.dp, vertical = if (isDense) 8.dp else 12.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
	) {
		SourceIcon(
			item = item,
			imageLoader = imageLoader,
			shape = RoundedCornerShape(if (isDense) 12.dp else 14.dp),
			modifier = Modifier.size(iconSize),
		)
		Spacer(Modifier.height(6.dp))
		Text(
			text = title,
			style = MaterialTheme.typography.labelMedium,
			color = MaterialTheme.colorScheme.onSurface,
			textAlign = TextAlign.Center,
			minLines = 2,
			maxLines = 2,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier.padding(horizontal = 2.dp),
		)
	}
}

@Composable
private fun SourceRow(
	item: MangaSourceItem,
	index: Int,
	count: Int,
	selection: Int,
	isSelecting: Boolean,
	imageLoader: ImageLoader,
	actions: ExploreActions,
) {
	val context = LocalContext.current
	val interactionSource = remember { MutableInteractionSource() }
	val shape = joinedGridShape(index, count, 1, pressedSeam(interactionSource), selection)
	val subtitle = remember(context, item.source, item.hasUpdate) {
		val summary = item.source.getSummary(context).orEmpty()
		val warning = (item.source.mangaSource as? MihonMangaSource)?.contentWarning
		val tagRes = warning?.tagResId
		val colorRes = warning?.tagColorRes
		buildAnnotatedString {
			append(summary)
			if (tagRes != null && colorRes != null) {
				if (summary.isNotEmpty()) append(" • ")
				withStyle(SpanStyle(color = Color(ContextCompat.getColor(context, colorRes)))) {
					append(context.getString(tagRes))
				}
			}
		}
	}
	val actionsAlphaState = animateFloatAsState(
		targetValue = if (isSelecting) 0.38f else 1f,
		animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
		label = "rowActionsAlpha",
	)
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.sourceItem(item, selection, shape, actions, interactionSource)
			.padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		SourceIcon(item, imageLoader, RoundedCornerShape(12.dp), Modifier.size(42.dp))
		Column(
			modifier = Modifier
				.weight(1f)
				.padding(horizontal = 14.dp),
		) {
			SourceTitle(item.source.getTitle(context), MaterialTheme.typography.titleSmall)
			if (subtitle.isNotEmpty()) {
				Spacer(Modifier.height(1.dp))
				Text(
					text = subtitle,
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
		}
		Row(
			modifier = Modifier.graphicsLayer { alpha = actionsAlphaState.value },
			horizontalArrangement = Arrangement.spacedBy(CardJoinedGap),
		) {
			RowActionButton(
				icon = R.drawable.ic_website,
				description = R.string.open_website,
				shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp, topEnd = 6.dp, bottomEnd = 6.dp),
				onClick = { actions.onSourceWebsiteClick(item) },
			)
			RowActionButton(
				icon = R.drawable.ic_extension_settings,
				description = R.string.extension_settings,
				shape = RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp, topEnd = 20.dp, bottomEnd = 20.dp),
				onClick = { actions.onSourceSettingsClick(item) },
			)
		}
	}
}

@Composable
private fun SourceTitle(
	title: String,
	style: TextStyle,
	modifier: Modifier = Modifier,
) {
	Text(
		text = title,
		style = style,
		color = MaterialTheme.colorScheme.onSurface,
		maxLines = 1,
		overflow = TextOverflow.Ellipsis,
		modifier = modifier,
	)
}

/** The extension's icon, with the update dot when its store has a newer build. */
@Composable
private fun SourceIcon(
	item: MangaSourceItem,
	imageLoader: ImageLoader,
	shape: Shape,
	modifier: Modifier = Modifier,
) {
	Box(modifier) {
		SourceFavicon(item.source, imageLoader, Modifier.fillMaxSize(), shape)
		if (item.hasUpdate) {
			UpdateDot(Modifier.align(Alignment.TopEnd))
		}
	}
}
