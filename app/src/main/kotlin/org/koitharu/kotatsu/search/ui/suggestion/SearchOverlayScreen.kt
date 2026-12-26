package org.koitharu.kotatsu.search.ui.suggestion

import android.content.Context
import android.graphics.Rect as AndroidRect
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp as lerpDp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp as lerpFloat
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.getSummary
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.parser.MangaLinkResolver
import org.koitharu.kotatsu.core.ui.compose.RowActionButton
import org.koitharu.kotatsu.core.ui.compose.topBarIconColor
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.coverCrossfade
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.core.util.ext.stableMangaCoverKey
import org.koitharu.kotatsu.core.prefs.NavItem
import org.koitharu.kotatsu.list.ui.compose.MangaCardJoinedGap
import org.koitharu.kotatsu.list.ui.compose.MangaCompactCard
import org.koitharu.kotatsu.list.ui.compose.MangaDetailedCard
import org.koitharu.kotatsu.list.ui.compose.MangaItemActions
import org.koitharu.kotatsu.list.ui.compose.rememberFilterChipHeightPx
import org.koitharu.kotatsu.list.ui.model.MangaCompactListModel
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.search.domain.SearchKind
import org.koitharu.kotatsu.search.ui.IncognitoTextInput
import org.koitharu.kotatsu.search.ui.ActiveSearchBarHeight
import org.koitharu.kotatsu.search.ui.SearchGroupGap
import org.koitharu.kotatsu.search.ui.SearchSectionHeader
import org.koitharu.kotatsu.search.ui.SourceFavicon
import org.koitharu.kotatsu.search.ui.joinedListRowShape
import kotlin.math.max
import kotlin.math.roundToInt

private val SearchOverlayMaxWidth = 840.dp
private val SuggestionCoverWidth = 104.dp
private val SuggestionCoverAspectRatio = 13f / 18f
private val JoinedListRowMinHeight = 56.dp

// Emphasized curves for in-overlay state transitions (empty <-> typing, trailing icons).
private val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
private val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)

// Exact filter-chip motion constants matching ExpressiveQuickFilterRow on the 4 home screens.
private val GenreChipSpacing = 8.dp
private val GenreUnselectedCorner = 12.dp
private val GenrePressedCorner = 8.dp
private val GenreMinChipWidth = 48.dp
private val GenreLeadingSlot = 24.dp
private val GenreClickExpandWidth = 10.dp
private val GenreExpandSpring = spring<Float>(
	dampingRatio = 0.84f,
	stiffness = 520f,
	visibilityThreshold = 0.002f,
)
private val GenreQuickPeakSpring = spring<Float>(
	dampingRatio = Spring.DampingRatioNoBouncy,
	stiffness = 620f,
	visibilityThreshold = 0.04f,
)
private val GenreSettleSpring = spring<Float>(
	dampingRatio = 0.76f,
	stiffness = 420f,
	visibilityThreshold = 0.002f,
)
private fun <T> genreMorphSpring() = spring<T>(dampingRatio = 0.80f, stiffness = 480f)
private val GenreChipColorSpec = spring<Color>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 700f)

@Stable
interface SearchOverlayActions {
	fun onQueryChanged(query: String)
	fun onSubmitQuery(query: String, kind: SearchKind)
	fun onOpenLink(url: String)
	fun onRemoveQuery(query: String)
	fun onClearHistoryClick()
	fun onMangaClick(manga: Manga)
	fun onToggleTag(tag: String)
	fun onRemoveTagClick(tag: String)
	fun onAddTagClick()
	fun onClearTags()
	fun onSearchSelectedTags()
	fun onSourceClick(source: MangaSource)
	fun onSourceSettingsClick(source: MangaSource)
	fun onSourceHideClick(source: MangaSource)
	fun onScopeClick(tab: NavItem)
	fun onOpenFinished()
	fun onCloseRequest()
	fun onCloseFinished()
}

