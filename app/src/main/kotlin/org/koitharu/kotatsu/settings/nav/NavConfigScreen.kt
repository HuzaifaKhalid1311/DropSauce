package org.koitharu.kotatsu.settings.nav

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.NavItem
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.ui.util.RoundedTopShape
import org.koitharu.kotatsu.main.ui.MainNavigationDelegate
import org.koitharu.kotatsu.main.ui.nav.rememberAnyDrawablePainter
import org.koitharu.kotatsu.settings.compose.SettingsWarningTip
import org.koitharu.kotatsu.settings.reader.DragHandle

@Composable
internal fun NavConfigScreen(
	viewModel: NavConfigViewModel,
	listState: LazyListState,
	isDetail: Boolean,
	onAddClick: () -> Unit,
) {
	val scope = rememberCoroutineScope()
	var dragged by remember { mutableStateOf<NavItem?>(null) }
	var isHeld by remember { mutableStateOf(false) }
	// Where the dragged row is drawn. Its own place in the list changes under it as the others make room.
	var dragTop by remember { mutableFloatStateOf(0f) }
	var settling by remember { mutableStateOf<Job?>(null) }

	fun slotOf(item: NavItem?) = listState.layoutInfo.visibleItemsInfo.find { it.key == item?.name }

	// A row trades places once the dragged one has gone all the way past it, whatever their heights.
	fun reorder() {
		val slot = slotOf(dragged) ?: return
		val items = viewModel.items
		if (items.getOrNull(slot.index) != dragged) return // the last move isn't laid out yet
		val rows = listState.layoutInfo.visibleItemsInfo.filter { it.index < items.size }
		val target = rows.lastOrNull { it.index > slot.index && it.offset + it.size < dragTop + slot.size }
			?: rows.firstOrNull { it.index < slot.index && it.offset > dragTop }
			?: return
		// Or the list would follow its first row to the new place
		listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
		viewModel.reorder(slot.index, target.index)
	}

	// Scrolls while a row is held against the top or bottom edge
	LaunchedEffect(isHeld) {
		while (isHeld) {
			withFrameMillis { }
			val slot = slotOf(dragged)
			if (slot == null) { // removed with another finger, so its handle never reports the end
				isHeld = false
				dragged = null
				break
			}
			val info = listState.layoutInfo
			val pastEnd = dragTop + slot.size - (info.viewportEndOffset - info.afterContentPadding)
			val overshoot = if (dragTop < 0f) dragTop else pastEnd.coerceAtLeast(0f)
			if (overshoot != 0f) {
				listState.scrollBy(overshoot.coerceIn(-slot.size / 8f, slot.size / 8f))
				reorder()
			}
		}
	}

	val bars = WindowInsets.systemBars.union(WindowInsets.displayCutout)
	val rowPadding = Modifier.padding(start = ListMarginStart, end = ListMarginEnd)
	LazyColumn(
		state = listState,
		contentPadding = bars.only(WindowInsetsSides.Bottom).asPaddingValues(),
		modifier = Modifier
			.fillMaxSize()
			.windowInsetsPadding(bars.only(if (isDetail) WindowInsetsSides.End else WindowInsetsSides.Horizontal))
			.clip(RoundedTopShape(dimensionResource(R.dimen.tile_corner), ListMarginStart, ListMarginEnd))
			.nestedScroll(rememberNestedScrollInteropConnection()),
	) {
		items(viewModel.items, key = { it.name }) { item ->
			val isDragged = item == dragged
			NavItemRow(
				item = item,
				hint = viewModel.getUnavailabilityHint(item),
				onRemoveClick = { viewModel.removeItem(item) },
				onDragStart = {
					slotOf(item)?.let { slot ->
						settling?.cancel()
						dragTop = slot.offset.toFloat()
						dragged = item
						isHeld = true
					}
				},
				onDrag = { dy ->
					if (item == dragged) {
						dragTop += dy
						reorder()
					}
				},
				onDragEnd = {
					if (item == dragged) {
						isHeld = false
						settling = scope.launch {
							val from = dragTop
							animate(0f, 1f, animationSpec = tween(250)) { progress, _ ->
								slotOf(item)?.let { dragTop = lerp(from, it.offset.toFloat(), progress) }
							}
							dragged = null
						}
					}
				},
				modifier = (if (isDragged) Modifier.animateItem(placementSpec = null) else Modifier.animateItem())
					.zIndex(if (isDragged) 1f else 0f)
					.graphicsLayer {
						translationY = if (isDragged) slotOf(item)?.let { dragTop - it.offset } ?: 0f else 0f
					}
					.then(rowPadding)
					.padding(vertical = 3.dp),
			)
		}
		item(key = "add") {
			AddRow(
				canAdd = viewModel.items.size < MainNavigationDelegate.MAX_ITEM_COUNT,
				onClick = onAddClick,
				modifier = Modifier.animateItem().then(rowPadding),
			)
		}
		if (viewModel.items.size > MainNavigationDelegate.COMFORTABLE_ITEM_COUNT) {
			item(key = "tip") {
				SettingsWarningTip(
					title = R.string.nav_items_many_title,
					text = R.string.nav_items_many_text,
					modifier = Modifier.animateItem().then(rowPadding).padding(vertical = 8.dp),
				)
			}
		}
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NavItemRow(
	item: NavItem,
	hint: Int,
	onRemoveClick: () -> Unit,
	onDragStart: () -> Unit,
	onDrag: (Float) -> Unit,
	onDragEnd: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	Column(
		modifier = modifier
			.fillMaxWidth()
			.background(colors.surfaceContainer, RoundedCornerShape(dimensionResource(R.dimen.tile_corner)))
			.padding(start = 20.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
	) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Icon(rememberAnyDrawablePainter(item.icon), contentDescription = null, modifier = Modifier.size(24.dp))
			Text(
				text = stringResource(item.title),
				style = MaterialTheme.typography.bodyLarge,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier
					.weight(1f)
					.padding(start = 16.dp)
					.semantics { if (hint != 0) disabled() },
			)
			val remove = stringResource(R.string.remove)
			TooltipBox(
				positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
				tooltip = { PlainTooltip { Text(remove) } },
				state = rememberTooltipState(),
			) {
				IconButton(onClick = onRemoveClick, modifier = Modifier.size(40.dp)) {
					Icon(painterResource(R.drawable.ic_delete), remove, Modifier.size(20.dp), tint = colors.error)
				}
			}
			val reorder = stringResource(R.string.reorder)
			Box(
				Modifier
					.size(40.dp)
					.pointerHoverIcon(PointerIcon(android.view.PointerIcon.TYPE_GRAB))
					.semantics { contentDescription = reorder },
			) {
				DragHandle(onDragStart, onDrag, onDragEnd)
			}
		}
		if (hint != 0) {
			Text(stringResource(hint), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
		}
	}
}

@Composable
private fun AddRow(canAdd: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
	Row(
		modifier = modifier
			.fillMaxWidth()
			.clickable(enabled = canAdd, onClick = onClick)
			.heightIn(min = 48.dp)
			.padding(8.dp),
		horizontalArrangement = Arrangement.spacedBy(16.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(24.dp))
		Text(
			text = stringResource(if (canAdd) R.string.add else R.string.items_limit_exceeded),
			style = MaterialTheme.typography.bodyLarge,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
		)
	}
}
