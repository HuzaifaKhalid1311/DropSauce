package org.koitharu.kotatsu.scrobbling.shikimori.data

import dagger.Lazy
import org.koitharu.kotatsu.scrobbling.common.data.deleteRemote
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.util.ext.toRequestBody
import org.koitharu.kotatsu.parsers.util.await
import org.koitharu.kotatsu.parsers.util.json.getStringOrNull
import org.koitharu.kotatsu.parsers.util.json.mapJSON
import org.koitharu.kotatsu.parsers.util.parseJson
import org.koitharu.kotatsu.parsers.util.parseJsonArray
import org.koitharu.kotatsu.parsers.util.toAbsoluteUrl
import org.koitharu.kotatsu.scrobbling.common.data.BaseScrobblerRepository
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblerStorage
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblingEntity
import org.koitharu.kotatsu.scrobbling.common.domain.isTitleMatch
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerManga
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerMangaInfo
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerMangaType
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerType
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerUser
import javax.inject.Inject
import javax.inject.Singleton

private const val DOMAIN = "shikimori.one"
private const val REDIRECT_URI = "kotatsu://shikimori-auth"
private const val BASE_URL = "https://$DOMAIN/"
private const val USER_RATES_URL = "${BASE_URL}api/v2/user_rates"
private const val MANGA_PAGE_SIZE = 10

