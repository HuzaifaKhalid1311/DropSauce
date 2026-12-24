package org.koitharu.kotatsu.mihon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

class MihonPageListCacheTest {

	@get:Rule
	val folder = TemporaryFolder()

	private val dir by lazy { File(folder.root, "lists") }

	@Test
	fun `stored lists are read back until removed`() {
		MihonPageListCache(dir, "MIHON_1").put("a", "pages of a")
		val cache = MihonPageListCache(dir, "MIHON_1")

		assertEquals("pages of a", cache.get("a"))
		assertNull(cache.get("b"))
		cache.remove("a")
		assertNull(cache.get("a"))
	}

	@Test
	fun `lists older than an hour are ignored and deleted by the next one`() {
		val cache = MihonPageListCache(dir, "MIHON_1")
		cache.put("a", "pages of a")
		dir.listFiles()!!.single().setLastModified(System.currentTimeMillis() - TimeUnit.MINUTES.toMillis(61))

		assertNull(cache.get("a"))
		cache.put("b", "pages of b")
		assertEquals(1, dir.listFiles()!!.size)
		assertEquals("pages of b", cache.get("b"))
	}

	@Test
	fun `clearing leaves other sources alone`() {
		val first = MihonPageListCache(dir, "MIHON_1")
		val second = MihonPageListCache(dir, "MIHON_12")
		first.put("a", "first")
		second.put("a", "second")

		first.clear()
		assertNull(first.get("a"))
		assertEquals("second", second.get("a"))
	}
}