/**
 * Full-screen Material 3 Expressive search screen hosted in `MainActivity`.
 *
 * Uses a zero-clip GPU container transform: the full-screen background dissolves smoothly while
 * the hero search pill glides and expands from the inactive pill's exact bounds into the active
 * search input bar. Empty and typing lists live in separate LazyColumns so clearing text always
 * returns cleanly to the top with Quick Genres visible.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SearchOverlayScreen(
	isOpen: Boolean,
	query: String,
	emptyUiState: SearchOverlayUiState,
	typingUiState: SearchOverlayUiState,
	scopeTab: NavItem?,
	searchScope: NavItem?,
	scopedResults: List<MangaListModel>?,
	linkResult: SearchLinkResult?,
	isIncognito: Boolean,
	anchorBoundsInWindow: AndroidRect,
	startInset: Dp,
	endInset: Dp,
	imageLoader: ImageLoader,
	actions: SearchOverlayActions,
	onMorphVisibleChanged: (Boolean) -> Unit,
) {
	val colors = MaterialTheme.colorScheme
	val density = LocalDensity.current
	val layoutDirection = LocalLayoutDirection.current
	val haptic = rememberHapticEffect()
	val keyboardController = LocalSoftwareKeyboardController.current
	val focusManager = LocalFocusManager.current
	val scope = rememberCoroutineScope()

	val openProgress = remember { Animatable(0f) }
	// Separate, gentler clock for the background reveal so the search pill can glide snappily
	// while the backdrop unfolds and fades smoothly instead of flashing opaque all at once.
	val bgReveal = remember { Animatable(0f) }
	var isRendered by remember { mutableStateOf(false) }
	var isMorphVisible by remember { mutableStateOf(false) }
	var isClosing by remember { mutableStateOf(false) }
	val backProgress = remember { Animatable(0f) }
	var backSwipeEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }

	// Keeps cursor position synced when inserting a query from recent history or clearing on close.
	var textFieldValue by remember { mutableStateOf(sanitizeSingleLine(TextFieldValue(query, TextRange(query.length)))) }
	LaunchedEffect(query) {
		val cleanQuery = sanitizeSingleLineText(query)
		if (cleanQuery != textFieldValue.text) {
			textFieldValue = TextFieldValue(cleanQuery, TextRange(cleanQuery.length))
		}
	}

	val focusRequester = remember { FocusRequester() }
	// Overlay's own static window origin (never animated, so never creates a feedback loop).
	var overlayOriginInWindow by remember { mutableStateOf(Offset.Zero) }

	LaunchedEffect(isOpen) {
		if (isOpen) {
			isRendered = true
			isClosing = false
			backProgress.snapTo(0f)
			// Let the initial layout frame complete cleanly before starting the morph clock.
			withFrameNanos { }
			withFrameNanos { }
			isMorphVisible = true
			onMorphVisibleChanged(true)
			coroutineScope {
				launch {
					openProgress.animateTo(
						targetValue = 1f,
						animationSpec = tween(durationMillis = 320, easing = EmphasizedDecelerate),
					)
				}
				launch {
					bgReveal.animateTo(
						targetValue = 1f,
						animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
					)
				}
			}
			actions.onOpenFinished()
			if (emptyUiState.selectedTags.isEmpty()) {
				runCatching { focusRequester.requestFocus() }
				keyboardController?.show()
			}
		} else if (isRendered) {
			isClosing = true
			keyboardController?.hide()
			focusManager.clearFocus(force = true)
			coroutineScope {
				launch {
					openProgress.animateTo(
						targetValue = 0f,
						animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
					)
				}
				launch {
					bgReveal.animateTo(
						targetValue = 0f,
						animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
					)
				}
				if (backProgress.value != 0f) {
					launch {
						backProgress.animateTo(
							targetValue = 0f,
							animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
						)
					}
				}
			}
			backProgress.snapTo(0f)
			isMorphVisible = false
			onMorphVisibleChanged(false)
			isRendered = false
			isClosing = false
			actions.onCloseFinished()
		}
	}

	PredictiveBackHandler(enabled = isOpen && !isClosing) { progressFlow ->
		try {
			progressFlow.collect { event ->
				backSwipeEdge = event.swipeEdge
				backProgress.snapTo(event.progress)
			}
			actions.onCloseRequest()
		} catch (_: CancellationException) {
			scope.launch {
				backProgress.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 600f))
			}
		}
	}

	if (!isRendered) return

	val predictiveShape = remember { RoundedCornerShape(28.dp) }
	val predictiveShiftPx = with(density) { 16.dp.toPx() }
	val contentRisePx = with(density) { 14.dp.toPx() }
	val pillHeightPx = with(density) { ActiveSearchBarHeight.toPx() }
	val barHorizontalPadPx = with(density) { 12.dp.toPx() }
	val barTopPadPx = with(density) { 8.dp.toPx() }
	val maxColumnWidthPx = with(density) { SearchOverlayMaxWidth.toPx() }

	val topStatusInsetPx = WindowInsets.statusBars.getTop(density).toFloat()
	// Freeze bottom inset while closing so IME dismissal doesn't recompose the overlay every frame.
	val frozenBottomInset = remember { arrayOf(0.dp) }
	val bottomInsetDp = if (isClosing) {
		frozenBottomInset[0]
	} else {
		WindowInsets.ime.union(WindowInsets.navigationBars)
			.asPaddingValues()
			.calculateBottomPadding()
			.also { frozenBottomInset[0] = it }
	}
	val startInsetPx = with(density) { startInset.toPx() }
	val endInsetPx = with(density) { endInset.toPx() }
	val leftInsetPx = if (layoutDirection == LayoutDirection.Rtl) endInsetPx else startInsetPx
	val rightInsetPx = if (layoutDirection == LayoutDirection.Rtl) startInsetPx else endInsetPx

	val emptyListState = rememberLazyListState()
	val typingListState = rememberLazyListState()
	val trimmedQuery = query.trim()
	val isTyping = trimmedQuery.isNotEmpty()
	val link = remember(trimmedQuery) { MangaLinkResolver.findLink(trimmedQuery) }
	val currentLinkResult = linkResult?.takeIf { it.link == link }
	val onSubmitQuery = { q: String ->
		MangaLinkResolver.findLink(q)?.let(actions::onOpenLink) ?: actions.onSubmitQuery(q, SearchKind.SIMPLE)
	}

	// Keep each mode cleanly scrolled to top whenever the user toggles between empty and typing.
	LaunchedEffect(isTyping) {
		if (!isTyping) {
			emptyListState.scrollToItem(0)
		} else {
			typingListState.scrollToItem(0)
		}
	}

	val hasAnchor = !anchorBoundsInWindow.isEmpty
	val inactiveHintTint = topBarIconColor()

	BoxWithConstraints(
		modifier = Modifier
			.fillMaxSize()
			.onGloballyPositioned { coords ->
				if (coords.isAttached) {
					val pos = coords.positionInWindow()
					if (pos != overlayOriginInWindow) {
						overlayOriginInWindow = pos
					}
				}
			}
			.graphicsLayer {
				val bp = backProgress.value.coerceIn(0f, 1f)
				val scale = 1f - bp * 0.08f
				scaleX = scale
				scaleY = scale
				val edgeSign = if (backSwipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
				translationX = edgeSign * predictiveShiftPx * bp
				alpha = 1f - bp * 0.12f
				if (bp > 0.001f) {
					shape = predictiveShape
					clip = true
				}
			}
			// Absorb all touches so underlying main-screen lists never receive clicks through the overlay.
			.clickable(
				interactionSource = remember { MutableInteractionSource() },
				indication = null,
				onClick = {},
			),
	) {
		val overlayWidthPx = constraints.maxWidth.toFloat()

		// Single source of truth for the column width & search bar destination rect so the Canvas pill
		// and the Column content align pixel-for-pixel across phone, landscape, and tablet.
		val availWidthPx = (overlayWidthPx - leftInsetPx - rightInsetPx).coerceAtLeast(0f)
		val colWidthPx = availWidthPx.coerceAtMost(maxColumnWidthPx)
		val colWidthDp = with(density) { colWidthPx.toDp() }
		val colLeftPx = leftInsetPx + (availWidthPx - colWidthPx) * 0.5f
		val targetPillLeft = colLeftPx + barHorizontalPadPx
		val targetPillRight = (colLeftPx + colWidthPx - barHorizontalPadPx).coerceAtLeast(targetPillLeft + 1f)
		val targetPillTop = topStatusInsetPx + barTopPadPx
		val targetPillBottom = targetPillTop + pillHeightPx

		// Starting rect in overlay-local coordinates.
		val startPillLeft = if (hasAnchor) (anchorBoundsInWindow.left - overlayOriginInWindow.x) else targetPillLeft
		val startPillTop = if (hasAnchor) (anchorBoundsInWindow.top - overlayOriginInWindow.y) else targetPillTop
		val startPillRight = if (hasAnchor) (anchorBoundsInWindow.right - overlayOriginInWindow.x) else targetPillRight
		val startPillBottom = if (hasAnchor) (anchorBoundsInWindow.bottom - overlayOriginInWindow.y) else targetPillBottom

		val bgColor = colors.background
		val pillColor = colors.surfaceContainer
		val startBgCornerPx = with(density) { 28.dp.toPx() }

		// Layer 1 & 2a: Pure GPU Canvas — a gentle scrim softens the home screen while the search
		// background blooms smoothly out from the tapped pill into the full viewport, and the hero
		// search pill glides into the active bar position.
		Canvas(modifier = Modifier.fillMaxSize()) {
			if (!isMorphVisible) return@Canvas
			val p = openProgress.value.coerceIn(0f, 1f)
			val b = bgReveal.value.coerceIn(0f, 1f)
			// Hermite smoothstep eliminates the sudden jump at frame 1 and the abrupt snap at completion.
			val smoothB = b * b * (3f - 2f * b)

			// 1. Soft full-screen backdrop veil so the home content recedes gradually behind the bloom.
			val veilAlpha = smoothB * 0.42f
			if (veilAlpha > 0.001f) {
				drawRect(color = bgColor.copy(alpha = veilAlpha))
			}

			// 2. Expanding surface container blooming outward from around the search pill to full screen.
			val expandT = (b / 0.88f).coerceIn(0f, 1f)
			val easedExpand = 1f - (1f - expandT) * (1f - expandT) * (1f - expandT)
			val sheetLeft = lerpFloat(startPillLeft, 0f, easedExpand)
			val sheetTop = lerpFloat(startPillTop, 0f, easedExpand)
			val sheetRight = lerpFloat(startPillRight, size.width, easedExpand)
			val sheetBottom = lerpFloat(startPillBottom, size.height, easedExpand)
			val sheetRadius = lerpFloat(startBgCornerPx, 0f, easedExpand)
			val sheetAlpha = (smoothB / 0.92f).coerceIn(0f, 1f)
			if (sheetAlpha > 0.001f) {
				drawRoundRect(
					color = bgColor.copy(alpha = sheetAlpha),
					topLeft = Offset(sheetLeft, sheetTop),
					size = Size(
						(sheetRight - sheetLeft).coerceAtLeast(0f),
						(sheetBottom - sheetTop).coerceAtLeast(0f),
					),
					cornerRadius = CornerRadius(sheetRadius, sheetRadius),
				)
			}

			// 3. Final full-bleed fill at rest so corners are guaranteed 100% opaque.
			if (smoothB > 0.85f) {
				val tailAlpha = ((smoothB - 0.85f) / 0.15f).coerceIn(0f, 1f)
				drawRect(color = bgColor.copy(alpha = tailAlpha))
			}

			val pillLeft = lerpFloat(startPillLeft, targetPillLeft, p)
			val pillTop = lerpFloat(startPillTop, targetPillTop, p)
			val pillRight = lerpFloat(startPillRight, targetPillRight, p)
			val pillBottom = lerpFloat(startPillBottom, targetPillBottom, p)
			val pillR = ((pillBottom - pillTop) * 0.5f).coerceAtLeast(0f)
			drawRoundRect(
				color = pillColor,
				topLeft = Offset(pillLeft, pillTop),
				size = Size((pillRight - pillLeft).coerceAtLeast(0f), (pillBottom - pillTop).coerceAtLeast(0f)),
				cornerRadius = CornerRadius(pillR, pillR),
			)
		}

		// Layer 2b: Cross-fading inactive pill label ("Search anything") gliding out cleanly from the tapped spot.
		if (isMorphVisible && hasAnchor) {
			val startCenterX = (startPillLeft + startPillRight) * 0.5f
			val startCenterY = (startPillTop + startPillBottom) * 0.5f
			val targetCenterX = (targetPillLeft + targetPillRight) * 0.5f
			val targetCenterY = (targetPillTop + targetPillBottom) * 0.5f
			Box(
				modifier = Modifier
					.fillMaxSize()
					.graphicsLayer {
						val p = openProgress.value.coerceIn(0f, 1f)
						alpha = (1f - p / 0.38f).coerceIn(0f, 1f)
					},
			) {
				Row(
					modifier = Modifier
						.layout { measurable, c ->
							val w = (startPillRight - startPillLeft).roundToInt().coerceAtLeast(0)
							val h = (startPillBottom - startPillTop).roundToInt().coerceAtLeast(0)
							val placeable = measurable.measure(Constraints.fixed(w, h))
							layout(c.maxWidth, c.maxHeight) {
								placeable.place(startPillLeft.roundToInt(), startPillTop.roundToInt())
							}
						}
						.graphicsLayer {
							val p = openProgress.value.coerceIn(0f, 1f)
							translationX = (targetCenterX - startCenterX) * p * 0.4f
							translationY = (targetCenterY - startCenterY) * p
						}
						.padding(horizontal = 20.dp),
					horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
					verticalAlignment = Alignment.CenterVertically,
				) {
					Icon(
						painter = painterResource(R.drawable.ic_search),
						contentDescription = null,
						tint = inactiveHintTint,
						modifier = Modifier.size(20.dp),
					)
					Text(
						text = stringResource(R.string.search_manga),
						style = MaterialTheme.typography.bodyLarge.copy(
							fontSize = 16.sp,
							fontWeight = FontWeight.Normal,
						),
						color = inactiveHintTint,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
					)
				}
			}
		}

		// Layer 2c & 3: Active search bar interior + suggestions content.
		// Uses MainActivity's stable horizontal insets (never WindowInsets.displayCutout inside Compose
		// which jumps during IME animation in landscape/tablet mode!) and the exact same colWidthDp
		// computed for the morphing Canvas pill above.
		Box(
			modifier = Modifier
				.fillMaxSize()
				.windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top))
				.padding(start = startInset, end = endInset),
			contentAlignment = Alignment.TopCenter,
		) {
			Column(
				modifier = Modifier
					.width(colWidthDp)
					.fillMaxHeight(),
			) {
				ActiveSearchInputBar(
					value = textFieldValue,
					scopeTab = scopeTab,
					scope = searchScope,
					onScopeClick = { tab ->
						haptic(if (searchScope == tab) HapticEffect.TOGGLE_OFF else HapticEffect.TOGGLE_ON)
						actions.onScopeClick(tab)
					},
					isIncognito = isIncognito,
					focusRequester = focusRequester,
					onValueChange = { next ->
						val sanitized = sanitizeSingleLine(next)
						textFieldValue = sanitized
						if (sanitized.text != query) {
							actions.onQueryChanged(sanitized.text)
						}
					},
					onFieldFocused = {
						if (emptyUiState.selectedTags.isNotEmpty()) {
							actions.onClearTags()
						}
					},
					onBackClick = {
						haptic(HapticEffect.LIGHT_CLICK)
						actions.onCloseRequest()
					},
					onClearClick = {
						haptic(HapticEffect.LIGHT_CLICK)
						textFieldValue = TextFieldValue("")
						actions.onQueryChanged("")
						runCatching { focusRequester.requestFocus() }
						keyboardController?.show()
					},
					onSubmit = {
						val q = textFieldValue.text.trim()
						if (q.isNotEmpty()) {
							haptic(HapticEffect.CONFIRM)
							val linkManga = currentLinkResult?.manga
							if (linkManga != null) {
								actions.onMangaClick(linkManga.manga)
							} else if (link == null && searchScope != null) {
								keyboardController?.hide() // matches are already listed below
							} else {
								onSubmitQuery(q)
							}
						}
					},
					modifier = Modifier
						.fillMaxWidth()
						.padding(horizontal = 12.dp, vertical = 8.dp)
						.graphicsLayer {
							val p = openProgress.value.coerceIn(0f, 1f)
							alpha = ((p - 0.28f) / 0.50f).coerceIn(0f, 1f)
							translationY = (startPillTop - targetPillTop) * (1f - p)
						},
				)

				// Content below the search bar fades & glides in cleanly as the background finishes opening.
				Box(
					modifier = Modifier
						.weight(1f)
						.fillMaxWidth()
						.graphicsLayer {
							val b = bgReveal.value.coerceIn(0f, 1f)
							alpha = ((b - 0.35f) / 0.65f).coerceIn(0f, 1f)
							translationY = (1f - b) * contentRisePx
						},
				) {
					val hasSelectedGenres = !isTyping && searchScope == null && emptyUiState.selectedTags.isNotEmpty()
					val bottomListPad = bottomInsetDp + if (hasSelectedGenres) 88.dp else 20.dp

					// Separate LazyColumns for empty vs typing state with an M3E fade-through so
					// clearing text always returns straight to the top with Quick Genres visible.
					AnimatedContent(
						targetState = if (searchScope != null) null else isTyping,
						transitionSpec = {
							(fadeIn(tween(durationMillis = 180, delayMillis = 40, easing = EmphasizedDecelerate)) +
								slideInVertically(tween(durationMillis = 200, easing = EmphasizedDecelerate)) { it / 28 }) togetherWith
								fadeOut(tween(durationMillis = 100, easing = EmphasizedAccelerate))
						},
						label = "searchOverlayMode",
					) { typing ->
						if (typing == null) {
							ScopedResultsList(
								items = scopedResults,
								bottomListPad = bottomInsetDp + 20.dp,
								imageLoader = imageLoader,
								onMangaClick = actions::onMangaClick,
							)
						} else if (!typing) {
							EmptySuggestionsList(
								listState = emptyListState,
								uiState = emptyUiState,
								bottomListPad = bottomListPad,
								imageLoader = imageLoader,
								onToggleTag = { tag ->
									keyboardController?.hide()
									focusManager.clearFocus()
									actions.onToggleTag(tag)
								},
								onRemoveTagClick = actions::onRemoveTagClick,
								onAddTagClick = actions::onAddTagClick,
								onClearTags = actions::onClearTags,
								onMangaClick = actions::onMangaClick,
								onClearHistoryClick = actions::onClearHistoryClick,
								onSubmitQuery = onSubmitQuery,
								onInsertQuery = { q ->
									textFieldValue = TextFieldValue(q, TextRange(q.length))
									actions.onQueryChanged(q)
									runCatching { focusRequester.requestFocus() }
									keyboardController?.show()
								},
								onRemoveQuery = actions::onRemoveQuery,
								onSourceClick = actions::onSourceClick,
								onSourceHideClick = actions::onSourceHideClick,
							)
						} else {
							TypingSuggestionsList(
								listState = typingListState,
								uiState = typingUiState,
								link = link,
								linkResult = currentLinkResult,
								bottomListPad = bottomInsetDp + 20.dp,
								imageLoader = imageLoader,
								onOpenLink = actions::onOpenLink,
								onMangaClick = actions::onMangaClick,
								onSourceClick = actions::onSourceClick,
								onSourceSettingsClick = actions::onSourceSettingsClick,
								onAuthorClick = { author ->
									actions.onSubmitQuery(author, SearchKind.AUTHOR)
								},
								onSubmitQuery = onSubmitQuery,
								onInsertQuery = { q ->
									textFieldValue = TextFieldValue(q, TextRange(q.length))
									actions.onQueryChanged(q)
									runCatching { focusRequester.requestFocus() }
									keyboardController?.show()
								},
								onRemoveQuery = actions::onRemoveQuery,
							)
						}
					}

					// Floating "Search N genres" CTA — never causes layout jump when genres are ticked.
					androidx.compose.animation.AnimatedVisibility(
						visible = hasSelectedGenres,
						enter = slideInVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) { it } +
							scaleIn(MaterialTheme.motionScheme.defaultSpatialSpec(), initialScale = 0.88f) +
							fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()),
						exit = slideOutVertically(MaterialTheme.motionScheme.fastSpatialSpec()) { it } +
							scaleOut(MaterialTheme.motionScheme.fastSpatialSpec(), targetScale = 0.88f) +
							fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
						modifier = Modifier
							.align(Alignment.BottomCenter)
							.padding(bottom = bottomInsetDp)
							.padding(horizontal = 20.dp, vertical = 16.dp),
					) {
						val count = emptyUiState.selectedTags.size.coerceAtLeast(1)
						Button(
							onClick = {
								haptic(HapticEffect.CONFIRM)
								actions.onSearchSelectedTags()
							},
							shapes = ButtonDefaults.shapes(),
							elevation = ButtonDefaults.buttonElevation(defaultElevation = 6.dp),
							contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
							modifier = Modifier.height(52.dp),
						) {
							Icon(
								painter = painterResource(R.drawable.ic_search),
								contentDescription = null,
								modifier = Modifier.size(20.dp),
							)
							Spacer(Modifier.width(10.dp))
							Text(
								text = pluralStringResource(R.plurals.search_genres, count, count),
								style = MaterialTheme.typography.labelLarge,
								fontWeight = FontWeight.SemiBold,
							)
						}
					}
				}
			}
		}
	}
}

@Composable
private fun EmptySuggestionsList(
	listState: androidx.compose.foundation.lazy.LazyListState,
	uiState: SearchOverlayUiState,
	bottomListPad: Dp,
	imageLoader: ImageLoader,
	onToggleTag: (String) -> Unit,
	onRemoveTagClick: (String) -> Unit,
	onAddTagClick: () -> Unit,
	onClearTags: () -> Unit,
	onMangaClick: (Manga) -> Unit,
	onClearHistoryClick: () -> Unit,
	onSubmitQuery: (String) -> Unit,
	onInsertQuery: (String) -> Unit,
	onRemoveQuery: (String) -> Unit,
	onSourceClick: (MangaSource) -> Unit,
	onSourceHideClick: (MangaSource) -> Unit,
) {
	val haptic = rememberHapticEffect()

	LazyColumn(
		state = listState,
		modifier = Modifier.fillMaxSize(),
		contentPadding = PaddingValues(top = 6.dp, bottom = bottomListPad),
	) {
		if (uiState.showQuickTags) {
			item(key = "genres_section") {
				QuickGenresSection(
					tags = uiState.quickTags,
					selectedTags = uiState.selectedTags,
					onToggleTag = onToggleTag,
					onLongClickTag = { tag ->
						haptic(HapticEffect.LONG_PRESS)
						onRemoveTagClick(tag)
					},
					onAddTagClick = {
						haptic(HapticEffect.LIGHT_CLICK)
						onAddTagClick()
					},
					onClearTags = {
						haptic(HapticEffect.TOGGLE_OFF)
						onClearTags()
					},
					modifier = Modifier.padding(bottom = 14.dp),
				)
			}
		}

		if (uiState.manga.isNotEmpty()) {
			item(key = "manga_header") {
				SearchSectionHeader(
					title = stringResource(R.string.suggestions),
					modifier = Modifier.padding(start = ListMarginStart, end = ListMarginEnd, top = 2.dp, bottom = 8.dp),
				)
			}
			item(key = "manga_strip") {
				SuggestionMangaRow(
					items = uiState.manga,
					imageLoader = imageLoader,
					onMangaClick = onMangaClick,
					modifier = Modifier.padding(bottom = 16.dp),
				)
			}
		}

		if (uiState.recentQueries.isNotEmpty()) {
			item(key = "recent_queries_header") {
				SearchSectionHeader(
					title = stringResource(R.string.recent_queries),
					actionLabel = stringResource(R.string.clear),
					onActionClick = {
						haptic(HapticEffect.LIGHT_CLICK)
						onClearHistoryClick()
					},
					modifier = Modifier
						.animateItem()
						.padding(start = ListMarginStart, end = ListMarginEnd, top = 2.dp, bottom = 8.dp),
				)
			}
			val count = uiState.recentQueries.size
			itemsIndexed(
				items = uiState.recentQueries,
				key = { _, q -> "recent_$q" },
			) { index, recentQuery ->
				RecentQueryRow(
					query = recentQuery,
					index = index,
					count = count,
					onSubmit = {
						haptic(HapticEffect.LIGHT_CLICK)
						onSubmitQuery(recentQuery)
					},
					onInsert = {
						haptic(HapticEffect.LIGHT_CLICK)
						onInsertQuery(recentQuery)
					},
					onDelete = {
						haptic(HapticEffect.LIGHT_CLICK)
						onRemoveQuery(recentQuery)
					},
					modifier = Modifier
						.padding(
							start = ListMarginStart,
							end = ListMarginEnd,
							top = if (index > 0) SearchGroupGap else 0.dp,
							bottom = if (index == count - 1) 16.dp else 0.dp,
						)
						.animateItem(),
				)
			}
		}

		if (uiState.recentSources.isNotEmpty()) {
			item(key = "recent_sources_header") {
				SearchSectionHeader(
					title = stringResource(R.string.recent_sources),
					modifier = Modifier
						.animateItem()
						.padding(start = ListMarginStart, end = ListMarginEnd, top = 2.dp, bottom = 8.dp),
				)
			}
			val count = uiState.recentSources.size
			itemsIndexed(
				items = uiState.recentSources,
				key = { _, src -> "recent_src_${src.name}" },
			) { index, source ->
				SearchSourceSuggestionRow(
					source = source,
					index = index,
					count = count,
					imageLoader = imageLoader,
					actionIcon = R.drawable.ic_suggestion_hide,
					actionDescription = R.string.dont_suggest,
					onClick = { onSourceClick(source) },
					onActionClick = {
						haptic(HapticEffect.LIGHT_CLICK)
						onSourceHideClick(source)
					},
					modifier = Modifier
						.padding(
							start = ListMarginStart,
							end = ListMarginEnd,
							top = if (index > 0) SearchGroupGap else 0.dp,
							bottom = if (index == count - 1) 16.dp else 0.dp,
						)
						.animateItem(),
				)
			}
		}

		if (uiState.errors.isNotEmpty()) {
			itemsIndexed(
				items = uiState.errors,
				key = { idx, e -> "err_${idx}_${e.javaClass.simpleName}_${e.message}" },
			) { _, error ->
				SuggestionErrorRow(
					error = error,
					modifier = Modifier.padding(start = ListMarginStart, end = ListMarginEnd, top = 4.dp, bottom = 4.dp),
				)
			}
		}
	}
	val context = LocalContext.current
	ComposeFastScroller(
		listState = listState,
		sectionTitleAt = { suggestionSectionTitle(context, listState, it, isTyping = false) },
	)
}

@Composable
private fun TypingSuggestionsList(
	listState: androidx.compose.foundation.lazy.LazyListState,
	uiState: SearchOverlayUiState,
	link: String?,
	linkResult: SearchLinkResult?,
	bottomListPad: Dp,
	imageLoader: ImageLoader,
	onOpenLink: (String) -> Unit,
	onMangaClick: (Manga) -> Unit,
	onSourceClick: (MangaSource) -> Unit,
	onSourceSettingsClick: (MangaSource) -> Unit,
	onAuthorClick: (String) -> Unit,
	onSubmitQuery: (String) -> Unit,
	onInsertQuery: (String) -> Unit,
	onRemoveQuery: (String) -> Unit,
) {
	val haptic = rememberHapticEffect()

	LazyColumn(
		state = listState,
		modifier = Modifier.fillMaxSize(),
		contentPadding = PaddingValues(top = 6.dp, bottom = bottomListPad),
	) {
		if (link != null) {
			item(key = "direct_link") {
				AnimatedContent(
					targetState = linkResult,
					modifier = Modifier.padding(start = ListMarginStart, end = ListMarginEnd, top = 6.dp, bottom = 6.dp),
					transitionSpec = { fadeIn(tween(durationMillis = 180)) togetherWith fadeOut(tween(durationMillis = 100)) },
					label = "directLink",
				) { result ->
					if (result?.manga != null) {
						MangaDetailedCard(
							host = null,
							item = result.manga,
							index = 0,
							count = 1,
							selection = 0,
							isSelecting = false,
							canDrag = false,
							isTitleTapToReadEnabled = false,
							imageLoader = imageLoader,
							actions = rememberMangaItemActions(onMangaClick),
						)
					} else {
						DirectLinkBanner(
							url = link,
							isLoading = result == null,
							onClick = {
								haptic(HapticEffect.CONFIRM)
								onOpenLink(link)
							},
						)
					}
				}
			}
		}

		if (uiState.manga.isNotEmpty()) {
			item(key = "manga_header") {
				SearchSectionHeader(
					title = stringResource(R.string.search_matches),
					count = uiState.manga.size,
					modifier = Modifier.padding(start = ListMarginStart, end = ListMarginEnd, top = 2.dp, bottom = 8.dp),
				)
			}
			item(key = "manga_strip") {
				SuggestionMangaRow(
					items = uiState.manga,
					imageLoader = imageLoader,
					onMangaClick = onMangaClick,
					modifier = Modifier.padding(bottom = 16.dp),
				)
			}
		}

		if (uiState.matchingSources.isNotEmpty()) {
			item(key = "sources_header") {
				SearchSectionHeader(
					title = stringResource(R.string.extensions),
					count = uiState.matchingSources.size,
					modifier = Modifier.padding(start = ListMarginStart, end = ListMarginEnd, top = 2.dp, bottom = 8.dp),
				)
			}
			val count = uiState.matchingSources.size
			itemsIndexed(
				items = uiState.matchingSources,
				key = { _, src -> "src_${src.name}" },
			) { index, source ->
				SearchSourceSuggestionRow(
					source = source,
					index = index,
					count = count,
					imageLoader = imageLoader,
					actionIcon = R.drawable.ic_extension_settings,
					actionDescription = R.string.extension_settings,
					onClick = { onSourceClick(source) },
					onActionClick = { onSourceSettingsClick(source) },
					modifier = Modifier.padding(
						start = ListMarginStart,
						end = ListMarginEnd,
						top = if (index > 0) SearchGroupGap else 0.dp,
						bottom = if (index == count - 1) 16.dp else 0.dp,
					),
				)
			}
		}

		if (uiState.authors.isNotEmpty()) {
			item(key = "authors_header") {
				SearchSectionHeader(
					title = stringResource(R.string.authors),
					modifier = Modifier.padding(start = ListMarginStart, end = ListMarginEnd, top = 2.dp, bottom = 8.dp),
				)
			}
			val count = uiState.authors.size
			itemsIndexed(
				items = uiState.authors,
				key = { _, author -> "author_$author" },
			) { index, author ->
				AuthorSuggestionRow(
					author = author,
					index = index,
					count = count,
					onClick = {
						haptic(HapticEffect.LIGHT_CLICK)
						onAuthorClick(author)
					},
					modifier = Modifier.padding(
						start = ListMarginStart,
						end = ListMarginEnd,
						top = if (index > 0) SearchGroupGap else 0.dp,
						bottom = if (index == count - 1) 16.dp else 0.dp,
					),
				)
			}
		}

		val recentQueries = uiState.recentQueries
		val queryHints = uiState.queryHints.filterNot { hint ->
			recentQueries.any { it.equals(hint, ignoreCase = true) }
		}
		if (recentQueries.isNotEmpty()) {
			item(key = "recent_queries_header") {
				SearchSectionHeader(
					title = stringResource(R.string.recent_queries),
					modifier = Modifier.padding(start = ListMarginStart, end = ListMarginEnd, top = 2.dp, bottom = 8.dp),
				)
			}
			val count = recentQueries.size
			itemsIndexed(
				items = recentQueries,
				key = { _, q -> "recent_$q" },
			) { index, recentQuery ->
				RecentQueryRow(
					query = recentQuery,
					index = index,
					count = count,
					onSubmit = {
						haptic(HapticEffect.LIGHT_CLICK)
						onSubmitQuery(recentQuery)
					},
					onInsert = {
						haptic(HapticEffect.LIGHT_CLICK)
						onInsertQuery(recentQuery)
					},
					onDelete = {
						haptic(HapticEffect.LIGHT_CLICK)
						onRemoveQuery(recentQuery)
					},
					modifier = Modifier.padding(
						start = ListMarginStart,
						end = ListMarginEnd,
						top = if (index > 0) SearchGroupGap else 0.dp,
						bottom = if (index == count - 1) 16.dp else 0.dp,
					),
				)
			}
		}

		if (queryHints.isNotEmpty()) {
			item(key = "hints_header") {
				SearchSectionHeader(
					title = stringResource(R.string.suggested_queries),
					modifier = Modifier.padding(start = ListMarginStart, end = ListMarginEnd, top = 2.dp, bottom = 8.dp),
				)
			}
			val count = queryHints.size
			itemsIndexed(
				items = queryHints,
				key = { _, hint -> "hint_$hint" },
			) { index, hint ->
				QueryHintRow(
					query = hint,
					index = index,
					count = count,
					onSubmit = {
						haptic(HapticEffect.LIGHT_CLICK)
						onSubmitQuery(hint)
					},
					onInsert = {
						haptic(HapticEffect.LIGHT_CLICK)
						onInsertQuery(hint)
					},
					modifier = Modifier.padding(
						start = ListMarginStart,
						end = ListMarginEnd,
						top = if (index > 0) SearchGroupGap else 0.dp,
						bottom = if (index == count - 1) 16.dp else 0.dp,
					),
				)
			}
		}

		if (uiState.errors.isNotEmpty()) {
			itemsIndexed(
				items = uiState.errors,
				key = { idx, e -> "err_${idx}_${e.javaClass.simpleName}_${e.message}" },
			) { _, error ->
				SuggestionErrorRow(
					error = error,
					modifier = Modifier.padding(start = ListMarginStart, end = ListMarginEnd, top = 4.dp, bottom = 4.dp),
				)
			}
		}
	}
	val context = LocalContext.current
	ComposeFastScroller(
		listState = listState,
		sectionTitleAt = { suggestionSectionTitle(context, listState, it, isTyping = true) },
	)
}

/**
 * Interior controls for the active search bar (the pill surface itself is painted by the morphing
 * GPU Canvas behind it so opening & closing never duplicates or shifts the capsule).
 */
