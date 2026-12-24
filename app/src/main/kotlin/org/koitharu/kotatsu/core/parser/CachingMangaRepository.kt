package org.koitharu.kotatsu.core.parser

import android.util.Log
import androidx.collection.MutableLongSet
import coil3.request.CachePolicy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import org.koitharu.kotatsu.BuildConfig
import org.koitharu.kotatsu.core.cache.MemoryContentCache
import org.koitharu.kotatsu.core.cache.SafeDeferred
import org.koitharu.kotatsu.core.logs.breadcrumb
import org.koitharu.kotatsu.core.util.MultiMutex
import org.koitharu.kotatsu.core.util.ext.processLifecycleScope
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.ContinuationInterceptor

abstract class CachingMangaRepository(
	private val cache: MemoryContentCache,
) : MangaRepository, FreshMangaDetailsRepository {

	private val detailsMutex = MultiMutex<Long>()
	private val relatedMangaMutex = MultiMutex<Long>()
	private val pagesMutex = MultiMutex<Long>()

	final override suspend fun getDetails(manga: Manga): Manga = getDetails(manga, CachePolicy.ENABLED)

	final override suspend fun getFreshDetails(manga: Manga): Manga = getDetails(manga, CachePolicy.WRITE_ONLY)

	final override suspend fun getPages(manga: Manga, chapter: MangaChapter): List<MangaPage> = pagesMutex.withLock(chapter.id) {
		val key = pagesKey(manga, chapter)
		cache.getPages(source, key)?.let { pages ->
			logPages(manga, chapter, pages, "cache hit")
			pages.forEach { pageOwners[it.id] = key }
			return pages
		}
		val pages = asyncSafe {
			getPagesImpl(manga, chapter).distinctById()
		}
		cache.putPages(source, key, pages)
		pages
	}.await().also { pages ->
		logPages(manga, chapter, pages, "fetched")
		pages.forEach { pageOwners[it.id] = pagesKey(manga, chapter) }
	}

	final override suspend fun getFreshPages(manga: Manga, chapter: MangaChapter): List<MangaPage> {
		forgetPages(pagesKey(manga, chapter))
		return getPages(manga, chapter)
	}

	/** Drops the page list [page] came from, so opening its chapter again asks the source for a new one. */
	protected fun forgetPagesOf(page: MangaPage) {
		pageOwners[page.id]?.let(::forgetPages)
	}

	protected open fun forgetPages(key: String) {
		cache.removePages(source, key)
	}

	/** Same key as Mihon's ChapterCache: chapter "12" of two manga must not share a page list. */
	protected fun pagesKey(manga: Manga, chapter: MangaChapter) = manga.url + "\n" + chapter.url

	private fun logPages(manga: Manga, chapter: MangaChapter, pages: List<MangaPage>, origin: String) = breadcrumb(TAG) {
		"getPages ${source.name}: manga=${manga.url} chapter=${chapter.url} -> ${pages.size} pages ($origin)"
	}

	final override suspend fun getRelated(seed: Manga): List<Manga> = relatedMangaMutex.withLock(seed.id) {
		cache.getRelatedManga(source, seed.url)?.let { return it }
		val related = asyncSafe {
			getRelatedMangaImpl(seed).filterNot { it.id == seed.id }
		}
		cache.putRelatedManga(source, seed.url, related)
		related
	}.await()

	suspend fun getDetails(manga: Manga, cachePolicy: CachePolicy): Manga = detailsMutex.withLock(manga.id) {
		if (cachePolicy.readEnabled) {
			cache.getDetails(source, manga.url)?.let { return it }
		}
		val details = asyncSafe {
			getDetailsImpl(manga)
		}
		if (cachePolicy.writeEnabled) {
			cache.putDetails(source, manga.url, details)
		}
		details
	}.await()

	open fun invalidateCache() {
		cache.clear(source)
	}

	protected abstract suspend fun getDetailsImpl(manga: Manga): Manga

	protected abstract suspend fun getRelatedMangaImpl(seed: Manga): List<Manga>

	protected abstract suspend fun getPagesImpl(manga: Manga, chapter: MangaChapter): List<MangaPage>

	private suspend fun <T> asyncSafe(block: suspend CoroutineScope.() -> T): SafeDeferred<T> {
		var dispatcher = currentCoroutineContext()[ContinuationInterceptor] as? CoroutineDispatcher
		if (dispatcher == null || dispatcher is MainCoroutineDispatcher) {
			dispatcher = Dispatchers.Default
		}
		return SafeDeferred(
			processLifecycleScope.async(dispatcher) {
				runCatchingCancellable { block() }
			},
		)
	}

	private fun List<MangaPage>.distinctById(): List<MangaPage> {
		if (isEmpty()) {
			return emptyList()
		}
		val result = ArrayList<MangaPage>(size)
		val set = MutableLongSet(size)
		for (page in this) {
			if (set.add(page.id)) {
				result.add(page)
			} else if (BuildConfig.DEBUG) {
				Log.w(null, "Duplicate page: $page")
			}
		}
		return result
	}
}

private const val TAG = "MangaRepository"

/**
 * The chapter key each page id came with. Shared, as a chapter opened before extensions finished loading
 * gets its list and its images from two repositories of the same source.
 */
private val pageOwners = ConcurrentHashMap<Long, String>()
