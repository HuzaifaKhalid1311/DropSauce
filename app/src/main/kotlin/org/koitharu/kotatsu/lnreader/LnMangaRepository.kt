package org.koitharu.kotatsu.lnreader

import android.content.Context
import eu.kanade.tachiyomi.source.model.FilterList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.core.cache.MemoryContentCache
import org.koitharu.kotatsu.core.cache.SourceFileCache
import org.koitharu.kotatsu.core.parser.CachingMangaRepository
import org.koitharu.kotatsu.core.util.ext.isHttpUrl
import org.koitharu.kotatsu.lnreader.js.JsException
import org.koitharu.kotatsu.lnreader.js.JsHost
import org.koitharu.kotatsu.lnreader.model.LnMangaSource
import org.koitharu.kotatsu.lnreader.model.LnPlugin
import org.koitharu.kotatsu.lnreader.model.absoluteUrl
import org.koitharu.kotatsu.lnreader.model.lnMangaId
import org.koitharu.kotatsu.lnreader.model.parseImageRequestHeaders
import org.koitharu.kotatsu.lnreader.model.parseReleaseTime
import org.koitharu.kotatsu.lnreader.model.toManga
import org.koitharu.kotatsu.lnreader.model.toMangaChapter
import org.koitharu.kotatsu.mihon.MihonFilterHost
import org.koitharu.kotatsu.mihon.MihonFilterMapper
import org.koitharu.kotatsu.parsers.InternalParsersApi
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaListFilter
import org.koitharu.kotatsu.parsers.model.MangaListFilterCapabilities
import org.koitharu.kotatsu.parsers.model.MangaListFilterOptions
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.model.SortOrder
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import java.util.EnumSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Bridges an LNReader novel plugin onto [org.koitharu.kotatsu.core.parser.MangaRepository].
 *
 * A "page" here is a chapter of prose, not an image: [getPagesImpl] returns exactly one synthetic
 * [MangaPage] per chapter and the reader pulls the actual html through [getChapterHtml].
 */
