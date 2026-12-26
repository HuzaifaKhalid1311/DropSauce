package org.koitharu.kotatsu.settings.sources.catalog.stores

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.CaptchaHandler.Companion.suppressCaptchaErrors
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.ui.util.RoundedTopShape
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.copyToClipboard
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.search.ui.TonalActionItem
import org.koitharu.kotatsu.settings.compose.PlainInfoSettingsItem
import org.koitharu.kotatsu.settings.reader.DragHandle
import org.koitharu.kotatsu.settings.reader.rememberReorderSlide
import org.koitharu.kotatsu.settings.sources.catalog.CatalogActions
import org.koitharu.kotatsu.settings.sources.catalog.ExtensionStoreKind
import org.koitharu.kotatsu.settings.sources.catalog.ExtensionStoreState
import org.koitharu.kotatsu.settings.sources.catalog.StoreHealth
import org.koitharu.kotatsu.settings.sources.catalog.extensionStoreDisplayLabels
import org.koitharu.kotatsu.settings.sources.catalog.extensionStoreKind
import kotlin.math.roundToInt

@Composable
internal fun ExtensionStoresScreen(
	viewModel: ExtensionStoresViewModel,
	imageLoader: ImageLoader,
	bottomInset: Dp,
	onEdit: (ExtensionStoreState?) -> Unit,
	onRemove: (ExtensionStoreState) -> Unit,
	onOpenLink: (String) -> Unit,
) {
	val stores by viewModel.stores.collectAsStateWithLifecycle()
	val labels = remember(stores) { extensionStoreDisplayLabels(stores.map { it.store }) }
	val scope = rememberCoroutineScope()
	val scroll = rememberScrollState()
	val context = LocalContext.current
	val wide = LocalConfiguration.current.screenWidthDp >= 600
	val tileCorner = dimensionResource(R.dimen.tile_corner)
	val tileShape = RoundedCornerShape(tileCorner)
	val bottomClearance = with(LocalDensity.current) { bottomInset.toPx() }
	val haptic = rememberHapticEffect()
	val ids = remember(stores) { stores.map { it.store.id } }
	// Only preview the move until the handle is released. A health refresh can replace
	// individual records during a drag without changing their IDs.
	var from by remember(ids) { mutableIntStateOf(-1) }
	var to by remember(ids) { mutableIntStateOf(-1) }
	var offset by remember { mutableFloatStateOf(0f) }
	var pitch by remember { mutableFloatStateOf(0f) }
	fun drag(dy: Float) {
		if (to < 0 || pitch <= 0f) return
		offset += dy
		val target = (to + (offset / pitch).roundToInt()).coerceIn(ids.indices)
		if (target != to) {
			offset -= (target - to) * pitch
			to = target
			haptic(HapticEffect.LIGHT_TICK)
		}
	}
	LaunchedEffect(from, bottomClearance) {
		while (from >= 0) {
			withFrameMillis { }
			val top = to * pitch + offset - scroll.value
			val bottom = top + pitch - scroll.viewportSize + bottomClearance
			val dy = when {
				top < 0 -> top
				bottom > 0 -> bottom
				else -> continue
			}
			drag(scroll.scrollBy(dy.coerceIn(-pitch / 8, pitch / 8)))
		}
	}
	val order = remember(ids, from, to) {
		ids.indices.toMutableList().apply { if (from != to) add(to, removeAt(from)) }
	}
	Box(Modifier.fillMaxSize()) {
		Column(
			Modifier.fillMaxSize()
				.clip(RoundedTopShape(radius = tileCorner, startInset = ListMarginStart, endInset = ListMarginEnd))
				.nestedScroll(rememberNestedScrollInteropConnection())
				.verticalScroll(scroll).padding(bottom = bottomInset + 88.dp),
		) {
			order.forEachIndexed { index, original ->
				val item = stores[original]
				key(item.store.id, original) {
					val dragging = index == to
					val slide = rememberReorderSlide(index, pitch, dragging)
					val store = item.store
					val actions = buildList {
						add(TonalActionItem(R.drawable.ic_content_copy, R.string.copy_store_url) {
							context.copyToClipboard(context.getString(R.string.store_index_url), store.indexUrl)
						})
						add(TonalActionItem(R.drawable.ic_edit, R.string.edit_store) { onEdit(item) })
						add(TonalActionItem(R.drawable.ic_delete, R.string.remove_store) { onRemove(item) })
						if (item.health == StoreHealth.UNAVAILABLE) {
							add(TonalActionItem(R.drawable.ic_sync, R.string.retry) { scope.launch { viewModel.retry() } })
						}
						store.website?.takeIf(String::isNotBlank)?.let { url ->
							add(TonalActionItem(R.drawable.ic_language, R.string.website) { onOpenLink(url) })
						}
						store.discord?.takeIf(String::isNotBlank)?.let { url ->
							add(TonalActionItem(R.drawable.ic_discord, R.string.discord) { onOpenLink(url) })
						}
					}
					Row(
						modifier = Modifier.fillMaxWidth()
							.onSizeChanged { pitch = it.height.toFloat() }
							.padding(start = ListMarginStart, end = ListMarginEnd, top = 3.dp, bottom = 3.dp)
							.zIndex(if (dragging) 1f else 0f)
							.graphicsLayer {
								translationY = if (dragging) offset else slide.floatValue
								shadowElevation = if (dragging) 8.dp.toPx() else 0f
								shape = tileShape
							}
							.clip(tileShape)
							.background(MaterialTheme.colorScheme.surfaceContainer),
						verticalAlignment = Alignment.CenterVertically,
					) {
						StoreLogo(
							item = item,
							imageLoader = imageLoader,
							onClick = { onEdit(item) },
							modifier = Modifier
								.padding(start = 10.dp, top = if (wide) 8.dp else 10.dp, bottom = if (wide) 8.dp else 10.dp)
								.size(if (wide) 44.dp else 60.dp),
						)
						Column(Modifier.weight(1f).padding(top = 10.dp, bottom = if (wide) 10.dp else 2.dp)) {
							StoreDescription(item, labels[store.id] ?: store.displayName) { onEdit(item) }
							if (!wide) StoreActions(actions, Modifier.padding(start = 2.dp))
						}
						if (wide) StoreActions(actions, Modifier.padding(horizontal = 4.dp))
						if (stores.size > 1) {
							val reorder = stringResource(R.string.reorder)
							Box(Modifier.padding(end = 6.dp).pointerHoverIcon(PointerIcon(android.view.PointerIcon.TYPE_GRAB)).semantics {
								contentDescription = reorder
								progressBarRangeInfo = ProgressBarRangeInfo(index + 1f, 1f..stores.size.toFloat(), stores.size - 2)
								setProgress { position ->
									val target = (position.roundToInt() - 1).coerceIn(ids.indices)
									if (target != index) viewModel.moveStore(index, target)
									target != index
								}
							}) {
								DragHandle(
									onDragStart = {
										from = index
										to = index
										offset = 0f
										haptic(HapticEffect.GESTURE_START)
									},
									onDrag = ::drag,
									onDragEnd = {
										if (from >= 0 && from != to) viewModel.moveStore(from, to)
										from = -1
										to = -1
										haptic(HapticEffect.GESTURE_END)
									},
								)
							}
						}
					}
				}
			}
			PlainInfoSettingsItem(stringResource(R.string.stores_supported_kinds_note), icon = R.drawable.ic_info_outline)
		}
		FloatingActionButton(
			onClick = { onEdit(null) },
			modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = bottomInset + 16.dp),
		) { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.add_store)) }
	}
}

