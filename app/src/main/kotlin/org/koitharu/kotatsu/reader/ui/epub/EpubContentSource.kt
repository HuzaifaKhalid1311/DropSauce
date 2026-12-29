package org.koitharu.kotatsu.reader.ui.epub

import androidx.core.net.toUri
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.runBlocking
import org.koitharu.kotatsu.core.model.unwrap
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.util.ext.isZipUri
import org.koitharu.kotatsu.lnreader.model.LnMangaSource
import org.koitharu.kotatsu.lnreader.model.absoluteUrl
import org.koitharu.kotatsu.local.data.input.EpubParser
import org.koitharu.kotatsu.mihon.model.MihonMangaSource
import org.koitharu.kotatsu.parsers.model.MangaChapter
import java.io.Closeable
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

private const val MAX_CSS_BYTES = 512 * 1024

/**
 * Where a chapter's raw HTML, local CSS, and inline images come from. Local EPUBs read them out
 * of a zip; remote text sources fetch them. Everything else in the reader — pagination, locators,
 * highlights, search, progress — only ever touches the compiled text, so it stays content-agnostic.
 */
internal class EpubContentSource(
	private val archives: Map<File, ZipFile>,
	private val repository: MangaRepository?,
	chapters: List<MangaChapter>,
) : Closeable {

	val hasRemote: Boolean get() = repository != null
	private val lock = Any()
	@Volatile
	private var closed = false
	private val byUrl = chapters.associateBy { it.url }
	private val cssCache = ConcurrentHashMap<String, String>()

	/** Blocking. Throws on failure; a failed load must not be cached. */
	fun loadHtml(url: String): String {
		val uri = url.toUri()
		if (uri.isZipUri()) {
			val entryName = uri.fragment.orEmpty()
			return synchronized(lock) {
				check(!closed) { "Archive closed: $url" }
				// Throw rather than return "" on a miss: an empty string reads as a legitimately
				// empty chapter and gets cached, so one unreadable archive blanked the download for
				// good. Failing lets the next bind retry.
				val zip = checkNotNull(archives[File(uri.schemeSpecificPart)]) { "Archive not open: $url" }
				val entry = zip.getEntry(entryName) ?: zip.getEntry(entryName.removePrefix("/"))
				checkNotNull(entry) { "Missing entry $entryName in ${uri.schemeSpecificPart}" }
				zip.getInputStream(entry).bufferedReader().use { reader -> reader.readText() }
			}
		}
		if (repository == null) return ""
		return runBlocking {
			val chapter = byUrl[url] ?: return@runBlocking ""
			repository.getChapterHtml(chapter).orEmpty()
		}
	}

	/** Local EPUB stylesheet text, or null when missing / remote. */
	fun loadCss(chapterUrl: String, href: String): String? {
		if (closed || href.startsWith("http://", true) || href.startsWith("https://", true) || href.startsWith("data:", true)) {
			return null
		}
		val uri = chapterUrl.toUri()
		if (!uri.isZipUri()) return null
		val entryName = resolveEpubEntry(uri.fragment.orEmpty(), href)
		val cacheKey = "${uri.schemeSpecificPart}#$entryName"
		cssCache[cacheKey]?.let { return it.takeIf { s -> s.isNotEmpty() } }
		val loaded = runCatching {
			synchronized(lock) {
				if (closed) return@synchronized ""
				val archive = archives[File(uri.schemeSpecificPart)] ?: return@synchronized ""
				val entry = archive.getEntry(entryName)
					?: archive.getEntry(entryName.removePrefix("/"))
					?: return@synchronized ""
				if (entry.size > MAX_CSS_BYTES) return@synchronized ""
				archive.getInputStream(entry).use { input ->
					val bytes = input.readNBytesCompat(MAX_CSS_BYTES)
					if (bytes.size >= MAX_CSS_BYTES) "" else bytes.toString(Charsets.UTF_8)
				}
			}
		}.getOrDefault("")
		if (!closed) cssCache[cacheKey] = loaded
		return loaded.takeIf { it.isNotEmpty() }
	}

	/** [ByteArray] for an embedded resource, absolute-url [String] for a remote one, or null. */
	fun imageData(chapterUrl: String, source: String): Any? {
		// A downloaded novel keeps its illustrations as absolute urls; let coil fetch those. Inline
		// data: images too - resolving one against the site turned it into a 404.
		if (source.startsWith("http://", true) || source.startsWith("https://", true) ||
			source.startsWith("data:", true)
		) {
			return source
		}
		val uri = chapterUrl.toUri()
		if (uri.isZipUri()) {
			val entryName = resolveEpubEntry(uri.fragment.orEmpty(), source)
			return runCatching {
				synchronized(lock) {
					if (closed) return@synchronized null
					val archive = archives[File(uri.schemeSpecificPart)] ?: return@synchronized null
					val entry = archive.getEntry(entryName)
						?: archive.getEntry(entryName.removePrefix("/"))
						?: return@synchronized null
					archive.getInputStream(entry).use { it.readBytes() }
				}
			}.getOrNull()
		}
		return resolveRemote(source)
	}

	fun resolveExternalLink(chapterUrl: String, href: String): String? {
		val uri = chapterUrl.toUri()
		if (uri.isZipUri()) {
			return href.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
		}
		return resolveRemote(href)
	}

	override fun close() {
		synchronized(lock) {
			closed = true
			archives.values.forEach { runCatching { it.close() } }
		}
	}

	private fun resolveRemote(value: String): String? {
		if (repository == null) return null
		return when (val novelSource = repository.source.unwrap()) {
			is LnMangaSource -> novelSource.absoluteUrl(value)
			is MihonMangaSource -> (novelSource.catalogueSource as? HttpSource)
				?.let { resolveAgainst(it.baseUrl, value) }
			else -> null
		}
	}

	private fun resolveAgainst(baseUrl: String, value: String): String = when {
		value.startsWith("http://") || value.startsWith("https://") -> value
		value.startsWith("//") -> "https:$value"
		else -> baseUrl.trimEnd('/') + "/" + value.trimStart('/')
	}

	private fun resolveEpubEntry(chapterEntry: String, source: String): String {
		val cleanSource = source.substringBefore('#').substringBefore('?')
		val baseDir = chapterEntry.replace('\\', '/').substringBeforeLast('/', "")
		return EpubParser.resolveHref(baseDir, cleanSource)
	}

	private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
		val buffer = java.io.ByteArrayOutputStream()
		val chunk = ByteArray(4096)
		while (buffer.size() < limit) {
			val read = read(chunk, 0, minOf(chunk.size, limit - buffer.size()))
			if (read < 0) break
			buffer.write(chunk, 0, read)
		}
		return buffer.toByteArray()
	}
}
