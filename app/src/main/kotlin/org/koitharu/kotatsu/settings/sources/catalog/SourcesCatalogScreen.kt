package org.koitharu.kotatsu.settings.sources.catalog

import android.view.Menu
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.CaptchaHandler.Companion.suppressCaptchaErrors
import org.koitharu.kotatsu.core.model.ContentWarning
import org.koitharu.kotatsu.core.model.toChipModel
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.ui.list.PinnedHeader
import org.koitharu.kotatsu.core.ui.list.PinnedSection
import org.koitharu.kotatsu.core.ui.list.clipBelowPinnedHeader
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.ui.list.rememberPinnedHeaderState
import org.koitharu.kotatsu.core.ui.menu.MenuPopup
import org.koitharu.kotatsu.core.ui.widgets.ChipsView.ChipModel
import org.koitharu.kotatsu.core.util.LocaleComparator
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import org.koitharu.kotatsu.core.util.ext.toLocale
import org.koitharu.kotatsu.extensions.runtime.getExternalExtensionLanguageLabel
import org.koitharu.kotatsu.favourites.ui.container.FavouriteTabModel
import org.koitharu.kotatsu.favourites.ui.container.FavouritesCategoryTabStrip
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.ui.compose.ExpressiveQuickFilterRow
import org.koitharu.kotatsu.list.ui.model.ListHeader
import org.koitharu.kotatsu.list.ui.model.LoadingState

@Composable
internal fun SourcesCatalogScreen(
	viewModel: SourcesCatalogViewModel,
	imageLoader: ImageLoader,
	router: AppRouter,
	bottomInset: Dp,
	onScrollToTop: () -> Unit,
) {
	val pages by viewModel.pages.collectAsStateWithLifecycle()
	val pagesContent by viewModel.pagesContent.collectAsStateWithLifecycle()
	val pager = rememberPagerState { pages.size }
	val scrollToTop = remember { MutableSharedFlow<String>(extraBufferCapacity = 1) }
	val added = stringResource(R.string.added)
	val tabs = remember(pages, added) {
		pages.mapIndexed { index, page ->
			FavouriteTabModel(index.toLong(), (page as? ExtensionCatalogPage.Store)?.title ?: added)
		}
	}
	// Store order can change while the manager is in the background.
	LaunchedEffect(pages) {
		val target = pages.catalogPageIndex(viewModel.currentPageId.value)
		if (pager.currentPage != target) pager.scrollToPage(target)
		snapshotFlow { pager.currentPage }.collect { index ->
			pages.getOrNull(index)?.let { viewModel.selectPage(it.id) }
		}
	}
	Column(Modifier.fillMaxSize()) {
		CatalogFilters(viewModel, imageLoader, pager.currentPage == 0)
		FavouritesCategoryTabStrip(
			tabs = tabs,
			pagerState = pager,
			dividerBefore = pages.storeTabDividerIndex(),
			onTabSelected = { index, reselected -> if (reselected) scrollToTop.tryEmit(pages[index].id) },
			tabLeading = { index ->
				val iconUrl = (pages.getOrNull(index) as? ExtensionCatalogPage.Store)?.iconUrl
				if (iconUrl != null) StoreTabIcon(iconUrl, imageLoader)
			},
		)
		HorizontalPager(
			state = pager,
			key = { pages[it].id },
			beyondViewportPageCount = 1,
			modifier = Modifier.weight(1f),
		) { index ->
			val pageId = pages[index].id
			CatalogPage(pageId, pagesContent[pageId], viewModel, imageLoader, router, bottomInset, scrollToTop, onScrollToTop)
		}
	}
}

@Composable
private fun StoreTabIcon(iconUrl: String, imageLoader: ImageLoader) {
	val context = LocalContext.current
	var failed by remember(iconUrl) { mutableStateOf(false) }
	if (failed) return
	val request = remember(context, iconUrl) {
		ImageRequest.Builder(context).data(iconUrl).suppressCaptchaErrors().build()
	}
	AsyncImage(
		model = request,
		imageLoader = imageLoader,
		contentDescription = null,
		onError = { failed = true },
		contentScale = ContentScale.Crop,
		modifier = Modifier.size(18.dp).clip(RoundedCornerShape(4.dp)),
	)
}

