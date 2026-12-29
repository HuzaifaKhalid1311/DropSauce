package org.koitharu.kotatsu.core.prefs

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform
import org.koitharu.kotatsu.list.domain.ListFilterOption

private val LIST_LOOK_KEYS = setOf(
	AppSettings.KEY_PROGRESS_INDICATORS,
	AppSettings.KEY_TRACKER_ENABLED,
	AppSettings.KEY_QUICK_FILTER,
	AppSettings.KEY_MANGA_LIST_BADGES,
	AppSettings.KEY_TITLE_OVER_COVER,
	AppSettings.KEY_GRID_SPACING_INCREASED,
)

fun <T> AppSettings.observeAsFlow(key: String, valueProducer: AppSettings.() -> T) = flow {
	var lastValue: T = valueProducer()
	emit(lastValue)
	observeChanges().collect {
		if (it == key) {
			val value = valueProducer()
			if (value != lastValue) {
				emit(value)
			}
			lastValue = value
		}
	}
}

fun <T> AppSettings.observeAsStateFlow(
	scope: CoroutineScope,
	key: String,
	valueProducer: AppSettings.() -> T,
): StateFlow<T> = observeChanges().transform {
	if (it == key) {
		emit(valueProducer())
	}
}.stateIn(scope, SharingStarted.Eagerly, valueProducer())

/** How big the covers of the title grids are, 1 being the default. */
fun AppSettings.observeGridScale(scope: CoroutineScope): StateFlow<Float> =
	observeAsStateFlow(scope, AppSettings.KEY_GRID_SIZE) { gridSize / 100f }

/** Whether tapping a title's name opens the reader instead of its details. */
fun AppSettings.observeTitleTapToRead(scope: CoroutineScope): StateFlow<Boolean> =
	observeAsStateFlow(scope, AppSettings.KEY_TITLE_TAP_TO_READ) { isTitleTapToReadEnabled }

/** Emits at the start and again whenever a setting that changes how titles look in the lists is changed. */
fun AppSettings.observeListLook(): Flow<String?> = observeChanges()
	.filter { it in LIST_LOOK_KEYS }
	.onStart { emit("") }

/** What the app-wide content filter hides from every title list. */
fun AppSettings.observeContentFilterOptions(): Flow<Set<ListFilterOption>> = combine(
	observeAsFlow(AppSettings.KEY_CONTENT_FILTER) { contentFilter },
	observeAsFlow(AppSettings.KEY_MIXED_SOURCE_NAMES) { mixedSourceNames },
) { filter, mixedSources -> effectiveContentFilterOptions(filter, mixedSources) }

/** The filters picked on a page together with the app-wide content filter. */
fun Flow<Set<ListFilterOption>>.withContentFilter(settings: AppSettings): Flow<Set<ListFilterOption>> =
	combine(settings.observeContentFilterOptions()) { filters, global ->
		if (global.isEmpty()) filters else filters + global
	}
