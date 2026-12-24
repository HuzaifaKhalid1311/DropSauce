package org.koitharu.kotatsu.lnreader.model

import org.json.JSONObject
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaState
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.parsers.model.RATING_UNKNOWN
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Maps LNReader's plugin JSON (`NovelItem` / `SourceNovel` / `ChapterItem`) onto Kotatsu models.
 *
 * [stableId] is deliberately a copy of the Mihon one rather than an import: a future change to how
 * Mihon ids are generated must not silently re-key every novel in the library.
 */
private fun stableId(sourceName: String, type: String, value: String): Long =
	"$sourceName|$type|$value".hashCode().toLong() and Long.MAX_VALUE

fun lnMangaId(sourceName: String, url: String): Long = stableId(sourceName, "manga", url)

fun lnChapterId(sourceName: String, url: String): Long = stableId(sourceName, "chapter", url)

/**
 * @param details true when this came from `parseNovel`, so an empty chapter list means "this novel
 *   has none" rather than "a list view did not include them".
 */
fun JSONObject.toManga(
	source: LnMangaSource,
	chapters: List<MangaChapter> = emptyList(),
	details: Boolean = false,
): Manga {
	val path = optString("path")
	val cover = optText("cover")?.let { source.absoluteUrl(it) }
	val genres = optString("genres")
		.split(',')
		.mapNotNull { it.trim().takeIf(String::isNotEmpty) }
	return Manga(
		id = lnMangaId(source.name, path),
		title = optString("name").ifEmpty { path },
		altTitles = emptySet(),
		url = path,
		publicUrl = source.absoluteUrl(path),
		rating = RATING_UNKNOWN,
		contentRating = null,
		coverUrl = cover,
		largeCoverUrl = cover,
		tags = genres.mapTo(LinkedHashSet()) { genre ->
			MangaTag(key = genre.lowercase(), title = genre, source = source)
		},
		state = when (optString("status")) {
			"Ongoing" -> MangaState.ONGOING
			"Completed", "Publishing Finished" -> MangaState.FINISHED
			"Cancelled" -> MangaState.ABANDONED
			"On Hiatus", "Inactive" -> MangaState.PAUSED
			"Licensed" -> MangaState.RESTRICTED
			else -> null
		},
		authors = listOf("author", "artist").mapNotNullTo(LinkedHashSet()) { optText(it) },
		description = optText("summary"),
		// Kotatsu treats a null chapter list as "details not loaded yet".
		chapters = if (details) chapters else chapters.takeIf { it.isNotEmpty() },
		source = source,
	)
}

/**
 * @param fallbackNumber 1-based position in the chapter list, used when the plugin left
 *   `chapterNumber` unset. LNReader returns chapters oldest-first, which is already the order
 *   Kotatsu expects — do NOT reverse this list the way the Mihon adapter does.
 */
fun JSONObject.toMangaChapter(source: LnMangaSource, fallbackNumber: Int): MangaChapter {
	val path = optString("path")
	return MangaChapter(
		id = lnChapterId(source.name, path),
		title = optString("name").takeIf { it.isNotEmpty() },
		number = optDouble("chapterNumber", Double.NaN)
			.takeIf { !it.isNaN() && it > 0 }
			?.toFloat()
			?: fallbackNumber.toFloat(),
		volume = 0,
		url = path,
		scanlator = optJSONArray("scanlator")?.let { names ->
			(0 until names.length()).joinToString(", ") { names.optString(it) }.ifEmpty { null }
		} ?: optText("scanlator"),
		uploadDate = parseReleaseTime(optString("releaseTime")),
		// Not the scanlator, unlike Mihon chapters: each chapter may name another translator, and a
		// branch per translator would cut the novel into pieces
		branch = null,
		source = source,
	)
}

/** Plugins often send null, which optString turns into "null". */
private fun JSONObject.optText(key: String): String? =
	if (isNull(key)) null else optString(key).trim().takeIf { it.isNotEmpty() }

private val RELATIVE_TIME = Regex("""(\d+|an?)\s+(second|minute|hour|day|week|month|year)s?\s+ago""", RegexOption.IGNORE_CASE)
private val DATE_FORMATS = listOf(
	"yyyy-MM-dd", "yyyy/MM/dd", "MMMM d, yyyy", "MMM d, yyyy", "d MMMM yyyy", "d MMM yyyy", "dd/MM/yyyy", "MM/dd/yyyy",
).map { DateTimeFormatter.ofPattern(it, Locale.ENGLISH) }

/** A chapter's free-form date ("2026-01-02", "Jan 2, 2026", "3 days ago") in milliseconds, or 0 if it can't be read. */
internal fun parseReleaseTime(value: String, now: ZonedDateTime = ZonedDateTime.now()): Long {
	val text = value.trim()
	if (text.isEmpty()) return 0L
	text.toLongOrNull()?.let { timestamp ->
		return if (text.length <= 10) TimeUnit.SECONDS.toMillis(timestamp) else timestamp
	}
	RELATIVE_TIME.find(text)?.let { match ->
		val amount = match.groupValues[1].toLongOrNull() ?: 1L
		val unit = ChronoUnit.valueOf(match.groupValues[2].uppercase(Locale.ROOT) + "S")
		return runCatching { now.minus(amount, unit).toInstant().toEpochMilli() }.getOrDefault(0L)
	}
	runCatching { return OffsetDateTime.parse(text).toInstant().toEpochMilli() }
	runCatching { return LocalDateTime.parse(text.replace(' ', 'T')).atZone(now.zone).toInstant().toEpochMilli() }
	for (format in DATE_FORMATS) {
		runCatching { return LocalDate.parse(text, format).atStartOfDay(now.zone).toInstant().toEpochMilli() }
	}
	return 0L
}

/** Resolves a plugin-relative path against the plugin's own site. */
fun LnMangaSource.absoluteUrl(value: String): String = when {
	value.startsWith("http://") || value.startsWith("https://") -> value
	value.startsWith("//") -> "https:$value"
	else -> plugin.site.trimEnd('/') + "/" + value.trimStart('/')
}