private fun sanitizeSingleLineText(text: String): String {
	if ('\n' !in text && '\r' !in text) return text
	val sb = StringBuilder(text.length)
	var i = 0
	while (i < text.length) {
		when (val ch = text[i]) {
			'\r' -> {
				sb.append(' ')
				if (i + 1 < text.length && text[i + 1] == '\n') i++
			}
			'\n' -> sb.append(' ')
			else -> sb.append(ch)
		}
		i++
	}
	return sb.toString()
}

private fun sanitizeSingleLine(value: TextFieldValue): TextFieldValue {
	val text = value.text
	if ('\n' !in text && '\r' !in text) return value
	val sb = StringBuilder(text.length)
	val indexMap = IntArray(text.length + 1)
	var i = 0
	while (i < text.length) {
		indexMap[i] = sb.length
		when (val ch = text[i]) {
			'\r' -> {
				sb.append(' ')
				if (i + 1 < text.length && text[i + 1] == '\n') {
					indexMap[i + 1] = sb.length
					i++
				}
			}
			'\n' -> sb.append(' ')
			else -> sb.append(ch)
		}
		i++
	}
	indexMap[text.length] = sb.length
	val selStart = indexMap[value.selection.start.coerceIn(0, text.length)]
	val selEnd = indexMap[value.selection.end.coerceIn(0, text.length)]
	val newComposition = value.composition?.let { comp ->
		TextRange(
			indexMap[comp.start.coerceIn(0, text.length)],
			indexMap[comp.end.coerceIn(0, text.length)],
		)
	}
	return value.copy(
		text = sb.toString(),
		selection = TextRange(selStart, selEnd),
		composition = newComposition,
	)
}

