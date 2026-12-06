package org.koitharu.kotatsu.favourites.ui.list

import android.content.Context
import android.graphics.Rect as AndroidRect
import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.flow.StateFlow
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.model.unwrap
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.ui.compose.AnchoredCheckboxFilterPopup
import org.koitharu.kotatsu.list.ui.compose.FilterPopupCheckboxRow
import org.koitharu.kotatsu.list.ui.compose.showAnchoredFilterOverlay
import org.koitharu.kotatsu.list.ui.model.ExtensionFilter
import org.koitharu.kotatsu.mihon.model.MihonMangaSource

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
	showAnchoredFilterOverlay(anchorView, anchorBounds) { anchor, safeArea, onClosed ->
		ExtensionFilterPopupOverlay(
			anchor = anchor,
			safeArea = safeArea,
			initialFilter = initialFilter,
			pageStateFlow = pageStateFlow,
			imageLoader = imageLoader,
			onOptionChanged = onOptionChanged,
			onReset = onReset,
			onClosed = onClosed,
		)
	}
}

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
	val context = LocalContext.current
	val haptic = rememberHapticEffect()
	val iconCorner = dimensionResource(R.dimen.chip_icon_corner)
	val iconPx = with(LocalDensity.current) { 20.dp.roundToPx() }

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

	AnchoredCheckboxFilterPopup(
		anchor = anchor,
		safeArea = safeArea,
		titleResId = R.string.extension_filters,
		isLoading = liveFilter.options.isEmpty(),
		resetEnabled = selectedNames.isNotEmpty(),
		onResetClick = {
			selectedNames = emptySet()
			onReset(liveFilter.options)
		},
		onClosed = onClosed,
	) { maxListHeight ->
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.heightIn(max = maxListHeight)
				.verticalScroll(rememberScrollState())
				.padding(horizontal = 12.dp),
		) {
			val count = liveFilter.options.size
			liveFilter.options.forEachIndexed { index, option ->
				val name = option.mangaSource.name
				val isChecked = name in selectedNames
				val title = remember(context, option) { option.getPopupTitle(context) }
				val fallback = painterResource(option.iconResId)
				FilterPopupCheckboxRow(
					index = index,
					count = count,
					title = title,
					isChecked = isChecked,
					onClick = {
						val next = !isChecked
						haptic(if (next) HapticEffect.TOGGLE_ON else HapticEffect.TOGGLE_OFF)
						selectedNames = if (next) selectedNames + name else selectedNames - name
						onOptionChanged(option, next)
					},
					leading = {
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
					},
				)
			}
		}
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
