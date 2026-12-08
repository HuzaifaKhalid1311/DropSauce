package org.koitharu.kotatsu.local.data.output

import android.graphics.Bitmap
import androidx.core.net.toFile
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runInterruptible
import org.jetbrains.annotations.Blocking
import org.koitharu.kotatsu.core.util.ext.isFileUri
import org.koitharu.kotatsu.core.util.ext.toFileNameSafe
import org.koitharu.kotatsu.core.zip.ZipOutput
import org.koitharu.kotatsu.local.data.LocalStorageChanges
import org.koitharu.kotatsu.local.data.LocalStorageManager
import org.koitharu.kotatsu.local.data.importer.uniqueFile
import org.koitharu.kotatsu.local.data.input.LocalMangaParser
import org.koitharu.kotatsu.local.data.input.PdfOutline
import org.koitharu.kotatsu.local.data.input.PdfPages
import org.koitharu.kotatsu.local.data.isPdfFile
import org.koitharu.kotatsu.local.data.output.LocalNovelEpubOutput.Companion.DIR_CONTENT
import org.koitharu.kotatsu.local.data.output.LocalNovelEpubOutput.Companion.escapeXml
import org.koitharu.kotatsu.local.data.output.LocalNovelEpubOutput.Companion.putEpubPackage
import org.koitharu.kotatsu.local.data.output.LocalNovelEpubOutput.Companion.wrapXhtml
import org.koitharu.kotatsu.local.domain.model.LocalManga
import org.koitharu.kotatsu.parsers.model.Manga
import java.io.File
import java.io.IOException
import javax.inject.Inject

/**
 * Turns a local PDF's text into a new EPUB book, so it reads without pages: one chapter per PDF chapter,
 * the PDF's sub-chapters as headings, and pages with no text (pictures, maps) kept as images. Pictures on
 * pages that also have text are left behind. Needs [PdfPages.isTextSupported].
 */
class PdfToEpubConverter @Inject constructor(
	private val storageManager: LocalStorageManager,
	@LocalStorageChanges private val localStorageChanges: MutableSharedFlow<LocalManga?>,
) {

	/** The new book, or null when the PDF has no text (scanned pages). */
	suspend fun convert(manga: Manga): LocalManga? {
		val dir = storageManager.getDefaultWriteableDir() ?: throw IOException("External files dir unavailable")
		val file = runInterruptible(Dispatchers.IO) { write(manga, dir) } ?: return null
		return LocalMangaParser(file).getManga(withDetails = false).also { localStorageChanges.emit(it) }
	}

	@Blocking
	private fun write(manga: Manga, dir: File): File? {
		val chapters = manga.chapters.orEmpty().mapNotNull { chapter ->
			val uri = chapter.url.toUri()
			val root = uri.takeIf { it.isFileUri() }?.toFile() ?: return@mapNotNull null
			// in a folder of PDFs the chapter url is the folder, with the file after '#'
			val pdf = (if (root.isDirectory) File(root, uri.fragment.orEmpty()) else root)
				.takeIf { it.isPdfFile } ?: return@mapNotNull null
			val pages = PdfPages.chapterPages(chapter.url) ?: (0 until PdfPages.count(pdf))
			Triple(chapter.title ?: pdf.nameWithoutExtension, pdf, pages)
		}
		val title = "${manga.title} - EPUB"
		val target = uniqueFile(dir, "${title.toFileNameSafe()}.epub")
		val tmp = File(target.path + ".tmp")
		val image = File(target.path + ".img")
		try {
			val spine = sortedMapOf<String, String>()
			val images = ArrayList<String>()
			var hasText = false
			var coverEntry: String? = null
			ZipOutput(tmp).use { zip ->
				chapters.firstOrNull()?.let { (_, pdf, pages) ->
					coverEntry = "$DIR_CONTENT/cover.jpg".takeIf { zip.putPageImage(pdf, pages.first, it, image) }
				}
				val outlines = HashMap<File, List<PdfOutline.Entry>>()
				chapters.forEachIndexed { i, (chapterTitle, pdf, pages) ->
					val subHeadings = outlines.getOrPut(pdf) { PdfOutline.readAll(pdf) }
						.filter { it.level > 0 && it.pageIndex in pages }
						.groupBy({ it.pageIndex }, { "h3" to it.title })
					val content = pages.mapIndexed { n, index ->
						val headings = (if (n == 0) listOf("h2" to chapterTitle) else emptyList()) + subHeadings[index].orEmpty()
						val text = PdfPages.text(pdf, index).orEmpty()
						if (text.count { it.isLetterOrDigit() } >= MIN_PAGE_TEXT) {
							hasText = true
							PdfPageText(text, headings)
						} else {
							val name = "img_%05d.jpg".format(images.size)
							val isPicture = zip.putPageImage(pdf, index, "$DIR_CONTENT/$name", image)
							if (isPicture) images += "$DIR_CONTENT/$name"
							PdfPageText("", headings, name.takeIf { isPicture })
						}
					}
					val entry = "$DIR_CONTENT/%05d.xhtml".format(i)
					zip.put(entry, wrapXhtml(chapterTitle, pdfTextToHtml(content)))
					spine[entry] = chapterTitle
				}
				if (!hasText) return null
				zip.putEpubPackage(target.name, title, manga.authors, manga.description, coverEntry, spine, images)
				zip.finish()
			}
			if (!tmp.renameTo(target)) throw IOException("Cannot rename $tmp to $target")
			return target
		} finally {
			tmp.delete()
			image.delete()
		}
	}

	/** Puts page [index] as a JPEG; false (and nothing put) for a blank page. */
	private fun ZipOutput.putPageImage(pdf: File, index: Int, name: String, temp: File): Boolean {
		val bitmap = PdfPages.render(pdf, index, IMAGE_WIDTH, IMAGE_WIDTH * 3 / 2)
		try {
			if (bitmap.isBlank()) return false
			temp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
		} finally {
			bitmap.recycle()
		}
		return put(name, temp)
	}

	private fun Bitmap.isBlank(): Boolean {
		val first = getPixel(0, 0)
		for (x in 0 until BLANK_GRID) for (y in 0 until BLANK_GRID) {
			if (getPixel(x * (width - 1) / (BLANK_GRID - 1), y * (height - 1) / (BLANK_GRID - 1)) != first) return false
		}
		return true
	}

	private companion object {
		const val IMAGE_WIDTH = 1080
		const val MIN_PAGE_TEXT = 10 // fewer letters than this is a picture page (maybe with a page number)
		const val BLANK_GRID = 48
	}
}

