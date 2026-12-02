package org.koitharu.kotatsu.scrobbling.mangaupdates.data

import okhttp3.Interceptor
import okhttp3.Response
import org.json.JSONObject
import org.jsoup.Jsoup
import org.koitharu.kotatsu.core.network.CommonHeaders
import org.koitharu.kotatsu.parsers.network.CloudFlareHelper
import org.koitharu.kotatsu.parsers.util.json.getStringOrNull
import org.koitharu.kotatsu.parsers.util.mimeType
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblerStorage
import org.koitharu.kotatsu.scrobbling.common.domain.ScrobblerAuthRequiredException
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import java.io.IOException
import java.net.HttpURLConnection

private const val ERROR_BODY_MAX = 4096L
private const val HTTP_TOO_MANY_REQUESTS = 429

/** MangaUpdates answered with an error status; [code] is its HTTP status. */
class MangaUpdatesException(val code: Int, message: String) : IOException(message)

class MangaUpdatesInterceptor(private val storage: ScrobblerStorage) : Interceptor {

	override fun intercept(chain: Interceptor.Chain): Response {
		val sourceRequest = chain.request()
		val isLogin = sourceRequest.url.pathSegments.contains("login")
		val request = sourceRequest.newBuilder()
		request.header(CommonHeaders.ACCEPT, "application/json")
		val sentToken = if (!isLogin) storage.accessToken else null
		if (sentToken != null) {
			request.header(CommonHeaders.AUTHORIZATION, "Bearer $sentToken")
		}
		val response = chain.proceed(request.build())
		// 404 is handled by the repository ("not on your list" / "not rated"); 429 and Cloudflare
		// challenges belong to BaseHttpClient's outer RateLimitInterceptor and CloudFlareInterceptor.
		if (
			response.isSuccessful ||
			response.code == HttpURLConnection.HTTP_NOT_FOUND ||
			response.code == HTTP_TOO_MANY_REQUESTS ||
			CloudFlareHelper.checkResponseForProtection(response) != CloudFlareHelper.PROTECTION_NOT_DETECTED
		) {
			return response
		}
		val message = response.use { res ->
			extractErrorMessage(
				code = res.code,
				httpMessage = res.message,
				mimeType = res.mimeType,
				body = res.peekBody(ERROR_BODY_MAX).string(),
			)
		}
		if (!isLogin && response.code == HttpURLConnection.HTTP_UNAUTHORIZED) {
			// Session tokens never refresh, so an expired one means signing in again. Only clear
			// if the token we actually sent is still the stored one, so a late 401 never wipes a
			// newer login.
			if (sentToken != null && storage.accessToken == sentToken) {
				storage.clear()
			}
			throw ScrobblerAuthRequiredException(ScrobblerService.MANGAUPDATES)
		}
		throw MangaUpdatesException(response.code, "MangaUpdates: $message")
	}
}

internal fun extractErrorMessage(
	code: Int,
	httpMessage: String,
	mimeType: String?,
	body: String,
): String {
	val trimmed = body.trim()
	val isJson = mimeType?.contains("json", ignoreCase = true) == true || trimmed.startsWith("{")
	if (isJson) {
		val reason = runCatching { JSONObject(trimmed).getStringOrNull("reason") }.getOrNull()
		if (!reason.isNullOrBlank()) {
			return reason
		}
	}
	val isHtml = mimeType?.contains("html", ignoreCase = true) == true || trimmed.startsWith("<")
	if (isHtml) {
		val title = runCatching { Jsoup.parse(trimmed).title() }.getOrNull()
		if (!title.isNullOrBlank()) {
			return title
		}
	}
	return httpMessage.ifBlank { "HTTP $code" }
}
