package org.koitharu.kotatsu.favourites.ui.list

import android.content.Context
import android.graphics.Rect as AndroidRect
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.model.unwrap
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.ui.model.ExtensionFilter
import org.koitharu.kotatsu.mihon.model.MihonMangaSource
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import kotlin.math.roundToInt

private val PopupMaxWidth = 320.dp
private val PopupMinWidth = 188.dp
private val PopupCorner = 24.dp
private val PopupEdgeMargin = 12.dp
private val PopupAnchorGap = 4.dp
// ~6.5 rows visible so long lists read as scrollable without taking over the screen.
private val PopupListMaxHeight = 290.dp

/**
 * Anchored mini M3 Expressive Compose popup for filtering favourites by extension.
 * Sizes its width to the actual extension titles, renders a clean checkbox list matching
 * DropSauce's ExpressiveMenu style, blooms directly from the funnel chip, and applies toggles live.
 */
fun showFavouritesExtensionFilterPopup(
	anchorView: View,
	anchorBounds: AndroidRect,
	initialFilter: ExtensionFilter,
	pageStateFlow: StateFlow<FavouritesPageState>,
	imageLoader: ImageLoader,
	onOptionChanged: (ListFilterOption.Source, Boolean) -> Unit,
	onReset: (Collection<ListFilterOption.Source>) -> Unit,
) {
	val root = anchorView.rootView as? ViewGroup ?: return
	if (!anchorView.isAttachedToWindow) return

	val safeInsets = ViewCompat.getRootWindowInsets(anchorView)?.getInsets(
		WindowInsetsCompat.Type.systemBars() or
			WindowInsetsCompat.Type.displayCutout() or
			WindowInsetsCompat.Type.ime(),
	)
	val safeArea = safeInsets?.let { AndroidRect(it.left, it.top, it.right, it.bottom) } ?: AndroidRect()
	val resolvedAnchor = if (anchorBounds.isEmpty) {
		val loc = IntArray(2).also { anchorView.getLocationInWindow(it) }
		AndroidRect(loc[0], loc[1], loc[0] + anchorView.width, loc[1] + anchorView.height)
	} else {
		anchorBounds
	}

	val overlay = ComposeView(anchorView.context).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
	}
	overlay.setContent {
		DropSauceTheme {
			ExtensionFilterPopupOverlay(
				anchor = resolvedAnchor,
				safeArea = safeArea,
				initialFilter = initialFilter,
				pageStateFlow = pageStateFlow,
				imageLoader = imageLoader,
				onOptionChanged = onOptionChanged,
				onReset = onReset,
				onClosed = {
					overlay.post {
						(overlay.parent as? ViewGroup)?.removeView(overlay)
					}
				},
			)
		}
	}
	root.addView(overlay, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ExtensionFilterPopupOverlay(
	anchor: AndroidRect,
	safeArea: AndroidRect,
	initialFilter: ExtensionFilter,
	pageStateFlow: StateFlow<FavouritesPageState>,
	imageLoader: ImageLoader,
	onOptionChanged: (ListFilterOption.Source, Boolean) -> Unit,
	onReset: (Collection<ListFilterOption.Source>) -> Unit,
	onClosed: () -> Unit,
) {
	val density = LocalDensity.current
	val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
	val colors = MaterialTheme.colorScheme
	val haptic = rememberHapticEffect()
	val scope = rememberCoroutineScope()

	val pageState by pageStateFlow.collectAsState()
	val liveFilter = remember(pageState.quickFilter) {
		pageState.quickFilter?.items?.firstNotNullOfOrNull { it.data as? ExtensionFilter }
	} ?: initialFilter

	var selectedNames by remember {
		mutableStateOf<Set<String>>(initialFilter.selectedOptions.map { it.mangaSource.name }.toSet())
	}
	var syncedAfterLoad by remember { mutableStateOf(initialFilter.options.isNotEmpty()) }
	LaunchedEffect(liveFilter.options.isNotEmpty()) {
		if (!syncedAfterLoad && liveFilter.options.isNotEmpty()) {
			syncedAfterLoad = true
			selectedNames = liveFilter.selectedOptions.map { it.mangaSource.name }.toSet()
		}
	}

	val progress = remember { Animatable(0f) }
	var isClosing by remember { mutableStateOf(false) }

	LaunchedEffect(Unit) {
		progress.animateTo(1f, spring(dampingRatio = 0.82f, stiffness = 700f))
	}

	fun dismiss() {
		if (isClosing) return
		isClosing = true
		scope.launch {
			progress.animateTo(0f, tween(durationMillis = 120))
			onClosed()
		}
	}

	BackHandler(enabled = !isClosing, onBack = ::dismiss)

	val marginPx = with(density) { PopupEdgeMargin.toPx() }
	val gapPx = with(density) { PopupAnchorGap.toPx() }
	val originHolder = remember { arrayOf(Offset.Zero) }
	var overlayW by remember { mutableIntStateOf(0) }
	var overlayH by remember { mutableIntStateOf(0) }
	val cardRectHolder = remember { arrayOf(AndroidRect()) }

	val safeLeft = safeArea.left + marginPx
	val safeRight = (overlayW - safeArea.right - marginPx).coerceAtLeast(safeLeft + 1f)
	val safeTop = safeArea.top + marginPx
	val safeBottom = (overlayH - safeArea.bottom - marginPx).coerceAtLeast(safeTop + 1f)
	val availWidthDp = if (overlayW > 0) {
		with(density) { (safeRight - safeLeft).toDp() }.coerceAtMost(PopupMaxWidth).coerceAtLeast(PopupMinWidth)
	} else {
		PopupMaxWidth
	}

	val localAnchorTop = anchor.top - originHolder[0].y
	val localAnchorBottom = anchor.bottom - originHolder[0].y
	val spaceBelow = (safeBottom - (localAnchorBottom + gapPx)).coerceAtLeast(0f)
	val spaceAbove = ((localAnchorTop - gapPx) - safeTop).coerceAtLeast(0f)
	val openBelow = spaceBelow >= spaceAbove || spaceBelow >= with(density) { 200.dp.toPx() }
	val maxListHeightDp = if (overlayH > 0) {
		val verticalSpace = if (openBelow) spaceBelow else spaceAbove
		val reservedPx = with(density) { 112.dp.toPx() }
		with(density) { (verticalSpace - reservedPx).coerceAtLeast(96.dp.toPx()).toDp() }
			.coerceAtMost(PopupListMaxHeight)
	} else {
		PopupListMaxHeight
	}

	val pivotX = if (isRtl) 0.9f else 0.1f
	val pivotY = if (openBelow) 0f else 1f

	Box(
		modifier = Modifier
			.fillMaxSize()
			.onSizeChanged {
				overlayW = it.width
				overlayH = it.height
			}
			.onGloballyPositioned { coords ->
				originHolder[0] = coords.positionInWindow()
			}
			.pointerInput(Unit) {
				awaitEachGesture {
					val down = awaitFirstDown(requireUnconsumed = false)
					val card = cardRectHolder[0]
					val x = down.position.x.roundToInt()
					val y = down.position.y.roundToInt()
					if (!card.contains(x, y)) {
						down.consume()
						dismiss()
					}
				}
			},
	) {
		Box(
			modifier = Modifier
				.layout { measurable, constraints ->
					val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
					layout(placeable.width, placeable.height) {
						val origin = originHolder[0]
						val anchorStartX = if (isRtl) {
							anchor.right - origin.x - placeable.width
						} else {
							anchor.left - origin.x
						}
						val maxX = (safeRight - placeable.width).coerceAtLeast(safeLeft)
						val x = anchorStartX.coerceIn(safeLeft, maxX).roundToInt()

						val preferredY = if (openBelow) {
							(anchor.bottom - origin.y + gapPx)
						} else {
							(anchor.top - origin.y - gapPx - placeable.height)
						}
						val maxY = (safeBottom - placeable.height).coerceAtLeast(safeTop)
						val y = preferredY.coerceIn(safeTop, maxY).roundToInt()

						cardRectHolder[0] = AndroidRect(x, y, x + placeable.width, y + placeable.height)
						placeable.place(x, y)
					}
				}
				.graphicsLayer {
					val p = progress.value.coerceIn(0f, 1f)
					val s = 0.86f + 0.14f * p
					scaleX = s
					scaleY = s
					alpha = p
					transformOrigin = TransformOrigin(pivotX, pivotY)
				},
		) {
			Surface(
				shape = RoundedCornerShape(PopupCorner),
				color = colors.surfaceContainer,
				border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.55f)),
				shadowElevation = 8.dp,
			) {
				// IntrinsicSize.Max sizes the popup tightly to its widest checkbox row, clamped within safe width.
				Column(
					modifier = Modifier
						.width(IntrinsicSize.Max)
						.widthIn(min = PopupMinWidth, max = availWidthDp)
						.padding(top = 12.dp, bottom = 10.dp),
				) {
					Text(
						text = stringResource(R.string.extension_filters),
						style = MaterialTheme.typography.titleSmall,
						fontWeight = FontWeight.SemiBold,
						color = colors.onSurfaceVariant,
						maxLines = 1,
						softWrap = false,
						overflow = TextOverflow.Ellipsis,
						modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
					)

					if (liveFilter.options.isEmpty()) {
						Box(
							modifier = Modifier
								.fillMaxWidth()
								.padding(vertical = 20.dp),
							contentAlignment = Alignment.Center,
						) {
							LoadingIndicator()
						}
					} else {
						Column(
							modifier = Modifier
								.fillMaxWidth()
								.heightIn(max = maxListHeightDp)
								.verticalScroll(rememberScrollState()),
						) {
							liveFilter.options.forEach { option ->
								val name = option.mangaSource.name
								val isChecked = name in selectedNames
								ExtensionCheckboxRow(
									option = option,
									isChecked = isChecked,
									imageLoader = imageLoader,
									onClick = {
										val next = !isChecked
										haptic(if (next) HapticEffect.TOGGLE_ON else HapticEffect.TOGGLE_OFF)
										selectedNames = if (next) selectedNames + name else selectedNames - name
										onOptionChanged(option, next)
									},
								)
							}
						}
					}

					Spacer(Modifier.height(6.dp))

					FilledTonalButton(
						onClick = {
							haptic(HapticEffect.TOGGLE_OFF)
							selectedNames = emptySet()
							onReset(liveFilter.options)
						},
						enabled = selectedNames.isNotEmpty(),
						shapes = ButtonDefaults.shapes(),
						modifier = Modifier
							.fillMaxWidth()
							.padding(horizontal = 12.dp)
							.height(40.dp),
					) {
						Text(
							text = stringResource(R.string.reset),
							style = MaterialTheme.typography.labelLarge,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
						)
					}
				}
			}
		}
	}
}