/** One PDF page going into the book: its text, the headings that start on it, or its picture when it has no text. */
internal class PdfPageText(val text: String, val headings: List<Pair<String, String>> = emptyList(), val image: String? = null)

/**
 * Joins a chapter's PDF lines back into paragraphs: a line clearly shorter than the chapter's full lines
 * (or a blank one) ends a paragraph, words split by a line-end hyphen are joined, page numbers dropped.
 * Headings take the place of the lines that spell them out, or the top of their page.
 */
internal fun pdfTextToHtml(pages: List<PdfPageText>): String {
	val html = StringBuilder()
	val paragraph = StringBuilder()
	fun flush() {
		if (paragraph.isNotEmpty()) html.append("<p>").append(paragraph.toString().escapeXml()).append("</p>")
		paragraph.clear()
	}
	// a line is (heading tag or null, text)
	val pageLines = pages.map { page -> page.text.lines().map { null to it.trim() }.placeHeadings(page.headings) }
	// measured over the whole chapter, so a short page (a chapter's last) still knows a full line
	val lengths = pageLines.flatten().filter { it.first == null }.map { it.second.length }.filter { it > 0 }.sorted()
	val fullLine = lengths.getOrNull(lengths.size * 4 / 5) ?: 0
	pages.forEachIndexed { i, page ->
		page.image?.let {
			flush()
			html.append("<p><img src=\"").append(it).append("\" alt=\"\"/></p>")
		}
		for ((tag, line) in pageLines[i]) {
			when {
				tag != null -> {
					flush()
					html.append("<$tag>").append(line.escapeXml()).append("</$tag>")
				}
				line.isEmpty() -> flush()
				line.all { it.isDigit() } -> Unit
				else -> {
					if (paragraph.endsWith('-') && line.first().isLowerCase()) {
						paragraph.setLength(paragraph.length - 1)
					} else if (paragraph.isNotEmpty()) {
						paragraph.append(' ')
					}
					paragraph.append(line)
					if (line.length < fullLine * 0.8) flush()
				}
			}
		}
	}
	flush()
	return html.toString()
}

/** Swaps the lines that spell out each heading (maybe over a few lines) for the heading; one not found goes on top. */
private fun List<Pair<String?, String>>.placeHeadings(headings: List<Pair<String, String>>): List<Pair<String?, String>> {
	var lines = this
	// reversed, so the ones put on top keep their order
	for ((tag, title) in headings.asReversed()) {
		val match = lines.findHeading(title.normalized())
		lines = if (match == null) {
			listOf(tag to title) + lines
		} else {
			lines.subList(0, match.first) + (tag to title) + lines.subList(match.last + 1, lines.size)
		}
	}
	return lines
}

private fun List<Pair<String?, String>>.findHeading(target: String): IntRange? {
	if (target.isEmpty()) return null
	for (start in indices) {
		if (this[start].first != null || this[start].second.isEmpty()) continue
		var joined = ""
		for (end in start until minOf(size, start + HEADING_MAX_LINES)) {
			if (this[end].first != null) break
			joined += this[end].second.normalized()
			if (joined == target) return start..end
			if (!target.startsWith(joined)) break
		}
	}
	return null
}

private fun String.normalized() = filter { it.isLetterOrDigit() }.lowercase()

private const val HEADING_MAX_LINES = 4