@Composable
private fun CatalogFilters(viewModel: SourcesCatalogViewModel, imageLoader: ImageLoader, installed: Boolean) {
	val filter by viewModel.appliedFilter.collectAsStateWithLifecycle()
	val locales by viewModel.locales.collectAsStateWithLifecycle()
	val rating by viewModel.contentFilter.collectAsStateWithLifecycle()
	val anchor = LocalView.current
	val all = stringResource(R.string.all_languages)
	val chips = remember(filter, locales, rating, installed, all) {
		buildList {
			if (locales.size > 1 || filter.locale != null) {
				add(ChipModel(
					title = filter.locale?.let(::getExternalExtensionLanguageLabel) ?: all,
					icon = R.drawable.ic_language,
					isDropdown = true,
				))
			}
			add(ChipModel(
				titleResId = rating.filterTitleResId,
				icon = R.drawable.ic_nsfw,
				isChecked = rating != ContentWarning.NSFW,
				isCheckedIconVisible = false,
				data = R.drawable.ic_nsfw,
			))
			add(
				ListFilterOption.ContentKind(filter.contentKind)
					.toChipModel(installed && filter.contentKind != null)
					.copy(isCheckedIconVisible = false, isEnabled = installed),
			)
		}
	}
	ExpressiveQuickFilterRow(
		chips = chips,
		imageLoader = imageLoader,
		startPadding = 16.dp,
		onFilterOptionClick = { viewModel.cycleContentKind() },
		onOtherChipClick = { chip, bounds ->
			if (chip.isDropdown) {
				val sorted = locales.sortedWith(compareBy(nullsFirst(LocaleComparator())) { it?.toLocale() })
				MenuPopup(anchor, bounds, preferBelow = true).apply {
					sorted.forEachIndexed { index, language ->
						menu.add(Menu.NONE, Menu.NONE, index, language?.let(::getExternalExtensionLanguageLabel) ?: all)
					}
					setOnMenuItemClickListener {
						viewModel.setLocale(sorted[it.order])
						true
					}
					show()
				}
			} else {
				viewModel.cycleContentFilter()
			}
		},
	)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CatalogPage(
	pageId: String,
	page: SourcesCatalogViewModel.CatalogPageContent?,
	viewModel: SourcesCatalogViewModel,
	imageLoader: ImageLoader,
	router: AppRouter,
	bottomInset: Dp,
	scrollToTop: MutableSharedFlow<String>,
	onScrollToTop: () -> Unit,
) {
	val refreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
	val pull = rememberPullToRefreshState()
	PullToRefreshBox(
		isRefreshing = refreshing,
		onRefresh = viewModel::refresh,
		state = pull,
		indicator = {
			PullToRefreshDefaults.LoadingIndicator(
				state = pull, isRefreshing = refreshing, modifier = Modifier.align(Alignment.TopCenter),
			)
		},
		modifier = Modifier.fillMaxSize(),
	) {
		if (page == null || page.items.firstOrNull() is LoadingState) {
			LoadingIndicator(Modifier.align(Alignment.Center))
			return@PullToRefreshBox
		}
		// The whole list stays ready behind the search results: building all its rows again in one frame
		// froze the page on the way back.
		var whole by remember { mutableStateOf<SourcesCatalogViewModel.CatalogPageContent?>(null) }
		var found by remember { mutableStateOf<SourcesCatalogViewModel.CatalogPageContent?>(null) }
		val isSearch = page.query != null
		if (isSearch) found = page else whole = page
		val search = animateFloatAsState(if (isSearch) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec())
		val isFoundVisible by remember { derivedStateOf { search.value > 0f } }
		whole?.let {
			CatalogList(it, !isSearch, { 1f - search.value }, viewModel, imageLoader, router, bottomInset, scrollToTop, onScrollToTop)
		}
		found?.takeIf { isSearch || isFoundVisible }?.let {
			CatalogList(it, isSearch, { search.value }, viewModel, imageLoader, router, bottomInset, scrollToTop, onScrollToTop)
		}
	}
}

/** Fades, and at zero isn't there for touches and screen readers either, but keeps its content. */
private fun Modifier.shownAt(alpha: () -> Float) = layout { measurable, constraints ->
	val placeable = measurable.measure(constraints)
	layout(placeable.width, placeable.height) {
		val value = alpha().coerceIn(0f, 1f)
		if (value > 0f) placeable.placeWithLayer(0, 0) { this.alpha = value }
	}
}

@Composable
private fun CatalogList(
	content: SourcesCatalogViewModel.CatalogPageContent,
	isActive: Boolean,
	alpha: () -> Float,
	viewModel: SourcesCatalogViewModel,
	imageLoader: ImageLoader,
	router: AppRouter,
	bottomInset: Dp,
	scrollToTop: MutableSharedFlow<String>,
	onScrollToTop: () -> Unit,
) {
	val pageId = content.pageId
	val context = LocalContext.current
	Box(Modifier.fillMaxSize().shownAt(alpha)) {
		val rows = content.items
		val state = key(content.query, content.filter, content.rating) { rememberLazyListState() }
		if (isActive) LaunchedEffect(state, pageId) {
			var scrollJob: Job? = null
			scrollToTop.filter { it == pageId }.collect {
				scrollJob?.cancel()
				scrollJob = launch {
					// Cancel any active fling first so it neither aborts smoothScrollToTop nor fights appBar expansion.
					state.stopScroll()
					onScrollToTop()
					state.smoothScrollToTop(animated = context.isAnimationsEnabled)
				}
			}
		}
		val showTop by remember(state) { derivedStateOf { state.firstVisibleItemIndex >= 6 } }
		val sections = remember(rows) {
			rows.mapIndexedNotNull { index, row ->
				if (row is ListHeader) PinnedSection(index, topGap = if (index == 0) 0.dp else SectionTopGap) else null
			}
		}
		val pinnedHeader = rememberPinnedHeaderState(state, sections)
		Box(Modifier.fillMaxSize().nestedScroll(rememberNestedScrollInteropConnection())) {
			LazyColumn(
				state = state,
				contentPadding = PaddingValues(bottom = bottomInset + 64.dp),
				modifier = Modifier
					.fillMaxSize()
					.clipBelowPinnedHeader(pinnedHeader, radius = 24.dp, ListMarginStart, ListMarginEnd),
			) {
				itemsIndexed(rows, key = { index, _ -> content.keys[index] }, contentType = { _, row -> row::class }) { index, row ->
					val itemAnim = Modifier.animateItem(CatalogFadeInSpec, CatalogPlacementSpec, CatalogFadeOutSpec)
					when (row) {
						is SourceCatalogItem.Extension -> ExtensionRow(
							item = row,
							hasAbove = rows.getOrNull(index - 1) is SourceCatalogItem.Extension,
							hasBelow = rows.getOrNull(index + 1) is SourceCatalogItem.Extension,
							imageLoader = imageLoader,
							viewModel = viewModel,
							router = router,
							modifier = itemAnim,
						)
						is ListHeader -> CatalogSectionHeader(
							header = row,
							onAction = viewModel::updateAllExtensions,
							modifier = itemAnim.padding(top = if (index == 0) 0.dp else SectionTopGap),
						)
						is SourceCatalogItem.Hint -> CatalogHint(row, modifier = itemAnim)
					}
				}
			}
			PinnedHeader(pinnedHeader) { index ->
				(rows.getOrNull(index) as? ListHeader)?.let {
					CatalogSectionHeader(header = it, onAction = viewModel::updateAllExtensions)
				}
			}
		}
		ComposeFastScroller(
			listState = state,
			totalItemsCount = rows.size,
			sectionTitleAt = { index ->
				// A section's header stands for the first extension below it.
				listOfNotNull(rows.getOrNull(index), rows.getOrNull(index + 1))
					.firstNotNullOfOrNull { it as? SourceCatalogItem.Extension }?.title?.take(1)?.uppercase()
			},
			pinnedHeader = pinnedHeader,
		)
		val motion = MaterialTheme.motionScheme
		AnimatedVisibility(
			visible = showTop,
			modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomInset + 12.dp),
			enter = slideInVertically(motion.fastSpatialSpec()) { it / 3 } + fadeIn(motion.fastEffectsSpec()),
			exit = slideOutVertically(motion.fastSpatialSpec()) { -it / 3 } + fadeOut(motion.fastEffectsSpec()),
		) {
			SmallFloatingActionButton(
				onClick = { scrollToTop.tryEmit(pageId) },
				modifier = Modifier.size(48.dp),
				shape = CircleShape,
			) {
				Icon(painterResource(R.drawable.ic_arrow_up), stringResource(R.string.back_to_top))
			}
		}
	}
}

