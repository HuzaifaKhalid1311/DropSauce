package org.koitharu.kotatsu.history.ui

import androidx.collection.LongSet
import kotlinx.coroutines.flow.StateFlow
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.withOverride
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.core.prefs.observeAsStateFlow
import org.koitharu.kotatsu.core.ui.util.ReversibleAction
import org.koitharu.kotatsu.core.util.ext.call
import org.koitharu.kotatsu.core.util.ext.flattenLatest
import org.koitharu.kotatsu.history.data.HistoryRepository
import org.koitharu.kotatsu.list.domain.MangaWindowLoader
import org.koitharu.kotatsu.history.domain.HistoryListQuickFilter
import org.koitharu.kotatsu.history.domain.MarkAsReadUseCase
import org.koitharu.kotatsu.list.ui.model.MangaSlot
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.list.domain.QuickFilterListener
import org.koitharu.kotatsu.list.ui.MangaListViewModel
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.list.ui.model.toErrorState
import org.koitharu.kotatsu.local.data.LocalStorageChanges
import org.koitharu.kotatsu.local.domain.model.LocalManga
import org.koitharu.kotatsu.mihon.MihonExtensionManager
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.tracker.domain.TrackingRepository
import java.time.Instant
import javax.inject.Inject


@HiltViewModel
class HistoryListViewModel @Inject constructor(
	private val repository: HistoryRepository,
	private val loader: MangaWindowLoader,
	private val settings: AppSettings,
	private val markAsReadUseCase: MarkAsReadUseCase,
	private val quickFilter: HistoryListQuickFilter,
	private val mihonExtensionManager: MihonExtensionManager,
	private val dataRepository: MangaDataRepository,
	trackingRepository: TrackingRepository,
	@LocalStorageChanges localStorageChanges: SharedFlow<LocalManga?>,
) : MangaListViewModel(settings, dataRepository, localStorageChanges), QuickFilterListener by quickFilter {

	init {
		quickFilter.remember("history", viewModelScope)
		// Not awaited: the list is read again once they are loaded
		mihonExtensionManager.initialize()
	}

	override val sortOrder: StateFlow<ListSortOrder> = settings.observeAsStateFlow(
		scope = viewModelScope + Dispatchers.IO,
		key = AppSettings.KEY_HISTORY_ORDER,
		valueProducer = { historySortOrder },
	)

	override val listMode = settings.observeAsStateFlow(
		scope = viewModelScope + Dispatchers.Default,
		key = AppSettings.KEY_LIST_MODE_HISTORY,
		valueProducer = { historyListMode },
	)

	private val isGroupingSettingEnabled = settings.observeAsFlow(
		key = AppSettings.KEY_HISTORY_GROUPING,
		valueProducer = { isHistoryGroupingEnabled },
	)

	@Volatile
	private var currentHistory: List<Manga> = emptyList()

	private val collapsedSections = settings.observeAsFlow(
		key = AppSettings.KEY_HISTORY_COLLAPSED,
		valueProducer = { historyCollapsedSections },
	)

	val isStatsEnabled = settings.observeAsStateFlow(
		scope = viewModelScope + Dispatchers.Default,
		key = AppSettings.KEY_STATS_ENABLED,
		valueProducer = { isStatsEnabled },
	)

	val isTitleTapToReadEnabled = settings.observeAsStateFlow(
		scope = viewModelScope + Dispatchers.Default,
		key = AppSettings.KEY_TITLE_TAP_TO_READ,
		valueProducer = { isTitleTapToReadEnabled },
	)

	private val layout = combine(
		observeHistory(),
		isGroupingSettingEnabled,
		collapsedSections,
		observeListModeWithTriggers(),
		trackingRepository.observeTracksChanged().distinctUntilChanged(),
	) { slice, grouped, collapsed, mode, _ ->
		val (rows, filters, allFilters) = slice
		val result = ArrayList<ListModel>(rows.size + 8)
		if (rows.isNotEmpty() || filters.isNotEmpty()) quickFilter.filterItem(filters)?.let(result::add)
		if (rows.isEmpty()) {
			result += getEmptyState(filters.isNotEmpty())
		} else if (!grouped) {
			rows.mapTo(result) { MangaSlot(it.id) }
		} else {
			val resolver = HistorySectionResolver()
			val groups = rows.groupBy({ resolver.resolve(it.updatedAt) }, { it.id })
			for ((key, ids) in groups) {
				val folded = key in collapsed
				result += HistorySection(key, ids.size, folded, emptyList(), emptyList(), ids)
				if (!folded) ids.mapTo(result, ::MangaSlot)
			}
		}
		result to loader.Page(mode, allFilters)
	}

	override val content = combine(layout, loader.window) { (slots, page), window ->
		val ids = linkedSetOf<Long>()
		for (i in window.range) {
			when (val row = slots.getOrNull(i)) {
				is MangaSlot -> ids += row.id
				is HistorySection -> ids.addAll(row.allIds.take(3))
				else -> Unit
			}
		}
		if (window.retained.isNotEmpty()) {
			for (row in slots) when (row) {
				is MangaSlot -> if (row.id in window.retained) ids += row.id
				is HistorySection -> if (row.isCollapsed) row.allIds.filterTo(ids) { it in window.retained }
				else -> Unit
			}
		}
		val mapped = page.load(ids).associateBy { it.id }
		val overrides = dataRepository.getOverrides()
		currentHistory = mapped.values.map { it.manga }
		slots.map { row ->
			when (row) {
				is MangaSlot -> mapped[row.id] ?: row
				is HistorySection -> row.copy(
					itemIds = row.allIds.filter { it in mapped },
					previews = row.allIds.take(3).mapNotNull { id -> mapped[id]?.manga?.withOverride(overrides[id]) },
				)
				else -> row
			}
		}
	}.distinctUntilChanged().catch { e ->
		emit(listOf(e.toErrorState(canRetry = false)))
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, listOf(LoadingState))

	override fun onRefresh() = Unit

	override fun onRetry() = Unit

	fun clearHistory(minDate: Instant?) {
		launchJob(Dispatchers.Default) {
			val stringRes = if (minDate == null) {
				repository.clear()
				R.string.history_cleared
			} else {
				repository.deleteAfter(minDate.toEpochMilli())
				R.string.removed_from_history
			}
			onActionDone.call(ReversibleAction(stringRes, null))
		}
	}

	fun removeNotFavorite() {
		launchJob(Dispatchers.Default) {
			repository.deleteNotFavorite()
			onActionDone.call(ReversibleAction(R.string.removed_from_history, null))
		}
	}

	fun removeFromHistory(ids: Set<Long>) {
		if (ids.isEmpty()) {
			return
		}
		launchJob(Dispatchers.Default) {
			val handle = repository.delete(ids)
			onActionDone.call(ReversibleAction(R.string.removed_from_history, handle))
		}
	}

	fun markAsRead(items: Set<Manga>, isRead: Boolean) {
		launchLoadingJob(Dispatchers.Default) {
			markAsReadUseCase(items, isRead)
		}
	}

	fun onVisible(first: Int, last: Int) = loader.move(first, last)

	fun retainSelection(ids: Set<Long>, section: HistorySection? = null) =
		loader.retain(if (section == null) ids else ids + section.allIds)

	fun getLoadedManga(ids: LongSet): Set<Manga> = currentHistory.filterTo(LinkedHashSet()) { it.id in ids }

	fun setSectionCollapsed(key: String, isCollapsed: Boolean) {
		val current = settings.historyCollapsedSections
		if ((key in current) != isCollapsed) {
			settings.historyCollapsedSections = if (isCollapsed) current + key else current - key
		}
	}

	fun expandAllSections() {
		settings.historyCollapsedSections = emptySet()
	}

	fun collapseAllSections() {
		val keys = content.value.mapNotNullTo(HashSet()) { (it as? HistorySection)?.key }
		settings.historyCollapsedSections += keys
	}

	private fun observeHistory() = combine(
		sortOrder,
		quickFilter.appliedOptions,
		combine(
			settings.observeAsFlow(AppSettings.KEY_CONTENT_FILTER) { contentFilter },
			settings.observeAsFlow(AppSettings.KEY_MIXED_SOURCE_NAMES) { mixedSourceNames },
		) { filter, mixed -> settings.effectiveContentFilterOptions(filter, mixed) },
		// Query again once extensions are loaded: entries read before that carry an unresolved source.
		mihonExtensionManager.isReady,
	) { order, userFilters, globalSfw, _ ->
		val allFilters = if (globalSfw.isEmpty()) userFilters else userFilters + globalSfw
		loader.prepare(allFilters)
		repository.observeIndex(order, allFilters).map { Triple(it, userFilters, allFilters) }
	}.flattenLatest()

	private fun getEmptyState(hasFilters: Boolean) = if (hasFilters) {
		EmptyState(
			icon = R.drawable.ic_empty_history,
			textPrimary = R.string.nothing_found,
			textSecondary = R.string.text_empty_holder_secondary_filtered,
			actionStringRes = R.string.reset_filter,
		)
	} else {
		EmptyState(
			icon = R.drawable.ic_empty_history,
			textPrimary = R.string.text_history_holder_primary,
			textSecondary = R.string.text_history_holder_secondary,
			actionStringRes = 0,
		)
	}
}