@Composable
private fun ExtensionCheckboxRow(
	option: ListFilterOption.Source,
	isChecked: Boolean,
	imageLoader: ImageLoader,
	onClick: () -> Unit,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val title = remember(context, option) { option.getPopupTitle(context) }
	val iconCorner = dimensionResource(R.dimen.chip_icon_corner)
	val iconPx = with(LocalDensity.current) { 20.dp.roundToPx() }
	val fallback = painterResource(option.iconResId)

	Row(
		modifier = Modifier
			.fillMaxWidth()
			.heightIn(min = 44.dp)
			.padding(horizontal = 6.dp)
			.clip(RoundedCornerShape(14.dp))
			.clickable(
				role = Role.Checkbox,
				onClick = onClick,
			)
			.semantics {
				toggleableState = if (isChecked) ToggleableState.On else ToggleableState.Off
			}
			.padding(horizontal = 10.dp, vertical = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		AsyncImage(
			model = remember(option.mangaSource) {
				ImageRequest.Builder(context)
					.data(option.getIconData())
					.size(iconPx)
					.build()
			},
			imageLoader = imageLoader,
			contentDescription = null,
			placeholder = fallback,
			error = fallback,
			fallback = fallback,
			modifier = Modifier
				.size(20.dp)
				.clip(RoundedCornerShape(iconCorner)),
		)
		Spacer(Modifier.width(12.dp))
		Text(
			text = title,
			style = MaterialTheme.typography.bodyMedium,
			fontWeight = if (isChecked) FontWeight.SemiBold else FontWeight.Normal,
			color = if (isChecked) colors.primary else colors.onSurface,
			maxLines = 1,
			softWrap = false,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier.weight(1f),
		)
		Spacer(Modifier.width(12.dp))
		Checkbox(
			checked = isChecked,
			onCheckedChange = null,
			modifier = Modifier.size(20.dp),
		)
	}
}

private fun ListFilterOption.Source.getPopupTitle(context: Context): String {
	return when (val source = mangaSource.unwrap()) {
		is MihonMangaSource -> if (source.hasLanguageSuffix) {
			"${source.displayName} (${source.languageDisplayName})"
		} else {
			source.displayName
		}

		else -> mangaSource.getTitle(context)
	}
}
