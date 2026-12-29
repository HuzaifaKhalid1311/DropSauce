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

	/** Filenames give a fallback order for chapters no longer listed by the source. */
	private val spine = sortedMapOf<String, String>()
	private var previousOrder: Set<String> = emptySet()
	/** Chapter id -> entry name of what this download wrote, and new names for older entries that had the same one. */
	private val writtenEntries = HashMap<Long, String>()
	private val renamedEntries = HashMap<String, String>()
	private var coverEntry: String? = null
	private var isFinished = false
	private var isMergeBroken = false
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
			writtenEntries[chapter.value.id] = name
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
		if (isFinished || isMergeBroken || spine.isEmpty()) {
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
			// Insertions can move several chapters at once. Readers outside DropSauce follow the spine.
			val ordered = buildMap {
				for (name in previousOrder) put(name, spine[name] ?: continue)
				for (chapter in manga.chapters.orEmpty()) {
					val name = index.getChapterFileName(chapter.id) ?: continue
					put(name, spine[name] ?: continue)
				}
				putAll(spine)
			}
			output.use { zip ->
				zip.putEpubPackage(manga.id.toString(), manga.title, manga.authors, manga.description, coverEntry, ordered)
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
		isMergeBroken = true // until it's done: a half copied chapter must not replace the old download
		val previousTitles = runCatching { EpubParser.parse(other).spine.associate { it.href to it.title } }
			.getOrDefault(emptyMap())
		// Deletion has no source list. Keep the book's order even when chapter numbers repeat.
		if (excludedIds.isNotEmpty()) previousOrder = previousTitles.keys
		ZipFile(other).use { zip ->
			val previousIndex = zip.getEntry(ENTRY_NAME_INDEX)?.let {
				MangaIndex(zip.getInputStream(it).use { stream -> stream.reader().readText() })
			}
			// Dropping a chapter means not carrying its entry across, which is why the exclusion is
			// resolved here rather than by rewriting the archive in place afterwards.
			val carriedChapters = previousIndex?.getMangaInfo()?.chapters.orEmpty()
				.filterNot { it.id in excludedIds || it.id in writtenEntries }
			// Up to version 1.3.0 two chapters could end up with the same entry: it stays as long as one needs it
			val excludedEntries = (excludedIds + writtenEntries.keys)
				.mapNotNullTo(HashSet()) { previousIndex?.getChapterFileName(it) }
				.minus(carriedChapters.mapNotNullTo(HashSet()) { previousIndex?.getChapterFileName(it.id) })
			// Entry names come from the chapter's place in the source's list, and that moves when the source adds
			// chapters: an old chapter whose name is taken by a new one gets another instead of losing its text.
			for (chapter in carriedChapters) {
				val name = previousIndex?.getChapterFileName(chapter.id) ?: continue
				if (name in writtenEntries.values) {
					renamedEntries.getOrPut(name) {
						// Counting down: the next one pushed away from this name comes before this one in the book
						(999 downTo 100).asSequence().map { name.removeSuffix(".xhtml") + "_$it.xhtml" }
							.first { zip.getEntry(it) == null && it !in renamedEntries.values }
					}
				}
			}
			for (entry in zip.entries()) {
				if (entry.isDirectory || entry.name in GENERATED_ENTRIES) continue
				if (entry.name == "$DIR_CONTENT/$FILE_OPF" || entry.name == "$DIR_CONTENT/$FILE_NCX") continue
				val name = renamedEntries[entry.name] ?: entry.name.takeUnless { it in excludedEntries } ?: continue
				if (spine.containsKey(name)) continue
				output.copyEntryFrom(zip, entry, name)
				if (name.endsWith(".xhtml", ignoreCase = true)) {
					spine[name] = previousTitles[entry.name] ?: name.substringAfterLast('/')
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
				for (chapter in carriedChapters.withIndex()) {
					val name = previousIndex.getChapterFileName(chapter.value.id)
					index.addChapter(chapter, renamedEntries[name] ?: name)
				}
			}
		}
		isMergeBroken = false
	}

	companion object {

		const val DIR_CONTENT = "OEBPS"
		private const val FILE_OPF = "content.opf"
		private const val FILE_NCX = "toc.ncx"
		private const val ENTRY_MIMETYPE = "mimetype"
		private const val ENTRY_CONTAINER = "META-INF/container.xml"
		private const val MIMETYPE_EPUB = "application/epub+zip"

		/** Branch hash and chapter position at download time. */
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
