package org.koitharu.kotatsu.local.data.output

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.Closeable
import org.koitharu.kotatsu.core.model.isNovelSource
import org.koitharu.kotatsu.core.prefs.DownloadFormat
import org.koitharu.kotatsu.core.util.MimeTypes
import org.koitharu.kotatsu.core.util.ext.MimeType
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.toFileNameSafe
import org.koitharu.kotatsu.core.util.ext.toLegacyFileNameSafe
import org.koitharu.kotatsu.local.data.input.LocalMangaParser
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import java.io.File

sealed class LocalMangaOutput(
	val rootFile: File,
) : Closeable {

	abstract suspend fun mergeWithExisting()

	abstract suspend fun addCover(file: File, type: MimeType?)

	abstract suspend fun addPage(chapter: IndexedValue<MangaChapter>, file: File, pageNumber: Int, type: MimeType?)

	abstract suspend fun flushChapter(chapter: MangaChapter): Boolean

	/**
	 * Drops a chapter that failed partway, so its pages never end up saved as a complete chapter.
	 * Only a folder download stores a chapter before it is flushed; the single-file outputs only
	 * index what was flushed.
	 */
	open suspend fun discardChapter(chapter: MangaChapter) = Unit

	abstract suspend fun finish()

	abstract suspend fun cleanup()

	protected fun pageEntryName(chapter: IndexedValue<MangaChapter>, pageNumber: Int, type: MimeType?): String =
		withExtension(PAGE_NAME_PATTERN.format(chapter.value.branch.hashCode(), chapter.index + 1, pageNumber), type)

	protected fun withExtension(name: String, type: MimeType?): String =
		MimeTypes.getExtension(type)?.let { "$name.$it" } ?: name

	/**
	 * Puts the freshly written [temp] archive in place of [rootFile]. The previous download is only
	 * dropped once the new one is actually in place: deleting first and ignoring the rename result
	 * meant a failed rename left nothing on disk at all, so the book opened empty afterwards.
	 *
	 * The backup keeps the `.tmp` suffix so the usual temp sweep collects it if we die mid-swap.
	 */
	protected suspend fun replaceRootFile(temp: File) = withContext(Dispatchers.IO) {
		val backup = File(rootFile.path + ".bak" + SUFFIX_TMP)
		backup.delete()
		val hasBackup = rootFile.exists() && rootFile.renameTo(backup)
		if (!hasBackup) {
			rootFile.delete()
		}
		if (temp.renameTo(rootFile)) {
			backup.delete()
		} else {
			if (hasBackup) {
				backup.renameTo(rootFile)
			}
			error("Cannot move $temp to $rootFile")
		}
	}

	companion object {

		const val ENTRY_NAME_INDEX = "index.json"
		const val SUFFIX_TMP = ".tmp"

		/** Branch, chapter and page of an image in the archive. */
		const val PAGE_NAME_PATTERN = "%08d_%04d%04d"
		private val mutex = Mutex()

		suspend fun getOrCreate(
			root: File,
			manga: Manga,
			format: DownloadFormat,
		): LocalMangaOutput = withContext(Dispatchers.IO) {
			val targetFormat = if (format == DownloadFormat.AUTOMATIC) {
				if (manga.chapters.let { it != null && it.size <= 3 }) {
					DownloadFormat.SINGLE_CBZ
				} else {
					DownloadFormat.MULTIPLE_CBZ
				}
			} else {
				format
			}
			checkNotNull(getImpl(root, manga, onlyIfExists = false, format = targetFormat))
		}

		suspend fun get(root: File, manga: Manga): LocalMangaOutput? = withContext(Dispatchers.IO) {
			getImpl(root, manga, onlyIfExists = true, format = DownloadFormat.AUTOMATIC)
		}

		private suspend fun getImpl(
			root: File,
			manga: Manga,
			onlyIfExists: Boolean,
			format: DownloadFormat,
		): LocalMangaOutput? = mutex.withLock {
			// A title downloaded before the naming changed keeps growing in its old file.
			getByName(root, manga.title.toLegacyFileNameSafe(), manga, onlyIfExists = true, format)
				?: getByName(root, manga.title.toFileNameSafe(), manga, onlyIfExists, format)
		}

		private suspend fun getByName(
			root: File,
			baseName: String,
			manga: Manga,
			onlyIfExists: Boolean,
			format: DownloadFormat,
		): LocalMangaOutput? {
			var i = 0
			// A novel's chapters are prose, so it downloads into an epub instead of a cbz.
			val isNovel = manga.source.isNovelSource
			while (true) {
				val fileName = if (i == 0) baseName else baseName + "_$i"
				val dir = File(root, fileName)
				val zip = File(root, "$fileName.cbz")
				val epub = File(root, "$fileName.epub")
				i++
				if (isNovel) {
					return when {
						epub.isFile -> if (canWriteTo(epub, manga)) {
							LocalNovelEpubOutput(epub, manga)
						} else {
							continue
						}

						onlyIfExists -> null
						else -> LocalNovelEpubOutput(epub, manga)
					}
				}
				return when {
					dir.isDirectory -> {
						if (canWriteTo(dir, manga)) {
							LocalMangaDirOutput(dir, manga)
						} else {
							continue
						}
					}

					zip.isFile -> if (canWriteTo(zip, manga)) {
						LocalMangaZipOutput(zip, manga)
					} else {
						continue
					}

					!onlyIfExists -> when (format) {
						DownloadFormat.AUTOMATIC -> null
						DownloadFormat.SINGLE_CBZ -> LocalMangaZipOutput(zip, manga)
						DownloadFormat.MULTIPLE_CBZ -> LocalMangaDirOutput(dir, manga)
					}

					else -> null
				}
			}
		}

		private suspend fun canWriteTo(file: File, manga: Manga): Boolean {
			val info = runCatchingCancellable {
				LocalMangaParser(file).getMangaInfo()
			}.onFailure {
				it.printStackTraceDebug()
			}.getOrNull() ?: return false
			return info.id == manga.id
		}
	}
}
