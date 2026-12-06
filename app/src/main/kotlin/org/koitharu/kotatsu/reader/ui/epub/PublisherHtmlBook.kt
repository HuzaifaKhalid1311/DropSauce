package org.koitharu.kotatsu.reader.ui.epub

import android.net.Uri
import org.json.JSONArray
import java.io.Closeable
import java.io.File

internal data class PublisherHtmlChapter(val archive: File?, val entry: String, val title: String)

/** The active and preloaded views use the same reading order, URLs and archive handles. */
internal class PublisherHtmlBook(
	chapters: List<PublisherHtmlChapter>,
	hiddenChapterIndices: Set<Int>,
	customFont: File,
	val remote: PublisherRemoteContent?,
	downloaded: Set<Pair<File, String>>,
) : Closeable {
	val resources = PublisherHtmlResources(chapters.mapNotNull { it.archive }.distinct(), customFont, remote, downloaded)
	val originalChapterCount = chapters.size
	val originalIndices = PublisherTocPages.visibleIndices(chapters.size, hiddenChapterIndices)
	val urls = originalIndices.map { chapters[it].let { chapter -> resources.urlFor(chapter.archive, chapter.entry) } }
	val chapterTitles = originalIndices.map { chapters[it].title }
	val scrollUrl = chapters.firstOrNull()?.let { resources.urlFor(it.archive, PublisherHtmlResources.SCROLL_DOCUMENT_PATH) }
	val scrollUrls = JSONArray(urls.map(Uri::toString)).toString()
	val scrollTitles = JSONArray(chapterTitles).toString()
	private val positions = urls.mapIndexed { index, url -> key(url) to index }.toMap()

	fun positionOf(url: Uri): Int? = positions[key(url)]
	fun isScrollHost(url: Uri): Boolean = scrollUrl?.let(::key) == key(url)

	private fun key(uri: Uri) = uri.host.orEmpty() + uri.path.orEmpty()

	override fun close() {
		resources.close()
		remote?.clearPrepared()
	}
}