@OptIn(InternalParsersApi::class)
class LnMangaRepository(
	override val source: LnMangaSource,
	cache: MemoryContentCache,
	private val jsHost: JsHost,
	private val pluginManager: LnPluginManager,
	context: Context,
) : CachingMangaRepository(cache), MihonFilterHost {

	// The installed one: this repository may be older than the plugin's last update
	private val plugin: LnPlugin
		get() = pluginManager.getById(source.pluginId)?.plugin ?: source.plugin

	private val chapterTexts = SourceFileCache(context, SourceFileCache.Kind.CHAPTER_TEXTS, source.name)
	private val chapterLists = SourceFileCache(context, SourceFileCache.Kind.CHAPTER_LISTS, source.name)

	/** Counts [invalidateCache] calls, so a list still loading with the old settings isn't stored afterwards. */
	private val invalidations = AtomicInteger()

	override val supportsDynamicFilters: Boolean
		get() = plugin.filters != null

	override suspend fun loadDefaultFilterList(): FilterList {
		// Loading it is what brings the filters up to date
		runCatchingCancellable { pluginManager.ensureLoaded(source.pluginId) }
		return LnFilterMapper.toFilterList(plugin.filters)
	}

	// Copied from MihonMangaRepository rather than extracted: sharing it would mean editing that file,
	// and keeping novel paging independent of the Mihon adapter is worth eight duplicated lines.
	private class PaginationState {
		var currentPage = 1
		var lastOffset = -1

		@Volatile
		var hasMorePages = true
	}

	private val paginationStates = ConcurrentHashMap<String, PaginationState>()

	override val sortOrders: Set<SortOrder> =
		EnumSet.of(SortOrder.POPULARITY, SortOrder.UPDATED, SortOrder.RELEVANCE)

	override var defaultSortOrder: SortOrder = SortOrder.POPULARITY

	override val filterCapabilities: MangaListFilterCapabilities
		get() = MangaListFilterCapabilities(
			isSearchSupported = true,
			isMultipleTagsSupported = true,
			// searchNovels(query, page) takes no filters, so the UI must not pretend they combine.
			isSearchWithFiltersSupported = false,
		)

	override suspend fun getList(offset: Int, order: SortOrder?, filter: MangaListFilter?): List<Manga> {
		val state = paginationStates.getOrPut("$order|${filter?.query}|${filter?.tags}") { PaginationState() }
		val page = synchronized(state) {
			if (offset == 0) {
				state.currentPage = 1
				state.lastOffset = 0
				state.hasMorePages = true
			} else if (offset > state.lastOffset) {
				state.lastOffset = offset
				state.currentPage += 1
			}
			state.currentPage
		}
		if (offset > 0 && !state.hasMorePages) return emptyList()

		val query = filter?.query?.trim().orEmpty()
		val result = if (query.isNotEmpty()) {
			call("searchNovels", listOf(query, page))
		} else {
			val options = JSONObject().put("showLatestNovels", order == SortOrder.UPDATED)
			// The dynamic filter sheet hands its state back encoded in filter.tags, so decode it onto a
			// fresh default list and read the plugin's own value shape out of that.
			val working = loadDefaultFilterList()
			MihonFilterMapper.decode(working, filter ?: MangaListFilter.EMPTY)
			LnFilterMapper.toValuesJson(plugin.filters, working)?.let { options.put("filters", it) }
			call("popularNovels", listOf(page, options))
		}
		val novels = (result as? JSONArray).objects()
		// LNReader plugins have no hasNextPage; an empty page is the only end-of-list signal.
		state.hasMorePages = novels.isNotEmpty()
		return novels.map { it.toManga(source) }
	}

	override suspend fun getDetailsImpl(manga: Manga): Manga {
		// Throwing rather than returning `manga` unchanged: the tracker treats a chapter list it did
		// not fetch as "nothing new", so a broken plugin would silently look like an up-to-date novel.
		val novel = call("parseNovel", listOf(manga.url)) as? JSONObject
			?: throw JsException("${source.pluginId}.parseNovel returned no novel for ${manga.url}")
		var chapters = novel.optJSONArray("chapters").objects().withReadDates()
		val totalPages = novel.optInt("totalPages").coerceAtMost(MAX_CHAPTER_PAGES)
		// parsePage exists only on plugins that paginate their chapter list.
		if (plugin.hasParsePage && (totalPages > 1 || totalPages == 1 && chapters.isEmpty())) {
			chapters = loadChapterPages(manga.url, chapters, totalPages)
		}
		// LNReader returns chapters oldest-first, which is already Kotatsu's order — do NOT apply
		// normalizeMihonChapterOrder here, the Mihon adapter two directories over does the opposite.
		val mapped = chapters
			.distinctBy { it.optString("path") }
			.mapIndexed { index, chapter -> chapter.toMangaChapter(source, index + 1) }
		val details = novel.toManga(source, mapped, details = true)
		return details.copy(
			id = manga.id,
			// A query after the path may hold the user's id
			publicUrl = resolveUrl(manga.url, isNovel = true)
				?.let { url -> url.substringBefore('?').takeIf { manga.url.trim('/') in it } ?: url }
				?: details.publicUrl,
		)
	}

	/**
	 * The chapters of a list split into [totalPages], of which [first] is the first one. Like LNReader, a refresh
	 * asks only for the pages that can hold something new: from the top until a known chapter shows up (sites that
	 * list the newest first), and from the last known page on (all others). The rest comes from storage, except
	 * once a week, when everything is asked for again in case the site changed its older chapters.
	 *
	 * One page at a time on purpose: plugins rate-limit.
	 */
	private suspend fun loadChapterPages(novelUrl: String, first: List<JSONObject>, totalPages: Int): List<JSONObject> {
		val now = System.currentTimeMillis()
		val startedAt = invalidations.get()
		val storageKey = "${plugin.version}\n$novelUrl"
		val stored = chapterLists.get(storageKey)
			?.let { runCatching { JSONObject(it) }.getOrNull() }
			?.takeIf { now - it.optLong(KEY_LOADED_AT) in 0..FULL_RELOAD_INTERVAL && it.optInt(KEY_PAGES) <= totalPages }
		val known = stored?.optJSONArray(KEY_CHAPTERS).objects()
		val knownPaths = known.mapTo(HashSet(known.size)) { it.optString("path") }

		val chapters = first.toMutableList()
		var page = if (first.isEmpty()) 0 else 1
		var isComplete = true
		while (isComplete && page < totalPages && chapters.none { it.optString("path") in knownPaths }) {
			val next = loadChapterPage(novelUrl, ++page)
			chapters += next
			isComplete = next.isNotEmpty()
		}
		val isFullLoad = isComplete && page >= totalPages
		if (!isFullLoad) {
			chapters += known
			page = maxOf(page, (stored?.optInt(KEY_PAGES) ?: 0) - 1)
			while (isComplete && page < totalPages) {
				val next = loadChapterPage(novelUrl, ++page)
				chapters += next
				isComplete = next.isNotEmpty()
			}
		}
		val result = chapters.distinctBy { it.optString("path") }
		// An empty page is a site refusing to answer or chapters still locked. Neither may be taken for the whole
		// list, so everything after it is asked for again next time.
		if (isComplete && startedAt == invalidations.get()) {
			chapterLists.put(
				storageKey,
				JSONObject()
					.put(KEY_LOADED_AT, if (isFullLoad || stored == null) now else stored.optLong(KEY_LOADED_AT))
					.put(KEY_PAGES, totalPages)
					.put(KEY_CHAPTERS, JSONArray(result))
					.toString(),
			)
		}
		return result
	}

	private suspend fun loadChapterPage(novelUrl: String, page: Int): List<JSONObject> {
		suspend fun load() = (call("parsePage", listOf(novelUrl, page.toString())) as? JSONObject)
			?.optJSONArray("chapters").objects()

		// Without a second try one bad answer out of dozens failed the whole novel
		val chapters = try {
			load()
		} catch (_: JsException) {
			emptyList()
		}.ifEmpty {
			delay(PAGE_RETRY_DELAY)
			load()
		}
		return chapters.withReadDates()
	}

	/** "3 days ago" is only true today, so dates are read before the list is stored. */
	private fun List<JSONObject>.withReadDates() = onEach {
		if (it.has("releaseTime")) it.put("releaseTime", parseReleaseTime(it.optString("releaseTime")))
	}

	override fun invalidateCache() {
		super.invalidateCache()
		invalidations.incrementAndGet()
		// Many plugins read their settings or login only when they are created
		jsHost.unload(source.pluginId)
		chapterTexts.clear()
		chapterLists.clear()
	}

	/**
	 * One synthetic page per chapter, mirroring `LocalMangaParser`'s epub handling: an empty page list
	 * makes `ReaderViewModel` abort the reader. The html is deliberately NOT fetched here.
	 */
	override suspend fun getPagesImpl(manga: Manga, chapter: MangaChapter): List<MangaPage> = listOf(
		MangaPage(id = chapter.id, url = chapter.url, preview = null, source = source),
	)

	override suspend fun getPageUrl(page: MangaPage): String = page.url

	private val coverRequestHeaders: Headers? by lazy {
		val entries = plugin.parseImageRequestHeaders()
		if (entries.isEmpty()) return@lazy null
		Headers.Builder().apply {
			for ((key, value) in entries) {
				runCatching { add(key, value) }
			}
		}.build()
	}

	override suspend fun getCoverRequestHeaders(coverUrl: String): Headers? = coverRequestHeaders

	// By version too: an updated plugin may clean up the text differently
	override suspend fun getChapterHtml(chapter: MangaChapter): String? = withContext(Dispatchers.IO) {
		chapterTexts.getOrFetchText("${plugin.version}\n${chapter.url}") {
			call("parseChapter", listOf(chapter.url)) as? String
		}
	}

	/**
	 * The download worker treats this as "the source fetches this itself", so handing it a synthetic
	 * response carrying the chapter html lets a novel download with no changes to the worker at all.
	 */
	override suspend fun getImageStream(pageUrl: String, page: MangaPage): Response? {
		val html = call("parseChapter", listOf(page.url)) as? String ?: return null
		return Response.Builder()
			.request(Request.Builder().url(source.absoluteUrl(page.url)).build())
			.protocol(Protocol.HTTP_1_1)
			.code(200)
			.message("OK")
			.body(html.toResponseBody("application/xhtml+xml".toMediaType()))
			.build()
	}

	/**
	 * `resolveUrl` is optional in the plugin contract, and chapter paths are already site-relative, so
	 * falling back to resolving the path keeps "open in browser" working on every plugin instead of
	 * only the few that implement it.
	 */
	override suspend fun getChapterUrl(manga: Manga, chapter: MangaChapter): String? =
		resolveUrl(chapter.url, isNovel = false) ?: source.absoluteUrl(chapter.url).takeIf { it.isHttpUrl() }

	private suspend fun resolveUrl(path: String, isNovel: Boolean): String? {
		if (!plugin.hasResolveUrl) return null
		pluginManager.ensureLoaded(source.pluginId)
		return jsHost.resolveUrl(source.pluginId, path, isNovel).takeIf { it.isHttpUrl() }
	}

	/**
	 * The paths this plugin may use for the novel behind [link], best guess first; empty when the link isn't its
	 * site's. The way it turns a path into a link tells what to cut off. The link may also be a chapter's, whose
	 * novel is often one level up.
	 */
	suspend fun findNovelPaths(link: String): List<String> {
		// What follows the path in a link (a slash, "?ui=42") isn't part of it
		val prefix = resolveUrl(PATH_PROBE, isNovel = true)
			?.takeIf { PATH_PROBE in it }
			?.substringBefore(PATH_PROBE)
			?: plugin.site
		val url = link.substringBefore('#').substringBefore(if ('?' in prefix) '&' else '?')
		val path = url.withoutScheme().removePrefix(prefix.withoutScheme())
		if (path.length == url.withoutScheme().length || path.trim('/').isEmpty()) return emptyList()
		val parent = path.trimEnd('/').substringBeforeLast('/', "")
		return listOfNotNull(path, parent.takeIf { it.trim('/').isNotEmpty() })
	}

	private fun String.withoutScheme() = substringAfter("://").removePrefix("www.")

	/** Loads the novel at [path], or returns null when there is none. */
	suspend fun findNovel(path: String): Manga? =
		getDetails(JSONObject().put("path", path).put("name", path).toManga(source))
			.takeIf { !it.chapters.isNullOrEmpty() && it.title != path }
			// The plugin may write the path in another way than the link, and browsing finds the novel under that one
			?.let { if (it.url.isEmpty()) it.copy(url = path) else it.copy(id = lnMangaId(source.name, it.url)) }

	/** Plugins expose no related-novels API. */
	override suspend fun getRelatedMangaImpl(seed: Manga): List<Manga> = emptyList()

	override suspend fun getFilterOptions(): MangaListFilterOptions = MangaListFilterOptions()

	private suspend fun call(fn: String, args: List<Any?>): Any? = withContext(Dispatchers.IO) {
		pluginManager.ensureLoaded(source.pluginId)
		jsHost.call(source.pluginId, fn, args)
	}

	private companion object {

		/** ponytail: hard cap so a plugin reporting a nonsense totalPages cannot hang the details load. */
		const val MAX_CHAPTER_PAGES = 500

		const val KEY_LOADED_AT = "loadedAt"
		const val KEY_PAGES = "pages"
		const val KEY_CHAPTERS = "chapters"
		const val PAGE_RETRY_DELAY = 2_000L
		const val PATH_PROBE = "dropsauce-path-probe"
		val FULL_RELOAD_INTERVAL = TimeUnit.DAYS.toMillis(7)
	}
}

private fun JSONArray?.objects(): List<JSONObject> {
	if (this == null) return emptyList()
	return (0 until length()).mapNotNull { optJSONObject(it) }
}
