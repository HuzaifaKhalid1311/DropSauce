package org.koitharu.kotatsu.core.cache

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

class SourceFileCacheTest {

	@get:Rule
	val folder = TemporaryFolder()

	private val dir by lazy { File(folder.root, "lists") }

	private fun cache(source: String) = SourceFileCache(dir, source, TimeUnit.HOURS.toMillis(1))

	@Test
	fun `stored lists are read back until removed`() {
		cache("MIHON_1").put("a", "pages of a")
		val cache = cache("MIHON_1")

		assertEquals("pages of a", cache.get("a"))
		assertNull(cache.get("b"))
		cache.remove("a")
		assertNull(cache.get("a"))
	}

	@Test
	fun `lists older than an hour are ignored and deleted by the next one`() {
		val cache = cache("MIHON_1")
		cache.put("a", "pages of a")
		dir.listFiles()!!.single().setLastModified(System.currentTimeMillis() - TimeUnit.MINUTES.toMillis(61))

		assertNull(cache.get("a"))
		cache.put("b", "pages of b")
		assertEquals(1, dir.listFiles()!!.size)
		assertEquals("pages of b", cache.get("b"))
	}

	@Test
	fun `clearing leaves other sources alone`() {
		val first = cache("LN_wuxiaworld")
		val second = cache("LN_wuxiaworld.site")
		first.put("a", "first")
		second.put("a", "second")

		first.clear()
		assertNull(first.get("a"))
		assertEquals("second", second.get("a"))
	}

	@Test
	fun `a chapter is fetched once but a short notice every time`() = runTest {
		val cache = cache("LN_test")
		var requests = 0
		suspend fun read(key: String, text: String) = cache.getOrFetchText(key) { requests++; text }

		val chapter = "word ".repeat(1000)
		assertEquals(chapter, read("chapter", chapter))
		assertEquals(chapter, read("chapter", chapter))
		assertEquals(1, requests)

		read("locked", "This chapter is locked")
		read("locked", "This chapter is locked")
		assertEquals(3, requests)
	}
}