private val SectionTopGap = 8.dp

@Composable
private fun CatalogSectionHeader(
	header: ListHeader,
	onAction: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val title = header.getText(LocalContext.current).toString()
	val actionTextRes = header.buttonTextRes
	Row(
		modifier = modifier
			.fillMaxWidth()
			.padding(start = ListMarginStart + 8.dp, end = ListMarginEnd, top = 8.dp, bottom = 4.dp)
			.heightIn(min = 32.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Text(
			text = title,
			style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
			fontWeight = FontWeight.SemiBold,
			color = MaterialTheme.colorScheme.onSurface,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier.weight(1f).semantics { heading() },
		)
		if (actionTextRes != 0) {
			Spacer(Modifier.width(8.dp))
			Box(
				modifier = Modifier
					.height(32.dp)
					.clip(CircleShape)
					.clickable(onClick = onAction)
					.padding(horizontal = 8.dp),
				contentAlignment = Alignment.Center,
			) {
				Text(
					text = stringResource(actionTextRes),
					style = MaterialTheme.typography.labelMedium,
					fontWeight = FontWeight.SemiBold,
					color = MaterialTheme.colorScheme.primary,
					maxLines = 1,
					softWrap = false,
				)
			}
		}
	}
}

@Composable
private fun CatalogHint(hint: SourceCatalogItem.Hint, modifier: Modifier = Modifier) {
	Row(
		modifier = modifier
			.fillMaxWidth()
			.padding(start = ListMarginStart, end = ListMarginEnd, top = 12.dp)
			.clip(RoundedCornerShape(24.dp))
			.background(MaterialTheme.colorScheme.surfaceContainer)
			.padding(horizontal = 16.dp, vertical = 14.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Image(painterResource(hint.icon), null, Modifier.size(56.dp))
		Column(Modifier.padding(start = 14.dp)) {
			Text(stringResource(hint.title), style = MaterialTheme.typography.titleSmall)
			Spacer(Modifier.height(2.dp))
			Text(
				text = stringResource(hint.text),
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
	}
}

private const val SCROLL_TO_TOP_DURATION_MS = 600

private val CatalogPlacementSpec = spring<IntOffset>(
	dampingRatio = Spring.DampingRatioNoBouncy,
	stiffness = 620f,
	visibilityThreshold = IntOffset.VisibilityThreshold,
)
private val CatalogFadeInSpec = spring<Float>(stiffness = Spring.StiffnessMedium)
private val CatalogFadeOutSpec = tween<Float>(durationMillis = 120)

private suspend fun LazyListState.smoothScrollToTop(animated: Boolean) {
	if (!animated) {
		scrollToItem(0)
		return
	}
	val visible = layoutInfo.visibleItemsInfo
	if (visible.isEmpty()) {
		scrollToItem(0)
		return
	}
	val itemHeight = visible.sumOf { it.size }.toFloat() / visible.size
	if (itemHeight <= 0f) {
		scrollToItem(0)
		return
	}
	val startOffset = firstVisibleItemIndex * itemHeight + firstVisibleItemScrollOffset
	if (startOffset <= 0f) return
	val animation = TargetBasedAnimation(
		animationSpec = tween(durationMillis = SCROLL_TO_TOP_DURATION_MS, easing = FastOutSlowInEasing),
		typeConverter = Float.VectorConverter,
		initialValue = startOffset,
		targetValue = 0f,
	)
	coroutineScope {
		val job = coroutineContext[Job]
		val dragWatch = launch {
			interactionSource.interactions.first { it is DragInteraction.Start }
			job?.cancel()
		}
		try {
			val startNanos = withFrameNanos { it }
			var previous = startOffset
			while (true) {
				val playTimeNanos = withFrameNanos { it } - startNanos
				if (isScrollInProgress) return@coroutineScope
				val remaining = animation.getValueFromNanos(playTimeNanos).coerceAtLeast(0f)
				val delta = previous - remaining
				previous = remaining
				if (delta > 0f) {
					if (delta <= itemHeight) {
						scrollBy(-delta)
					} else {
						val currentPx = firstVisibleItemIndex * itemHeight + firstVisibleItemScrollOffset
						val nextPx = (currentPx - delta).coerceAtLeast(0f)
						val nextIndex = (nextPx / itemHeight).toInt()
						val nextOffset = (nextPx - nextIndex * itemHeight).roundToInt()
						scrollToItem(nextIndex, nextOffset)
					}
				}
				if (firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0) break
				if (animation.isFinishedFromNanos(playTimeNanos)) break
			}
			if (firstVisibleItemIndex > 0 || firstVisibleItemScrollOffset > 0) {
				animateScrollToItem(0)
			}
		} finally {
			dragWatch.cancel()
		}
	}
}
