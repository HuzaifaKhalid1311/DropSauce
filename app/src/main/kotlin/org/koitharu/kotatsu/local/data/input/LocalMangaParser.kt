package org.koitharu.kotatsu.local.data.input

import android.net.Uri
import androidx.core.net.toFile
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toOkioPath
import okio.Path.Companion.toPath
import okio.openZip
import org.jetbrains.annotations.Blocking
import org.koitharu.kotatsu.core.model.LocalMangaSource
import org.koitharu.kotatsu.core.util.AlphanumComparator
import org.koitharu.kotatsu.core.util.MimeTypes
import org.koitharu.kotatsu.core.util.ext.URI_SCHEME_ZIP
import org.koitharu.kotatsu.core.util.ext.isDirectory
import org.koitharu.kotatsu.core.util.ext.isFileUri
import org.koitharu.kotatsu.core.util.ext.isImage
import org.koitharu.kotatsu.core.util.ext.isRegularFile
import org.koitharu.kotatsu.core.util.ext.isZipUri
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.toFileNameSafe
import org.koitharu.kotatsu.core.util.ext.toLegacyFileNameSafe
import org.koitharu.kotatsu.core.util.ext.toListSorted
import org.koitharu.kotatsu.core.util.ext.toPdfUri
import org.koitharu.kotatsu.core.util.ext.toZipUri
import org.koitharu.kotatsu.local.data.MangaIndex
import org.koitharu.kotatsu.local.data.hasEpubExtension
import org.koitharu.kotatsu.local.data.hasPdfExtension
import org.koitharu.kotatsu.local.data.hasZipExtension
import org.koitharu.kotatsu.local.data.hasMangaContent
import org.koitharu.kotatsu.local.data.isEpubFile
import org.koitharu.kotatsu.local.data.isPdfFile
import org.koitharu.kotatsu.local.data.isZipArchive
import org.koitharu.kotatsu.local.data.output.LocalMangaOutput.Companion.ENTRY_NAME_INDEX
import org.koitharu.kotatsu.local.domain.model.LocalManga
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.util.longHashCode
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.parsers.util.toTitleCase
import java.io.File

/**
 * Manga root {dir or zip file}
 * |--- index.json (optional)
 * |--- Page 1.png
 * |--- Page 2.png
 * |---Chapter 1/(dir or zip, optional)
 * |------Page 1.1.png
 * :
 * L--- Page x.png
 */
class LocalMangaParser(private val uri: Uri) {

	constructor(file: File) : this(file.toUri())

	private val rootFile: File = File(uri.schemeSpecificPart)

