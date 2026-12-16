package org.koitharu.kotatsu.settings.about.changelog

import org.junit.Assert.assertEquals
import org.junit.Test
import org.koitharu.kotatsu.core.github.AppVersion

class ReleaseNotesTest {

	@Test
	fun readsSectionsAndLeavesInstallStepsOut() {
		val notes = version(
			"1.2.3",
			"""
			## Changelog

			### New
			- **Random** opens a title from [this tab](https://example.com)
			- Plain line

			### Fixed
			- A bug

			## Installation Instructions
			1. Download the apk
			""".trimIndent(),
		).toReleaseNotes("")
		assertEquals(listOf("New", "Fixed"), notes.sections.map { it.title })
		assertEquals(
			listOf("Random opens a title from this tab", "Plain line"),
			notes.sections[0].entries,
		)
	}

	@Test
	fun coversEverySkippedVersion() {
		val all = listOf("1.3.0", "1.2.4", "1.2.3", "1.2.2").map { version(it, "") }
		assertEquals(listOf("1.2.4", "1.2.3"), all.installedSince("1.2.2", "1.2.4").map { it.name })
		assertEquals(listOf("1.2.4"), all.installedSince("", "1.2.4").map { it.name })
	}

	private fun version(name: String, description: String) = AppVersion(
		id = 0L,
		name = name,
		url = "",
		apkSize = 0L,
		apkUrl = "",
		description = description,
		publishedAt = "",
	)
}
