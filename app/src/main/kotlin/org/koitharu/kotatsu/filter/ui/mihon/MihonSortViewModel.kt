package org.koitharu.kotatsu.filter.ui.mihon

import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.filter.ui.FilterCoordinator
import org.koitharu.kotatsu.filter.ui.FilterCoordinator.SortState
import org.koitharu.kotatsu.parsers.model.SortOrder

@HiltViewModel(assistedFactory = MihonSortViewModel.Factory::class)
class MihonSortViewModel @AssistedInject constructor(
	@Assisted private val filter: FilterCoordinator,
) : BaseViewModel() {

	private val mutableState = MutableStateFlow<SortState?>(null)
	private val sectionExpanded = MutableStateFlow(false)

	/** Null until the source's own options are loaded. */
	val state: StateFlow<SortState?> = mutableState
	val isSourceSectionExpanded: StateFlow<Boolean> = sectionExpanded
	val isDynamicFilter: Boolean
		get() = filter.isDynamicFilter

	init {
		launchLoadingJob(Dispatchers.Default) {
			val state = filter.loadSortState()
			// The source's own options start visible only when one of them is what's currently applied.
			sectionExpanded.value = state.source != null && state.inAppSelected == null
			mutableState.value = state
		}
	}

	fun onInAppClick(order: SortOrder) {
		val state = mutableState.value ?: return
		filter.applyInAppSort(order)
		mutableState.value = state.copy(
			inAppSelected = order,
			source = state.source?.copy(selectedIndex = -1, isAscending = false),
		)
	}

	fun onSourceClick(index: Int) {
		val state = mutableState.value ?: return
		val source = state.source ?: return
		// Tapping the selected option flips direction; a new option starts ascending.
		val isAscending = source.supportsDirection && (index != source.selectedIndex || !source.isAscending)
		filter.applySourceSort(index, isAscending)
		mutableState.value = state.copy(
			inAppSelected = null,
			source = source.copy(selectedIndex = index, isAscending = isAscending),
		)
	}

	fun onSectionClick() {
		sectionExpanded.value = !sectionExpanded.value
	}

	@AssistedFactory
	interface Factory {
		fun create(filter: FilterCoordinator): MihonSortViewModel
	}
}
