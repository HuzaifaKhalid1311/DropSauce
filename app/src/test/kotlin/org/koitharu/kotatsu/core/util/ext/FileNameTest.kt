package org.koitharu.kotatsu.core.util.ext

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileNameTest {

	@Test
	fun keepsTitleAsIs() {
		assertEquals("Shadow Slave", "Shadow Slave".toFileNameSafe())
		assertEquals("Don't Toy With Me, Miss Nagatoro!", "Don't Toy With Me, Miss Nagatoro!".toFileNameSafe())
		assertEquals("ワンピース", "ワンピース".toFileNameSafe())
	}

	@Test
	fun dropsWhatFileSystemsReject() {
		assertEquals("Re Zero What If", "Re:Zero / What\tIf?".toFileNameSafe())
		assertEquals("hidden", "..hidden..".toFileNameSafe())
		assertEquals("_", "???".toFileNameSafe())
	}

	@Test
	fun cutsToBytesWithoutSplittingACharacter() {
		val name = "😀".repeat(100).toFileNameSafe(maxBytes = 10)
		assertEquals("😀😀", name)
		assertTrue("漫".repeat(200).toFileNameSafe().toByteArray().size <= 120)
	}
}