@Singleton
class ShikimoriRepository @Inject constructor(
	@ApplicationContext context: Context,
	@ScrobblerType(ScrobblerService.SHIKIMORI) okHttp: Lazy<OkHttpClient>,
	@ScrobblerType(ScrobblerService.SHIKIMORI) storage: ScrobblerStorage,
	db: MangaDatabase,
) : BaseScrobblerRepository(ScrobblerService.SHIKIMORI, okHttp, storage, db) {

	private val clientId = context.getString(R.string.shikimori_clientId)
	private val clientSecret = context.getString(R.string.shikimori_clientSecret)

	override val oauthUrl: String
		get() = "${BASE_URL}oauth/authorize?client_id=$clientId&" +
			"redirect_uri=$REDIRECT_URI&response_type=code&scope="

	override suspend fun authorize(code: String?) =
		requestTokens("${BASE_URL}oauth/token", clientId, clientSecret, REDIRECT_URI, code)

	override suspend fun loadUser(): ScrobblerUser {
		val request = Request.Builder()
			.get()
			.url("${BASE_URL}api/users/whoami")
		val response = okHttp.newCall(request.build()).await().parseJson()
		return ShikimoriUser(response).also { storage.user = it }
	}

	override suspend fun deleteRate(entity: ScrobblingEntity) {
		okHttp.deleteRemote("$USER_RATES_URL/${entity.id}")
	}

	/**
	 * [type] is ignored: Shikimori keeps light novels on a separate `/api/ranobe` endpoint whose ids
	 * live in a different namespace from `/api/mangas`, so it always returns comics.
	 */
	override suspend fun findManga(query: String, offset: Int, type: ScrobblerMangaType): List<ScrobblerManga> {
		val page = offset / MANGA_PAGE_SIZE
		val pageOffset = offset % MANGA_PAGE_SIZE
		val url = BASE_URL.toHttpUrl().newBuilder()
			.addPathSegment("api")
			.addPathSegment("mangas")
			.addEncodedQueryParameter("page", (page + 1).toString())
			.addEncodedQueryParameter("limit", MANGA_PAGE_SIZE.toString())
			.addEncodedQueryParameter("censored", false.toString())
			.addQueryParameter("search", query)
			.build()
		val request = Request.Builder().url(url).get().build()
		val response = okHttp.newCall(request).await().parseJsonArray()
		val list = response.mapJSON { ScrobblerManga(it, query) }
		return if (pageOffset != 0) list.drop(pageOffset) else list
	}

	override suspend fun createRate(mangaId: Long, scrobblerMangaId: Long): Boolean {
		val user = cachedUser ?: loadUser()
		findExistingRate(user.id, scrobblerMangaId)?.let {
			saveRate(it, mangaId)
			return true
		}
		val request = Request.Builder().url(USER_RATES_URL).post(
			userRateBody {
				put("target_id", scrobblerMangaId)
				put("target_type", "Manga")
				put("user_id", user.id)
			},
		).build()
		saveRate(okHttp.newCall(request).await().parseJson(), mangaId)
		return false
	}

	override suspend fun refreshRate(entity: ScrobblingEntity): ScrobblingEntity {
		val user = cachedUser ?: loadUser()
		val existing = checkNotNull(findExistingRate(user.id, entity.targetId)) {
			"Shikimori has no user rate for target ${entity.targetId}"
		}
		return saveRate(existing, entity.mangaId)
	}

	/** `null` when the user has no rate for this manga yet. */
	private suspend fun findExistingRate(userId: Long, scrobblerMangaId: Long): JSONObject? {
		val url = USER_RATES_URL.toHttpUrl().newBuilder()
			.addQueryParameter("user_id", userId.toString())
			.addQueryParameter("target_id", scrobblerMangaId.toString())
			.addQueryParameter("target_type", "Manga")
			.build()
		val response = okHttp.newCall(Request.Builder().url(url).get().build()).await().parseJsonArray()
		return response.optJSONObject(0)
	}

	override suspend fun updateRate(rateId: Int, mangaId: Long, chapter: Int) =
		patchRate(rateId, mangaId) { put("chapters", chapter) }

	/** [setStartDate] is ignored: a Shikimori user rate has no editable reading date. */
	override suspend fun updateRate(
		rateId: Int,
		mangaId: Long,
		rating: Float,
		status: String?,
		comment: String?,
		setStartDate: Boolean,
		chapter: Int?,
	) = patchRate(rateId, mangaId) {
		put("score", rating.toString())
		if (comment != null) {
			put("text", comment)
		}
		if (status != null) {
			put("status", status)
		}
		if (chapter != null) {
			put("chapters", chapter)
		}
	}

	private suspend fun patchRate(rateId: Int, mangaId: Long, fields: JSONObject.() -> Unit) {
		val request = Request.Builder().url("$USER_RATES_URL/$rateId").patch(userRateBody(fields)).build()
		saveRate(okHttp.newCall(request).await().parseJson(), mangaId)
	}

	private fun userRateBody(fields: JSONObject.() -> Unit) =
		JSONObject().put("user_rate", JSONObject().apply(fields)).toRequestBody()

	override suspend fun getMangaInfo(id: Long): ScrobblerMangaInfo {
		val request = Request.Builder()
			.get()
			.url("${BASE_URL}api/mangas/$id")
		val response = okHttp.newCall(request.build()).await().parseJson()
		return ScrobblerMangaInfo(response)
	}

	private suspend fun saveRate(json: JSONObject, mangaId: Long): ScrobblingEntity {
		val entity = ScrobblingEntity(
			scrobbler = ScrobblerService.SHIKIMORI.id,
			id = json.getInt("id"),
			mangaId = mangaId,
			targetId = json.getLong("target_id"),
			status = json.getString("status"),
			chapter = json.getInt("chapters"),
			comment = json.getString("text"),
			rating = (json.getDouble("score").toFloat() / 10f).coerceIn(0f, 1f),
		)
		db.getScrobblingDao().upsert(entity)
		return entity
	}

	private fun ScrobblerManga(json: JSONObject, sourceTitle: String): ScrobblerManga {
		val titles = listOfNotNull(json.getString("name"), json.getStringOrNull("russian"))
		return ScrobblerManga(
			id = json.getLong("id"),
			name = json.getString("name"),
			altName = json.getStringOrNull("russian"),
			cover = json.getJSONObject("image").getString("preview").toAbsoluteUrl(DOMAIN),
			url = json.getString("url").toAbsoluteUrl(DOMAIN),
			isBestMatch = isTitleMatch(sourceTitle, titles),
			kind = json.getStringOrNull("kind"),
			year = json.getStringOrNull("aired_on")?.take(4)?.toIntOrNull(),
			chapters = json.optInt("chapters").takeIf { it > 0 },
			primaryTitles = titles,
			titles = titles,
		)
	}

	private fun ScrobblerMangaInfo(json: JSONObject) = ScrobblerMangaInfo(
		id = json.getLong("id"),
		name = json.getString("name"),
		cover = json.getJSONObject("image").getString("preview").toAbsoluteUrl(DOMAIN),
		url = json.getString("url").toAbsoluteUrl(DOMAIN),
		descriptionHtml = json.getString("description_html"),
		totalChapters = json.optInt("chapters"),
	)

	@Suppress("FunctionName")
	private fun ShikimoriUser(json: JSONObject) = ScrobblerUser(
		id = json.getLong("id"),
		nickname = json.getString("nickname"),
		avatar = json.getStringOrNull("avatar"),
		service = ScrobblerService.SHIKIMORI,
	)
}
