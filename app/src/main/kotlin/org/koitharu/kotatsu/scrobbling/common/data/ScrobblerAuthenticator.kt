package org.koitharu.kotatsu.scrobbling.common.data

import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import org.koitharu.kotatsu.core.network.CommonHeaders
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions
import java.net.HttpURLConnection
import javax.inject.Provider

/**
 * Shared OAuth bearer token refresh for trackers.
 *
 * Refreshes at most once per request chain (while tolerating an earlier 301/302 redirect),
 * serializes concurrent refreshes so rotating refresh tokens aren't invalidated, and lets a 429 on
 * the token endpoint propagate instead of turning into a false sign-out.
 */
abstract class ScrobblerAuthenticator(
	private val storage: ScrobblerStorage,
	private val repositoryProvider: Provider<out ScrobblerRepository>,
) : Authenticator {

	override fun authenticate(route: Route?, response: Response): Request? {
		if (generateSequence(response.priorResponse) { it.priorResponse }
				.any { it.code == HttpURLConnection.HTTP_UNAUTHORIZED }
		) {
			return null
		}
		val header = response.request.header(CommonHeaders.AUTHORIZATION)
		if (header?.startsWith(BEARER_PREFIX) != true) return null
		val sentToken = header.removePrefix(BEARER_PREFIX)
		synchronized(this) {
			val storedToken = storage.accessToken ?: return null
			// Another request already refreshed while this one was in flight
			if (storedToken != sentToken) {
				return response.request.withToken(storedToken)
			}
			val refreshed = try {
				runBlocking { repositoryProvider.get().authorize(null) }
				storage.accessToken
			} catch (e: TooManyRequestExceptions) {
				throw e
			} catch (e: Exception) {
				e.printStackTraceDebug()
				null
			} ?: return null
			return response.request.withToken(refreshed)
		}
	}

	private fun Request.withToken(token: String): Request = newBuilder()
		.header(CommonHeaders.AUTHORIZATION, "$BEARER_PREFIX$token")
		.build()

	private companion object {
		const val BEARER_PREFIX = "Bearer "
	}
}
