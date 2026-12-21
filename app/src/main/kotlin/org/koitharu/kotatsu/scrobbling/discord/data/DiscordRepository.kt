package org.koitharu.kotatsu.scrobbling.discord.data

import android.content.Context
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.HttpStatusException
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.network.CommonHeaders
import org.koitharu.kotatsu.core.network.DiscordHttpClient
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.ensureSuccess
import org.koitharu.kotatsu.parsers.util.await
import org.koitharu.kotatsu.parsers.util.json.getStringOrNull
import org.koitharu.kotatsu.parsers.util.parseJson
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import java.net.HttpURLConnection
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

private const val API_URL = "https://discord.com/api/v10"
private const val REDIRECT_URI = "kotatsu://discord-auth"
private const val SCOPES = "openid sdk.social_layer_presence"
private const val EXPIRY_MARGIN = 60_000L
private const val NOT_CACHED_RETRY_DELAY = 4_000L

/**
 * Sign in with Discord (OAuth2 + PKCE, no client secret) and the status it allows: a headless
 * session, which Discord drops 20 minutes after the last update.
 */
@Singleton
class DiscordRepository @Inject constructor(
	@ApplicationContext context: Context,
	private val settings: AppSettings,
	@DiscordHttpClient private val httpClient: Lazy<OkHttpClient>,
) {

	private val clientId = context.getString(R.string.discord_app_id)
	private val tokenMutex = Mutex()
	private val authGeneration = AtomicInteger(0)
	private val _isSigningIn = MutableStateFlow(false)
	val isSigningIn: StateFlow<Boolean> = _isSigningIn.asStateFlow()

	fun createAuthUrl(): String {
		val verifier = randomBase64Url(32)
		val state = randomBase64Url(16)
		settings.setPendingDiscordAuth(verifier, state)
		return "https://discord.com/oauth2/authorize".toHttpUrl().newBuilder()
			.addQueryParameter("client_id", clientId)
			.addQueryParameter("response_type", "code")
			.addQueryParameter("redirect_uri", REDIRECT_URI)
			.addQueryParameter("scope", SCOPES)
			.addQueryParameter("state", state)
			.addQueryParameter(
				"code_challenge",
				base64Url.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray())),
			)
			.addQueryParameter("code_challenge_method", "S256")
			.build()
			.toString()
	}

	suspend fun signIn(code: String, state: String?) {
		val verifier = settings.consumePendingDiscordAuth(state) ?: throw IllegalStateException()
		_isSigningIn.value = true
		try {
			withContext(Dispatchers.IO) {
				val tokens = requestTokens(
					FormBody.Builder()
						.add("grant_type", "authorization_code")
						.add("code", code)
						.add("redirect_uri", REDIRECT_URI)
						.add("code_verifier", verifier),
				)
				val user = httpClient.get().newCall(
					Request.Builder()
						.url("$API_URL/users/@me")
						.header(CommonHeaders.AUTHORIZATION, "Bearer ${tokens.getString("access_token")}")
						.build(),
				).await().ensureSuccess().parseJson()
				val displayName = user.getStringOrNull("global_name") ?: user.getString("username")
				tokenMutex.withLock {
					authGeneration.incrementAndGet()
					saveTokens(tokens, displayName)
				}
			}
		} finally {
			_isSigningIn.value = false
		}
	}

	suspend fun signOut() {
		authGeneration.incrementAndGet()
		val refreshToken = settings.discordRefreshToken
		settings.clearDiscordAuth()
		refreshToken?.let { token ->
			withContext(Dispatchers.IO) {
				runCatchingCancellable {
					val body = FormBody.Builder()
						.add("client_id", clientId)
						.add("token", token)
						.add("token_type_hint", "refresh_token")
						.build()
					httpClient.get().newCall(Request.Builder().url("$API_URL/oauth2/token/revoke").post(body).build())
						.await().close()
				}
			}
		}
	}

	/** Creates the status, or updates the one [sessionToken] names; returns the session token to update it with. */
	suspend fun updatePresence(activity: JSONObject, sessionToken: String?): String = withContext(Dispatchers.IO) {
		val body = JSONObject()
			.put("activities", JSONArray().put(activity))
			.put("token", sessionToken)
			.toString().toRequestBody(JSON)
		var response = post("$API_URL/users/@me/headless-sessions", body)
		if (response.code == HttpURLConnection.HTTP_ACCEPTED) { // Discord hasn't cached the app yet
			response.close()
			delay(NOT_CACHED_RETRY_DELAY)
			response = post("$API_URL/users/@me/headless-sessions", body)
		}
		if (response.code == HttpURLConnection.HTTP_BAD_REQUEST && sessionToken != null) { // the session expired
			response.close()
			return@withContext updatePresence(activity, null)
		}
		response.ensureSuccess().parseJson().getString("token")
	}

	suspend fun deletePresence(sessionToken: String): Unit = withContext(Dispatchers.IO) {
		val body = JSONObject().put("token", sessionToken).toString().toRequestBody(JSON)
		post("$API_URL/users/@me/headless-sessions/delete", body).close()
	}

	private suspend fun post(url: String, body: RequestBody, failedToken: String? = null): Response {
		val token = getAccessToken(failedToken)
		val response = httpClient.get().newCall(
			Request.Builder()
				.url(url)
				.header(CommonHeaders.AUTHORIZATION, "Bearer $token")
				.post(body)
				.build(),
		).await()
		if (response.code == HttpURLConnection.HTTP_UNAUTHORIZED && failedToken == null) {
			response.close()
			return post(url, body, failedToken = token)
		}
		return response
	}

	private suspend fun getAccessToken(failedToken: String?): String = tokenMutex.withLock {
		val token = settings.discordAccessToken ?: throw IllegalStateException()
		if (token != failedToken && settings.discordTokenExpiry - EXPIRY_MARGIN > System.currentTimeMillis()) {
			return token
		}
		val refreshToken = settings.discordRefreshToken ?: run {
			settings.clearDiscordAuth()
			throw IllegalStateException()
		}
		val gen = authGeneration.get()
		val tokens = try {
			requestTokens(
				FormBody.Builder()
					.add("grant_type", "refresh_token")
					.add("refresh_token", refreshToken),
			)
		} catch (e: HttpStatusException) {
			if (gen == authGeneration.get() &&
				(e.statusCode == HttpURLConnection.HTTP_BAD_REQUEST || e.statusCode == HttpURLConnection.HTTP_UNAUTHORIZED)
			) {
				settings.clearDiscordAuth() // access was revoked: show Sign in again
			}
			throw e
		}
		if (gen != authGeneration.get()) {
			throw IllegalStateException()
		}
		saveTokens(tokens, user = null)
		tokens.getString("access_token")
	}

	private suspend fun requestTokens(form: FormBody.Builder): JSONObject {
		val request = Request.Builder()
			.url("$API_URL/oauth2/token")
			.post(form.add("client_id", clientId).build())
			.build()
		return httpClient.get().newCall(request).await().ensureSuccess().parseJson()
	}

	private fun saveTokens(tokens: JSONObject, user: String?) = settings.setDiscordAuth(
		accessToken = tokens.getString("access_token"),
		// Discord may keep the old refresh token instead of sending a new one
		refreshToken = tokens.getStringOrNull("refresh_token") ?: checkNotNull(settings.discordRefreshToken),
		expiry = System.currentTimeMillis() + tokens.getLong("expires_in") * 1000,
		user = user,
	)

	private fun randomBase64Url(size: Int): String =
		base64Url.encodeToString(ByteArray(size).also { SecureRandom().nextBytes(it) })
}

private val JSON = "application/json".toMediaType()
private val base64Url = Base64.getUrlEncoder().withoutPadding()