@Composable
private fun ActiveSearchInputBar(
	value: TextFieldValue,
	scopeTab: NavItem?,
	scope: NavItem?,
	onScopeClick: (NavItem) -> Unit,
	isIncognito: Boolean,
	focusRequester: FocusRequester,
	onValueChange: (TextFieldValue) -> Unit,
	onFieldFocused: () -> Unit,
	onBackClick: () -> Unit,
	onClearClick: () -> Unit,
	onSubmit: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	val iconTint = topBarIconColor()
	val keyboardController = LocalSoftwareKeyboardController.current
	val hasText = value.text.isNotEmpty()
	val trailingEndPad by animateDpAsState(
		targetValue = when {
			hasText -> 86.dp
			isIncognito -> 44.dp
			else -> 12.dp
		},
		animationSpec = tween(durationMillis = 180, easing = EmphasizedDecelerate),
		label = "searchTrailingEndPad",
	)

	Row(
		modifier = modifier
			.height(ActiveSearchBarHeight)
			.clip(CircleShape)
			// The round search button is as far from the end of the pill as from its top and bottom.
			.padding(start = 4.dp, end = 12.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		IconButton(
			onClick = onBackClick,
			modifier = Modifier.size(44.dp),
		) {
			Icon(
				painter = painterResource(R.drawable.ic_arrow_back),
				contentDescription = stringResource(R.string.close),
				tint = iconTint,
				modifier = Modifier.size(22.dp),
			)
		}

		Spacer(Modifier.width(2.dp))

		// Favourites / History button of the tab search was opened from: tapping it limits the search to that tab.
		if (scopeTab != null) {
			ScopeTag(tab = scopeTab, isActive = scope == scopeTab, onClick = { onScopeClick(scopeTab) })
		}

		Box(
			modifier = Modifier
				.weight(1f)
				.fillMaxHeight(),
			contentAlignment = Alignment.CenterStart,
		) {
			Box(
				modifier = Modifier
					.fillMaxSize()
					.padding(end = trailingEndPad)
					.clickable(
						interactionSource = remember { MutableInteractionSource() },
						indication = null,
						onClick = {
							onFieldFocused()
							runCatching { focusRequester.requestFocus() }
							keyboardController?.show()
						},
					),
				contentAlignment = Alignment.CenterStart,
			) {
				androidx.compose.animation.AnimatedVisibility(
					visible = !hasText,
					enter = fadeIn(tween(durationMillis = 140)),
					exit = fadeOut(tween(durationMillis = 90)),
				) {
					Text(
						text = stringResource(R.string.search_hint),
						style = MaterialTheme.typography.bodyLarge,
						color = colors.onSurfaceVariant,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
					)
				}
				IncognitoTextInput(isIncognito = isIncognito) {
					BasicTextField(
						value = value,
						onValueChange = onValueChange,
						singleLine = true,
						textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
						cursorBrush = SolidColor(colors.primary),
						keyboardOptions = KeyboardOptions(
							keyboardType = KeyboardType.Text,
							imeAction = ImeAction.Search,
						),
						keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
						modifier = Modifier
							.fillMaxWidth()
							.focusRequester(focusRequester)
							.onFocusChanged { state ->
								if (state.isFocused) {
									onFieldFocused()
								}
							},
					)
				}
			}

			androidx.compose.animation.AnimatedVisibility(
				visible = hasText,
				enter = fadeIn(tween(durationMillis = 160, easing = EmphasizedDecelerate)) +
					scaleIn(spring(dampingRatio = 0.78f, stiffness = 750f), initialScale = 0.78f) +
					slideInHorizontally(tween(durationMillis = 180, easing = EmphasizedDecelerate)) { it / 5 },
				exit = fadeOut(tween(durationMillis = 110, easing = EmphasizedAccelerate)) +
					scaleOut(tween(durationMillis = 110, easing = EmphasizedAccelerate), targetScale = 0.82f) +
					slideOutHorizontally(tween(durationMillis = 110, easing = EmphasizedAccelerate)) { it / 5 },
				modifier = Modifier.align(Alignment.CenterEnd),
			) {
				Row(
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(2.dp),
				) {
					IconButton(
						onClick = onClearClick,
						modifier = Modifier.size(38.dp),
					) {
						Icon(
							painter = painterResource(R.drawable.ic_close),
							contentDescription = stringResource(R.string.clear),
							tint = colors.onSurfaceVariant,
							modifier = Modifier.size(20.dp),
						)
					}
					Surface(
						onClick = onSubmit,
						shape = CircleShape,
						color = colors.primaryContainer,
						modifier = Modifier.size(40.dp),
					) {
						Box(contentAlignment = Alignment.Center) {
							Icon(
								painter = painterResource(R.drawable.ic_search),
								contentDescription = stringResource(R.string.search),
								tint = colors.onPrimaryContainer,
								modifier = Modifier.size(20.dp),
							)
						}
					}
				}
			}

			androidx.compose.animation.AnimatedVisibility(
				visible = !hasText && isIncognito,
				enter = fadeIn(tween(durationMillis = 160)) +
					scaleIn(spring(dampingRatio = 0.8f, stiffness = 700f), initialScale = 0.8f),
				exit = fadeOut(tween(durationMillis = 100)) +
					scaleOut(tween(durationMillis = 100), targetScale = 0.8f),
				modifier = Modifier
					.align(Alignment.CenterEnd)
					.padding(end = 3.dp),
			) {
				Box(
					modifier = Modifier
						.size(34.dp)
						.background(colors.secondaryContainer, CircleShape),
					contentAlignment = Alignment.Center,
				) {
					Icon(
						painter = painterResource(R.drawable.ic_incognito),
						contentDescription = stringResource(R.string.incognito_mode),
						tint = colors.onSecondaryContainer,
						modifier = Modifier.size(18.dp),
					)
				}
			}
		}
	}
}

@Composable
private fun DirectLinkBanner(
	url: String,
	isLoading: Boolean,
	onClick: () -> Unit,
) {
	val colors = MaterialTheme.colorScheme
	Surface(
		onClick = onClick,
		shape = RoundedCornerShape(22.dp),
		color = colors.primaryContainer,
		contentColor = colors.onPrimaryContainer,
		modifier = Modifier.fillMaxWidth(),
	) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 14.dp, vertical = 12.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(12.dp),
		) {
			Box(
				modifier = Modifier
					.size(40.dp)
					.background(colors.primary, CircleShape),
				contentAlignment = Alignment.Center,
			) {
				if (isLoading) {
					LoadingIndicator(color = colors.onPrimary, modifier = Modifier.size(28.dp))
				} else {
					Icon(
						painter = painterResource(R.drawable.ic_link),
						contentDescription = null,
						tint = colors.onPrimary,
						modifier = Modifier.size(20.dp),
					)
				}
			}
			Column(modifier = Modifier.weight(1f)) {
				Text(
					text = stringResource(if (isLoading) R.string.loading_ else R.string.open_link),
					style = MaterialTheme.typography.titleSmall,
					fontWeight = FontWeight.SemiBold,
					color = colors.onPrimaryContainer,
				)
				Text(
					text = url,
					style = MaterialTheme.typography.bodySmall,
					color = colors.onPrimaryContainer.copy(alpha = 0.8f),
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
			Icon(
				painter = painterResource(R.drawable.ic_chevron_right),
				contentDescription = null,
				tint = colors.onPrimaryContainer,
				modifier = Modifier.size(20.dp),
			)
		}
	}
}

/**
 * Quick genres strip using the exact visual styling, height, border/fill colors, M3E corner morph,
 * and press-expand neighbor-push spring of `ExpressiveQuickFilterRow` on the 4 main screens.
 */
@Composable
private fun QuickGenresSection(
	tags: List<String>,
	selectedTags: List<String>,
	onToggleTag: (String) -> Unit,
	onLongClickTag: (String) -> Unit,
	onAddTagClick: () -> Unit,
	onClearTags: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val density = LocalDensity.current
	val haptic = rememberHapticEffect()
	val chipHeightPx = rememberFilterChipHeightPx()
	val chipHeight = with(density) { chipHeightPx.toDp() }
	val scrollState = rememberScrollState()
	val pulses = remember { LinkedHashMap<String, Animatable<Float, AnimationVector1D>>() }
	val chipKeys = remember(tags) { tags.map { "genre_$it" } + "add_genre" }
	pulses.keys.retainAll(chipKeys.toSet())

	Column(modifier = modifier.fillMaxWidth()) {
		SearchSectionHeader(
			title = stringResource(R.string.genres),
			count = selectedTags.size.takeIf { it > 0 },
			actionLabel = if (selectedTags.isNotEmpty()) stringResource(R.string.clear) else null,
			onActionClick = if (selectedTags.isNotEmpty()) onClearTags else null,
			modifier = Modifier.padding(start = ListMarginStart, end = ListMarginEnd, top = 2.dp, bottom = 8.dp),
		)

		val startPadPx = with(density) { ListMarginStart.roundToPx() }
		val endPadPx = with(density) { ListMarginEnd.roundToPx() }
		val spacingPx = with(density) { GenreChipSpacing.roundToPx() }
		val expandPx = with(density) { GenreClickExpandWidth.toPx() }

		Layout(
			content = {
				tags.forEach { tag ->
					val chipKey = "genre_$tag"
					key(chipKey) {
						val pulse = remember { Animatable(0f).also { pulses[chipKey] = it } }
						pulses[chipKey] = pulse
						val isSelected = tag in selectedTags
						HomeStyleFilterChip(
							label = tag,
							checked = isSelected,
							leadingIcon = 0,
							chipHeight = chipHeight,
							pulse = pulse,
							onClick = {
								haptic(if (isSelected) HapticEffect.TOGGLE_OFF else HapticEffect.TOGGLE_ON)
								onToggleTag(tag)
							},
							onLongClick = { onLongClickTag(tag) },
						)
					}
				}
				key("add_genre") {
					val pulse = remember { Animatable(0f).also { pulses["add_genre"] = it } }
					pulses["add_genre"] = pulse
					HomeStyleFilterChip(
						label = stringResource(R.string.add),
						checked = false,
						leadingIcon = R.drawable.ic_quick_tag_add,
						chipHeight = chipHeight,
						pulse = pulse,
						onClick = onAddTagClick,
						onLongClick = null,
					)
				}
			},
			modifier = Modifier
				.fillMaxWidth()
				.height(chipHeight + 4.dp)
				.horizontalScroll(scrollState),
		) { measurables, constraints ->
			val topPadPx = 2.dp.roundToPx()
			val childConstraints = constraints.copy(
				minWidth = 0,
				maxWidth = Constraints.Infinity,
				minHeight = chipHeightPx,
				maxHeight = chipHeightPx,
			)
			val placeables = measurables.map { it.measure(childConstraints) }
			var leftShift = 0
			val lastIndex = chipKeys.lastIndex
			chipKeys.forEachIndexed { index, k ->
				val p = pulses[k]?.value ?: 0f
				if (p != 0f && lastIndex > 0) {
					val extraPx = (expandPx * p).roundToInt()
					leftShift += when (index) {
						0 -> 0
						lastIndex -> extraPx
						else -> extraPx / 2
					}
				}
			}
			val originX = (startPadPx - leftShift).coerceAtLeast(-scrollState.value)
			val contentWidth = if (placeables.isEmpty()) {
				0
			} else {
				originX + placeables.sumOf { it.width } + spacingPx * (placeables.size - 1) + endPadPx
			}
			val width = max(contentWidth, constraints.minWidth)
			val height = chipHeightPx + topPadPx * 2
			layout(width, height) {
				var x = originX
				placeables.forEach { placeable ->
					placeable.placeRelative(x, topPadPx)
					x += placeable.width + spacingPx
				}
			}
		}
	}
}

@Composable
private fun HomeStyleFilterChip(
	label: String,
	checked: Boolean,
	leadingIcon: Int,
	chipHeight: Dp,
	pulse: Animatable<Float, AnimationVector1D>,
	onClick: () -> Unit,
	onLongClick: (() -> Unit)?,
) {
	val colors = MaterialTheme.colorScheme
	val interactionSource = remember { MutableInteractionSource() }
	val isPressed by interactionSource.collectIsPressedAsState()

	LaunchedEffect(interactionSource) {
		val presses = ArrayList<PressInteraction.Press>(2)
		var animJob: Job? = null
		interactionSource.interactions.collect { interaction ->
			when (interaction) {
				is PressInteraction.Press -> {
					presses.add(interaction)
					animJob?.cancel()
					animJob = launch { pulse.animateTo(1f, GenreExpandSpring) }
				}

				is PressInteraction.Release -> {
					presses.remove(interaction.press)
					if (presses.isEmpty()) {
						animJob?.cancel()
						animJob = launch {
							if (pulse.value < 0.82f) {
								pulse.animateTo(1f, GenreQuickPeakSpring)
							}
							pulse.animateTo(0f, GenreSettleSpring)
						}
					}
				}

				is PressInteraction.Cancel -> {
					presses.remove(interaction.press)
					if (presses.isEmpty()) {
						animJob?.cancel()
						animJob = launch { pulse.animateTo(0f, GenreSettleSpring) }
					}
				}
			}
		}
	}

	val hasIcon = leadingIcon != 0
	val pulseValue = pulse.value
	val check by animateFloatAsState(
		targetValue = if (checked) 1f else 0f,
		animationSpec = genreMorphSpring(),
		label = "genreCheck",
	)
	val pillCorner = chipHeight / 2
	val corner by animateDpAsState(
		targetValue = when {
			isPressed -> GenrePressedCorner
			checked -> pillCorner
			else -> GenreUnselectedCorner
		},
		animationSpec = genreMorphSpring(),
		label = "genreCorner",
	)
	val container by animateColorAsState(
		targetValue = if (checked) colors.secondaryContainer else colors.surface,
		animationSpec = GenreChipColorSpec,
		label = "genreContainer",
	)
	val stroke by animateColorAsState(
		targetValue = if (checked) colors.outlineVariant.copy(alpha = 0f) else colors.outlineVariant,
		animationSpec = GenreChipColorSpec,
		label = "genreStroke",
	)
	val contentColor = if (checked) colors.onSecondaryContainer else colors.onSurface
	val clipShapePath = remember { Path() }

	Box(
		modifier = Modifier
			.height(chipHeight)
			.widthIn(min = GenreMinChipWidth)
			.drawWithContent {
				if (pulseValue.isNaN() || check.isNaN()) return@drawWithContent
				val r = corner.toPx().coerceIn(0f, size.minDimension / 2f)
				clipShapePath.rewind()
				clipShapePath.addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(r, r)))
				clipPath(clipShapePath) {
					drawRoundRect(color = container, cornerRadius = CornerRadius(r, r))
					this@drawWithContent.drawContent()
				}
				if (stroke.alpha > 0f) {
					val sw = 1.dp.toPx()
					val half = sw / 2f
					val sr = (r - half).coerceAtLeast(0f)
					drawRoundRect(
						color = stroke,
						topLeft = Offset(half, half),
						size = Size((size.width - sw).coerceAtLeast(0f), (size.height - sw).coerceAtLeast(0f)),
						cornerRadius = CornerRadius(sr, sr),
						style = Stroke(sw),
					)
				}
			}
			.combinedClickable(
				interactionSource = interactionSource,
				indication = ripple(),
				hapticFeedbackEnabled = false,
				role = if (onLongClick != null) Role.Checkbox else Role.Button,
				onClick = onClick,
				onLongClick = onLongClick,
			)
			.then(
				if (onLongClick != null) {
					Modifier.semantics { toggleableState = ToggleableState(checked) }
				} else {
					Modifier
				},
			),
		contentAlignment = Alignment.Center,
	) {
		Row(
			modifier = Modifier.layout { measurable, constraints ->
				val placeable = measurable.measure(constraints)
				val extraPx = (GenreClickExpandWidth.toPx() * pulseValue).roundToInt()
				val totalWidth = (placeable.width + extraPx).coerceAtLeast(0)
				layout(totalWidth, placeable.height) {
					placeable.placeRelative(extraPx / 2, 0)
				}
			},
			verticalAlignment = Alignment.CenterVertically,
		) {
			val leadingProgress = if (hasIcon) 1f else check.coerceIn(0f, 1f)
			val startPad = lerpDp(16.dp, 8.dp, leadingProgress).coerceAtLeast(2.dp)
			val slotWidth = if (hasIcon) GenreLeadingSlot else (GenreLeadingSlot * check).coerceAtLeast(0.dp)
			val endPad = 16.dp

			Spacer(Modifier.width(startPad))
			Box(
				modifier = Modifier.layout { measurable, constraints ->
					val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
					val w = slotWidth.roundToPx().coerceAtLeast(0)
					layout(w, placeable.height) { placeable.placeRelative(0, 0) }
				},
				contentAlignment = Alignment.CenterStart,
			) {
				if (hasIcon) {
					Icon(
						painter = painterResource(leadingIcon),
						contentDescription = null,
						tint = contentColor,
						modifier = Modifier.size(18.dp),
					)
				} else {
					val checkAlpha = check.coerceIn(0f, 1f)
					if (checkAlpha > 0.001f) {
						val checkScale = check.coerceAtLeast(0f)
						Icon(
							painter = painterResource(R.drawable.ic_check),
							contentDescription = null,
							tint = contentColor.copy(alpha = contentColor.alpha * checkAlpha),
							modifier = Modifier
								.size(18.dp)
								.drawWithContent { scale(checkScale, checkScale) { this@drawWithContent.drawContent() } },
						)
					}
				}
			}
			Text(
				text = label,
				style = MaterialTheme.typography.labelLarge,
				color = contentColor,
				maxLines = 1,
				softWrap = false,
			)
			Spacer(Modifier.width(endPad))
		}
	}
}

