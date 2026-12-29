package org.koitharu.kotatsu.local.data.output

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.koitharu.kotatsu.core.model.MissingMangaSource
import org.koitharu.kotatsu.core.util.ext.readText
import org.koitharu.kotatsu.core.zip.ZipOutput
import org.koitharu.kotatsu.local.data.MangaIndex
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** Writes downloads with made-up pages: every page's content names the chapter it belongs to. */
class LocalMangaOutputTest {

	@get:Rule
	val folder = TemporaryFolder()

	private val source = MissingMangaSource("TEST")
	private lateinit var cbz: File
	private lateinit var epub: File
	private lateinit var dir: File

	@Before
	fun setUp() {
		cbz = File(folder.root, "Title.cbz")
		epub = File(folder.root, "Title.epub")
		dir = folder.newFolder("Title")
	}

	private val manga = Manga(
		id = 1L, title = "Title", altTitles = emptySet(), url = "/title", publicUrl = "", rating = 0f,
		contentRating = null, coverUrl = null, tags = emptySet(), state = null, authors = emptySet(), source = source,
	)

	/** Chapter [number], standing at [position] in the source's list. */
	private fun chapter(number: Int, position: Int = number - 1) = IndexedValue(
		position,
		MangaChapter(
			id = number.toLong(), title = "Chapter $number", number = number.toFloat(), volume = 0, url = "/$number",
			scanlator = null, uploadDate = 0L, branch = null, source = source,
		),
	)

	private suspend fun LocalMangaOutput.addPages(chapter: IndexedValue<MangaChapter>, count: Int = 2) =
		repeat(count) { page ->
			val file = folder.newFile().apply { writeText("ch${chapter.value.id} p$page") }
			addPage(chapter, file, page, null)
		}

	private suspend fun LocalMangaOutput.addChapters(chapters: List<IndexedValue<MangaChapter>>, pages: Int = 2) =
		chapters.forEach {
			addPages(it, pages)
			flushChapter(it.value)
		}

	private fun download(output: LocalMangaOutput, vararg chapters: IndexedValue<MangaChapter>, pages: Int = 2) =
		runBlocking {
			output.use {
				it.addChapters(chapters.toList(), pages)
				it.mergeWithExisting()
				it.finish()
				it.cleanup()
			}
		}

	private fun downloadCbz(vararg chapters: IndexedValue<MangaChapter>, pages: Int = 2) =
		download(LocalMangaZipOutput(cbz, manga), *chapters, pages = pages)

	/** What the reader shows for each saved chapter: the entries matching the pattern in the index. */
	private fun readCbz(file: File = cbz): Map<Long, List<String>> = ZipFile(file).use { zip ->
		val index = MangaIndex(zip.readText(zip.getEntry("index.json")))
		index.getMangaInfo()!!.chapters!!.associate { chapter ->
			val pattern = index.getChapterNamesPattern(chapter)
			chapter.id to zip.entries().asSequence()
				.filter { it.name.substringBefore('.').matches(pattern) }
				.sortedBy { it.name }
				.map { zip.readText(it) }
				.toList()
		}
	}

	private fun readEpub(): Map<Long, String> = ZipFile(epub).use { zip ->
		val index = MangaIndex(zip.readText(zip.getEntry("index.json")))
		index.getMangaInfo()!!.chapters!!.associate {
			it.id to zip.readText(zip.getEntry(index.getChapterFileName(it.id)!!))
		}
	}

	private fun readDir(): Map<Long, List<String>> {
		val index = MangaIndex(File(dir, "index.json").readText())
		return index.getMangaInfo()!!.chapters!!.associate { chapter ->
			chapter.id to ZipFile(File(dir, index.getChapterFileName(chapter.id)!!)).use { zip ->
				zip.entries().asSequence().sortedBy { it.name }.map { zip.readText(it) }.toList()
			}
		}
	}

	private fun pages(vararg chapters: Long, count: Int = 2) =
		chapters.associateWith { id -> List(count) { "ch$id p$it" } }

	private fun assertNoLeftovers() =
		assertEquals(emptyList<File>(), folder.root.walk().filter { it.extension == "tmp" && "Title" in it.path }.toList())

	// Single CBZ file

	@Test
	fun `cbz keeps every chapter's pages`() {
		downloadCbz(chapter(1), chapter(2))
		assertEquals(pages(1, 2), readCbz())
		assertNoLeftovers()
	}

	@Test
	fun `adding an earlier chapter to a cbz keeps the pages of the later ones`() {
		downloadCbz(chapter(5), chapter(6))
		downloadCbz(chapter(1))
		assertEquals(pages(1, 5, 6), readCbz())
		downloadCbz(chapter(3))
		assertEquals(pages(1, 3, 5, 6), readCbz())
	}

