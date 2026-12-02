package org.koitharu.kotatsu.favourites.ui.container

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.stableMangaCoverKey
import org.koitharu.kotatsu.favourites.ui.list.FavouritesListFragment.Companion.NO_ID
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import kotlin.math.roundToInt

private const val MAX_PREVIEW_COVERS = 3

/**
 * Live window geometry of the category tab strip, computed on demand from the tab strip View's
 * current window location and horizontal scroll offset so AppBarLayout `offsetTopAndBottom` shifts
 * and edge auto-scrolling are always reflected immediately.
 */
data class TabStripLiveGeometry(
	val stripWindowBounds: Rect,
	val tabWindowBounds: Map<Long, Rect>,
	val extraAbovePx: Float = 24f,
	val extraBelowPx: Float = 36f,
)

/**
 * Coordinates dragging one or more favourites from the grid/list onto a category tab in the activity
 * AppBarLayout. Window coordinates bridge the two separate Compose trees cleanly without coupling.
 */
@Stable
class FavouritesDragController {

	var isDragging by mutableStateOf(false)
		private set

	var sourceCategoryId by mutableLongStateOf(NO_ID)
		private set

	var draggedManga by mutableStateOf<Set<Manga>>(emptySet())
		private set

	var leadModel by mutableStateOf<MangaListModel?>(null)
		private set

	/** Up to 3 real covers to fan in the drag ghost (lead first); overflow beyond 3 renders as a silhouette. */
	var previewCovers by mutableStateOf<List<Manga>>(emptyList())
		private set

	var pointerWindowPos by mutableStateOf(Offset.Zero)
		private set

	var hoveredTab by mutableStateOf<FavouriteTabModel?>(null)
		private set

	private var currentTabs: List<FavouriteTabModel> = emptyList()
	private var geometryProvider: (() -> TabStripLiveGeometry?)? = null

	fun updateTabs(tabs: List<FavouriteTabModel>) {
		currentTabs = tabs
	}

	fun setGeometryProvider(provider: (() -> TabStripLiveGeometry?)?) {
		geometryProvider = provider
	}

	fun liveTabStripBounds(): Rect? = geometryProvider?.invoke()?.stripWindowBounds

	fun liveHoveredTabBounds(): Rect? {
		val hoveredId = hoveredTab?.id ?: return null
		return geometryProvider?.invoke()?.tabWindowBounds?.get(hoveredId)
	}

	fun hasValidDropTargets(fromCategoryId: Long): Boolean =
		currentTabs.any { it.id != NO_ID && it.id != fromCategoryId }

	fun isValidTarget(categoryId: Long): Boolean =
		isDragging && categoryId != NO_ID && categoryId != sourceCategoryId

	fun startDrag(
		fromCategoryId: Long,
		lead: MangaListModel,
		selectedManga: Set<Manga>,
		windowPosition: Offset,
	): Boolean {
		if (selectedManga.isEmpty() || !hasValidDropTargets(fromCategoryId)) {
			return false
		}
		val previews = ArrayList<Manga>(MAX_PREVIEW_COVERS)
		previews.add(lead.manga)
		for (manga in selectedManga) {
			if (manga.id != lead.manga.id) {
				previews.add(manga)
				if (previews.size == MAX_PREVIEW_COVERS) break
			}
		}
		sourceCategoryId = fromCategoryId
		leadModel = lead
		draggedManga = selectedManga
		previewCovers = previews
		pointerWindowPos = windowPosition
		isDragging = true
		hoveredTab = findTargetTab(windowPosition)
		return true
	}

	/** Updates finger position; returns the newly entered target tab if the hovered tab changed. */
	fun updateDrag(windowPosition: Offset): FavouriteTabModel? {
		if (!isDragging) return null
		pointerWindowPos = windowPosition
		return refreshHover()
	}

