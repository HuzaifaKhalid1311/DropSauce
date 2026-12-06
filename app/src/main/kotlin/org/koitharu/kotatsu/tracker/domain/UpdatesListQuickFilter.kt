package org.koitharu.kotatsu.tracker.domain

import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.widgets.ChipsView
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.domain.MangaListQuickFilter
import org.koitharu.kotatsu.list.ui.model.CategoryFilter
import javax.inject.Inject

class UpdatesListQuickFilter @Inject constructor(
	private val favouritesRepository: FavouritesRepository,
	settings: AppSettings,
) : MangaListQuickFilter(settings) {

	override suspend fun getAvailableFilterOptions(): List<ListFilterOption> = listOf(
		ListFilterOption.Downloaded,
	)

	override suspend fun getAdditionalChips(
		selectedOptions: Set<ListFilterOption>,
	): List<ChipsView.ChipModel> = buildList {
		val options = favouritesRepository.getCategories().map { ListFilterOption.Favorite(it) }
		pruneStaleCategoryFilters(selectedOptions, options)
		if (options.isNotEmpty()) {
			val selectedCategoryIds = selectedOptions
				.filterIsInstance<ListFilterOption.Favorite>()
				.mapTo(HashSet()) { it.category.id }
			val selectedCategories = options
				.filterTo(LinkedHashSet()) { it.category.id in selectedCategoryIds }
			add(
				ChipsView.ChipModel(
					icon = R.drawable.ic_heart,
					isChecked = selectedCategories.isNotEmpty(),
					isCheckedIconVisible = false,
					isIconOnly = true,
					data = CategoryFilter(
						options = options,
						selectedOptions = selectedCategories,
					),
				),
			)
		}
		val currentKind = selectedOptions.filterIsInstance<ListFilterOption.ContentKind>().firstOrNull()
		add(
			ChipsView.ChipModel(
				titleResId = currentKind?.titleResId ?: R.string.type,
				icon = currentKind?.iconResId ?: R.drawable.ic_feed_type,
				isChecked = currentKind != null,
				isCheckedIconVisible = false,
				data = currentKind ?: ListFilterOption.ContentKind(null),
			),
		)
	}

	private fun pruneStaleCategoryFilters(
		selectedOptions: Set<ListFilterOption>,
		availableOptions: List<ListFilterOption.Favorite>,
	) {
		val availableIds = availableOptions.mapTo(HashSet()) { it.category.id }
		for (selected in selectedOptions.filterIsInstance<ListFilterOption.Favorite>()) {
			if (selected.category.id !in availableIds) {
				setFilterOption(selected, isApplied = false)
			}
		}
	}
}