	@Test
	fun `a chapter the source inserted later does not take over an old one's pages`() {
		downloadCbz(chapter(1), chapter(3, position = 1), chapter(4, position = 2))
		downloadCbz(chapter(2, position = 1))
		assertEquals(pages(1, 2, 3, 4), readCbz())
		downloadCbz(chapter(5, position = 2))
		assertEquals(pages(1, 2, 3, 4, 5), readCbz())
	}

	@Test
	fun `a chapter downloaded again after its pages were renamed stays apart from the others`() {
		downloadCbz(chapter(1), chapter(2))
		downloadCbz(chapter(9, position = 0))
		downloadCbz(chapter(1, position = 1))
		assertEquals(pages(1, 2, 9), readCbz())
		downloadCbz(chapter(2, position = 2))
		assertEquals(pages(1, 2, 9), readCbz())
	}

	@Test
	fun `downloading a cbz chapter again replaces all of its pages`() {
		downloadCbz(chapter(1), chapter(2), pages = 5)
		downloadCbz(chapter(2), pages = 3)
		assertEquals(pages(1, count = 5) + pages(2, count = 3), readCbz())
	}

	@Test
	fun `cbz from an older version with other page names can grow`() {
		val old = MangaIndex(null)
		old.setMangaInfo(manga)
		old.addChapter(chapter(2), null)
		val page = folder.newFile().apply { writeText("ch2 p0") }
		ZipOutput(cbz).use {
			it.put("00000000_002000", page)
			it.put("index.json", old.toString().replace("00000000_0002\\\\d{4}", "00000000_002\\\\d{3}"))
			it.finish()
		}
		assertEquals(pages(2, count = 1), readCbz())
		downloadCbz(chapter(1), pages = 1)
		assertEquals(pages(1, 2, count = 1), readCbz())
	}

	@Test
	fun `interrupted cbz keeps the finished chapters only`() {
		downloadCbz(chapter(4))
		runBlocking {
			LocalMangaZipOutput(cbz, manga).use {
				it.addChapters(listOf(chapter(1)))
				it.addPages(chapter(2), count = 1)
				it.cleanup()
			}
		}
		assertEquals(pages(1, 4), readCbz())
		assertNoLeftovers()
	}

	@Test
	fun `interrupted chapter does not damage the old one with the same page names`() {
		downloadCbz(chapter(3, position = 1))
		runBlocking {
			LocalMangaZipOutput(cbz, manga).use {
				it.addChapters(listOf(chapter(1)))
				it.addPages(chapter(2, position = 1), count = 1)
				it.cleanup()
			}
		}
		assertEquals(pages(1, 3), readCbz())
	}

	@Test
	fun `cbz interrupted before the first chapter leaves the old download alone`() {
		downloadCbz(chapter(1))
		val before = cbz.readBytes()
		runBlocking {
			LocalMangaZipOutput(cbz, manga).use {
				it.addPages(chapter(2))
				it.cleanup()
			}
		}
		assertTrue(before.contentEquals(cbz.readBytes()))
		assertNoLeftovers()
	}

	@Test
	fun `old download comes back when the new file cannot take its place`() {
		downloadCbz(chapter(1))
		runBlocking {
			LocalMangaZipOutput(cbz, manga).use {
				it.addChapters(listOf(chapter(2)))
				it.mergeWithExisting()
				assertTrue(File(cbz.path + ".tmp").delete()) // so that there is nothing to move into place
				assertThrows(IllegalStateException::class.java) { runBlocking { it.finish() } }
				it.cleanup()
			}
		}
		assertEquals(pages(1), readCbz())
		assertNoLeftovers()
	}

	@Test
	fun `deleting a cbz chapter keeps the others`() {
		downloadCbz(chapter(5), chapter(6))
		downloadCbz(chapter(1))
		runBlocking { LocalMangaZipOutput.filterChapters(cbz, manga, setOf(5L)) }
		assertEquals(pages(1, 6), readCbz())
	}

	// Folder with a file per chapter

	@Test
	fun `folder grows without touching the older chapters`() {
		download(LocalMangaDirOutput(dir, manga), chapter(5), chapter(6))
		download(LocalMangaDirOutput(dir, manga), chapter(1), chapter(7, position = 4))
		assertEquals(pages(1, 5, 6, 7), readDir())
		assertNoLeftovers()
	}

	@Test
	fun `interrupted folder keeps the finished chapters only`() {
		runBlocking {
			LocalMangaDirOutput(dir, manga).use {
				it.addChapters(listOf(chapter(1)))
				it.addPages(chapter(2), count = 1)
				it.cleanup()
			}
		}
		assertEquals(pages(1), readDir().filterKeys { it == 1L })
		assertEquals(listOf("0 Chapter 1.cbz", "index.json"), dir.list()!!.sorted())
	}

	@Test
	fun `a chapter given up on is not saved in a folder`() {
		runBlocking {
			LocalMangaDirOutput(dir, manga).use {
				it.addChapters(listOf(chapter(1)))
				it.addPages(chapter(2), count = 1)
				it.discardChapter(chapter(2).value)
				it.finish()
			}
		}
		assertEquals(pages(1), readDir())
		assertNoLeftovers()
	}