@Composable
private fun StoreActions(actions: List<TonalActionItem>, modifier: Modifier = Modifier) {
	CatalogActions(
		actions = actions,
		modifier = modifier,
		destructiveIcon = R.drawable.ic_delete,
		containerColor = Color.Transparent,
	)
}

@Composable
private fun StoreLogo(
	item: ExtensionStoreState,
	imageLoader: ImageLoader,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val (status, color) = when (item.health) {
		StoreHealth.AVAILABLE -> R.string.store_available to colorResource(R.color.common_green)
		StoreHealth.UNAVAILABLE -> R.string.store_unavailable to MaterialTheme.colorScheme.error
		StoreHealth.CHECKING -> R.string.loading_ to MaterialTheme.colorScheme.onSurfaceVariant
	}
	val description = stringResource(status)
	val context = LocalContext.current
	val iconUrl = item.store.iconUrl
	var failed by remember(iconUrl) { mutableStateOf(false) }
	val shape = MaterialTheme.shapes.medium
	Box(
		modifier = modifier.clickable(onClick = onClick),
		contentAlignment = Alignment.Center,
	) {
		if (iconUrl != null && !failed) {
			val request = remember(context, iconUrl) {
				ImageRequest.Builder(context).data(iconUrl).suppressCaptchaErrors().build()
			}
			AsyncImage(
				model = request,
				imageLoader = imageLoader,
				contentDescription = null,
				onError = { failed = true },
				contentScale = ContentScale.Crop,
				modifier = Modifier.fillMaxSize().clip(shape),
			)
		} else {
			Box(
				modifier = Modifier.fillMaxSize().clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
				contentAlignment = Alignment.Center,
			) {
				Icon(
					painter = painterResource(R.drawable.ic_storefront),
					contentDescription = null,
					tint = MaterialTheme.colorScheme.onSurfaceVariant,
					modifier = Modifier.size(24.dp),
				)
			}
		}
		Box(
			Modifier
				.align(Alignment.TopEnd)
				.offset(x = 2.dp, y = (-2).dp)
				.size(11.dp)
				.background(MaterialTheme.colorScheme.surfaceContainer, CircleShape)
				.padding(1.5.dp)
				.background(color, CircleShape)
				.semantics { contentDescription = description },
		)
	}
}

@Composable
private fun StoreDescription(
	item: ExtensionStoreState,
	label: String,
	onEdit: () -> Unit,
) {
	val kind = when (remember(item.catalog) { item.catalog.extensionStoreKind() }) {
		ExtensionStoreKind.MANGA -> stringResource(R.string.store_kind_manga)
		ExtensionStoreKind.NOVEL -> stringResource(R.string.store_kind_novel)
		ExtensionStoreKind.MIXED -> stringResource(R.string.store_kind_mixed)
		null -> null
	}
	Column(Modifier.fillMaxWidth().clickable(onClick = onEdit).padding(start = 12.dp, end = 8.dp)) {
		Text(
			text = label,
			style = MaterialTheme.typography.titleMedium,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
		)
		if (kind != null) {
			Text(
				text = "${item.catalog.size} • $kind",
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
		}
	}
}
