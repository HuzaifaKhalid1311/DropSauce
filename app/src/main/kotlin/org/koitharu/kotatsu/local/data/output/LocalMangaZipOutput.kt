package org.koitharu.kotatsu.local.data.output

import androidx.annotation.WorkerThread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.internal.closeQuietly
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.util.ext.MimeType
import org.koitharu.kotatsu.core.util.ext.deleteAwait
import org.koitharu.kotatsu.core.util.ext.readText
import org.koitharu.kotatsu.core.zip.ZipOutput
import org.koitharu.kotatsu.local.data.MangaIndex
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

class LocalMangaZipOutput(
	rootFile: File,
	manga: Manga,
) : LocalMangaOutput(rootFile) {

	private val output = ZipOutput(File(rootFile.path + ".tmp"))
	private val index = MangaIndex(null)
	private val mutex = Mutex()

	/** Pages are added one by one, so a chapter is only indexed once [flushChapter] confirms it is complete. */
	private val pendingChapters = HashMap<Long, IndexedValue<MangaChapter>>()
	private val writtenPrefixes = HashMap<Long, String>()
	private val previousIndex by lazy(LazyThreadSafetyMode.NONE) {
		if (rootFile.exists()) ZipFile(rootFile).use { zip ->
			zip.getEntry(ENTRY_NAME_INDEX)?.let { MangaIndex(zip.readText(it)) }
		} else null
	}
	private val previousPrefixes by lazy(LazyThreadSafetyMode.NONE) { previousIndex?.pagePrefixes().orEmpty() }
	private val reservedPrefixes by lazy(LazyThreadSafetyMode.NONE) { previousPrefixes.values.toHashSet() }
	private val renamedPrefixes = HashMap<String, String>()
	private var completedChapters = 0
	private var isFinished = false
	private var isMergeBroken = false

	init {
		if (!manga.isLocal) {
			index.setMangaInfo(manga)
		}
	}

	override suspend fun mergeWithExisting() = mutex.withLock {
		if (rootFile.exists()) {
			runInterruptible(Dispatchers.IO) {
				mergeWith(rootFile)
			}
		}
	}

	override suspend fun addCover(file: File, type: MimeType?) = mutex.withLock {
		val name = withExtension(PAGE_NAME_PATTERN.format(0, 0, 0), type)
		runInterruptible(Dispatchers.IO) {
			output.put(name, file)
		}
		index.setCoverEntry(name)
	}

	override suspend fun addPage(chapter: IndexedValue<MangaChapter>, file: File, pageNumber: Int, type: MimeType?) =
		mutex.withLock {
			runInterruptible(Dispatchers.IO) {
				// Bookmarks use the full page path as their identity. Never give it to a different chapter.
				val prefix = writtenPrefixes.getOrPut(chapter.value.id) {
					previousPrefixes[chapter.value.id] ?: run {
						val base = MangaIndex.pagePrefix(chapter)
						if (reservedPrefixes.add(base)) base else "${base}_${chapter.value.id}_"
					}
				}
				output.put(withExtension(prefix + "%04d".format(pageNumber), type), file)
			}
			pendingChapters[chapter.value.id] = chapter
		}

	override suspend fun flushChapter(chapter: MangaChapter): Boolean {
		mutex.withLock {
			pendingChapters.remove(chapter.id)?.let {
				index.addChapter(it, null, writtenPrefixes.getValue(chapter.id))
				completedChapters++
			}
		}
		return false // a zip has no on-disk state until finish()
	}

	override suspend fun finish() = mutex.withLock {
		finishImpl()
	}

	/**
	 * Salvages the chapters that did make it: an interrupted download is finalized instead of thrown away,
	 * so only the chapter that was in progress is lost.
	 */
	override suspend fun cleanup() = mutex.withLock {
		if (isFinished || isMergeBroken || completedChapters == 0) {
			output.file.deleteAwait()
			return@withLock
		}
		if (rootFile.exists()) {
			runInterruptible(Dispatchers.IO) { mergeWith(rootFile) }
		}
		finishImpl()
		// ponytail: pages of the interrupted chapter stay in the archive as unreferenced entries;
		// they are dropped on the next merge. Rewriting the zip to strip them is not worth the extra pass.
	}

	private suspend fun finishImpl() {
		isFinished = true
		runInterruptible(Dispatchers.IO) {
			output.use { output ->
				output.put(ENTRY_NAME_INDEX, index.toString())
				output.finish()
			}
		}
		replaceRootFile(output.file)
	}

	override fun close() {
		output.close()
	}

	@WorkerThread
	private fun mergeWith(other: File) {
		isMergeBroken = true // until it's done: a half copied page must not replace the old download
		ZipFile(other).use { zip ->
			val otherIndex = previousIndex
			val taken = writtenPrefixes.values.toHashSet()
			if (otherIndex != null) {
				renamedPrefixes += index.addChaptersFrom(otherIndex, taken, reservedPrefixes)
			}
			for (entry in zip.entries()) {
				if (entry.name == ENTRY_NAME_INDEX) continue
				val prefix = chapterPrefix(entry.name)
				val newPrefix = renamedPrefixes[prefix]
				if (newPrefix != null) {
					output.copyEntryFrom(zip, entry, newPrefix + entry.name.removePrefix(prefix))
				} else if (prefix !in taken) {
					output.copyEntryFrom(zip, entry)
				}
			}
		}
		isMergeBroken = false
	}

	/** What the names of all pages of one chapter start with, see [PAGE_NAME_PATTERN]. */
	private fun chapterPrefix(pageName: String) = pageName.substringBefore('.').dropLast(4)

	companion object {

		suspend fun filterChapters(file: File, manga: Manga, idsToRemove: Set<Long>) {
			val subject = LocalMangaZipOutput(file, manga)
			try {
				runInterruptible(Dispatchers.IO) { subject.writeWithout(idsToRemove) }
				subject.replaceRootFile(subject.output.file)
			} catch (e: Throwable) {
				subject.closeQuietly()
				subject.output.file.delete()
				throw e
			}
		}
	}

	@WorkerThread
	private fun writeWithout(idsToRemove: Set<Long>) = ZipFile(rootFile).use { zip ->
		val indexEntry = zip.getEntry(ENTRY_NAME_INDEX)
			?: throw IOException("Archive does not contain $ENTRY_NAME_INDEX")
		val newIndex = MangaIndex(zip.readText(indexEntry))
		idsToRemove.forEach { id -> newIndex.removeChapter(id) }
		val chapters = newIndex.getMangaInfo()?.chapters
			?: throw IOException("No chapters found in index")
		val patterns = chapters.map {
			newIndex.getChapterNamesPattern(it)
		}
		val coverEntryName = newIndex.getCoverEntry()
		for (entry in zip.entries()) {
			when {
				entry.name == ENTRY_NAME_INDEX -> output.put(ENTRY_NAME_INDEX, newIndex.toString())
				entry.isDirectory -> output.addDirectory(entry.name)
				entry.name == coverEntryName -> output.copyEntryFrom(zip, entry)
				else -> {
					val name = entry.name.substringBefore('.')
					if (patterns.any { it.matches(name) }) {
						output.copyEntryFrom(zip, entry)
					}
				}
			}
		}
		output.finish()
		output.close()
	}
}