	@Test
	fun `folder interrupted before the first chapter is removed`() {
		runBlocking {
			LocalMangaDirOutput(dir, manga).use {
				it.addPages(chapter(1), count = 1)
				it.cleanup()
			}
		}
		assertFalse(dir.exists())
	}

	// Novels

	private fun assertNovel(vararg chapters: Long) {
		val saved = readEpub()
		assertEquals(chapters.toSet(), saved.keys)
		saved.forEach { (id, text) -> assertTrue("chapter $id is $text", "ch$id p0" in text) }
	}

	@Test
	fun `novel grows and keeps the older chapters`() {
		download(LocalNovelEpubOutput(epub, manga), chapter(5), chapter(6), pages = 1)
		download(LocalNovelEpubOutput(epub, manga), chapter(1), pages = 1)
		assertNovel(1, 5, 6)
		assertNoLeftovers()
	}

	@Test
	fun `a novel chapter the source inserted later does not replace an old one`() {
		download(LocalNovelEpubOutput(epub, manga), chapter(1), chapter(3, position = 1), pages = 1)
		download(LocalNovelEpubOutput(epub, manga), chapter(2, position = 1), pages = 1)
		assertNovel(1, 2, 3)
		download(LocalNovelEpubOutput(epub, manga), chapter(4, position = 1), pages = 1)
		assertNovel(1, 2, 3, 4)
		// Other apps read the chapters in the order of their names
		val inOrder = ZipFile(epub).use { zip ->
			zip.entries().asSequence().filter { it.name.endsWith(".xhtml") }.sortedBy { it.name }.map { zip.readText(it) }.toList()
		}
		assertEquals(listOf(1, 4, 2, 3), inOrder.map { text -> (1..4).single { "ch$it p0" in text } })
	}

	@Test
	fun `a novel chapter that shares another one's text since version 1_3_0 can be downloaded again`() {
		download(LocalNovelEpubOutput(epub, manga), chapter(1), chapter(2), pages = 1)
		val damaged = File(folder.root, "damaged.epub")
		ZipFile(epub).use { zip ->
			val index = MangaIndex(zip.readText(zip.getEntry("index.json")))
			index.addChapter(chapter(3), index.getChapterFileName(2L))
			ZipOutput(damaged).use { output ->
				zip.entries().asSequence().filter { it.name != "index.json" }.forEach { output.copyEntryFrom(zip, it) }
				output.put("index.json", index.toString())
				output.finish()
			}
		}
		assertTrue(damaged.renameTo(epub))
		download(LocalNovelEpubOutput(epub, manga), chapter(3), pages = 1)
		assertNovel(1, 2, 3)
	}

	@Test
	fun `old download stays when it cannot be read to the end`() {
		for (file in listOf(cbz, epub)) {
			val output = { if (file == cbz) LocalMangaZipOutput(cbz, manga) else LocalNovelEpubOutput(epub, manga) }
			download(output(), chapter(1), chapter(2), pages = 1)
			val bytes = file.readBytes()
			// Break the text of the first chapter, right after its header
			val name = ZipFile(file).use { zip -> zip.entries().asSequence().first { "_0001" in it.name || "_00001" in it.name }.name }
			val start = String(bytes, Charsets.ISO_8859_1).indexOf(name) + name.length
			bytes.fill(-1, start, start + 6)
			file.writeBytes(bytes)
			runBlocking {
				output().use {
					it.addChapters(listOf(chapter(3)), pages = 1)
					assertThrows(IOException::class.java) { runBlocking { it.mergeWithExisting() } }
					it.cleanup()
				}
			}
			assertTrue(file.name, bytes.contentEquals(file.readBytes()))
			assertNoLeftovers()
		}
	}

	@Test
	fun `a novel chapter downloaded again at another place is saved once`() {
		download(LocalNovelEpubOutput(epub, manga), chapter(1), chapter(2), pages = 1)
		download(LocalNovelEpubOutput(epub, manga), chapter(9, position = 0), chapter(1, position = 1), pages = 1)
		assertNovel(1, 2, 9)
		ZipFile(epub).use { zip -> assertEquals(3, zip.entries().asSequence().count { it.name.endsWith(".xhtml") }) }
	}

	@Test
	fun `interrupted novel keeps the finished chapters`() {
		download(LocalNovelEpubOutput(epub, manga), chapter(3), pages = 1)
		runBlocking {
			LocalNovelEpubOutput(epub, manga).use {
				it.addChapters(listOf(chapter(1)), pages = 1)
				it.cleanup()
			}
		}
		assertNovel(1, 3)
	}

	@Test
	fun `deleting a novel chapter keeps the others`() {
		download(LocalNovelEpubOutput(epub, manga), chapter(1), chapter(2), chapter(3), pages = 1)
		runBlocking { LocalNovelEpubOutput.filterChapters(epub, setOf(2L)) }
		assertNovel(1, 3)
	}
}
