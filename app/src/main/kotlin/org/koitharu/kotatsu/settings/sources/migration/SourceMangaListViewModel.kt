package org.koitharu.kotatsu.settings.sources.migration

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.db.entity.toMangaList
import org.koitharu.kotatsu.parsers.model.Manga
import javax.inject.Inject

@HiltViewModel
class SourceMangaListViewModel @Inject constructor(
	savedStateHandle: SavedStateHandle,
	private val database: MangaDatabase,
) : ViewModel() {

	val sourceTitle: String = checkNotNull(savedStateHandle[SourceMangaListFragment.ARG_SOURCE_TITLE])
	private val sourceKeys: List<String> = checkNotNull(
		savedStateHandle.get<Array<String>>(SourceMangaListFragment.ARG_SOURCE_KEYS),
	).toList()

	private val _state = MutableStateFlow(SourceMangaListState())
	val state: StateFlow<SourceMangaListState> = _state.asStateFlow()

	init {
		load()
	}

	fun remove(ids: Set<Long>) {
		viewModelScope.launch {
			withContext(Dispatchers.IO) {
				database.withTransaction {
					ids.forEach { mangaId ->
						database.getFavouritesDao().delete(mangaId)
						database.getHistoryDao().delete(mangaId)
					}
				}
			}
			_state.update { current ->
				current.copy(manga = current.manga.filterNot { it.id in ids })
			}
		}
	}

	private fun load() {
		viewModelScope.launch {
			val manga = withContext(Dispatchers.IO) {
				database.getMangaDao().findLibraryMangaBySources(sourceKeys).toMangaList()
			}
			_state.value = SourceMangaListState(isLoading = false, manga = manga)
		}
	}
}

data class SourceMangaListState(
	val isLoading: Boolean = true,
	val manga: List<Manga> = emptyList(),
)
