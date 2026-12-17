package org.koitharu.kotatsu.list.ui.compose

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow

@Composable
internal fun MangaWindowEffect(grid: LazyGridState, onVisible: (Int, Int) -> Unit) {
	val update by rememberUpdatedState(onVisible)
	LaunchedEffect(grid) {
		snapshotFlow {
			val visible = grid.layoutInfo.visibleItemsInfo
			if (visible.isEmpty()) null else grid.firstVisibleItemIndex to visible.last().index
		}.collect { bounds -> bounds?.let { update(it.first, it.second) } }
	}
}
