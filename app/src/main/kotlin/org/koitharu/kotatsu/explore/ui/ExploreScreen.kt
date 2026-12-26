package org.koitharu.kotatsu.explore.ui

import android.graphics.Rect as AndroidRect
import androidx.annotation.AttrRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.material3.carousel.CarouselDefaults
import androidx.compose.material3.carousel.CarouselItemScope
import androidx.compose.material3.carousel.CarouselState
import androidx.compose.material3.carousel.HorizontalMultiBrowseCarousel
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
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
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp as lerpValue
import androidx.core.content.ContextCompat
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.CaptchaHandler.Companion.suppressCaptchaErrors
import org.koitharu.kotatsu.core.model.getSummary
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.model.isExternalSource
import org.koitharu.kotatsu.core.model.isNovelSource
import org.koitharu.kotatsu.core.parser.favicon.faviconUri
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.compose.RowActionButton
import org.koitharu.kotatsu.core.ui.compose.rememberCoordinatorBarScrollConnection
import org.koitharu.kotatsu.core.ui.compose.topBarIconColor
import org.koitharu.kotatsu.core.ui.image.FaviconDrawable
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.list.ScrollSections
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.scrollSection
import org.koitharu.kotatsu.core.ui.util.RoundedTopShape
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.core.util.ext.coverCrossfade
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.core.util.ext.stableMangaCoverKey
import org.koitharu.kotatsu.explore.data.ExtensionLayout
import org.koitharu.kotatsu.explore.ui.model.ExploreSources
import org.koitharu.kotatsu.explore.ui.model.MangaSourceItem
import org.koitharu.kotatsu.list.ui.compose.ExpressiveTipCard
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.list.ui.model.MangaCompactListModel
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.list.ui.model.TipModel
import org.koitharu.kotatsu.main.ui.nav.DrawablePainter
import org.koitharu.kotatsu.mihon.model.MihonMangaSource
import org.koitharu.kotatsu.parsers.model.Manga
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sin
import androidx.appcompat.R as appcompatR

/** Height of the suggestions carousel, shared with the details page's related titles. */
val SUGGESTIONS_CAROUSEL_HEIGHT = 234.dp

interface ExploreActions {
	fun onLocalClick()
	fun onBookmarksClick()
	fun onDownloadsClick()
	fun onSuggestionsMoreClick()
	fun onMangaClick(manga: Manga)
	fun onMangaLongClick(manga: Manga, anchorBounds: AndroidRect)
	fun onManageClick()
	fun onCycleLayoutClick()
	fun onKindLongClick()
	fun onSourceClick(item: MangaSourceItem)
	fun onSourceLongClick(item: MangaSourceItem)
	fun onSourceWebsiteClick(item: MangaSourceItem)
	fun onSourceSettingsClick(item: MangaSourceItem)
	fun onTipClose(tip: TipModel)
}

/**
 * Explore: expressive quick-access cards, the looping suggestions poster carousel, and installed
 * extensions split into spotlighted pinned sources + full catalog with an inline layout switcher
 * and live pager-synced Manga / Novels pill switcher.
 */