	/** Re-evaluates hovered tab at the current pointer position (used after tab strip auto-scroll). */
	fun refreshHover(): FavouriteTabModel? {
		if (!isDragging) return null
		val next = findTargetTab(pointerWindowPos)
		val previous = hoveredTab
		hoveredTab = next
		return if (next != null && next.id != previous?.id) next else null
	}

	/** Ends drag and returns `(sourceCategoryId, targetTab, draggedManga)` if dropped on a valid target. */
	fun finishDrag(): DragDropResult? {
		if (!isDragging) return null
		val target = findTargetTab(pointerWindowPos)
		val source = sourceCategoryId
		val manga = draggedManga
		cancelDrag()
		return if (target != null && target.id != NO_ID && target.id != source && manga.isNotEmpty()) {
			DragDropResult(sourceCategoryId = source, targetTab = target, manga = manga)
		} else {
			null
		}
	}

	fun cancelDrag() {
		isDragging = false
		hoveredTab = null
		draggedManga = emptySet()
		previewCovers = emptyList()
		leadModel = null
	}

	private fun findTargetTab(windowPos: Offset): FavouriteTabModel? {
		val geometry = geometryProvider?.invoke() ?: return null
		val strip = geometry.stripWindowBounds
		if (windowPos.y < strip.top - geometry.extraAbovePx || windowPos.y > strip.bottom + geometry.extraBelowPx) {
			return null
		}
		if (windowPos.x < strip.left || windowPos.x > strip.right) {
			return null
		}
		for (tab in currentTabs) {
			if (tab.id == NO_ID || tab.id == sourceCategoryId) continue
			val rect = geometry.tabWindowBounds[tab.id] ?: continue
			val visibleLeft = maxOf(rect.left, strip.left)
			val visibleRight = minOf(rect.right, strip.right)
			if (visibleRight - visibleLeft > 1f && windowPos.x in visibleLeft..visibleRight) {
				return tab
			}
		}
		return null
	}
}

data class DragDropResult(
	val sourceCategoryId: Long,
	val targetTab: FavouriteTabModel,
	val manga: Set<Manga>,
)

/**
 * Touch-passthrough overlay mounted on the activity's `window.decorView` so the floating drag
 * ghost draws smoothly above the scrolling grid, AppBarLayout, and ActionMode bar.
 */