/** Small outlined icon button that grows into a filled "Favourites ✕" tag while the search is limited to [tab]. */
@Composable
private fun ScopeTag(
	tab: NavItem,
	isActive: Boolean,
	onClick: () -> Unit,
) {
	val colors = MaterialTheme.colorScheme
	val fill by animateColorAsState(
		targetValue = if (isActive) colors.secondaryContainer else Color.Transparent,
		animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
		label = "scopeTagFill",
	)
	val outline by animateColorAsState(
		targetValue = if (isActive) Color.Transparent else colors.outlineVariant,
		animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
		label = "scopeTagOutline",
	)
	Row(
		verticalAlignment = Alignment.CenterVertically,
		modifier = Modifier
			.padding(end = 6.dp)
			.height(32.dp)
			.clip(CircleShape)
			.background(fill)
			.border(1.dp, outline, CircleShape)
			.clickable(onClick = onClick)
			.padding(horizontal = 8.dp),
	) {
		Icon(
			painter = painterResource(if (tab == NavItem.FAVORITES) R.drawable.ic_heart else R.drawable.ic_history),
			contentDescription = stringResource(tab.title),
			tint = if (isActive) colors.onSecondaryContainer else colors.onSurfaceVariant,
			modifier = Modifier.size(16.dp),
		)
		androidx.compose.animation.AnimatedVisibility(
			visible = isActive,
			enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()) +
				expandHorizontally(MaterialTheme.motionScheme.fastSpatialSpec()),
			exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) +
				shrinkHorizontally(MaterialTheme.motionScheme.fastSpatialSpec()),
		) {
			Row(verticalAlignment = Alignment.CenterVertically) {
				Spacer(Modifier.width(6.dp))
				Text(
					text = stringResource(tab.title),
					style = MaterialTheme.typography.labelLarge,
					color = colors.onSecondaryContainer,
					maxLines = 1,
				)
				Spacer(Modifier.width(4.dp))
				Icon(
					painter = painterResource(R.drawable.ic_close_small),
					contentDescription = stringResource(R.string.clear),
					tint = colors.onSecondaryContainer,
					modifier = Modifier.size(18.dp),
				)
			}
		}
	}
}