	suspend fun getManga(withDetails: Boolean): LocalManga = runInterruptible(Dispatchers.IO) {
		val epubFiles = when {
			rootFile.isEpubFile -> listOf(rootFile)
			rootFile.isDirectory -> rootFile.listFiles { f: File -> f.isEpubFile }
				?.sortedWith(compareBy(AlphanumComparator()) { it.name })
				.orEmpty()

			else -> emptyList()
		}
		if (epubFiles.isNotEmpty()) {
			return@runInterruptible getEpubManga(epubFiles, withDetails)
		}
		if (rootFile.isPdfFile) {
			return@runInterruptible getPdfManga(withDetails)
		}
		(uri.resolveFsAndPath()).use { (fileSystem, rootPath) ->
			val index = MangaIndex.read(fileSystem, rootPath / ENTRY_NAME_INDEX)
			val mangaInfo = index?.getMangaInfo(withChapters = withDetails)
			if (mangaInfo != null) {
				val coverEntry: Path? = index.getCoverEntry()?.let { rootPath / it }?.takeIf {
					fileSystem.exists(it)
				}
				mangaInfo.copy(
					source = LocalMangaSource,
					url = rootFile.toUri().toString(),
					coverUrl = coverEntry?.let {
						uri.child(it, resolve = true).toString()
					} ?: fileSystem.findFirstImageUri(rootPath)?.toString(),
					largeCoverUrl = null,
					chapters = if (withDetails) {
						mangaInfo.chapters?.mapNotNull { c ->
							val path = index.getChapterFileName(c.id)?.toPath()
							if (path != null && !fileSystem.exists(rootPath / path)) {
								null
							} else {
								c.copy(
									url = path?.let {
										uri.child(it, resolve = false).toString()
									} ?: uri.toString(),
									source = LocalMangaSource,
								)
							}
						}
					} else {
						null
					},
				)
			} else {
				val title = rootFile.name.fileNameToTitle()
				Manga(
					id = rootFile.absolutePath.longHashCode(),
					title = title,
					url = rootFile.toUri().toString(),
					publicUrl = rootFile.toUri().toString(),
					source = LocalMangaSource,
					coverUrl = (fileSystem.findFirstImageUri(rootPath) ?: findFirstPdfCover())?.toString(),
					chapters = if (withDetails) {
						val chapters = fileSystem.listRecursively(rootPath)
							.mapNotNullTo(HashSet()) { path ->
								when {
									!fileSystem.isRegularFile(path) -> null
									path.isImage() -> path.parent
									hasZipExtension(path.name) || hasPdfExtension(path.name) -> path
									else -> null
								}
							}.sortedWith(compareBy(AlphanumComparator()) { x -> x.toString() })
						chapters.mapIndexed { i, p ->
							val s = if (p.root == rootPath.root) {
								p.relativeTo(rootPath).toString()
							} else {
								p
							}.toString().removePrefix(Path.DIRECTORY_SEPARATOR)
							MangaChapter(
								id = "$i$s".longHashCode(),
								title = p.userFriendlyName(),
								number = 0f,
								volume = 0,
								source = LocalMangaSource,
								uploadDate = 0L,
								url = uri.child(p.relativeTo(rootPath), resolve = false).toString(),
								scanlator = null,
								branch = null,
							)
						}
					} else {
						null
					},
					altTitles = emptySet(),
					rating = -1f,
					contentRating = null,
					tags = emptySet(),
					state = null,
					authors = emptySet(),
					largeCoverUrl = null,
					description = null,
				)
			}.let { LocalManga(it, rootFile) }
		}
	}

	/**
	 * A novel downloaded by the app writes the same `index.json` a cbz download does. Reading it back
	 * keeps the remote manga id and the original chapter ids, which is what links the download to the
	 * source's chapter list, reading history and bookmarks. An imported book has no index and falls
	 * through to the spine-derived path below.
	 */
	@Blocking
	private fun getIndexedEpubManga(file: File, withDetails: Boolean): LocalManga? {
		val (index, entryNames) = uri.resolveFsAndPath().use { (fileSystem, rootPath) ->
			val index = MangaIndex.read(fileSystem, rootPath / ENTRY_NAME_INDEX) ?: return null
			val names = if (withDetails) {
				fileSystem.listRecursively(rootPath).mapTo(HashSet()) { it.toString() }
			} else {
				emptySet()
			}
			index to names
		}
		val info = index.getMangaInfo(withChapters = withDetails) ?: return null
		return LocalManga(
			info.copy(
				source = LocalMangaSource,
				url = file.toUri().toString(),
				publicUrl = file.toUri().toString(),
				coverUrl = index.getCoverEntry()?.let { file.toZipUri(it).toString() },
				largeCoverUrl = null,
				chapters = if (withDetails) {
					info.chapters?.mapNotNull { chapter ->
						// A chapter the index advertises but the archive does not hold is not downloaded,
						// whatever the index says. Reporting it as local made it open blank forever, with
						// no way back to the source; dropping it here just falls back to the network.
						index.getChapterFileName(chapter.id)
							?.takeIf { it.toRootedPath().toString() in entryNames }
							?.let { entry ->
								chapter.copy(url = file.toZipUri(entry).toString(), source = LocalMangaSource)
							}
					}
				} else {
					null
				},
			),
			file,
		)
	}

