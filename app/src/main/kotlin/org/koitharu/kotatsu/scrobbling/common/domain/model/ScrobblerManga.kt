package org.koitharu.kotatsu.scrobbling.common.domain.model

import org.koitharu.kotatsu.list.ui.model.ListModel

data class ScrobblerManga(
	val id: Long,
	val name: String,
	val altName: String?,
	val cover: String?,
	val url: String,
	val isBestMatch: Boolean,
	/** The tracker's own format label (manga, light_novel, ONE_SHOT…), as it sends it. */
	val kind: String? = null,
	val year: Int? = null,
	val chapters: Int? = null,
	/** Official/main titles (display, romaji, english, native) — excludes loose synonyms. */
	val primaryTitles: List<String> = listOf(name),
	/** Every title the tracker lists for it (including synonyms), for telling a related result from an unrelated one. */
	val titles: List<String> = emptyList(),
) : ListModel {

	override fun areItemsTheSame(other: ListModel): Boolean {
		return other is ScrobblerManga && other.id == id
	}

	override fun toString(): String {
		return "ScrobblerManga #$id \"$name\" $url"
	}
}
