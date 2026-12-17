package org.koitharu.kotatsu.list.domain

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.db.entity.toManga
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.local.data.index.LocalMangaIndex
import org.koitharu.kotatsu.parsers.model.Manga
import javax.inject.Inject

private const val PAGE = 24

/** Grid positions, including headers. Move in page-sized steps to avoid querying on every row. */
data class MangaWindow(val range: IntRange = 0 until PAGE * 2, val retained: Set<Long> = emptySet()) {
	fun move(first: Int, last: Int): MangaWindow {
		val start = (first / PAGE - 1).coerceAtLeast(0) * PAGE
		val end = (maxOf(first, last) / PAGE + 2) * PAGE
		return copy(range = start until end)
	}
}

/** One instance per list or favourites tab. Only explicit selections outlive the visible window. */
class MangaWindowLoader @Inject constructor(
	private val db: MangaDatabase,
	private val mapper: MangaListMapper,
	private val localIndex: LocalMangaIndex,
) {
	val window = MutableStateFlow(MangaWindow())

	fun move(first: Int, last: Int) = window.update { it.move(first, last) }

	fun retain(ids: Set<Long>) = window.update { it.copy(retained = ids) }

	suspend fun prepare(filters: Set<ListFilterOption>) {
		if (ListFilterOption.Downloaded in filters) localIndex.updateIfRequired()
	}

	/** Recreated on a data or display change. Scrolling only maps rows entering the window. */
	inner class Page(
		private val mode: ListMode,
		private val filters: Set<ListFilterOption>,
		private val flags: Int = MangaListMapper.DEFAULTS,
	) {
		private val cache = HashMap<Long, MangaListModel>()

		suspend fun load(ids: Set<Long>): List<MangaListModel> {
			cache.keys.retainAll(ids)
			val missing = ids.filterNot { it in cache }
			if (missing.isNotEmpty()) {
				val titles = loadTitles(missing, filters)
				mapper.toListModelList(titles, mode, flags).associateByTo(cache) { it.id }
			}
			return ids.mapNotNull(cache::get)
		}
	}

	private suspend fun loadTitles(ids: List<Long>, filters: Set<ListFilterOption>): List<Manga> {
		val rows = db.getMangaDao().findByIds(ids)
		val titles = ids.mapNotNull { rows[it]?.toManga() }
		if (ListFilterOption.Downloaded !in filters) return titles
		return coroutineScope {
			val io = Dispatchers.IO.limitedParallelism(6)
			titles.map { title ->
				async(io) {
					// An unreadable file, or one with another id inside, keeps the saved title instead of a blank card.
					if (title.isLocal) title else localIndex.get(title.id, withDetails = false)?.manga?.takeIf { it.id == title.id } ?: title
				}
			}.awaitAll()
		}
	}
}