	@Blocking
	private fun getEpubManga(epubFiles: List<File>, withDetails: Boolean): LocalManga {
		if (epubFiles.size == 1 && !rootFile.isDirectory) {
			getIndexedEpubManga(epubFiles.single(), withDetails)?.let { return it }
		}
		val isCollection = epubFiles.size > 1 || rootFile.isDirectory
		val books = epubFiles.map { it to EpubParser.parse(it, withToc = withDetails) }
		val (firstFile, firstBook) = books.first()
		val chapters = if (withDetails) {
			val result = ArrayList<MangaChapter>()
			var number = 0f
			books.forEachIndexed { bookIndex, (file, book) ->
				val volume = if (isCollection) bookIndex + 1 else 0
				for (item in book.spine) {
					val url = file.toZipUri(item.href).toString()
					result.add(
						MangaChapter(
							id = url.longHashCode(),
							title = item.title,
							number = ++number,
							volume = volume,
							url = url,
							scanlator = null,
							uploadDate = 0L,
							branch = null,
							source = LocalMangaSource,
						),
					)
				}
			}
			result
		} else {
			null
		}
		return LocalManga(
			Manga(
				id = rootFile.absolutePath.longHashCode(),
				title = if (isCollection) {
					rootFile.name.fileNameToTitle()
				} else {
					firstBook.title ?: rootFile.name.fileNameToTitle()
				},
				url = rootFile.toUri().toString(),
				publicUrl = rootFile.toUri().toString(),
				source = LocalMangaSource,
				coverUrl = books.firstNotNullOfOrNull { (file, book) ->
					book.coverHref?.let { file.toZipUri(it).toString() }
				},
				chapters = chapters,
				altTitles = emptySet(),
				rating = -1f,
				contentRating = null,
				tags = emptySet(),
				state = null,
				authors = firstBook.authors,
				largeCoverUrl = null,
				description = firstBook.description,
			),
			rootFile,
		)
	}

	/**
	 * A single PDF is a manga whose pages are drawn from the file while reading. Its own contents list
	 * splits it into chapters; without one it is a single chapter.
	 */
	@Blocking
	private fun getPdfManga(withDetails: Boolean): LocalManga {
		val url = rootFile.toUri().toString()
		// the first chapter keeps the id the whole file had, so progress from before the split carries over
		val firstId = "0${rootFile.name}".longHashCode()
		return LocalManga(
			Manga(
				id = rootFile.absolutePath.longHashCode(),
				title = rootFile.name.fileNameToTitle(),
				url = url,
				publicUrl = url,
				source = LocalMangaSource,
				coverUrl = rootFile.toPdfUri(0).toString(),
				chapters = if (withDetails) {
					val sections = PdfPages.chapters(rootFile).ifEmpty { listOf(null) }
					sections.mapIndexed { i, section ->
						val chapterUrl = section?.let { PdfPages.chapterUrl(rootFile, it.second) } ?: url
						MangaChapter(
							id = if (i == 0) firstId else chapterUrl.longHashCode(),
							title = if (section == null) rootFile.name.fileNameToTitle() else section.first.ifBlank { null },
							number = if (section == null) 0f else i + 1f,
							volume = 0,
							source = LocalMangaSource,
							uploadDate = 0L,
							url = chapterUrl,
							scanlator = null,
							branch = null,
						)
					}
				} else {
					null
				},
				altTitles = emptySet(),
				rating = -1f,
				contentRating = null,
				tags = emptySet(),
				state = null,
				authors = emptySet(),
				largeCoverUrl = null,
				description = null,
			),
			rootFile,
		)
	}

	/** A folder of PDF chapters has no image to use as a cover: the first page of its first PDF stands in. */
	@Blocking
	private fun findFirstPdfCover(): Uri? = rootFile.takeIf { it.isDirectory }
		?.walkTopDown()?.maxDepth(2)
		?.filter { it.isPdfFile }
		?.minWithOrNull(compareBy(AlphanumComparator()) { it.path })
		?.toPdfUri(0)

	suspend fun getMangaInfo(withChapters: Boolean = true): Manga? = runInterruptible(Dispatchers.IO) {
		uri.resolveFsAndPath().use { (fileSystem, rootPath) ->
			val index = MangaIndex.read(fileSystem, rootPath / ENTRY_NAME_INDEX)
			index?.getMangaInfo(withChapters = withChapters)
		}
	}

	/**
	 * True when this file or folder holds at least one real chapter, rather than leftover download
	 * metadata (`index.json` + cover) from a failed, cancelled, or emptied download.
	 */
	suspend fun hasChapters(): Boolean = runInterruptible(Dispatchers.IO) {
		hasChaptersBlocking()
	}

