package org.koitharu.kotatsu.core.parser

import android.net.Uri
import androidx.core.net.toUri
import dagger.Reusable
import eu.kanade.tachiyomi.source.online.HttpSource
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.isHttpUrl
import org.koitharu.kotatsu.explore.data.MangaSourcesRepository
import org.koitharu.kotatsu.lnreader.LnMangaRepository
import org.koitharu.kotatsu.lnreader.LnPluginManager
import org.koitharu.kotatsu.lnreader.model.LnMangaSource
import org.koitharu.kotatsu.lnreader.model.lnMangaId
import org.koitharu.kotatsu.mihon.MihonExtensionManager
import org.koitharu.kotatsu.mihon.model.MihonMangaSource
import org.koitharu.kotatsu.parsers.exception.NotFoundException
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaListFilter
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.model.SortOrder
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import javax.inject.Inject

/**
 * Finds the manga behind a site link: a known one from the database, otherwise through the extensions and
 * novel plugins for that site.
 */
@Reusable
class MangaLinkResolver @Inject constructor(
	private val dataRepository: MangaDataRepository,
	private val extensionManager: MihonExtensionManager,
	private val lnPluginManager: LnPluginManager,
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
			val repository = repositoryFactory.create(source)
			runCatchingCancellable {
				if (repository is LnMangaRepository) findNovel(repository, link) else search(repository, source.ownLink(link))
			}.onSuccess { manga ->
				if (manga != null) return manga
			}.onFailure { e ->
				// UnsupportedOperationException: the extension doesn't open links
				if (e !is UnsupportedOperationException) error = e
			}
		}
		throw error ?: NotFoundException("Cannot resolve link", link)
	}

	/** Extensions take links as a search, which is how Mihon hands them over. */
	private suspend fun search(repository: MangaRepository, link: String): Manga? {
		val list = repository.getList(0, SortOrder.RELEVANCE, MangaListFilter(query = link))
		// Several results mean the extension took the link for a text search, or it's a list of titles
		return list.singleOrNull() ?: list.find { it.publicUrl.trimEnd('/') == link.trimEnd('/') }
	}

	/** Novel plugins have no such search, only paths. */
	private suspend fun findNovel(repository: LnMangaRepository, link: String): Manga? {
		val paths = repository.findNovelPaths(link)
		// A plugin may write the same path with other slashes than the link. A novel already in the app counts
		// as the same one only under the path it was saved with.
		for (path in paths) {
			val bare = path.trim('/')
			for (variant in listOf(path, bare, "/$bare", "$bare/", "/$bare/")) {
				dataRepository.findMangaById(lnMangaId(repository.source.name, variant), withChapters = false)
					?.let { return it }
			}
		}
		var error: Throwable? = null
		for (path in paths) {
			runCatchingCancellable { repository.findNovel(path) }
				.onSuccess { if (it != null) return it }
				.onFailure { error = error ?: it }
		}
		error?.let { throw it }
		return null
	}

	private fun findSources(link: String, pkgName: String?): List<MangaSource> {
		val host = link.toUri().siteHost()
		val extensions = extensionManager.getMihonMangaSources()
			.filter { if (pkgName != null) it.pkgName == pkgName else host != null && it.host() == host }
			.mapNotNull { sourcesRepository.resolveActiveSource(it).source as? MihonMangaSource }
			.distinct()
			.sortedByDescending { it.host() == host }
		lnPluginManager.initialize()
		val plugins: List<LnMangaSource> = if (pkgName == null && host != null) {
			lnPluginManager.getAll().filter { it.plugin.site.toUri().siteHost() == host }
		} else {
			emptyList()
		}
		return (extensions + plugins).filterNot { settings.isHiddenByContentFilter(it) }
	}

	private fun MihonMangaSource.site(): Uri? = runCatching { (catalogueSource as? HttpSource)?.baseUrl?.toUri() }.getOrNull()

	private fun MihonMangaSource.host(): String? = site()?.siteHost()

	/** [link] with https:// and www. the way the site itself has them: extensions may take no other. */
	private fun MangaSource.ownLink(link: String): String {
		val site = (this as? MihonMangaSource)?.site()
		val uri = link.toUri()
		if (site == null || site.siteHost() != uri.siteHost()) return link
		return uri.buildUpon().scheme(site.scheme).encodedAuthority(site.encodedAuthority).build().toString()
	}

	private fun Uri.siteHost(): String? = host?.lowercase()?.removePrefix("www.")

	companion object {

		/** Without https:// or www. it takes a path ("site.org/title") to tell a link from a name like "Dr.Stone". */
		private val LINK_REGEX = Regex(
			"(?:https?://|(?<![a-z0-9@/.-])(?:www\\.(?=[a-z0-9])|(?:[a-z0-9-]+\\.)+[a-z]{2,}/))\\S+",
			RegexOption.IGNORE_CASE,
		)

		/** The first link in [text], without the punctuation or closing bracket of the sentence around it. */
		fun findLink(text: String): String? {
			val match = LINK_REGEX.find(text)?.value?.trimEnd { it in ".,;:!?\"'>]}*»”’。，！？」" } ?: return null
			val link = if ('(' in match) match else match.substringBefore(')')
			return if (link.isHttpUrl()) link else "https://$link"
		}
	}
}
