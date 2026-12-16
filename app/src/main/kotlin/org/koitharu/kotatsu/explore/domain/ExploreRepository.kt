package org.koitharu.kotatsu.explore.domain

import org.koitharu.kotatsu.core.model.forSuggestions
import org.koitharu.kotatsu.core.model.isNsfw
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.asArrayList
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.explore.data.MangaSourcesRepository
import org.koitharu.kotatsu.history.data.HistoryRepository
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaListFilter
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.util.almostEquals
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.suggestions.domain.TagsBlacklist
import javax.inject.Inject

class ExploreRepository @Inject constructor(
	private val settings: AppSettings,
	private val sourcesRepository: MangaSourcesRepository,
	private val historyRepository: HistoryRepository,
	private val mangaRepositoryFactory: MangaRepository.Factory,
) {

	/** A random title from [source], or from any enabled extension when it's null. */
	suspend fun findRandomManga(source: MangaSource?): Manga {
		val tagsBlacklist = TagsBlacklist(settings.suggestionsTagsBlacklist, 0.4f)
		val skipNsfw = settings.isSuggestionsExcludeNsfw && source?.isNsfw() != true
		val tags = historyRepository.getPopularTags(TAGS_LIMIT).mapNotNull {
			if (it in tagsBlacklist) null else it.title
		}
		val sources = if (source != null) {
			listOf(source)
		} else {
			sourcesRepository.ensureMihonSourcesLoaded()
			sourcesRepository.getEnabledSources().forSuggestions(skipNsfw)
		}
		for (i in 0..4) {
			val list = getList(sources.randomOrNull() ?: break, tags, tagsBlacklist, skipNsfw)
			val manga = list.randomOrNull() ?: continue
			val details = runCatchingCancellable {
				mangaRepositoryFactory.create(manga.source).getDetails(manga)
			}.getOrNull() ?: continue
			if ((skipNsfw && details.isNsfw()) || settings.isHiddenByContentFilter(details) || details in tagsBlacklist) {
				continue
			}
			return details
		}
		throw NoSuchElementException()
	}

	private suspend fun getList(
		source: MangaSource,
		tags: List<String>,
		blacklist: TagsBlacklist,
		skipNsfw: Boolean,
	): List<Manga> = runCatchingCancellable {
		val repository = mangaRepositoryFactory.create(source)
		val order = repository.sortOrders.random()
		val availableTags = repository.getFilterOptions().availableTags
		val tag = tags.firstNotNullOfOrNull { title ->
			availableTags.find { x -> x.title.almostEquals(title, 0.4f) }
		}
		val list = repository.getList(
			offset = 0,
			order = order,
			filter = MangaListFilter(tags = setOfNotNull(tag)),
		).asArrayList()
		list.removeAll { (skipNsfw && it.isNsfw()) || settings.isHiddenByContentFilter(it) }
		if (blacklist.isNotEmpty()) {
			list.removeAll { manga -> manga in blacklist }
		}
		list
	}.onFailure {
		it.printStackTraceDebug()
	}.getOrDefault(emptyList())

	private companion object {
		const val TAGS_LIMIT = 16
	}
}