@Composable
fun ExploreScreen(
	host: MovingContainerComposeHost,
	scrollState: ScrollState,
	suggestions: List<MangaCompactListModel>?,
	sources: ExploreSources,
	layout: ExtensionLayout,
	gridColumns: Int,
	isNovelFirst: Boolean,
	isSingleKind: Boolean,
	hasExtensionUpdates: Boolean,
	selectedIds: Set<Long>,
	startInset: Dp,
	endInset: Dp,
	bottomInset: Dp,
	imageLoader: ImageLoader,
	actions: ExploreActions,
	onContentHeightChanged: (Int) -> Unit = {},
) {
	val config = LocalConfiguration.current
	val density = LocalDensity.current
	val barScrollConnection = rememberCoordinatorBarScrollConnection(host)
	val listSpacingNormal = dimensionResource(R.dimen.list_spacing_normal)
	val startPad = startInset + listSpacingNormal
	val endPad = endInset + ListMarginEnd
	val topPad = listSpacingNormal
	val topPadPx = with(density) { topPad.roundToPx() }
	val bottomPad = bottomInset + listSpacingNormal

	var containerWidthPx by remember { mutableIntStateOf(0) }
	val containerWidthDp = if (containerWidthPx > 0) {
		with(density) { containerWidthPx.toDp() }
	} else {
		(config.screenWidthDp.dp - startPad - endPad).coerceAtLeast(280.dp)
	}
	val isWide = containerWidthDp >= 520.dp
	val sections = remember { ScrollSections() }

	Box(
		modifier = Modifier
			.fillMaxSize()
			.nestedScroll(barScrollConnection),
	) {
		Column(
			modifier = Modifier
				.fillMaxSize()
				.clip(RoundedTopShape(radius = OuterCorner, startInset = startPad, endInset = endPad))
				.verticalScroll(scrollState)
				.then(sections.content)
				.padding(start = startPad, end = endPad, top = topPad, bottom = bottomPad),
		) {
			Column(
				modifier = Modifier
					.fillMaxWidth()
					.onSizeChanged {
						containerWidthPx = it.width
						onContentHeightChanged(topPadPx + it.height)
					},
			) {
				QuickButtons(isWide = isWide, actions = actions)
				if (suggestions != null) {
					Spacer(Modifier.scrollSection(stringResource(R.string.suggestions), sections).height(14.dp))
					SuggestionsHeader(
						title = stringResource(R.string.suggestions),
						action = stringResource(R.string.more),
						onAction = actions::onSuggestionsMoreClick,
					)
					Spacer(Modifier.height(6.dp))
					MangaCarousel(
						items = suggestions,
						containerWidthDp = containerWidthDp,
						imageLoader = imageLoader,
						onItemClick = actions::onMangaClick,
						onItemLongClick = actions::onMangaLongClick,
						horizontalPadding = 0.dp,
					)
				}
				Spacer(Modifier.scrollSection(stringResource(R.string.extensions), sections).height(16.dp))
				ExtensionsSection(
					sources = sources,
					layout = layout,
					gridColumns = gridColumns,
					containerWidthDp = containerWidthDp,
					isWide = isWide,
					isNovelFirst = isNovelFirst,
					isSingleKind = isSingleKind,
					hasExtensionUpdates = hasExtensionUpdates,
					selectedIds = selectedIds,
					imageLoader = imageLoader,
					actions = actions,
				)
			}
		}
		ComposeFastScroller(
			scrollState = scrollState,
			sectionTitleAt = sections::titleAt,
			topContentPadding = topPad,
			bottomContentPadding = bottomPad,
			endInset = endInset,
		)
	}
}

/** A theme colour the shared Compose colour scheme doesn't carry over from the app theme. */
@Composable
private fun themeColor(@AttrRes attr: Int): Color {
	val context = LocalContext.current
	val uiMode = LocalConfiguration.current.uiMode
	return remember(context, uiMode, attr) { Color(context.getThemeColor(attr)) }
}

/** The app theme's badge colour, matching update dots across the app. */
@Composable
private fun UpdateDot(modifier: Modifier = Modifier) {
	Badge(modifier = modifier, containerColor = themeColor(appcompatR.attr.colorError))
}

// region Quick buttons

private val OuterCorner = 24.dp
private val InnerCorner = 4.dp
private val QuickInnerCorner = 6.dp
private val JoinedGap = 2.dp

/**
 * Local storage, bookmarks and downloads: three joined expressive cards, each with its own
 * theme-harmonized tonal badge that morphs into a circle when pressed. Like an M3 Expressive button
 * group, the pressed card widens and pushes its neighbours aside. Wide screens place the label beside the icon.
 */