	@Blocking
	fun hasChaptersBlocking(): Boolean {
		if (!rootFile.exists()) return false
		if (rootFile.isPdfFile) return true
		if (rootFile.isDirectory) {
			val indexFile = File(rootFile, ENTRY_NAME_INDEX)
			if (indexFile.isFile) {
				val index = runCatchingCancellable {
					val text = indexFile.readText()
					if (text.length > 2) MangaIndex(text) else null
				}.getOrNull()
				if (index != null) {
					return index.hasAnyChapter { File(rootFile, it).exists() }
				}
			}
			return rootFile.hasMangaContent()
		}
		if (rootFile.isEpubFile) {
			return runCatchingCancellable {
				uri.resolveFsAndPath().use { (fileSystem, rootPath) ->
					val index = MangaIndex.read(fileSystem, rootPath / ENTRY_NAME_INDEX) ?: return@use true
					index.hasAnyChapter { fileSystem.exists(rootPath / it.toRootedPath()) }
				}
			}.getOrDefault(false)
		}
		if (rootFile.isZipArchive) {
			return runCatchingCancellable {
				uri.resolveFsAndPath().use { (fileSystem, rootPath) ->
					val index = MangaIndex.read(fileSystem, rootPath / ENTRY_NAME_INDEX) ?: return@use true
					index.hasChapters()
				}
			}.getOrDefault(false)
		}
		return false
	}

	suspend fun getPages(chapter: MangaChapter): List<MangaPage> = runInterruptible(Dispatchers.IO) {
		if (hasEpubExtension(chapter.url.substringBefore('#'))) {
			// EPUB chapters are rendered as a whole by the text reader - a single synthetic page
			return@runInterruptible listOf(
				MangaPage(
					id = chapter.url.longHashCode(),
					url = chapter.url,
					preview = null,
					source = LocalMangaSource,
				),
			)
		}
		val chapterUri = chapter.url.toUri().resolve()
		if (chapterUri.isFileUri() && chapterUri.toFile().isPdfFile) {
			val file = chapterUri.toFile()
			val pages = PdfPages.chapterPages(chapter.url) ?: (0 until PdfPages.count(file))
			return@runInterruptible pages.map { i ->
				val pageUri = file.toPdfUri(i).toString()
				MangaPage(id = pageUri.longHashCode(), url = pageUri, preview = null, source = LocalMangaSource)
			}
		}
		// A chapter that is a whole archive (a cbz in a folder) owns every image in it, as in Mihon:
		// comic archives, converted CBRs above all, keep their pages in a folder inside
		val isWholeArchive = chapterUri.isFileUri() && chapterUri.toFile().isZipArchive
		chapterUri.resolveFsAndPath().use { (fileSystem, rootPath) ->
			val index = MangaIndex.read(fileSystem, rootPath / ENTRY_NAME_INDEX)
			val entries = fileSystem.listRecursively(rootPath)
				.filter { fileSystem.isRegularFile(it) }
			if (index != null) {
				val pattern = index.getChapterNamesPattern(chapter)
				// index.json and ComicInfo.xml live next to the pages in an imported chapter
				entries.filter { x -> x.isImage() && x.name.substringBefore('.').matches(pattern) }
			} else {
				entries.filter { x -> x.isImage() && (isWholeArchive || x.parent == rootPath) }
			}.toListSorted(compareBy(AlphanumComparator()) { x -> x.toString() })
				.map { x ->
					val entryUri = chapterUri.child(x, resolve = true).toString()
					MangaPage(
						id = entryUri.longHashCode(),
						url = entryUri,
						preview = null,
						source = LocalMangaSource,
					)
				}
		}
	}

	private fun Uri.child(path: Path, resolve: Boolean): Uri {
		val file = fileFromPath()
		val builder = buildUpon()
		val isZip = isZipUri() || file.isZipArchive
		if (isZip) {
			builder.scheme(URI_SCHEME_ZIP)
		}
		if (isZip || !resolve) {
			builder.fragment(path.toString().removePrefix(Path.DIRECTORY_SEPARATOR))
		} else {
			builder.appendEncodedPath(path.relativeTo(file.toOkioPath()).toString())
		}
		return builder.build()
	}

