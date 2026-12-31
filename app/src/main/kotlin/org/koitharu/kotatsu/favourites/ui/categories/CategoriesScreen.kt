package org.koitharu.kotatsu.favourites.ui.categories

import android.view.accessibility.AccessibilityManager
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.FavouriteCategory
import org.koitharu.kotatsu.core.ui.compose.onSecondaryClick
import org.koitharu.kotatsu.core.ui.compose.topBarIconColor
import org.koitharu.kotatsu.core.ui.list.clipBelowPinnedHeader
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.ui.list.rememberPinnedHeaderState
import org.koitharu.kotatsu.core.ui.topbar.topBarScrollConnection
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.coverCrossfade
import org.koitharu.kotatsu.core.util.ext.getQuantityStringSafe
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.favourites.domain.model.Cover
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.list.ui.compose.ExpressiveEmptyState
import org.koitharu.kotatsu.list.ui.compose.ItemFadeInSpec
import org.koitharu.kotatsu.list.ui.compose.ItemFadeOutSpec
import org.koitharu.kotatsu.list.ui.compose.ItemPlacementSpec
import org.koitharu.kotatsu.list.ui.compose.rememberSelectionDip
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState
import kotlin.math.roundToInt

@Stable
interface CategoriesActions {
	fun onCategoryClick(category: FavouriteCategory)
	fun onCategoryLongClick(category: FavouriteCategory)
	fun onEditClick(category: FavouriteCategory)
	fun onAllFavouritesClick()
	fun onShowAllFavouritesChange(isVisible: Boolean)
	fun onMangaSortClick()
	fun onCreateClick()
	fun onReorder(categories: List<ListModel>)
}

private val ButtonSize = 48.dp
private val CoverSize = DpSize(44.dp, 61.dp)
private val CoverStackSize = DpSize(62.dp, 86.dp)