@Composable
private fun QuickButtons(isWide: Boolean, actions: ExploreActions) {
	val colors = MaterialTheme.colorScheme
	Row(
		modifier = Modifier.fillMaxWidth(),
		horizontalArrangement = Arrangement.spacedBy(JoinedGap),
	) {
		QuickButton(
			title = R.string.local_storage,
			icon = R.drawable.ic_storage,
			shape = MaterialShapes.Cookie9Sided,
			badgeContainer = colors.primaryContainer,
			badgeContent = colors.onPrimaryContainer,
			startCorner = OuterCorner,
			endCorner = QuickInnerCorner,
			onClick = actions::onLocalClick,
			isWide = isWide,
		)
		QuickButton(
			title = R.string.bookmarks,
			icon = R.drawable.ic_bookmark,
			shape = MaterialShapes.Clover4Leaf,
			badgeContainer = colors.secondaryContainer,
			badgeContent = colors.onSecondaryContainer,
			startCorner = QuickInnerCorner,
			endCorner = QuickInnerCorner,
			onClick = actions::onBookmarksClick,
			isWide = isWide,
		)
		QuickButton(
			title = R.string.downloads,
			icon = R.drawable.ic_download,
			shape = MaterialShapes.Pentagon,
			// Tertiary is a deliberately different hue, so blend the other two to stay in the same family.
			badgeContainer = lerp(colors.primaryContainer, colors.secondaryContainer, 0.5f),
			badgeContent = lerp(colors.onPrimaryContainer, colors.onSecondaryContainer, 0.5f),
			startCorner = QuickInnerCorner,
			endCorner = OuterCorner,
			onClick = actions::onDownloadsClick,
			isWide = isWide,
		)
	}
}

