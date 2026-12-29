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
	private val writtenPrefixes = HashSet<String>()
	private val renamedPrefixes = HashMap<String, String>()
	private var completedChapters = 0
	private var isFinished = false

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
			val name = pageEntryName(chapter, pageNumber, type)
			writtenPrefixes.add(chapterPrefix(name))
			runInterruptible(Dispatchers.IO) {
				output.put(name, file)
			}
			pendingChapters[chapter.value.id] = chapter
		}

	override suspend fun flushChapter(chapter: MangaChapter): Boolean {
		mutex.withLock {
			pendingChapters.remove(chapter.id)?.let {
				index.addChapter(it, null)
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
		if (isFinished || completedChapters == 0) {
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
		ZipFile(other).use { zip ->
			val otherIndex = zip.getEntry(ENTRY_NAME_INDEX)?.let { MangaIndex(zip.readText(it)) }
			// Page names come from the chapter's place in the source's list, and that moves when the source adds
			// chapters: an old chapter whose names are taken by a new one gets others instead of losing its pages.
			if (otherIndex != null) {
				val oldPrefixes = zip.entries().asSequence().mapTo(HashSet()) { chapterPrefix(it.name) }
				renamedPrefixes += index.addChaptersFrom(otherIndex, writtenPrefixes, oldPrefixes)
			}
			for (entry in zip.entries()) {
				if (entry.name == ENTRY_NAME_INDEX) continue
				val prefix = chapterPrefix(entry.name)
				val newPrefix = renamedPrefixes[prefix]
				if (newPrefix != null) {
					output.copyEntryFrom(zip, entry, newPrefix + entry.name.removePrefix(prefix))
				} else if (prefix !in writtenPrefixes) {
					output.copyEntryFrom(zip, entry)
				}
			}
		}
	}

	/** What the names of all pages of one chapter start with, see [PAGE_NAME_PATTERN]. */
	private fun chapterPrefix(pageName: String) = pageName.substringBefore('.').dropLast(4)

	companion object {

		suspend fun filterChapters(file: File, manga: Manga, idsToRemove: Set<Long>) =
			runInterruptible(Dispatchers.IO) {
				val subject = LocalMangaZipOutput(file, manga)
				try {
					ZipFile(subject.rootFile).use { zip ->
						val indexEntry = zip.getEntry(ENTRY_NAME_INDEX)
							?: throw IOException("Archive does not contain $ENTRY_NAME_INDEX")
						val index = MangaIndex(zip.readText(indexEntry))
						idsToRemove.forEach { id -> index.removeChapter(id) }
						val chapters = index.getMangaInfo()?.chapters
							?: throw IOException("No chapters found in index")
						val patterns = chapters.map {
							index.getChapterNamesPattern(it)
						}
						val coverEntryName = index.getCoverEntry()
						for (entry in zip.entries()) {
							when {
								entry.name == ENTRY_NAME_INDEX -> {
									subject.output.put(ENTRY_NAME_INDEX, index.toString())
								}

								entry.isDirectory -> {
									subject.output.addDirectory(entry.name)
								}

								entry.name == coverEntryName -> {
									subject.output.copyEntryFrom(zip, entry)
								}

								else -> {
									val name = entry.name.substringBefore('.')
									if (patterns.any { it.matches(name) }) {
										subject.output.copyEntryFrom(zip, entry)
									}
								}
							}
						}
						subject.output.finish()
						subject.output.close()
						subject.rootFile.delete()
						subject.output.file.renameTo(subject.rootFile)
					}
				} catch (e: Throwable) {
					subject.closeQuietly()
					try {
						subject.output.file.delete()
					} catch (e2: Throwable) {
						e.addSuppressed(e2)
					}
					throw e
				}
			}
	}
}