@Composable
private fun rememberMangaItemActions(onMangaClick: (Manga) -> Unit): MangaItemActions = remember(onMangaClick) {
	object : MangaItemActions {
		override fun onItemClick(item: MangaListModel) = onMangaClick(item.manga)
		override fun onItemLongClick(item: MangaListModel) = Unit
		override fun onReadClick(manga: Manga) = onMangaClick(manga)
	}
}

/** Library matches while the search is limited to Favourites or History, as the pages' own list cards. */
@Composable
private fun ScopedResultsList(
	items: List<MangaListModel>?,
	bottomListPad: Dp,
	imageLoader: ImageLoader,
	onMangaClick: (Manga) -> Unit,
) {
	if (items?.isEmpty() == true) {
		Text(
			text = stringResource(R.string.nothing_found),
			style = MaterialTheme.typography.bodyLarge,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
			textAlign = TextAlign.Center,
			modifier = Modifier
				.fillMaxWidth()
				.padding(top = 48.dp),
		)
		return
	}
	val actions = rememberMangaItemActions(onMangaClick)
	val list = items.orEmpty()
	val listState = rememberLazyListState()
	LazyColumn(
		state = listState,
		modifier = Modifier.fillMaxSize(),
		contentPadding = PaddingValues(
			start = ListMarginStart,
			end = ListMarginEnd,
			top = 6.dp,
			bottom = bottomListPad,
		),
		verticalArrangement = Arrangement.spacedBy(MangaCardJoinedGap),
	) {
		itemsIndexed(list, key = { _, item -> item.id }) { index, item ->
			MangaCompactCard(
				host = null,
				item = item as MangaCompactListModel,
				index = index,
				count = list.size,
				columns = 1,
				selection = 0,
				isSelecting = false,
				canDrag = false,
				isTitleTapToReadEnabled = false,
				imageLoader = imageLoader,
				actions = actions,
			)
		}
	}
	ComposeFastScroller(
		listState = listState,
		sectionTitleAt = { list.getOrNull(it)?.manga?.title },
	)
}

