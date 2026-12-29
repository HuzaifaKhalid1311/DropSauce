package org.koitharu.kotatsu.core.db.dao

import org.koitharu.kotatsu.core.db.entity.MangaWithTags
import org.koitharu.kotatsu.parsers.util.levenshteinDistance
import org.koitharu.kotatsu.search.domain.SearchKind
import org.koitharu.kotatsu.search.domain.splitTagQuery

/** A part of the library that can be searched. The queries are `LIKE` patterns. */
interface MangaSearchDao {

	suspend fun searchByTitle(query: String, limit: Int): List<MangaWithTags>

	suspend fun searchByAuthor(query: String, limit: Int): List<MangaWithTags>

	suspend fun searchByTag(query: String, limit: Int): List<MangaWithTags>
}

suspend fun MangaSearchDao.search(query: String, kind: SearchKind, limit: Int): List<MangaWithTags> = when (kind) {
	SearchKind.SIMPLE,
	SearchKind.TITLE -> searchByTitle("%$query%", limit).sortedBy { it.manga.title.levenshteinDistance(query) }

	SearchKind.AUTHOR -> searchByAuthor("%$query%", limit)
	SearchKind.TAG -> {
		// shortcut: the limit applies before the other genres are checked; fine for a results row
		val genres = splitTagQuery(query)
		searchByTag("%${genres.firstOrNull().orEmpty()}%", limit).filter { it.hasAllTags(genres) }
	}
}

/** Matches the way a single-genre search does (`LIKE %genre%`), for every genre of a multi-genre search. */
private fun MangaWithTags.hasAllTags(genres: Collection<String>): Boolean =
	genres.all { genre -> tags.any { it.title.contains(genre, ignoreCase = true) } }