	private fun FileSystem.findFirstImageUri(
		rootPath: Path,
		recursive: Boolean = false
	): Uri? = runCatchingCancellable {
		val list = list(rootPath)
		for (file in list.sortedWith(compareBy(AlphanumComparator()) { x -> x.name })) {
			if (isRegularFile(file)) {
				if (file.isImage()) {
					return@runCatchingCancellable uri.child(file, resolve = true)
				}
				if (recursive && file.isZip()) {
					openZip(file).use { zipFs ->
						zipFs.findFirstImageUri(Path.DIRECTORY_SEPARATOR.toPath())?.let { subUri ->
							val subPath = subUri.path.orEmpty().removePrefix(uri.path.orEmpty())
								.replace(REGEX_PARENT_PATH_PREFIX, "")
							return@runCatchingCancellable uri.child(file, resolve = true)
								.child(subPath.toPath(), resolve = false)
						}
					}
				}
			} else if (recursive && isDirectory(file)) {
				findFirstImageUri(file, true)?.let {
					return@runCatchingCancellable it
				}
			}
		}
		if (recursive) {
			null
		} else {
			findFirstImageUri(rootPath, recursive = true)
		}
	}.onFailure { e ->
		e.printStackTraceDebug()
	}.getOrNull()

	private fun Path.userFriendlyName(): String = name.substringBeforeLast('.')
		.replace('_', ' ')
		.toTitleCase()

	private class FsAndPath(
		val fileSystem: FileSystem,
		val path: Path,
		private val isCloseable: Boolean,
	) : AutoCloseable {

		override fun close() {
			if (isCloseable) {
				fileSystem.close()
			}
		}

		operator fun component1() = fileSystem

		operator fun component2() = path
	}

	companion object {

		private val REGEX_PARENT_PATH_PREFIX = Regex("^(/\\.\\.)+")

		@Blocking
		fun getOrNull(file: File): LocalMangaParser? = if (
			file.canRead() &&
			(file.isZipArchive || file.isEpubFile || file.isPdfFile || (file.isDirectory && file.hasMangaContent()))
		) {
			LocalMangaParser(file)
		} else {
			null
		}

		suspend fun find(roots: Iterable<File>, manga: Manga): LocalMangaParser? = channelFlow {
			val fileNames = setOf(manga.title.toFileNameSafe(), manga.title.toLegacyFileNameSafe())
			for (root in roots) for (fileName in fileNames) {
				launch {
					val parser = getOrNull(File(root, fileName)) ?: getOrNull(File(root, "$fileName.cbz"))
					val info = runCatchingCancellable { parser?.getMangaInfo(withChapters = false) }.getOrNull()
					if (info?.id == manga.id) {
						send(parser)
					}
				}
			}
		}.flowOn(Dispatchers.Default).firstOrNull()

		private fun Path.isImage(): Boolean = MimeTypes.getMimeTypeFromExtension(name)?.isImage == true

		private fun Path.isZip(): Boolean = hasZipExtension(name)

		private fun Uri.resolve(): Uri = if (isFileUri()) {
			val file = toFile()
			if (file.isZipArchive) {
				this
			} else if (file.isDirectory) {
				file.resolve(fragment.orEmpty()).toUri()
			} else {
				this
			}
		} else {
			this
		}

		private fun Uri.fileFromPath(): File = File(requireNotNull(path) { "Uri path is null: $this" })

		@Blocking
		private fun Uri.resolveFsAndPath(): FsAndPath {
			val resolved = resolve()
			return when {
				resolved.isZipUri() -> FsAndPath(
					FileSystem.SYSTEM.openZip(resolved.schemeSpecificPart.toPath()),
					resolved.fragment.orEmpty().toRootedPath(),
					isCloseable = true,
				)

				isFileUri() -> {
					val file = toFile()
					// An epub IS a zip. Without this, reading index.json out of a downloaded novel
					// resolved against the real filesystem and always came back empty, so every
					// download landed in a fresh "Title_N.epub" instead of merging.
					if (file.isZipArchive || file.isEpubFile) {
						FsAndPath(
							FileSystem.SYSTEM.openZip(schemeSpecificPart.toPath()),
							fragment.orEmpty().toRootedPath(),
							isCloseable = true,
						)
					} else {
						FsAndPath(FileSystem.SYSTEM, file.toOkioPath(), isCloseable = false)
					}
				}

				else -> throw IllegalArgumentException("Unsupported uri $resolved")
			}
		}

		private fun String.toRootedPath(): Path = if (startsWith(Path.DIRECTORY_SEPARATOR)) {
			this
		} else {
			Path.DIRECTORY_SEPARATOR + this
		}.toPath()

		private fun String.fileNameToTitle() = substringBeforeLast('.')
			.replace('_', ' ')
			.replaceFirstChar { it.uppercase() }
	}
}
