package org.koitharu.kotatsu.local.ui

import android.content.SharedPreferences
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningReduce
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.toChipModel
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.core.ui.widgets.ChipsView
import org.koitharu.kotatsu.core.util.ext.MutableEventFlow
import org.koitharu.kotatsu.core.util.ext.call
import org.koitharu.kotatsu.core.util.ext.toFileOrNull
import org.koitharu.kotatsu.core.util.ext.toUriOrNull
import org.koitharu.kotatsu.explore.data.MangaSourcesRepository
import org.koitharu.kotatsu.explore.domain.ExploreRepository
import org.koitharu.kotatsu.favourites.data.FavouriteIndexRow
import org.koitharu.kotatsu.favourites.ui.list.FavouritesPageState
import org.koitharu.kotatsu.filter.ui.FilterCoordinator
import org.koitharu.kotatsu.filter.ui.FilterHeaderProducer
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.list.domain.MangaListMapper
import org.koitharu.kotatsu.list.domain.QuickFilterListener
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ErrorState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.list.ui.model.QuickFilter
import org.koitharu.kotatsu.list.ui.model.TipModel
import org.koitharu.kotatsu.local.data.LocalStorageChanges
import org.koitharu.kotatsu.local.data.LocalStorageManager
import org.koitharu.kotatsu.local.domain.DeleteLocalMangaUseCase
import org.koitharu.kotatsu.local.domain.model.LocalManga
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.parsers.model.SortOrder
import org.koitharu.kotatsu.remotelist.ui.RemoteListViewModel
import org.koitharu.kotatsu.settings.sources.catalog.ExtensionStoreManager
import javax.inject.Inject