/** Names the group the row at [index] belongs to; rows and headers of a group share the start of their keys. */
private fun suggestionSectionTitle(
	context: Context,
	listState: LazyListState,
	index: Int,
	isTyping: Boolean,
): String? {
	val key = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.key as? String ?: return null
	val title = when {
		key.startsWith("genres_") -> R.string.genres
		key.startsWith("manga_") -> if (isTyping) R.string.search_matches else R.string.suggestions
		key == "recent_sources_header" || key.startsWith("recent_src_") -> R.string.recent_sources
		key.startsWith("recent_") -> R.string.recent_queries
		key == "sources_header" || key.startsWith("src_") -> R.string.extensions
		key == "authors_header" || key.startsWith("author_") -> R.string.authors
		key == "hints_header" || key.startsWith("hint_") -> R.string.suggested_queries
		else -> return null
	}
	return context.getString(title)
}

@Composable
private fun SuggestionMangaRow(
	items: List<Manga>,
	imageLoader: ImageLoader,
	onMangaClick: (Manga) -> Unit,
	modifier: Modifier = Modifier,
) {
	val density = LocalDensity.current
	val coverWidthPx = with(density) { SuggestionCoverWidth.roundToPx() }
	val coverHeightPx = (coverWidthPx * 18 / 13).coerceAtLeast(1)
	val coverCorner = dimensionResource(R.dimen.cover_corner_large)
	val coverShape = RoundedCornerShape(coverCorner)
	val colors = MaterialTheme.colorScheme
	val darkAccent = remember(colors.primary) { lerp(colors.primary, Color.Black, 0.86f) }
	val scrimBrush = remember(darkAccent) {
		Brush.verticalGradient(
			colorStops = arrayOf(
				0.00f to darkAccent.copy(alpha = 0.00f),
				0.30f to darkAccent.copy(alpha = 0.30f),
				0.65f to darkAccent.copy(alpha = 0.72f),
				1.00f to darkAccent.copy(alpha = 0.86f),
			),
		)
	}

	LazyRow(
		modifier = modifier.fillMaxWidth(),
		contentPadding = PaddingValues(start = ListMarginStart, end = ListMarginEnd),
		horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		items(items, key = { it.id }) { manga ->
			SuggestionMangaCard(
				manga = manga,
				coverWidthPx = coverWidthPx,
				coverHeightPx = coverHeightPx,
				shape = coverShape,
				scrimBrush = scrimBrush,
				imageLoader = imageLoader,
				onClick = { onMangaClick(manga) },
			)
		}
	}
}

