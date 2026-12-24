package org.koitharu.kotatsu.core.cache

import android.content.Context
import eu.kanade.tachiyomi.util.lang.Hash
import java.io.File
import java.util.concurrent.TimeUnit

/** Small texts a source sent, kept in storage so reopening a chapter doesn't ask the site again. */
class SourceFileCache internal constructor(
	private val dir: File,
	private val sourceName: String,
	private val ttl: Long,
) {

	enum class Kind(val dir: String, val ttl: Long) {
		/** Mihon keeps them for an hour too, as sources sign or rotate their image urls. */
		PAGE_LISTS("page_lists", TimeUnit.HOURS.toMillis(1)),
		CHAPTER_TEXTS("chapter_texts", TimeUnit.DAYS.toMillis(1)),
		CHAPTER_LISTS("chapter_lists", TimeUnit.DAYS.toMillis(30)),
	}

	constructor(context: Context, kind: Kind, sourceName: String) :
		this(File(context.cacheDir, kind.dir), sourceName, kind.ttl)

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

	/** A novel chapter's text. A very short one may be a notice (locked, log in), so it's asked for again. */
	suspend fun getOrFetchText(key: String, fetch: suspend () -> String?): String? =
		get(key) ?: fetch()?.also { if (it.length >= MIN_TEXT_LENGTH) put(key, it) }

	fun remove(key: String) {
		fileOf(key).delete()
	}

	/** Only this source's. */
	fun clear() {
		dir.listFiles { file -> file.name.startsWith("$sourceName~") }?.forEach { it.delete() }
	}

	// Not a dot: novel plugin ids hold those ("wuxiaworld" and "wuxiaworld.site")
	private fun fileOf(key: String) = File(dir, "$sourceName~${Hash.sha256(key)}")

	private fun File.isFresh() = System.currentTimeMillis() - lastModified() in 0..ttl

	private companion object {
		const val MIN_TEXT_LENGTH = 2000
	}
}
