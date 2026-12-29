package org.koitharu.kotatsu.scrobbling.common.data

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.HttpStatusException
import org.koitharu.kotatsu.parsers.util.await
import org.koitharu.kotatsu.parsers.util.parseJson
import java.net.HttpURLConnection
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerManga
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerMangaInfo
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerMangaType
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerUser

interface ScrobblerRepository {

	val oauthUrl: String

	val isAuthorized: Boolean

	val cachedUser: ScrobblerUser?

	suspend fun authorize(code: String?)

	suspend fun loadUser(): ScrobblerUser

	fun logout()

	suspend fun unregister(mangaId: Long)

	/** Deletes [entity]'s entry from the user's list on the website. Leaves the local link alone. */
	suspend fun deleteRate(entity: ScrobblingEntity)

	suspend fun findManga(query: String, offset: Int, type: ScrobblerMangaType): List<ScrobblerManga>

	suspend fun getMangaInfo(id: Long): ScrobblerMangaInfo

	/**
	 * Registers the manga on the service, or adopts the entry already there.
	 *
	 * @return `true` when the service already had an entry, whose status, rating and progress were
	 * stored as-is. Callers must not overwrite them; `false` means the entry was just created and its
	 * fields are placeholders that still need filling in.
	 */
	suspend fun createRate(mangaId: Long, scrobblerMangaId: Long): Boolean

	suspend fun refreshRate(entity: ScrobblingEntity): ScrobblingEntity

	suspend fun updateRate(rateId: Int, mangaId: Long, chapter: Int)

	/**
	 * @param setStartDate writes today as the reading start date. Left alone otherwise, so a date the
	 * user set on the website is never disturbed by an unrelated rating or note edit.
	 * @param chapter when non-null, updates chapter progress in the same request (e.g. maxing out on Completed).
	 */
	suspend fun updateRate(
		rateId: Int,
		mangaId: Long,
		rating: Float,
		status: String?,
		comment: String?,
		setStartDate: Boolean,
		chapter: Int? = null,
	)
}

/**
 * Sends a DELETE. Services answer 200 or 204, and 404 means the entry is already gone — the outcome
 * the caller wanted, so only other failures throw.
 */
internal suspend fun OkHttpClient.deleteRemote(url: String) {
	newCall(Request.Builder().url(url).delete().build()).await().use { response ->
		if (!response.isSuccessful && response.code != HttpURLConnection.HTTP_NOT_FOUND) {
			throw HttpStatusException(response.message, response.code, url)
		}
	}
}

/** Loads the `data` of the entry at [url], `null` when the service has no such entry (404). */
internal suspend fun OkHttpClient.getEntryOrNull(url: String): JSONObject? {
	val response = newCall(Request.Builder().url(url).get().build()).await()
	if (response.code == HttpURLConnection.HTTP_NOT_FOUND) {
		response.close()
		return null
	}
	return response.parseJson().getJSONObject("data")
}
