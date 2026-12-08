package org.koitharu.kotatsu.local.data.output

import androidx.annotation.WorkerThread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koitharu.kotatsu.core.util.MimeTypes
import org.koitharu.kotatsu.core.util.ext.MimeType
import org.koitharu.kotatsu.core.util.ext.deleteAwait
import org.koitharu.kotatsu.core.util.ext.readText
import org.koitharu.kotatsu.core.zip.ZipOutput
import org.koitharu.kotatsu.local.data.MangaIndex
import org.koitharu.kotatsu.local.data.input.EpubParser
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import java.io.File
import java.util.zip.ZipFile

/**
 * Writes a downloaded web novel as an EPUB, so it reopens through the untouched [EpubParser] and the
 * same text reader that renders imported books.
 *
 * A "page" here is one chapter of html, which is why this exists alongside [LocalMangaZipOutput]
 * rather than branching inside it: the container needs a spine and metadata, not a flat image list.
 *
 * ponytail: illustrations stay as remote `<img>` urls instead of being embedded — the reader resolves
 * those when online. Embedding them means a second fetch pass per chapter for a rarely-used case.
 */
class LocalNovelEpubOutput(
	rootFile: File,
	private val manga: Manga,
) : LocalMangaOutput(rootFile) {

	private val output = ZipOutput(File(rootFile.path + SUFFIX_TMP))
	private val index = MangaIndex(null)
	private val mutex = Mutex()

	/** Spine order is the entry name, which sorts lexically into reading order by construction. */
	private val spine = sortedMapOf<String, String>()
	private var coverEntry: String? = null
	private var isFinished = false
	private var excludedIds: Set<Long> = emptySet()

	init {
		index.setMangaInfo(manga)
	}

	override suspend fun mergeWithExisting() = mutex.withLock {
		if (rootFile.exists()) {
			runInterruptible(Dispatchers.IO) { mergeWith(rootFile) }
		}
	}

	override suspend fun addCover(file: File, type: MimeType?) = mutex.withLock {
		val name = "$DIR_CONTENT/cover." + (MimeTypes.getExtension(type) ?: "jpg")
		runInterruptible(Dispatchers.IO) { output.put(name, file) }
		coverEntry = name
		index.setCoverEntry(name)
	}

	override suspend fun addPage(chapter: IndexedValue<MangaChapter>, file: File, pageNumber: Int, type: MimeType?) =
		mutex.withLock {
			val name = "$DIR_CONTENT/" + ENTRY_PATTERN.format(
				chapter.value.branch.hashCode(),
				chapter.index + 1,
			) + ".xhtml"
			val title = chapter.value.title ?: "Chapter ${chapter.index + 1}"
			runInterruptible(Dispatchers.IO) {
				output.put(name, wrapXhtml(title, file.readText()))
			}
			spine[name] = title
			// The entry name is what maps this chapter id back on read-back, and that mapping is what
			// links the download to the source's chapter list instead of a separate local book.
			index.addChapter(chapter, name)
		}

	override suspend fun flushChapter(chapter: MangaChapter): Boolean = false

	override suspend fun finish() = mutex.withLock {
		finishImpl()
	}

	/** As in the zip output: keep the chapters already written instead of discarding the whole book. */
	override suspend fun cleanup() = mutex.withLock {
		if (isFinished || spine.isEmpty()) {
			output.file.deleteAwait()
			return@withLock
		}
		if (rootFile.exists()) {
			runInterruptible(Dispatchers.IO) { mergeWith(rootFile) }
		}
		finishImpl()
	}

	private suspend fun finishImpl() {
		isFinished = true
		runInterruptible(Dispatchers.IO) {
			output.use { zip ->
				zip.putEpubPackage(manga.id.toString(), manga.title, manga.authors, manga.description, coverEntry, spine)
				zip.put(ENTRY_NAME_INDEX, index.toString())
				zip.finish()
			}
		}
		replaceRootFile(output.file)
	}

	override fun close() = output.close()

	/**
	 * Copies an earlier download's chapters across so a resumed or extended download keeps them. The
	 * generated container files are skipped — [finish] regenerates them from the merged spine.
	 */
	@WorkerThread
	private fun mergeWith(other: File) {
		val previousTitles = runCatching { EpubParser.parse(other).spine.associate { it.href to it.title } }
			.getOrDefault(emptyMap())
		ZipFile(other).use { zip ->
			val previousIndex = zip.getEntry(ENTRY_NAME_INDEX)?.let {
				MangaIndex(zip.getInputStream(it).use { stream -> stream.reader().readText() })
			}
			// Dropping a chapter means not carrying its entry across, which is why the exclusion is
			// resolved here rather than by rewriting the archive in place afterwards.
			val excludedEntries = excludedIds.mapNotNullTo(HashSet()) { previousIndex?.getChapterFileName(it) }
			for (entry in zip.entries()) {
				if (entry.isDirectory || entry.name in GENERATED_ENTRIES) continue
				if (entry.name == "$DIR_CONTENT/$FILE_OPF" || entry.name == "$DIR_CONTENT/$FILE_NCX") continue
				if (entry.name in excludedEntries) continue
				if (spine.containsKey(entry.name)) continue
				output.copyEntryFrom(zip, entry)
				if (entry.name.endsWith(".xhtml", ignoreCase = true)) {
					spine[entry.name] = previousTitles[entry.name] ?: entry.name.substringAfterLast('/')
				}
			}
			if (previousIndex != null) {
				// The cover is copied above but only the index records where it lives, so without this a
				// merge that adds no cover of its own would silently drop it from the rebuilt metadata.
				if (coverEntry == null) {
					previousIndex.getCoverEntry()?.let {
						coverEntry = it
						index.setCoverEntry(it)
					}
				}
				previousIndex.getMangaInfo()?.chapters?.withIndex()
					?.filterNot { it.value.id in excludedIds }
					?.forEach { chapter ->
						index.addChapter(chapter, previousIndex.getChapterFileName(chapter.value.id))
					}
			}
		}
	}

	companion object {

		const val DIR_CONTENT = "OEBPS"
		private const val FILE_OPF = "content.opf"
		private const val FILE_NCX = "toc.ncx"
		private const val ENTRY_MIMETYPE = "mimetype"
		private const val ENTRY_CONTAINER = "META-INF/container.xml"
		private const val MIMETYPE_EPUB = "application/epub+zip"

		/** `<branch hash>_<chapter index>` — stable across resumed downloads, lexical == reading order. */
		private const val ENTRY_PATTERN = "%08d_%05d"

		private val GENERATED_ENTRIES = setOf(ENTRY_MIMETYPE, ENTRY_CONTAINER, ENTRY_NAME_INDEX)

		fun wrapXhtml(title: String, body: String) = buildString {
			append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
			append("<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>")
			append(title.escapeXml())
			append("</title></head><body>")
			append(body)
			append("</body></html>")
		}

		/** Writes the files that make [spine] (entry name to title, in reading order) an EPUB; the caller finishes the zip. */
		@WorkerThread
		fun ZipOutput.putEpubPackage(
			id: String,
			title: String,
			authors: Collection<String>,
			description: String?,
			coverEntry: String?,
			spine: Map<String, String>,
			images: Collection<String> = emptyList(),
		) {
			put(ENTRY_MIMETYPE, MIMETYPE_EPUB)
			put(ENTRY_CONTAINER, containerXml())
			put("$DIR_CONTENT/$FILE_OPF", contentOpf(id, title, authors, description, coverEntry, spine, images))
			put("$DIR_CONTENT/$FILE_NCX", tocNcx(id, title, spine))
		}

		private fun containerXml() = """<?xml version="1.0" encoding="utf-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
	<rootfiles><rootfile full-path="$DIR_CONTENT/$FILE_OPF" media-type="application/oebps-package+xml"/></rootfiles>
</container>"""

		private fun contentOpf(
			id: String,
			title: String,
			authors: Collection<String>,
			description: String?,
			coverEntry: String?,
			spine: Map<String, String>,
			images: Collection<String>,
		) = buildString {
			append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
			append("<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"2.0\" unique-identifier=\"bookid\">")
			append("<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:opf=\"http://www.idpf.org/2007/opf\">")
			append("<dc:identifier id=\"bookid\">").append(id).append("</dc:identifier>")
			append("<dc:title>").append(title.escapeXml()).append("</dc:title>")
			append("<dc:language>und</dc:language>")
			authors.forEach { append("<dc:creator>").append(it.escapeXml()).append("</dc:creator>") }
			description?.let { append("<dc:description>").append(it.escapeXml()).append("</dc:description>") }
			if (coverEntry != null) append("<meta name=\"cover\" content=\"cover-image\"/>")
			append("</metadata><manifest>")
			append("<item id=\"ncx\" href=\"$FILE_NCX\" media-type=\"application/x-dtbncx+xml\"/>")
			coverEntry?.let {
				val media = MimeTypes.getMimeTypeFromExtension(it.substringAfterLast('.'))?.toString() ?: "image/jpeg"
				append("<item id=\"cover-image\" href=\"").append(it.substringAfterLast('/'))
					.append("\" media-type=\"").append(media).append("\" properties=\"cover-image\"/>")
			}
			spine.keys.forEachIndexed { i, entry ->
				append("<item id=\"c$i\" href=\"").append(entry.substringAfterLast('/'))
					.append("\" media-type=\"application/xhtml+xml\"/>")
			}
			images.forEachIndexed { i, entry ->
				append("<item id=\"i$i\" href=\"").append(entry.substringAfterLast('/'))
					.append("\" media-type=\"image/jpeg\"/>")
			}
			append("</manifest><spine toc=\"ncx\">")
			spine.keys.indices.forEach { append("<itemref idref=\"c").append(it.toString()).append("\"/>") }
			append("</spine></package>")
		}

		private fun tocNcx(id: String, title: String, spine: Map<String, String>) = buildString {
			append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
			append("<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\">")
			append("<head><meta name=\"dtb:uid\" content=\"").append(id).append("\"/></head>")
			append("<docTitle><text>").append(title.escapeXml()).append("</text></docTitle><navMap>")
			spine.entries.forEachIndexed { i, (entry, name) ->
				append("<navPoint id=\"n$i\" playOrder=\"").append((i + 1).toString()).append("\">")
				append("<navLabel><text>").append(name.escapeXml()).append("</text></navLabel>")
				append("<content src=\"").append(entry.substringAfterLast('/')).append("\"/></navPoint>")
			}
			append("</navMap></ncx>")
		}

		fun String.escapeXml() = replace("&", "&amp;")
			.replace("<", "&lt;")
			.replace(">", "&gt;")
			.replace("\"", "&quot;")

		/**
		 * Removes chapters from a downloaded novel by rebuilding the epub without their entries.
		 *
		 * [LocalMangaZipOutput.filterChapters] cannot do this: it keeps whatever matches the cbz
		 * page-name pattern, which no epub entry does, so it used to strip every chapter *and* the
		 * container files while leaving an index that still advertised them - the download then opened
		 * blank forever. The remote info comes from the archive's own index because the caller only has
		 * the local manga, which [MangaIndex.setMangaInfo] refuses to store.
		 */
		suspend fun filterChapters(file: File, idsToRemove: Set<Long>) {
			// No index means an imported book rather than a download, so there is nothing to filter and
			// nothing that could tell us which entry belongs to which chapter. Leave the file alone.
			val info = runInterruptible(Dispatchers.IO) {
				ZipFile(file).use { zip ->
					zip.getEntry(ENTRY_NAME_INDEX)?.let { MangaIndex(zip.readText(it)).getMangaInfo() }
				}
			} ?: return
			LocalNovelEpubOutput(file, info).use { output ->
				output.excludedIds = idsToRemove
				output.mergeWithExisting()
				output.finish()
			}
		}
	}
}