@HiltViewModel
class LocalListViewModel @Inject constructor(
	savedStateHandle: SavedStateHandle,
	mangaRepositoryFactory: MangaRepository.Factory,
	filterCoordinator: FilterCoordinator,
	private val settings: AppSettings,
	mangaListMapper: MangaListMapper,
	private val deleteLocalMangaUseCase: DeleteLocalMangaUseCase,
	exploreRepository: ExploreRepository,
	@param:LocalStorageChanges private val localStorageChanges: SharedFlow<LocalManga?>,
	private val localStorageManager: LocalStorageManager,
	filterHeaderProducer: FilterHeaderProducer,
	sourcesRepository: MangaSourcesRepository,
	mangaDataRepository: MangaDataRepository,
	extensionStoreManager: ExtensionStoreManager,
) : RemoteListViewModel(
	savedStateHandle = savedStateHandle,
	mangaRepositoryFactory = mangaRepositoryFactory,
	filterCoordinator = filterCoordinator,
	settings = settings,
	mangaListMapper = mangaListMapper,
	exploreRepository = exploreRepository,
	sourcesRepository = sourcesRepository,
	mangaDataRepository = mangaDataRepository,
	extensionStoreManager = extensionStoreManager,
	localStorageChanges = localStorageChanges,
), SharedPreferences.OnSharedPreferenceChangeListener, QuickFilterListener {

	val onMangaRemoved = MutableEventFlow<Unit>()

	/** [content] in the shape of the Favourites page, which draws this list too. */
	val state: StateFlow<FavouritesPageState> = combine(
		// The list empties while a filter or refresh loads: keep the old one, so the chips and cards don't blink.
		content.runningReduce { shown, rows ->
			if (rows.isEmpty() || rows.any { it is LoadingState }) shown else rows
		},
		filterHeaderProducer.observeHeader(filterCoordinator),
	) { rows, header ->
		val items = rows.filterIsInstance<MangaListModel>()
		FavouritesPageState(
			isLoading = rows.any { it is LoadingState },
			error = rows.firstNotNullOfOrNull { it as? ErrorState },
			quickFilter = createChips(header.chips).takeIf {
				it.isNotEmpty() && (items.isNotEmpty() || header.isFilterApplied)
			}?.let(::QuickFilter),
			items = items,
			emptyState = rows.firstNotNullOfOrNull { it as? EmptyState },
			regular = items.map { FavouriteIndexRow(it.id, it.title.take(1)) },
			tip = rows.firstNotNullOfOrNull { it as? TipModel },
		)
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Lazily, FavouritesPageState())

	/** Only the name order has letters to show on the scrollbar. */
	val sortOrder: StateFlow<ListSortOrder?> = filterCoordinator.observe().map {
		if (it.sortOrder == SortOrder.ALPHABETICAL) ListSortOrder.ALPHABETIC else null
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Lazily, null)

	suspend fun awaitRefresh() {
		isRefreshing.first { !it }
	}

	init {
		launchJob(Dispatchers.Default) {
			localStorageChanges
				.collect {
					loadList(filterCoordinator.snapshot(), append = false).join()
				}
		}
		settings.subscribe(this)
	}

	override suspend fun onBuildList(list: MutableList<ListModel>) {
		super.onBuildList(list)
		if (!localStorageManager.hasExternalStoragePermission(isReadOnly = true)) {
			for (item in list) {
				if (item !is MangaListModel) {
					continue
				}
				val file = item.manga.url.toUriOrNull()?.toFileOrNull() ?: continue
				if (localStorageManager.isOnExternalStorage(file)) {
					val tip = TipModel(
						key = "permission",
						title = R.string.external_storage,
						text = R.string.missing_storage_permission,
						icon = R.drawable.ic_storage,
						primaryButtonText = R.string.fix,
						secondaryButtonText = R.string.settings,
					)
					list.add(0, tip)
					return
				}
			}
		}
	}

	override fun setFilterOption(option: ListFilterOption, isApplied: Boolean) {
		if (option is ListFilterOption.Tag) {
			filterCoordinator.toggleTag(option.tag, isApplied)
		}
	}

	override fun toggleFilterOption(option: ListFilterOption) {
		if (option is ListFilterOption.Tag) {
			val tag = option.tag
			val isSelected = tag in filterCoordinator.snapshot().listFilter.tags
			filterCoordinator.toggleTag(option.tag, !isSelected)
		}
	}

	override fun clearFilter() = filterCoordinator.reset()

	override fun onCleared() {
		settings.unsubscribe(this)
		super.onCleared()
	}

	override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
		if (key == AppSettings.KEY_LOCAL_MANGA_DIRS) {
			onRefresh()
		}
	}

	fun delete(ids: Set<Long>) {
		launchLoadingJob(Dispatchers.Default) {
			deleteLocalMangaUseCase(ids)
			onMangaRemoved.call(Unit)
		}
	}

	override suspend fun mapMangaList(
		destination: MutableCollection<in ListModel>,
		manga: Collection<Manga>,
		mode: ListMode
	) = mangaListMapper.toListModelList(destination, manga, mode, MangaListMapper.NO_SAVED)

	override fun createEmptyState(canResetFilter: Boolean): EmptyState = if (canResetFilter) {
		super.createEmptyState(true)
	} else {
		EmptyState(
			icon = R.drawable.ic_empty_local,
			textPrimary = R.string.text_local_holder_primary,
			textSecondary = R.string.text_local_holder_secondary,
			actionStringRes = R.string._import,
		)
	}

	/**
	 * Saved filters, the genre list, search and rating come from the shared [headerChips]. The genres are
	 * rebuilt as the same chips History has, in a fixed order so a picked one doesn't jump to the front.
	 */
	private suspend fun createChips(headerChips: Collection<ChipsView.ChipModel>): List<ChipsView.ChipModel> {
		// By name: the filter sheet can hand out the same genre under another key.
		val applied = filterCoordinator.snapshot().listFilter.tags.associateBy { it.title }
		val available = repository.getFilterOptions().availableTags.sortedBy { it.title }.take(MAX_GENRE_CHIPS)
		return headerChips.mapNotNull {
			when (it.data) {
				is MangaTag -> null
				null -> it.copy(icon = R.drawable.ic_tag, isDropdown = true)
				else -> it
			}
		} + (applied.values + available).distinctBy { it.title }.sortedBy { it.title }.map {
			ListFilterOption.Tag(applied[it.title] ?: it).toChipModel(isChecked = it.title in applied)
		}
	}

	private companion object {

		const val MAX_GENRE_CHIPS = 16
	}
}
