package org.koitharu.kotatsu.mihon

import eu.kanade.tachiyomi.util.lang.Hash
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Mihon's ChapterCache for page lists: kept in storage, so reopening a chapter doesn't ask the site again,
 * but only for an hour, as sources sign or rotate their image urls.
 */
internal class MihonPageListCache(private val dir: File, private val sourceName: String) {

	fun get(key: String): String? = runCatching {
		fileOf(key).takeIf { it.isFresh() }?.readText()
	}.getOrNull()

	fun put(key: String, value: String) {
		runCatching {
			dir.mkdirs()
			dir.listFiles()?.forEach { if (!it.isFresh()) it.delete() }
			// Moved into place, so a reader never sees half of it
			val temp = File.createTempFile("new", null, dir)
			temp.writeText(value)
			if (!temp.renameTo(fileOf(key))) temp.delete()
		}
	}

	fun remove(key: String) {
		fileOf(key).delete()
	}

	/** Only this source's. */
	fun clear() {
		dir.listFiles { file -> file.name.startsWith("$sourceName.") }?.forEach { it.delete() }
	}

	private fun fileOf(key: String) = File(dir, "$sourceName.${Hash.sha256(key)}")

	private fun File.isFresh() = System.currentTimeMillis() - lastModified() in 0..TTL

	companion object {
		const val DIR = "page_lists"
		private val TTL = TimeUnit.HOURS.toMillis(1)
	}
}
