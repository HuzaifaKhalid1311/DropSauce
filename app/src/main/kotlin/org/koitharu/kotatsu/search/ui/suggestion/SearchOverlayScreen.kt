package org.koitharu.kotatsu.search.ui.suggestion

import android.graphics.Rect as AndroidRect
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp as lerpFloat
import coil3.ImageLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.parser.MangaLinkResolver
import org.koitharu.kotatsu.core.ui.compose.topBarIconColor
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.core.prefs.NavItem
import org.koitharu.kotatsu.list.ui.compose.MangaDetailedCard
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.main.ui.topbar.SearchPillLabel
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.search.domain.SearchKind
import org.koitharu.kotatsu.search.ui.ActiveSearchBarHeight
import org.koitharu.kotatsu.search.ui.SearchSectionHeader
import kotlin.math.roundToInt

private val SearchOverlayMaxWidth = 840.dp

// Emphasized curves for in-overlay state transitions (empty <-> typing, trailing icons).
internal val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
internal val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)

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
				SearchPillLabel(
					tint = inactiveHintTint,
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
						},
				)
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
					imageLoader = imageLoader,
					onToggleTag = onToggleTag,
					onLongClickTag = onRemoveTagClick,
					onAddTagClick = onAddTagClick,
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
				SearchSectionHeader(title = stringResource(R.string.suggestions))
			}
			item(key = "manga_strip") {
				SuggestionMangaRow(uiState.manga, imageLoader, onMangaClick)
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
					modifier = Modifier.animateItem(),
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
					onSubmitQuery = onSubmitQuery,
					onInsertQuery = onInsertQuery,
					onRemoveQuery = onRemoveQuery,
					modifier = Modifier
						.suggestionPadding(index, count)
						.animateItem(),
				)
			}
		}

		if (uiState.recentSources.isNotEmpty()) {
			item(key = "recent_sources_header") {
				SearchSectionHeader(
					title = stringResource(R.string.recent_sources),
					modifier = Modifier.animateItem(),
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
						.suggestionPadding(index, count)
						.animateItem(),
				)
			}
		}

		errorRows(uiState.errors)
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
				)
			}
			item(key = "manga_strip") {
				SuggestionMangaRow(uiState.manga, imageLoader, onMangaClick)
			}
		}

		if (uiState.matchingSources.isNotEmpty()) {
			item(key = "sources_header") {
				SearchSectionHeader(
					title = stringResource(R.string.extensions),
					count = uiState.matchingSources.size,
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
					modifier = Modifier.suggestionPadding(index, count),
				)
			}
		}

		if (uiState.authors.isNotEmpty()) {
			item(key = "authors_header") {
				SearchSectionHeader(title = stringResource(R.string.authors))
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
					modifier = Modifier.suggestionPadding(index, count),
				)
			}
		}

		val recentQueries = uiState.recentQueries
		val queryHints = uiState.queryHints.filterNot { hint ->
			recentQueries.any { it.equals(hint, ignoreCase = true) }
		}
		if (recentQueries.isNotEmpty()) {
			item(key = "recent_queries_header") {
				SearchSectionHeader(title = stringResource(R.string.recent_queries))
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
					onSubmitQuery = onSubmitQuery,
					onInsertQuery = onInsertQuery,
					onRemoveQuery = onRemoveQuery,
					modifier = Modifier.suggestionPadding(index, count),
				)
			}
		}

		if (queryHints.isNotEmpty()) {
			item(key = "hints_header") {
				SearchSectionHeader(title = stringResource(R.string.suggested_queries))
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
					modifier = Modifier.suggestionPadding(index, count),
				)
			}
		}

		errorRows(uiState.errors)
	}
	val context = LocalContext.current
	ComposeFastScroller(
		listState = listState,
		sectionTitleAt = { suggestionSectionTitle(context, listState, it, isTyping = true) },
	)
}
