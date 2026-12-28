@file:Suppress("PropertyName")

// From Mihon (Apache License 2.0, see assets/licenses/mihon.txt), changed for DropSauce.
package eu.kanade.tachiyomi.source.model

import kotlinx.serialization.json.JsonObject
import java.io.Serializable

interface SManga : Serializable {
	var url: String
	var title: String
	var thumbnail_url: String?
	var artist: String?
	var author: String?
	var status: Int
	var description: String?
	var genre: String?
	var update_strategy: UpdateStrategy
	var initialized: Boolean
	var altTitles: List<String>
		get() = emptyList()
		set(_) {}
	var memo: JsonObject

	fun getGenres(): List<String>? {
		if (genre.isNullOrBlank()) return null
		return genre?.split(", ")?.map { it.trim() }?.filterNot { it.isBlank() }?.distinct()
	}

	fun copy() = create().also {
		it.url = url
		it.title = title
		it.artist = artist
		it.author = author
		it.description = description
		it.genre = genre
		it.status = status
		it.thumbnail_url = thumbnail_url
		it.update_strategy = update_strategy
		it.initialized = initialized
		it.altTitles = altTitles
		it.memo = memo
	}

	companion object {
		const val UNKNOWN = 0
		const val ONGOING = 1
		const val COMPLETED = 2
		const val LICENSED = 3
		const val PUBLISHING_FINISHED = 4
		const val CANCELLED = 5
		const val ON_HIATUS = 6
		fun create(): SManga = SMangaImpl()
	}
}
