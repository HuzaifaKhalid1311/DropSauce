package org.koitharu.kotatsu.scrobbling.common.data

import dagger.Lazy
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.parsers.util.await
import org.koitharu.kotatsu.parsers.util.parseJson
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerUser

/** What is the same for every tracker: the signed-in account and the local links. */
abstract class BaseScrobblerRepository(
	private val service: ScrobblerService,
	private val okHttpLazy: Lazy<OkHttpClient>,
	protected val storage: ScrobblerStorage,
	protected val db: MangaDatabase,
) : ScrobblerRepository {

	// Built on first use: trackers are created on the main thread, where making a client is too slow
	protected val okHttp: OkHttpClient
		get() = okHttpLazy.get()

	final override val isAuthorized: Boolean
		get() = storage.accessToken != null

	final override val cachedUser: ScrobblerUser?
		get() = storage.user

	final override fun logout() = storage.clear()

	final override suspend fun unregister(mangaId: Long) = db.getScrobblingDao().delete(service.id, mangaId)

	/** Signs in with the browser's one-time [code], or renews the sign-in when there is none. */
	protected suspend fun requestTokens(
		url: String,
		clientId: String,
		clientSecret: String,
		redirectUri: String,
		code: String?,
	) {
		val body = FormBody.Builder()
		body.add("client_id", clientId)
		body.add("client_secret", clientSecret)
		if (code != null) {
			body.add("grant_type", "authorization_code")
			body.add("redirect_uri", redirectUri)
			body.add("code", code)
		} else {
			body.add("grant_type", "refresh_token")
			body.add("refresh_token", checkNotNull(storage.refreshToken))
		}
		val request = Request.Builder()
			.post(body.build())
			.url(url)
		val response = okHttp.newCall(request.build()).await().parseJson()
		storage.accessToken = response.getString("access_token")
		storage.refreshToken = response.getString("refresh_token")
	}

	protected suspend fun requireEntity(mangaId: Long): ScrobblingEntity = requireNotNull(
		db.getScrobblingDao().find(service.id, mangaId),
	) { "Scrobbling info for manga $mangaId not found" }
}
