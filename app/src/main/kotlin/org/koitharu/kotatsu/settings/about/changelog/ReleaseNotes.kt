package org.koitharu.kotatsu.settings.about.changelog

import org.koitharu.kotatsu.core.github.AppVersion

/** One release, split into what the changelog screen draws. */
data class ReleaseNotes(
	val version: String,
	val date: String,
	val sections: List<Section>,
) {

	data class Section(val title: String, val entries: List<String>)
}

private val REGEX_LINK = Regex("\\[([^]]+)]\\([^)]+\\)")

/** Reads the markdown of a GitHub release: `###` sections of `-` lines. Install steps at its end are left out. */
fun AppVersion.toReleaseNotes(date: String): ReleaseNotes {
	val sections = ArrayList<Pair<String, MutableList<String>>>()
	for (rawLine in description.lineSequence()) {
		val line = rawLine.trim()
		if (line.startsWith('#')) {
			val title = line.trimStart('#', ' ')
			if (title.startsWith("Installation", ignoreCase = true)) break
			if (!title.equals("Changelog", ignoreCase = true)) sections += title to ArrayList()
			continue
		}
		val text = line.removePrefix("- ").removePrefix("* ").replace(REGEX_LINK, "$1")
			.replace("**", "").replace("`", "").trim()
		if (text.isEmpty()) continue
		if (sections.isEmpty()) sections += "" to ArrayList()
		sections.last().second += text
	}
	return ReleaseNotes(
		version = name,
		date = date,
		sections = sections.filter { it.second.isNotEmpty() }.map { (title, entries) ->
			ReleaseNotes.Section(title, entries)
		},
	)
}