@SuppressLint("ViewConstructor")
class FavouritesDragOverlayHost(
	context: Context,
	private val controller: FavouritesDragController,
	private val imageLoader: ImageLoader,
) : FrameLayout(context) {

	private val composeView = ComposeView(context).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
	}

	init {
		isClickable = false
		isFocusable = false
		clipChildren = false
		clipToPadding = false
		addView(composeView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
		composeView.setContent {
			DropSauceTheme {
				FavouritesDragGhostOverlay(
					controller = controller,
					imageLoader = imageLoader,
				)
			}
		}
	}

	// Never intercept or consume any pointer events so the ongoing drag gesture in the fragment stays alive.
	override fun dispatchTouchEvent(ev: MotionEvent?): Boolean = false

	fun attachTo(root: ViewGroup) {
		if (parent === root) return
		(parent as? ViewGroup)?.removeView(this)
		root.addView(this, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
	}

	fun detach() {
		(parent as? ViewGroup)?.removeView(this)
	}

	fun dispose() {
		detach()
		composeView.disposeComposition()
	}
}

@Composable
private fun FavouritesDragGhostOverlay(
	controller: FavouritesDragController,
	imageLoader: ImageLoader,
) {
	if (!controller.isDragging) return
	val previews = controller.previewCovers
	if (previews.isEmpty()) return
	val count = controller.draggedManga.size
	val hasOverflowSilhouette = count > MAX_PREVIEW_COVERS
	val hoveredTab = controller.hoveredTab

	val density = LocalDensity.current
	val windowSize = LocalWindowInfo.current.containerSize
	val isShortLandscape = windowSize.width > windowSize.height && with(density) { windowSize.height.toDp() } < 480.dp
	val cardWidth = if (isShortLandscape) 52.dp else 64.dp
	val cardHeight = if (isShortLandscape) 72.dp else 88.dp
	val cardHeightPx = with(density) { cardHeight.toPx() }
	val edgeMarginPx = with(density) { 12.dp.toPx() }
	val pillGapPx = with(density) { 8.dp.toPx() }
	val wPx = with(density) { cardWidth.roundToPx() }
	val hPx = with(density) { cardHeight.roundToPx() }
	val originHolder = remember { arrayOf(Offset.Zero) }
	var overlayWidthPx by remember { mutableIntStateOf(0) }
	var overlayHeightPx by remember { mutableIntStateOf(0) }

	val hoverScale by animateFloatAsState(
		targetValue = if (hoveredTab != null) 0.88f else 1f,
		animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
		label = "dragGhostScale",
	)
	val hoverTilt by animateFloatAsState(
		targetValue = if (hoveredTab != null) 0f else -2f,
		animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
		label = "dragGhostTilt",
	)
	val fanSpread by animateFloatAsState(
		targetValue = if (hoveredTab != null) 0.58f else 1f,
		animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
		label = "dragFanSpread",
	)
	val colors = MaterialTheme.colorScheme
	val context = LocalContext.current
	val stepX = if (isShortLandscape) 4.5.dp else 5.5.dp
	val stepY = if (isShortLandscape) 2.5.dp else 3.5.dp

	Box(
		modifier = Modifier
			.fillMaxSize()
			.onSizeChanged {
				overlayWidthPx = it.width
				overlayHeightPx = it.height
			}
			.onGloballyPositioned { coords ->
				originHolder[0] = coords.positionInWindow()
			},
	) {
		// Position the floating cover stack in the placement phase using physical coordinates (`place`) so
		// dragging never recomposes AsyncImage, never mirrors in RTL, and stays clamped in view.
		Box(
			modifier = Modifier
				.layout { measurable, constraints ->
					val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
					layout(placeable.width, placeable.height) {
						val localPos = controller.pointerWindowPos - originHolder[0]
						val maxX = (overlayWidthPx - placeable.width - edgeMarginPx).coerceAtLeast(edgeMarginPx)
						val maxY = (overlayHeightPx - placeable.height - edgeMarginPx).coerceAtLeast(edgeMarginPx)
						val x = (localPos.x - placeable.width / 2f).coerceIn(edgeMarginPx, maxX).roundToInt()
						val y = (localPos.y - cardHeightPx * 0.72f).coerceIn(edgeMarginPx, maxY).roundToInt()
						placeable.place(x, y)
					}
				}
				.graphicsLayer {
					scaleX = hoverScale
					scaleY = hoverScale
					rotationZ = hoverTilt
				},
		) {
			// Silhouette card behind the 3 real covers when 4+ titles are selected.
			if (hasOverflowSilhouette) {
				val depth = MAX_PREVIEW_COVERS
				Surface(
					shape = RoundedCornerShape(12.dp),
					color = colors.surfaceContainerHighest.copy(alpha = 0.88f),
					shadowElevation = 3.dp,
					modifier = Modifier
						.size(cardWidth, cardHeight)
						.graphicsLayer {
							translationX = (stepX * depth).toPx() * fanSpread
							translationY = (stepY * depth).toPx() * fanSpread
							rotationZ = (depth * 3.5f) * fanSpread
						},
				) {}
			}

			// Up to 3 real covers fanned back-to-front so the dragged title sits on top.
			for (stackIndex in previews.lastIndex downTo 0) {
				val manga = previews[stackIndex]
				val isFront = stackIndex == 0
				val coverUrl = if (isFront) controller.leadModel?.coverUrl ?: manga.coverUrl else manga.coverUrl
				Surface(
					shape = RoundedCornerShape(12.dp),
					color = colors.surfaceContainerHigh,
					border = if (isFront && hoveredTab != null) BorderStroke(2.dp, colors.primary) else null,
					shadowElevation = when (stackIndex) {
						0 -> 10.dp
						1 -> 7.dp
						else -> 5.dp
					},
					modifier = Modifier
						.size(cardWidth, cardHeight)
						.graphicsLayer {
							if (!isFront) {
								translationX = (stepX * stackIndex).toPx() * fanSpread
								translationY = (stepY * stackIndex).toPx() * fanSpread
								rotationZ = (stackIndex * 3.5f) * fanSpread
							}
						},
				) {
					AsyncImage(
						model = remember(manga.id, coverUrl, wPx, hPx) {
							ImageRequest.Builder(context)
								.data(coverUrl)
								.size(wPx, hPx)
								.mangaSourceExtra(manga.source)
								.stableMangaCoverKey(manga, coverUrl)
								.build()
						},
						imageLoader = imageLoader,
						contentDescription = null,
						contentScale = ContentScale.Crop,
						modifier = Modifier
							.fillMaxSize()
							.clip(RoundedCornerShape(12.dp)),
					)
				}
			}

			if (count > 1) {
				Box(
					modifier = Modifier
						.align(Alignment.TopEnd)
						.offset(x = 6.dp, y = (-6).dp)
						.background(colors.primary, CircleShape)
						.padding(horizontal = 7.dp, vertical = 2.dp),
					contentAlignment = Alignment.Center,
				) {
					Text(
						text = count.toString(),
						style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
						fontWeight = FontWeight.Bold,
						color = colors.onPrimary,
						maxLines = 1,
					)
				}
			}
		}

		// Dock the target confirmation pill right below the hovered tab so the user's thumb never hides it.
		Box(
			modifier = Modifier.layout { measurable, constraints ->
				val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
				layout(placeable.width, placeable.height) {
					val origin = originHolder[0]
					val strip = controller.liveTabStripBounds()
					val tabRect = controller.liveHoveredTabBounds()
					val anchorX = when {
						tabRect != null -> tabRect.center.x - origin.x
						else -> controller.pointerWindowPos.x - origin.x
					}
					val anchorY = when {
						strip != null -> strip.bottom - origin.y + pillGapPx
						else -> controller.pointerWindowPos.y - origin.y + cardHeightPx * 0.4f
					}
					val maxX = (overlayWidthPx - placeable.width - edgeMarginPx).coerceAtLeast(edgeMarginPx)
					val maxY = (overlayHeightPx - placeable.height - edgeMarginPx).coerceAtLeast(edgeMarginPx)
					val x = (anchorX - placeable.width / 2f).coerceIn(edgeMarginPx, maxX).roundToInt()
					val y = anchorY.coerceIn(edgeMarginPx, maxY).roundToInt()
					placeable.place(x, y)
				}
			},
		) {
			AnimatedVisibility(
				visible = hoveredTab?.title != null,
				enter = scaleIn(initialScale = 0.88f) + fadeIn(),
				exit = scaleOut(targetScale = 0.88f) + fadeOut(),
			) {
				val targetTitle = hoveredTab?.title.orEmpty()
				val label = stringResource(
					if (controller.sourceCategoryId == NO_ID) {
						R.string.add_to_category
					} else {
						R.string.move_to_category
					},
					targetTitle,
				)
				Surface(
					shape = CircleShape,
					color = colors.primaryContainer,
					shadowElevation = 4.dp,
					modifier = Modifier.widthIn(max = 260.dp),
				) {
					Row(
						modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.spacedBy(6.dp),
					) {
						Icon(
							painter = painterResource(
								if (controller.sourceCategoryId == NO_ID) R.drawable.ic_add else R.drawable.ic_move_horizontal,
							),
							contentDescription = null,
							tint = colors.onPrimaryContainer,
							modifier = Modifier.size(16.dp),
						)
						Text(
							text = label,
							style = MaterialTheme.typography.labelMedium,
							fontWeight = FontWeight.SemiBold,
							color = colors.onPrimaryContainer,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
						)
					}
				}
			}
		}
	}
}