@Composable
private fun RowScope.QuickButton(
	@StringRes title: Int,
	@DrawableRes icon: Int,
	shape: RoundedPolygon,
	badgeContainer: Color,
	badgeContent: Color,
	startCorner: Dp,
	endCorner: Dp,
	onClick: () -> Unit,
	isWide: Boolean,
) {
	val interactionSource = remember { MutableInteractionSource() }
	val isPressed by interactionSource.collectIsPressedAsState()
	val motion = MaterialTheme.motionScheme
	val inner by animateDpAsState(
		targetValue = if (isPressed) 18.dp else QuickInnerCorner,
		animationSpec = motion.fastSpatialSpec(),
		label = "quickCorner",
	)
	// The M3 button group's 15% expansion; the others give up the space.
	val weight by animateFloatAsState(
		targetValue = if (isPressed) 1.15f else 1f,
		animationSpec = motion.fastSpatialSpec(),
		label = "quickWeight",
	)
	val start = if (startCorner == QuickInnerCorner) inner else startCorner
	val end = if (endCorner == QuickInnerCorner) inner else endCorner
	val morph = remember(shape) { Morph(shape, MaterialShapes.Circle) }
	val progress = remember { Animatable(0f) }
	LaunchedEffect(isPressed) {
		progress.animateTo(if (isPressed) 1f else 0f, motion.fastSpatialSpec())
	}
	Surface(
		onClick = onClick,
		modifier = Modifier.weight(weight),
		shape = RoundedCornerShape(topStart = start, bottomStart = start, topEnd = end, bottomEnd = end),
		color = MaterialTheme.colorScheme.surfaceContainer,
		interactionSource = interactionSource,
	) {
		val path = remember { Path() }
		val matrix = remember { Matrix() }
		val iconShape = @Composable {
			Box(
				modifier = Modifier
					.size(if (isWide) 46.dp else 52.dp)
					.drawBehind {
						path.rewind()
						morph.toPath(progress.value, path)
						matrix.reset()
						matrix.scale(size.width, size.height)
						path.transform(matrix)
						rotate(progress.value * 90f) { drawPath(path, badgeContainer) }
					},
				contentAlignment = Alignment.Center,
			) {
				Icon(
					painter = painterResource(icon),
					contentDescription = null,
					tint = badgeContent,
					modifier = Modifier.size(if (isWide) 24.dp else 25.dp),
				)
			}
		}
		if (isWide) {
			Row(
				modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
				horizontalArrangement = Arrangement.Center,
				verticalAlignment = Alignment.CenterVertically,
			) {
				iconShape()
				Spacer(Modifier.width(12.dp))
				Text(
					text = stringResource(title),
					style = MaterialTheme.typography.titleSmall,
					fontWeight = FontWeight.SemiBold,
					color = MaterialTheme.colorScheme.onSurface,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
		} else {
			Column(
				modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 12.dp, bottom = 11.dp),
				horizontalAlignment = Alignment.CenterHorizontally,
			) {
				iconShape()
				Spacer(Modifier.height(8.dp))
				Text(
					text = stringResource(title),
					style = MaterialTheme.typography.labelMedium,
					fontWeight = FontWeight.SemiBold,
					color = MaterialTheme.colorScheme.onSurface,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
		}
	}
}

// endregion

// region Suggestions

@Composable
private fun SuggestionsHeader(title: String, action: String, onAction: () -> Unit) {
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
		Row(
			modifier = Modifier
				.height(36.dp)
				.clip(CircleShape)
				.clickable(onClick = onAction)
				.padding(start = 10.dp, end = 4.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(2.dp),
		) {
			Text(
				text = action,
				style = MaterialTheme.typography.labelMedium,
				fontWeight = FontWeight.SemiBold,
				color = MaterialTheme.colorScheme.primary,
			)
			Icon(
				painter = painterResource(R.drawable.ic_chevron_right),
				contentDescription = null,
				tint = MaterialTheme.colorScheme.primary,
				modifier = Modifier.size(16.dp),
			)
		}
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
				.pointerInput(entry.id) {
					awaitPointerEventScope {
						while (true) {
							val event = awaitPointerEvent()
							val onLongClick = currentOnItemLongClick ?: continue
							if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
								event.changes.forEach { it.consume() }
								onLongClick(currentEntry.toMangaWithOverride(), anchorBounds())
							}
						}
					}
				}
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

// endregion

// region Extensions

@Composable
private fun ExtensionsSection(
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
					val stretch = sin(f * PI).toFloat() * stretchMaxPx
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
	val colors = MaterialTheme.colorScheme
	Box {
		Row(
			modifier = Modifier
				.height(36.dp)
				.clip(CircleShape)
				.clickable(onClick = onManage)
				.padding(start = 10.dp, end = 4.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(2.dp),
		) {
			Text(
				text = stringResource(R.string.manage),
				style = MaterialTheme.typography.labelMedium,
				fontWeight = FontWeight.SemiBold,
				color = colors.primary,
				maxLines = 1,
				softWrap = false,
			)
			Icon(
				painter = painterResource(R.drawable.ic_chevron_right),
				contentDescription = null,
				tint = colors.primary,
				modifier = Modifier.size(16.dp),
			)
		}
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
			SimpleGrid(sourceItems, columns, JoinedGap, MangaSourceItem::id) { index, item ->
				SourceChip(
					item = item,
					index = index,
					count = sourceItems.size,
					columns = columns,
					selection = selectionMask(sourceItems, index, columns, selectedIds),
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
			SimpleGrid(sourceItems, columns, JoinedGap, MangaSourceItem::id) { index, item ->
				SourceTile(
					item = item,
					index = index,
					count = sourceItems.size,
					columns = columns,
					selection = selectionMask(sourceItems, index, columns, selectedIds),
					isDense = gridColumns >= 5,
					imageLoader = imageLoader,
					actions = actions,
				)
			}
		}

		ExtensionLayout.LIST -> Column(verticalArrangement = Arrangement.spacedBy(JoinedGap)) {
			sourceItems.forEachIndexed { index, item ->
				key(item.id) {
					SourceRow(
						item = item,
						index = index,
						count = sourceItems.size,
						selection = selectionMask(sourceItems, index, 1, selectedIds),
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
	val scale = remember { Animatable(1f) }
	val isFirst = remember { booleanArrayOf(true) }
	LaunchedEffect(isSelected) {
		if (isFirst[0]) {
			isFirst[0] = false
			return@LaunchedEffect
		}
		scale.animateTo(0.94f, spring(stiffness = Spring.StiffnessHigh))
		scale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow))
	}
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

/**
 * Selected items that touch share one outline. Each item draws the part of it over itself and over the
 * gaps after and below it, so a group is drawn once and still follows each item's own dip.
 */
private fun Modifier.mergedSelection(selection: Int, shape: Shape, fill: Color, stroke: Color) = drawWithCache {
	val gap = JoinedGap.roundToPx().toFloat()
	val strokeWidth = 2.dp.toPx()
	val isRtl = layoutDirection == LayoutDirection.Rtl
	fun isSelected(dx: Int, dy: Int) = selection.isSelectedAt(if (isRtl) -dx else dx, dy)
	// Neighbours are taken to be this item's size; only their edges next to it matter here.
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

/** A joined item's inner (seam) corner: it rounds off a little while pressed. */
@Composable
private fun pressedSeam(interactionSource: MutableInteractionSource): Dp {
	val isPressed by interactionSource.collectIsPressedAsState()
	return animateDpAsState(
		if (isPressed) 14.dp else InnerCorner,
		MaterialTheme.motionScheme.fastSpatialSpec(),
		label = "corner",
	).value
}

/**
 * One joined group across the grid: a corner is round only where it is on the group's outer edge,
 * and square where the selection merges into a selected neighbour.
 */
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
		isOuter -> OuterCorner
		else -> inner
	}
	return RoundedCornerShape(
		topStart = corner(!hasAbove && !hasLeft, above || before),
		topEnd = corner(!hasAbove && !hasRight, above || after),
		bottomEnd = corner(!hasBelow && !hasRight, below || after),
		bottomStart = corner(!hasBelow && !hasLeft, below || before),
	)
}

/**
 * Which cells of the 3x3 block around [index] are selected, in grid order (column -1 is the start side).
 * 0 when the item itself is not selected.
 */
private fun selectionMask(items: List<MangaSourceItem>, index: Int, columns: Int, selectedIds: Set<Long>): Int {
	if (items[index].id !in selectedIds) return 0
	val row = index / columns
	val column = index % columns
	var mask = 0
	for (dy in -1..1) {
		for (dx in -1..1) {
			val c = column + dx
			val i = (row + dy) * columns + c
			if (c in 0 until columns && i in items.indices && items[i].id in selectedIds) {
				mask = mask or selectionBit(dx, dy)
			}
		}
	}
	return mask
}

private fun selectionBit(dx: Int, dy: Int) = 1 shl ((dy + 1) * 3 + dx + 1)

private fun Int.isSelectedAt(dx: Int, dy: Int) = (this and selectionBit(dx, dy)) != 0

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
			horizontalArrangement = Arrangement.spacedBy(JoinedGap),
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
	val context = LocalContext.current
	val uiMode = LocalConfiguration.current.uiMode
	val source = item.source
	val title = source.getTitle(context)
	val fallback = remember(context, uiMode, title) {
		DrawablePainter(FaviconDrawable(context, R.style.FaviconDrawable_Small, title))
	}
	val request = remember(context, source) {
		ImageRequest.Builder(context)
			.data(source.faviconUri())
			.mangaSourceExtra(source)
			.suppressCaptchaErrors()
			.build()
	}
	val isExternal = source.mangaSource.isExternalSource()
	Box(modifier) {
		AsyncImage(
			model = request,
			imageLoader = imageLoader,
			contentDescription = null,
			error = fallback,
			fallback = fallback,
			contentScale = if (isExternal) ContentScale.Crop else ContentScale.Fit,
			modifier = Modifier
				.fillMaxSize()
				// Novel plugin icons are drawn edge to edge, unlike extension icons with their own border
				.graphicsLayer {
					if (source.mangaSource.isNovelSource) {
						scaleX = 0.8f
						scaleY = 0.8f
					}
				}
				.clip(shape)
				.then(
					if (isExternal) {
						Modifier
					} else {
						Modifier
							.background(MaterialTheme.colorScheme.surfaceContainerHighest)
							.border(1.dp, MaterialTheme.colorScheme.outline, shape)
					},
				),
		)
		if (item.hasUpdate) {
			UpdateDot(Modifier.align(Alignment.TopEnd))
		}
	}
}

@Composable
private fun EmptyStateBlock(state: EmptyState) {
	Column(
		modifier = Modifier
			.fillMaxWidth()
			.padding(horizontal = 32.dp, vertical = 24.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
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
			color = MaterialTheme.colorScheme.onSurface,
			textAlign = TextAlign.Center,
		)
		if (state.textSecondary != 0) {
			Spacer(Modifier.height(16.dp))
			Text(
				text = stringResource(state.textSecondary),
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				textAlign = TextAlign.Center,
			)
		}
	}
}

@Composable
private fun TipBlock(tip: TipModel, onClose: (TipModel) -> Unit) {
	ExpressiveTipCard(
		tip = tip,
		onDismiss = { onClose(tip) },
		modifier = Modifier.padding(top = 12.dp),
	)
}

// endregion
