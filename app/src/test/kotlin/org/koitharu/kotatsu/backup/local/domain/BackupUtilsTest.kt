package org.koitharu.kotatsu.backup.local.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.core.prefs.AppSettings
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

class BackupUtilsTest {

	@Test
	fun `a proxy needing credentials is off in the backup only`() {
		val proxy = mapOf(
			AppSettings.KEY_PROXY_TYPE to "HTTP",
			AppSettings.KEY_PROXY_ADDRESS to "proxy.example.org",
			AppSettings.KEY_PROXY_PORT to "8080",
		)
		val protected = proxy + mapOf(AppSettings.KEY_PROXY_LOGIN to "user", AppSettings.KEY_PROXY_PASSWORD to "secret")
		assertEquals(proxy + (AppSettings.KEY_PROXY_TYPE to "DIRECT"), BackupUtils.portableSettings(protected))
		assertEquals("HTTP", protected[AppSettings.KEY_PROXY_TYPE])
		assertEquals(proxy, BackupUtils.portableSettings(proxy + (AppSettings.KEY_PROXY_PASSWORD to "")))
	}

	private fun zip(comment: String?, entrySize: Int) = ByteArrayOutputStream().also { stream ->
		ZipOutputStream(stream).use { zip ->
			comment?.let(zip::setComment)
			for (name in listOf("index", "history", "favourites")) {
				zip.putNextEntry(ZipEntry(name))
				zip.write(Random(1).nextBytes(entrySize))
				zip.closeEntry()
			}
		}
	}.toByteArray()

	private fun isComplete(file: ByteArray) = BackupUtils.isCompleteZip(file.inputStream())

	@Test
	fun `a complete backup is accepted`() {
		assertTrue(isComplete(zip(null, 10)))
		assertTrue(isComplete(zip(null, 200_000)))
		assertTrue(isComplete(zip("made by another app", 10)))
	}

	@Test
	fun `a backup cut short anywhere is not`() {
		val file = zip(null, 10)
		for (size in file.indices) {
			assertFalse("$size of ${file.size} bytes", isComplete(file.copyOf(size)))
		}
	}

	@Test
	fun `other files are not`() {
		assertFalse(isComplete("not a backup".repeat(10).encodeToByteArray()))
	}
}
