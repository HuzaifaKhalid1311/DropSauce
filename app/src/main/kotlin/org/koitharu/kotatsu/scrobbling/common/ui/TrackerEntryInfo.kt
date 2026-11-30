package org.koitharu.kotatsu.scrobbling.common.ui

import android.content.res.Resources
import org.koitharu.kotatsu.R

/** "Manga · 2021 · 12 chapters": what tells a work apart from its novel, remake or namesake. */
fun trackerEntryInfo(resources: Resources, kind: String?, year: Int?, chapters: Int?): String? = listOfNotNull(
	kind?.kindLabel(),
	year?.toString(),
	chapters?.let { resources.getQuantityString(R.plurals.chapters, it, it) },
).joinToString(" · ").ifEmpty { null }

/** Trackers send their own spellings (MANGA, light_novel, oneshot), shown as plain words. */
private fun String.kindLabel(): String = when (val kind = lowercase()) {
	"oel" -> "OEL"
	"oneshot", "one_shot" -> "One shot"
	else -> kind.replace('_', ' ').replaceFirstChar { it.uppercase() }
}
