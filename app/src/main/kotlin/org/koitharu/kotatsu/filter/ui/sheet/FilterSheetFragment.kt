package org.koitharu.kotatsu.filter.ui.sheet

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.titleResId
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.model.titleRes
import org.koitharu.kotatsu.core.ui.sheet.SheetChip
import org.koitharu.kotatsu.core.ui.sheet.SheetChips
import org.koitharu.kotatsu.core.ui.sheet.SheetContentPadding
import org.koitharu.kotatsu.core.ui.sheet.SheetSection
import org.koitharu.kotatsu.core.ui.sheet.SheetSelectorField
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.getDisplayName
import org.koitharu.kotatsu.filter.ui.FilterCoordinator
import org.koitharu.kotatsu.filter.ui.PinnedButtonsSheet
import org.koitharu.kotatsu.filter.ui.model.FilterProperty

class FilterSheetFragment : PinnedButtonsSheet() {

	override fun onResetClick() = FilterCoordinator.require(this).clearSavedFilter()

	override fun Density.hiddenContentHeight() =
		bottomInset + if (dialog is BottomSheetDialog) buttonsHeight + sheetTop else 0

	@Composable
	override fun Filters(modifier: Modifier) {
		val filter = FilterCoordinator.require(this)
		val context = LocalContext.current
		val sortOrder by filter.sortOrder.collectAsState()
		val locale by filter.locale.collectAsState()
		val tags by filter.tags.collectAsState()
		val tagsExcluded by filter.tagsExcluded.collectAsState()
		val contentRating by filter.contentRating.collectAsState()
		val isMultipleTagsSupported = remember { filter.capabilities.isMultipleTagsSupported }

		ScrollingContent(
			modifier = modifier,
			hasBottomLine = true,
			endSpace = { 24.dp.roundToPx() + filtersEndSpace() },
		) {
			// Single-choice properties keep the "pick one" affordance of the spinners they replace.
			if (!sortOrder.isEmpty()) {
				SheetSection(title = stringResource(R.string.sort_order)) {
					SingleChoiceField(
						property = sortOrder,
						label = { stringResource(it.titleRes) },
						onSelect = filter::setSortOrder,
					)
				}
			}
			if (!locale.isEmpty()) {
				SheetSection(title = stringResource(R.string.language)) {
					SingleChoiceField(
						property = locale,
						label = { it.getDisplayName(context) },
						onSelect = filter::setLocale,
					)
				}
			}

			// Genres can fail to load on their own, so this section stays visible to carry the error.
			if (!tags.isEmptyAndSuccess()) {
				SheetSection(
					title = stringResource(if (isMultipleTagsSupported) R.string.genres else R.string.genre),
					moreLabel = stringResource(R.string.show_all),
					onMore = { router.showTagsCatalogSheet(excludeMode = false) },
				) {
					val error = tags.error
					if (error != null) {
						Text(
							text = error.getDisplayMessage(resources),
							style = MaterialTheme.typography.bodyMedium,
							color = MaterialTheme.colorScheme.error,
							modifier = Modifier.padding(horizontal = SheetContentPadding),
						)
					}
					ChipsField(
						property = tags,
						label = { it.title },
						onToggle = { tag, isSelected -> filter.toggleTag(tag, isSelected) },
					)
				}
			}
			if (!tagsExcluded.isEmpty()) {
				SheetSection(
					title = stringResource(R.string.genres_exclude),
					moreLabel = stringResource(R.string.show_all),
					onMore = { router.showTagsCatalogSheet(excludeMode = true) },
				) {
					ChipsField(
						property = tagsExcluded,
						label = { it.title },
						onToggle = { tag, isSelected -> filter.toggleTagExclude(tag, isSelected) },
					)
				}
			}
			if (!contentRating.isEmpty()) {
				SheetSection(title = stringResource(R.string.content_rating)) {
					ChipsField(
						property = contentRating,
						label = { stringResource(it.titleResId) },
						onToggle = { rating, isSelected -> filter.toggleContentRating(rating, isSelected) },
					)
				}
			}
		}
	}

	/** Dropdown over a property's available items, showing the selected one. */
	@Composable
	private fun <T> SingleChoiceField(
		property: FilterProperty<T>,
		label: @Composable (T) -> String,
		onSelect: (T) -> Unit,
	) {
		val selected = property.selectedItems.singleOrNull()
		SheetSelectorField(
			current = selected?.let { label(it) }.orEmpty(),
			items = property.availableItems.map { label(it) },
			onSelect = { index -> property.availableItems.getOrNull(index)?.let(onSelect) },
			modifier = Modifier.padding(horizontal = SheetContentPadding),
		)
	}

	/** Wrapping chip row over a property; [onToggle] receives the item and its new selected state. */
	@Composable
	private fun <T> ChipsField(
		property: FilterProperty<T>,
		label: @Composable (T) -> String,
		onToggle: (T, Boolean) -> Unit,
	) {
		val items = property.availableItems
		SheetChips(
			chips = items.map { SheetChip(title = label(it), isChecked = it in property.selectedItems) },
			onClick = { index ->
				val item = items.getOrNull(index) ?: return@SheetChips
				onToggle(item, item !in property.selectedItems)
			},
			modifier = Modifier.padding(horizontal = SheetContentPadding),
		)
	}
}