@Composable
private fun SuggestionMangaCard(
	manga: Manga,
	coverWidthPx: Int,
	coverHeightPx: Int,
	shape: Shape,
	scrimBrush: Brush,
	imageLoader: ImageLoader,
	onClick: () -> Unit,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val interactionSource = remember { MutableInteractionSource() }
	val isPressed by interactionSource.collectIsPressedAsState()
	val scale by animateFloatAsState(
		targetValue = if (isPressed) 0.96f else 1f,
		animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
		label = "suggMangaScale",
	)
	Box(
		modifier = Modifier
			.width(SuggestionCoverWidth)
			.aspectRatio(SuggestionCoverAspectRatio)
			.graphicsLayer {
				scaleX = scale
				scaleY = scale
			}
			.clip(shape)
			.background(colors.surfaceContainer)
			.clickable(
				interactionSource = interactionSource,
				indication = ripple(color = Color.White),
				onClick = onClick,
			),
	) {
		AsyncImage(
			model = remember(manga.id, manga.coverUrl, coverWidthPx) {
				ImageRequest.Builder(context)
					.data(manga.coverUrl)
					.size(coverWidthPx, coverHeightPx)
					.mangaSourceExtra(manga.source)
					.stableMangaCoverKey(manga, manga.coverUrl)
					.coverCrossfade(context)
					.build()
			},
			imageLoader = imageLoader,
			contentDescription = manga.title,
			contentScale = ContentScale.Crop,
			modifier = Modifier.fillMaxSize(),
		)
		Box(
			modifier = Modifier
				.align(Alignment.BottomCenter)
				.fillMaxWidth()
				.height(74.dp)
				.background(scrimBrush),
		)
		Text(
			text = manga.title,
			style = MaterialTheme.typography.labelMedium.copy(
				fontSize = 12.sp,
				lineHeight = 14.sp,
				shadow = Shadow(
					color = Color(0x80000000),
					offset = Offset(0f, 1f),
					blurRadius = 3f,
				),
			),
			color = Color.White,
			maxLines = 2,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier
				.align(Alignment.BottomStart)
				.fillMaxWidth()
				.padding(horizontal = 8.dp, vertical = 7.dp),
		)
	}
}

@Composable
private fun RecentQueryRow(
	query: String,
	index: Int,
	count: Int,
	onSubmit: () -> Unit,
	onInsert: () -> Unit,
	onDelete: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	val interactionSource = remember { MutableInteractionSource() }
	val shape = joinedListRowShape(index, count, interactionSource)

	Row(
		modifier = modifier
			.fillMaxWidth()
			.heightIn(min = JoinedListRowMinHeight)
			.clip(shape)
			.background(colors.surfaceContainer)
			.clickable(
				interactionSource = interactionSource,
				indication = LocalIndication.current,
				onClick = onSubmit,
			)
			.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Icon(
			painter = painterResource(R.drawable.ic_history),
			contentDescription = null,
			tint = colors.onSurfaceVariant,
			modifier = Modifier.size(20.dp),
		)
		Spacer(Modifier.width(14.dp))
		Text(
			text = query,
			style = MaterialTheme.typography.bodyLarge,
			color = colors.onSurface,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier.weight(1f),
		)
		Spacer(Modifier.width(10.dp))
		// Exact grouped RowActionButton pair matching Explore's extension list rows.
		Row(
			horizontalArrangement = Arrangement.spacedBy(2.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			RowActionButton(
				icon = R.drawable.ic_search_insert,
				description = R.string.insert_search_query,
				shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp, topEnd = 6.dp, bottomEnd = 6.dp),
				onClick = onInsert,
			)
			RowActionButton(
				icon = R.drawable.ic_close,
				description = R.string.delete,
				shape = RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp, topEnd = 20.dp, bottomEnd = 20.dp),
				onClick = onDelete,
			)
		}
	}
}

@Composable
private fun QueryHintRow(
	query: String,
	index: Int,
	count: Int,
	onSubmit: () -> Unit,
	onInsert: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	val interactionSource = remember { MutableInteractionSource() }
	val shape = joinedListRowShape(index, count, interactionSource)

	Row(
		modifier = modifier
			.fillMaxWidth()
			.heightIn(min = JoinedListRowMinHeight)
			.clip(shape)
			.background(colors.surfaceContainer)
			.clickable(
				interactionSource = interactionSource,
				indication = LocalIndication.current,
				onClick = onSubmit,
			)
			.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Icon(
			painter = painterResource(R.drawable.ic_suggestion),
			contentDescription = null,
			tint = colors.primary,
			modifier = Modifier.size(20.dp),
		)
		Spacer(Modifier.width(14.dp))
		Text(
			text = query,
			style = MaterialTheme.typography.bodyLarge,
			color = colors.onSurface,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier.weight(1f),
		)
		Spacer(Modifier.width(10.dp))
		RowActionButton(
			icon = R.drawable.ic_search_insert,
			description = R.string.insert_search_query,
			onClick = onInsert,
		)
	}
}

@Composable
private fun AuthorSuggestionRow(
	author: String,
	index: Int,
	count: Int,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	val interactionSource = remember { MutableInteractionSource() }
	val shape = joinedListRowShape(index, count, interactionSource)

	Row(
		modifier = modifier
			.fillMaxWidth()
			.heightIn(min = JoinedListRowMinHeight)
			.clip(shape)
			.background(colors.surfaceContainer)
			.clickable(
				interactionSource = interactionSource,
				indication = LocalIndication.current,
				onClick = onClick,
			)
			.padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Box(
			modifier = Modifier
				.size(34.dp)
				.background(colors.secondaryContainer, CircleShape),
			contentAlignment = Alignment.Center,
		) {
			Icon(
				painter = painterResource(R.drawable.ic_search_kind_author),
				contentDescription = null,
				tint = colors.onSecondaryContainer,
				modifier = Modifier.size(18.dp),
			)
		}
		Spacer(Modifier.width(14.dp))
		Text(
			text = author,
			style = MaterialTheme.typography.bodyLarge,
			color = colors.onSurface,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier.weight(1f),
		)
		Icon(
			painter = painterResource(R.drawable.ic_chevron_right),
			contentDescription = null,
			tint = colors.onSurfaceVariant,
			modifier = Modifier.size(20.dp),
		)
	}
}

@Composable
private fun SearchSourceSuggestionRow(
	source: MangaSource,
	index: Int,
	count: Int,
	imageLoader: ImageLoader,
	actionIcon: Int,
	actionDescription: Int,
	onClick: () -> Unit,
	onActionClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val interactionSource = remember { MutableInteractionSource() }
	val shape = joinedListRowShape(index, count, interactionSource)
	val title = remember(context, source) { source.getTitle(context) }
	val summary = remember(context, source) { source.getSummary(context).orEmpty() }

	Row(
		modifier = modifier
			.fillMaxWidth()
			.heightIn(min = JoinedListRowMinHeight)
			.clip(shape)
			.background(colors.surfaceContainer)
			.clickable(
				interactionSource = interactionSource,
				indication = LocalIndication.current,
				onClick = onClick,
			)
			.padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		SourceFavicon(
			source = source,
			imageLoader = imageLoader,
			shape = RoundedCornerShape(10.dp),
			modifier = Modifier.size(36.dp),
		)
		Column(
			modifier = Modifier
				.weight(1f)
				.padding(horizontal = 12.dp),
		) {
			Text(
				text = title,
				style = MaterialTheme.typography.titleSmall,
				color = colors.onSurface,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
			if (summary.isNotEmpty()) {
				Text(
					text = summary,
					style = MaterialTheme.typography.bodySmall,
					color = colors.onSurfaceVariant,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
		}
		RowActionButton(
			icon = actionIcon,
			description = actionDescription,
			onClick = onActionClick,
		)
	}
}

@Composable
private fun SuggestionErrorRow(
	error: Throwable,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	Row(
		modifier = modifier
			.fillMaxWidth()
			.clip(RoundedCornerShape(16.dp))
			.background(colors.errorContainer.copy(alpha = 0.6f))
			.padding(horizontal = 14.dp, vertical = 10.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Icon(
			painter = painterResource(R.drawable.ic_error_small),
			contentDescription = null,
			tint = colors.onErrorContainer,
			modifier = Modifier.size(18.dp),
		)
		Text(
			text = error.getDisplayMessage(context.resources),
			style = MaterialTheme.typography.bodySmall,
			color = colors.onErrorContainer,
		)
	}
}
