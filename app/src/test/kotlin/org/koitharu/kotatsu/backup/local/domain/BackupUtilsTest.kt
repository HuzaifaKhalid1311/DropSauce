package org.koitharu.kotatsu.backup.local.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

class BackupUtilsTest {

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