@Composable
internal fun CategoriesScreen(
	items: List<ListModel>,
	selectedIds: Set<Long>,
	imageLoader: ImageLoader,
	bottomInset: Dp,
	actions: CategoriesActions,
) {
	if (LoadingState in items) {
		Box(Modifier.fillMaxSize().padding(bottom = bottomInset), contentAlignment = Alignment.Center) {
			LoadingIndicator()
		}
		return
	}
	val context = LocalContext.current
	val haptic = rememberHapticEffect()
	val scope = rememberCoroutineScope()
	val listState = rememberLazyListState()
	val isSelecting = selectedIds.isNotEmpty()
	val categories = remember(items) { items.filterIsInstance<CategoryListModel>() }
	// Everything above the categories stays where it is
	val fixed = remember(items) { items.filterNot { it is CategoryListModel } }
	val reorder = remember(listState) { CategoryReorderState(listState, scope, haptic) }
	val ordered = remember(categories, reorder.order) { categories.inOrder(reorder.order) }
	LaunchedEffect(items) { reorder.onItemsChanged(ordered) }
	val bottomClearance by rememberUpdatedState(with(LocalDensity.current) { bottomInset.toPx() })
	LaunchedEffect(reorder.heldId) {
		while (reorder.heldId != null) {
			withFrameMillis { }
			reorder.scrollAtEdges(bottomClearance)
		}
	}
	val pinnedHeader = rememberPinnedHeaderState(
		listState = listState,
		sections = emptyList(),
		firstCard = fixed.indexOfFirst { it is AllCategoriesListModel }.coerceAtLeast(0),
	)

	Box(Modifier.fillMaxSize()) {
		LazyColumn(
			state = listState,
			contentPadding = PaddingValues(bottom = bottomInset + 88.dp),
			modifier = Modifier
				.fillMaxSize()
				.clipBelowPinnedHeader(
					pinnedHeader,
					dimensionResource(R.dimen.tile_corner),
					ListMarginStart,
					ListMarginEnd,
				)
				.nestedScroll(topBarScrollConnection()),
		) {
			fixed.forEach { item ->
				item(key = item::class.java.name, contentType = item::class) {
					val modifier = Modifier.animateItem(ItemFadeInSpec, ItemPlacementSpec, ItemFadeOutSpec)
					when (item) {
						is CategoriesSortListModel -> MangaSortRow(
							order = item.order,
							isEnabled = !isSelecting,
							onClick = actions::onMangaSortClick,
							modifier = modifier,
						)

						is AllCategoriesListModel -> AllFavouritesCard(
							item = item,
							isEnabled = !isSelecting,
							imageLoader = imageLoader,
							actions = actions,
							modifier = modifier,
						)

						is EmptyState -> Box(modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
							ExpressiveEmptyState(state = item, onActionClick = {})
						}
					}
				}
			}
			itemsIndexed(
				items = ordered,
				key = { _, item -> item.category.id },
				contentType = { _, _ -> CategoryListModel::class },
			) { index, item ->
				val id = item.category.id
				val isLifted = reorder.liftedId == id
				CategoryCard(
					item = item,
					isSelected = id in selectedIds,
					isSelecting = isSelecting,
					isHeld = reorder.heldId == id,
					dragOffset = { if (isLifted) reorder.liftedOffset() else 0f },
					imageLoader = imageLoader,
					actions = actions,
					modifier = Modifier
						.animateItem(ItemFadeInSpec, if (isLifted) null else ItemPlacementSpec, ItemFadeOutSpec)
						.zIndex(if (isLifted) 1f else 0f),
					handle = if (ordered.size > 1) {
						{
							ReorderHandle(
								position = index + 1,
								count = ordered.size,
								onStart = { reorder.start(id, ordered) },
								onMove = { reorder.moveBy(id, it) },
								onEnd = { reorder.end(id, categories)?.let(actions::onReorder) },
								onMoveTo = { actions.onReorder(reorder.moveTo(id, it - 1, ordered)) },
							)
						}
					} else {
						null
					},
				)
			}
		}
		ComposeFastScroller(
			listState = listState,
			sectionTitleAt = { ordered.getOrNull(it - fixed.size)?.category?.title },
			pinnedHeader = pinnedHeader,
		)
		// Out of the way of the buttons at the end of the cards while scrolling down, except with TalkBack
		val isFabShown by remember(listState, context) {
			val accessibility = context.getSystemService(AccessibilityManager::class.java)
			derivedStateOf {
				!listState.lastScrolledForward || !listState.canScrollBackward ||
					accessibility?.isTouchExplorationEnabled == true
			}
		}
		val motion = MaterialTheme.motionScheme
		AnimatedVisibility(
			visible = isFabShown && !isSelecting,
			enter = scaleIn(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
			exit = scaleOut(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
			modifier = Modifier
				.align(Alignment.BottomEnd)
				.padding(end = 16.dp, bottom = bottomInset + 16.dp),
		) {
			FloatingActionButton(onClick = actions::onCreateClick) {
				Icon(painterResource(R.drawable.ic_add), stringResource(R.string.add_new_category))
			}
		}
	}
}

/** What the sort applies to is spelled out here: beside the page title it would read as the order of the categories. */
@Composable
private fun MangaSortRow(
	order: ListSortOrder,
	isEnabled: Boolean,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	Row(
		modifier = modifier
			.fillMaxWidth()
			.padding(start = ListMarginStart, end = ListMarginEnd, bottom = 3.dp)
			.graphicsLayer(alpha = enabledAlpha(isEnabled))
			.clip(RoundedCornerShape(dimensionResource(R.dimen.tile_corner)))
			.clickable(enabled = isEnabled, role = Role.Button, onClick = onClick)
			.heightIn(min = 48.dp)
			.padding(horizontal = 12.dp, vertical = 4.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Text(
			text = stringResource(R.string.default_category_sort),
			style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
			fontWeight = FontWeight.SemiBold,
			color = colors.onSurfaceVariant,
			maxLines = 2,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier.weight(1f).padding(end = 12.dp),
		)
		Icon(
			painter = painterResource(R.drawable.ic_sort),
			contentDescription = null,
			tint = colors.primary,
			modifier = Modifier.padding(end = 8.dp).size(20.dp),
		)
		Text(
			text = stringResource(order.titleResId),
			style = MaterialTheme.typography.labelLarge,
			color = colors.primary,
			textAlign = TextAlign.End,
			maxLines = 2,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier.widthIn(max = 140.dp),
		)
	}
}

@Composable
private fun AllFavouritesCard(
	item: AllCategoriesListModel,
	isEnabled: Boolean,
	imageLoader: ImageLoader,
	actions: CategoriesActions,
	modifier: Modifier = Modifier,
) {
	CardContent(
		title = stringResource(R.string.all_favourites),
		mangaCount = item.mangaCount,
		covers = item.covers,
		imageLoader = imageLoader,
		modifier = modifier
			.padding(start = ListMarginStart, end = ListMarginEnd, top = 3.dp, bottom = 3.dp)
			.clip(RoundedCornerShape(dimensionResource(R.dimen.tile_corner)))
			.background(MaterialTheme.colorScheme.surfaceContainer)
			.clickable(enabled = isEnabled, onClick = actions::onAllFavouritesClick)
			// Can't be selected
			.graphicsLayer(alpha = enabledAlpha(isEnabled)),
	) {
		CardButtons(isShown = isEnabled) {
			CardButton(
				icon = if (item.isVisible) R.drawable.ic_eye else R.drawable.ic_eye_off,
				label = if (item.isVisible) R.string.hide else R.string.show,
				onClick = { actions.onShowAllFavouritesChange(!item.isVisible) },
			)
		}
	}
}

@Composable
private fun CategoryCard(
	item: CategoryListModel,
	isSelected: Boolean,
	isSelecting: Boolean,
	isHeld: Boolean,
	dragOffset: () -> Float,
	imageLoader: ImageLoader,
	actions: CategoriesActions,
	modifier: Modifier = Modifier,
	handle: (@Composable () -> Unit)? = null,
) {
	val colors = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	val category = item.category
	val cardShape = RoundedCornerShape(dimensionResource(R.dimen.tile_corner))
	val selectDip = rememberSelectionDip(isSelected, depth = 0.97f)
	val lift = animateFloatAsState(if (isHeld) 1f else 0f, motion.fastSpatialSpec(), label = "categoryLift")
	val fill by animateColorAsState(
		targetValue = if (isSelected) lerp(colors.surfaceContainer, colors.primary, 0.20f) else colors.surfaceContainer,
		animationSpec = motion.fastEffectsSpec(),
		label = "categoryFill",
	)
	CardContent(
		title = category.title,
		mangaCount = item.mangaCount,
		covers = item.covers,
		imageLoader = imageLoader,
		modifier = modifier
			.padding(start = ListMarginStart, end = ListMarginEnd, top = 3.dp, bottom = 3.dp)
			.graphicsLayer {
				val scale = selectDip.value * (1f + 0.02f * lift.value)
				scaleX = scale
				scaleY = scale
				translationY = dragOffset()
				shadowElevation = 8.dp.toPx() * lift.value.coerceAtLeast(0f)
				shape = cardShape
				clip = true
			}
			.background(fill)
			.then(if (isSelected) Modifier.border(2.dp, colors.primary, cardShape) else Modifier)
			.semantics { if (isSelecting) selected = isSelected }
			.onSecondaryClick(category.id) { actions.onCategoryLongClick(category) }
			.combinedClickable(
				hapticFeedbackEnabled = false,
				onClick = { actions.onCategoryClick(category) },
				onLongClick = { actions.onCategoryLongClick(category) },
			),
		status = {
			if (category.isTrackingEnabled) {
				StatusIcon(R.drawable.ic_notification, R.string.check_for_new_chapters)
			}
			if (category.isNewChaptersDownloadEnabled) {
				StatusIcon(R.drawable.ic_download, R.string.download_new_chapters)
			}
			if (!category.isVisibleInLibrary) {
				StatusIcon(R.drawable.ic_eye_off, R.string.hide_from_main_screen)
			}
		},
	) {
		CardButtons(isShown = !isSelecting) {
			CardButton(R.drawable.ic_edit, R.string.edit) { actions.onEditClick(category) }
		}
		if (handle != null) {
			CardButtons(isShown = !isSelecting, content = handle)
		}
	}
}

@Composable
private fun CardContent(
	title: String,
	mangaCount: Int,
	covers: List<Cover>,
	imageLoader: ImageLoader,
	modifier: Modifier = Modifier,
	status: @Composable () -> Unit = {},
	buttons: @Composable () -> Unit,
) {
	val colors = MaterialTheme.colorScheme
	Row(
		modifier = modifier
			.fillMaxWidth()
			// The scrollbar takes touches up to 30dp from the edge, the handle's icon has to stay clear of it
			.padding(start = 16.dp, top = 8.dp, end = 12.dp, bottom = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		CategoryCovers(covers, imageLoader)
		Column(Modifier.weight(1f).padding(start = 16.dp, end = 4.dp)) {
			Text(
				text = title,
				style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, lineHeight = 21.sp),
				fontWeight = FontWeight.SemiBold,
				color = colors.onSurface,
				maxLines = 2,
				overflow = TextOverflow.Ellipsis,
			)
			Row(
				modifier = Modifier.padding(top = 4.dp),
				horizontalArrangement = Arrangement.spacedBy(6.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Text(
					text = if (mangaCount == 0) {
						stringResource(R.string.empty)
					} else {
						LocalResources.current.getQuantityStringSafe(R.plurals.items, mangaCount, mangaCount)
					},
					style = MaterialTheme.typography.bodySmall,
					color = colors.onSurfaceVariant,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier.weight(1f, fill = false),
				)
				status()
			}
		}
		buttons()
	}
}

/** Up to three covers, the first one in front. Missing ones stay blank, so the names line up. */
@Composable
private fun CategoryCovers(covers: List<Cover>, imageLoader: ImageLoader) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val (widthPx, heightPx) = with(LocalDensity.current) { CoverSize.width.roundToPx() to CoverSize.height.roundToPx() }
	Box(Modifier.size(CoverStackSize)) {
		for (index in 2 downTo 0) {
			val cover = covers.getOrNull(index)
			AsyncImage(
				model = remember(cover, widthPx, heightPx) {
					ImageRequest.Builder(context)
						.data(cover?.url)
						.size(widthPx, heightPx)
						.mangaSourceExtra(cover?.mangaSource)
						.coverCrossfade(context)
						.build()
				},
				imageLoader = imageLoader,
				contentDescription = null,
				contentScale = ContentScale.Crop,
				modifier = Modifier
					.offset(x = 9.dp * index, y = 12.5.dp * (2 - index))
					.size(CoverSize)
					.clip(RoundedCornerShape(8.dp))
					.drawWithContent {
						drawContent()
						drawRect(colors.surfaceContainer, alpha = 0.3f * index)
					}
					.background(colors.surfaceContainerHighest),
			)
		}
	}
}

@Composable
private fun StatusIcon(@DrawableRes icon: Int, @StringRes label: Int) {
	Icon(
		painter = painterResource(icon),
		contentDescription = stringResource(label),
		tint = MaterialTheme.colorScheme.onSurfaceVariant,
		modifier = Modifier.size(16.dp),
	)
}

/** Fades out while selecting but keeps its place, so names don't wrap differently. */
@Composable
private fun CardButtons(isShown: Boolean, content: @Composable () -> Unit) {
	val motion = MaterialTheme.motionScheme
	Box(Modifier.size(ButtonSize)) {
		AnimatedVisibility(
			visible = isShown,
			enter = fadeIn(motion.fastEffectsSpec()),
			exit = fadeOut(motion.fastEffectsSpec()),
		) {
			content()
		}
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CardButton(@DrawableRes icon: Int, @StringRes label: Int, onClick: () -> Unit) {
	val text = stringResource(label)
	TooltipBox(
		positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
		tooltip = { PlainTooltip { Text(text) } },
		state = rememberTooltipState(),
	) {
		IconButton(onClick = onClick, modifier = Modifier.size(ButtonSize)) {
			Icon(painterResource(icon), contentDescription = text, tint = topBarIconColor())
		}
	}
}

/** With TalkBack it is a slider that sets the category's place. */
@Composable
private fun ReorderHandle(
	position: Int,
	count: Int,
	onStart: () -> Unit,
	onMove: (Float) -> Unit,
	onEnd: () -> Unit,
	onMoveTo: (Int) -> Unit,
) {
	val currentOnStart by rememberUpdatedState(onStart)
	val currentOnMove by rememberUpdatedState(onMove)
	val currentOnEnd by rememberUpdatedState(onEnd)
	val label = stringResource(R.string.reorder)
	Box(
		modifier = Modifier
			.size(ButtonSize)
			.pointerHoverIcon(PointerIcon(android.view.PointerIcon.TYPE_GRAB))
			.semantics(mergeDescendants = true) {
				contentDescription = label
				progressBarRangeInfo = ProgressBarRangeInfo(position.toFloat(), 1f..count.toFloat(), count - 2)
				setProgress { value ->
					val target = value.roundToInt().coerceIn(1, count)
					if (target != position) onMoveTo(target)
					target != position
				}
			}
			.pointerInput(Unit) {
				awaitEachGesture {
					// Taken right away: holding the handle must not select the card
					val down = awaitFirstDown()
					down.consume()
					currentOnStart()
					try {
						drag(down.id) { change ->
							currentOnMove(change.positionChange().y)
							change.consume()
						}
					} finally {
						currentOnEnd()
					}
				}
			},
		contentAlignment = Alignment.Center,
	) {
		Icon(
			painter = painterResource(R.drawable.ic_reorder_handle),
			contentDescription = null,
			tint = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
}

/** Moves one category at a time and shows the new order until the saved list brings it in. */
@Stable
private class CategoryReorderState(
	private val listState: LazyListState,
	private val scope: CoroutineScope,
	private val haptic: (HapticEffect) -> Unit,
) {

	/** Ids in the order shown, null for the saved one. */
	var order by mutableStateOf<List<Long>?>(null)
		private set

	/** The card under the finger. */
	var heldId by mutableStateOf<Long?>(null)
		private set

	/** [heldId], and after that the same card until it has settled in its place. */
	var liftedId by mutableStateOf<Long?>(null)
		private set
	private var liftedTop by mutableFloatStateOf(0f)
	private var settleJob: Job? = null

	/** How far the lifted card is from its place in the list. */
	fun liftedOffset(): Float = itemOf(liftedId)?.let { liftedTop - it.offset } ?: 0f

	fun onItemsChanged(shown: List<CategoryListModel>) {
		order = if (heldId == null) null else shown.map { it.category.id }
	}

	fun start(id: Long, shown: List<CategoryListModel>) {
		if (heldId != null) return
		val item = itemOf(id) ?: return
		settleJob?.cancel()
		if (liftedId != id) liftedTop = item.offset.toFloat()
		order = shown.map { it.category.id }
		liftedId = id
		heldId = id
		haptic(HapticEffect.GESTURE_START)
	}

	fun moveBy(id: Long, dy: Float) {
		if (heldId != id) return
		liftedTop += dy
		swapIfNeeded()
	}

	/** Returns the categories in their new order, or null if nothing moved. */
	fun end(id: Long, saved: List<CategoryListModel>): List<CategoryListModel>? {
		if (heldId != id) return null
		heldId = null
		haptic(HapticEffect.GESTURE_END)
		settleJob = scope.launch {
			animate(liftedOffset(), 0f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { value, _ ->
				itemOf(id)?.let { liftedTop = it.offset + value }
			}
			liftedId = null
		}
		return saved.inOrder(order).takeIf { it != saved }.also { if (it == null) order = null }
	}

	fun moveTo(id: Long, index: Int, shown: List<CategoryListModel>): List<CategoryListModel> {
		order = shown.mapTo(ArrayList()) { it.category.id }.apply {
			remove(id)
			add(index, id)
		}
		return shown.inOrder(order)
	}

	suspend fun scrollAtEdges(bottomClearance: Float) {
		val item = itemOf(heldId) ?: return
		val overBottom = liftedTop + item.size - (listState.layoutInfo.viewportEndOffset - bottomClearance)
		val distance = when {
			liftedTop < 0f -> liftedTop
			overBottom > 0f -> overBottom
			else -> return
		}
		val maxStep = item.size / 8f
		if (listState.scrollBy(distance.coerceIn(-maxStep, maxStep)) != 0f) swapIfNeeded()
	}

	private fun swapIfNeeded() {
		val ids = order ?: return
		val item = itemOf(heldId) ?: return
		val from = ids.indexOf(heldId)
		val firstIndex = listState.layoutInfo.totalItemsCount - ids.size
		// The last swap isn't laid out yet
		if (item.index != firstIndex + from) return
		val others = listState.layoutInfo.visibleItemsInfo.filter { it.index >= firstIndex }
		val target = others.lastOrNull { it.index > item.index && liftedTop + item.size > it.offset + it.size / 2f }
			?: others.firstOrNull { it.index < item.index && liftedTop < it.offset + it.size / 2f }
			?: return
		order = ids.toMutableList().apply { add(target.index - firstIndex, removeAt(from)) }
		if (minOf(item.index, target.index) <= listState.firstVisibleItemIndex) {
			// The list would follow its first card to the new place
			listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
		}
		haptic(HapticEffect.LIGHT_TICK)
	}

	private fun itemOf(id: Long?) = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }
}

/** Categories missing from [ids] are new and go first, where they would be added. */
private fun List<CategoryListModel>.inOrder(ids: List<Long>?): List<CategoryListModel> =
	if (ids == null) this else sortedBy { ids.indexOf(it.category.id) }

/** For graphicsLayer, not alpha(): that one drops out at 100% and takes the card's background with it. */
@Composable
private fun enabledAlpha(isEnabled: Boolean): Float = animateFloatAsState(
	targetValue = if (isEnabled) 1f else 0.5f,
	animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
	label = "enabledAlpha",
).value
