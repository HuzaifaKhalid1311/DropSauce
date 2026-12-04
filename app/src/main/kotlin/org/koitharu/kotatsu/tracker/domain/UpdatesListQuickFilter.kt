package org.koitharu.kotatsu.tracker.domain

import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.widgets.ChipsView
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.domain.MangaListQuickFilter
import org.koitharu.kotatsu.list.ui.model.CategoryFilter
import org.koitharu.kotatsu.mihon.MihonExtensionManager
import javax.inject.Inject

class UpdatesListQuickFilter @Inject constructor(
	private val favouritesRepository: FavouritesRepository,
	private val trackingRepository: TrackingRepository,
	private val mihonExtensionManager: MihonExtensionManager,
	settings: AppSettings,
) : MangaListQuickFilter(settings) {

	override suspend fun getAvailableFilterOptions(): List<ListFilterOption> = buildList {
		mihonExtensionManager.initialize()
		trackingRepository.getPopularFeedSources(limit = 4).mapTo(this) {
			ListFilterOption.Source(it)
		}
	}

	override suspend fun getAdditionalChips(
		selectedOptions: Set<ListFilterOption>,
	): List<ChipsView.ChipModel> {
		val options = favouritesRepository.getCategories().map { ListFilterOption.Favorite(it) }
		pruneStaleCategoryFilters(selectedOptions, options)
		if (options.isEmpty()) {
			return emptyList()
		}
		val selectedCategoryIds = selectedOptions
			.filterIsInstance<ListFilterOption.Favorite>()
			.mapTo(HashSet()) { it.category.id }
		val selectedCategories = options
			.filterTo(LinkedHashSet()) { it.category.id in selectedCategoryIds }
		return listOf(
			ChipsView.ChipModel(
				icon = R.drawable.ic_feed_category_filter,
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
