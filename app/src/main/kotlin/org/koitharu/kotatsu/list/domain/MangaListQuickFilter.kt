package org.koitharu.kotatsu.list.domain

import androidx.collection.ArraySet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.toChipModel
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.core.ui.widgets.ChipsView
import org.koitharu.kotatsu.list.ui.model.QuickFilter
import org.koitharu.kotatsu.parsers.util.suspendlazy.getOrNull
import org.koitharu.kotatsu.parsers.util.suspendlazy.suspendLazy

abstract class MangaListQuickFilter(
	private val settings: AppSettings,
) : QuickFilterListener {

	private val appliedFilter = MutableStateFlow<Set<ListFilterOption>>(emptySet())
	private val availableFilterOptions = suspendLazy {
		getAvailableFilterOptions().also(::dropFiltersWithoutChip)
	}

	val appliedOptions
		get() = appliedFilter.asStateFlow()

	/** Off for the updates feed, which groups by day and has no use for a publication-status filter. */
	var isStateFilterEnabled = true

	/** True if extensions are picked in a menu instead of having a chip each. */
	protected open val hasExtensionMenu = false

	/**
	 * Brings back the filters [page] had when the app was closed and keeps saving them, if the user wants that.
	 * Must be called before [appliedOptions] is used, so the list doesn't show up unfiltered first.
	 */
	fun remember(page: String, scope: CoroutineScope) {
		val saved = if (settings.isQuickFilterEnabled && settings.isFiltersRemembered) {
			settings.getSavedFilters(page).mapNotNull(ListFilterOption::fromStorageKey)
		} else {
			emptyList()
		}
		// "On device" that came on by itself while offline isn't saved, unless the user picks it
		var isOfflineOnly = ListFilterOption.Downloaded in appliedFilter.value && ListFilterOption.Downloaded !in saved
		appliedFilter.value = ArraySet(appliedFilter.value).also { it.addAll(saved) }
		combine(
			appliedFilter,
			settings.observeAsFlow(AppSettings.KEY_REMEMBER_FILTERS) { isFiltersRemembered },
		) { options, isRemembered ->
			isOfflineOnly = isOfflineOnly && ListFilterOption.Downloaded in options
			if (!isRemembered) {
				settings.clearSavedFilters()
			} else if (settings.isQuickFilterEnabled) {
				val toSave = if (isOfflineOnly) options - ListFilterOption.Downloaded else options
				settings.saveFilters(page, toSave.map { it.storageKey })
			}
		}.launchIn(scope + Dispatchers.Default)
	}

	/** A remembered filter may have lost its chip since (e.g. a genre no longer in the top 3), so it couldn't be turned off. */
	private fun dropFiltersWithoutChip(available: List<ListFilterOption>) {
		val keys = available.mapTo(HashSet()) { it.storageKey }
		appliedFilter.update { applied ->
			applied.filterTo(ArraySet()) {
				when (it) {
					is ListFilterOption.Macro, is ListFilterOption.Tag -> it.storageKey in keys
					is ListFilterOption.Inverted -> it.storageKey in keys || it.option.storageKey in keys
					is ListFilterOption.Source -> hasExtensionMenu || it.storageKey in keys
					else -> true
				}
			}
		}
	}

	override fun setFilterOption(option: ListFilterOption, isApplied: Boolean) {
		appliedFilter.value = ArraySet(appliedFilter.value).also {
			it.removeSame(option)
			if (isApplied) {
				it.addNoConflicts(option)
			}
		}
	}

	override fun toggleFilterOption(option: ListFilterOption) {
		if (option is ListFilterOption.State) {
			cycleStateFilter()
			return
		}
		if (option is ListFilterOption.ContentKind) {
			cycleContentKindFilter()
			return
		}
		if (option == ListFilterOption.Macro.COMPLETED || option == ListFilterOption.NOT_COMPLETED) {
			cycleCompletedFilter()
			return
		}
		appliedFilter.value = ArraySet(appliedFilter.value).also {
			if (!it.removeSame(option)) {
				it.addNoConflicts(option)
			}
		}
	}

	override fun clearFilter() {
		appliedFilter.value = emptySet()
	}

	suspend fun filterItem(
		selectedOptions: Set<ListFilterOption>,
	): QuickFilter? {
		if (!settings.isQuickFilterEnabled) {
			return null
		}
		val extraChips = getAdditionalChips(selectedOptions)
		val selectedKeys = selectedOptions.mapTo(HashSet()) { it.storageKey }
		val availableOptions = availableFilterOptions.getOrNull()?.map { option ->
			if (option == ListFilterOption.Macro.COMPLETED) {
				completedChip(selectedOptions)
			} else {
				option.toChipModel(isChecked = option.storageKey in selectedKeys)
			}
		}.orEmpty()
		val chips = extraChips + listOfNotNull(stateChip(selectedOptions)) + availableOptions
		return if (chips.isNotEmpty()) {
			QuickFilter(chips)
		} else {
			null
		}
	}

	protected abstract suspend fun getAvailableFilterOptions(): List<ListFilterOption>

	protected open suspend fun getAdditionalChips(
		selectedOptions: Set<ListFilterOption>,
	): List<ChipsView.ChipModel> = emptyList()

	protected fun contentKindChip(selectedOptions: Set<ListFilterOption>): ChipsView.ChipModel {
		val current = selectedOptions.filterIsInstance<ListFilterOption.ContentKind>().firstOrNull()
		return ChipsView.ChipModel(
			titleResId = current?.titleResId ?: R.string.type,
			icon = current?.iconResId ?: R.drawable.ic_feed_type,
			isChecked = current != null,
			isCheckedIconVisible = false,
			data = current ?: ListFilterOption.ContentKind(null),
		)
	}

	/**
	 * A single chip carrying the state that is currently applied, or a neutral "Status" chip when
	 * none is. Tapping it goes to the next entry of [ListFilterOption.State.CYCLE].
	 */
	private fun stateChip(selectedOptions: Set<ListFilterOption>): ChipsView.ChipModel? {
		if (!isStateFilterEnabled) {
			return null
		}
		val current = selectedOptions.filterIsInstance<ListFilterOption.State>().firstOrNull()
		return ChipsView.ChipModel(
			titleResId = current?.titleResId ?: R.string.status,
			icon = current?.iconResId ?: R.drawable.ic_status,
			isChecked = current != null,
			isCheckedIconVisible = false,
			data = current ?: ListFilterOption.State(null),
		)
	}

	private fun cycleStateFilter() {
		val cycle = ListFilterOption.State.CYCLE
		val current = appliedFilter.value.filterIsInstance<ListFilterOption.State>().firstOrNull()?.state
		val next = cycle.getOrNull(cycle.indexOf(current) + 1)
		appliedFilter.value = ArraySet(appliedFilter.value).also { set ->
			set.removeIf { it is ListFilterOption.State }
			if (next != null) {
				set.add(ListFilterOption.State(next))
			}
		}
	}

	private fun cycleContentKindFilter() {
		val cycle = ListFilterOption.ContentKind.CYCLE
		val current = appliedFilter.value.filterIsInstance<ListFilterOption.ContentKind>().firstOrNull()?.kind
		val next = cycle.getOrNull(cycle.indexOf(current) + 1)
		appliedFilter.value = ArraySet(appliedFilter.value).also { set ->
			set.removeIf { it is ListFilterOption.ContentKind }
			if (next != null) {
				set.add(ListFilterOption.ContentKind(next))
			}
		}
	}

	/** Like the status chip: one chip that goes off → completed → not completed → off. */
	private fun completedChip(selectedOptions: Set<ListFilterOption>): ChipsView.ChipModel {
		val notCompleted = ListFilterOption.NOT_COMPLETED
		val current = if (notCompleted in selectedOptions) notCompleted else ListFilterOption.Macro.COMPLETED
		return current.toChipModel(isChecked = current in selectedOptions).copy(isCheckedIconVisible = false)
	}

	private fun cycleCompletedFilter() {
		val completed = ListFilterOption.Macro.COMPLETED
		val notCompleted = ListFilterOption.NOT_COMPLETED
		val next = when {
			completed in appliedFilter.value -> notCompleted
			notCompleted in appliedFilter.value -> null
			else -> completed
		}
		appliedFilter.value = ArraySet(appliedFilter.value).also { set ->
			set.remove(completed)
			set.remove(notCompleted)
			if (next != null) {
				set.add(next)
			}
		}
	}

	private fun ArraySet<ListFilterOption>.removeSame(option: ListFilterOption): Boolean {
		val key = option.storageKey
		return removeIf { it.storageKey == key }
	}

	private fun ArraySet<ListFilterOption>.addNoConflicts(option: ListFilterOption) {
		add(option)
		if (option is ListFilterOption.Inverted) {
			remove(option.option)
		} else {
			removeIf { it is ListFilterOption.Inverted && it.option == option }
		}
	}
}
