package org.koitharu.kotatsu.core.parser

import androidx.core.net.toUri
import dagger.Reusable
import eu.kanade.tachiyomi.source.online.HttpSource
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.isHttpUrl
import org.koitharu.kotatsu.explore.data.MangaSourcesRepository
import org.koitharu.kotatsu.mihon.MihonExtensionManager
import org.koitharu.kotatsu.mihon.model.MihonMangaSource
import org.koitharu.kotatsu.parsers.exception.NotFoundException
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaListFilter
import org.koitharu.kotatsu.parsers.model.SortOrder
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import javax.inject.Inject

/**
 * Finds the manga behind a site link: a known one from the database, otherwise by searching the link in
 * the extensions for that site, which is how Mihon hands links to them.
 */
@Reusable
class MangaLinkResolver @Inject constructor(
	private val dataRepository: MangaDataRepository,
	private val extensionManager: MihonExtensionManager,
	private val sourcesRepository: MangaSourcesRepository,
	private val repositoryFactory: MangaRepository.Factory,
	private val settings: AppSettings,
) {

	/** @param pkgName the extension that passed [link] on, if one did. It knows its links best, whatever their host. */
	suspend fun resolve(link: String, pkgName: String?): Manga {
		dataRepository.findMangaByPublicUrl(link)?.let { return it }
		extensionManager.ensureReady()
		var error: Throwable? = null
		for (source in findSources(link, pkgName)) {
			runCatchingCancellable {
				val list = repositoryFactory.create(source)
					.getList(0, SortOrder.RELEVANCE, MangaListFilter(query = link))
				// Several results mean the extension took the link for a text search, or it's a list of titles
				list.singleOrNull() ?: list.find { it.publicUrl.trimEnd('/') == link.trimEnd('/') }
			}.onSuccess { manga ->
				if (manga != null) return manga
			}.onFailure { e ->
				// UnsupportedOperationException: the extension doesn't open links
				if (e !is UnsupportedOperationException) error = e
			}
		}
		throw error ?: NotFoundException("Cannot resolve link", link)
	}

	private fun findSources(link: String, pkgName: String?): List<MihonMangaSource> {
		val host = link.toUri().host?.removePrefix("www.")
		return extensionManager.getMihonMangaSources()
			.filter { if (pkgName != null) it.pkgName == pkgName else host != null && it.host() == host }
			.filterNot { settings.isHiddenByContentFilter(it) }
			.mapNotNull { sourcesRepository.resolveActiveSource(it).source as? MihonMangaSource }
			.distinct()
			.sortedByDescending { it.host() == host }
	}

	private fun MihonMangaSource.host(): String? = runCatching {
		(catalogueSource as? HttpSource)?.baseUrl?.toUri()?.host?.removePrefix("www.")
	}.getOrNull()

	companion object {

		fun isValidLink(str: String): Boolean {
			return str.isHttpUrl()
		}
	}
}
