package org.koitharu.kotatsu.scrobbling.common.data

import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.internal.closeQuietly
import org.koitharu.kotatsu.core.network.CommonHeaders
import org.koitharu.kotatsu.scrobbling.common.domain.ScrobblerAuthRequiredException
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import java.net.HttpURLConnection

/** Signs a tracker's requests, and reports a sign-in it no longer accepts. */
abstract class ScrobblerInterceptor(
	private val service: ScrobblerService,
	private val storage: ScrobblerStorage,
	private val authPathSegment: String = "oauth",
) : Interceptor {

	protected abstract fun addHeaders(request: Request.Builder)

	/** Throws for a response the tracker's repository can't use. */
	protected open fun checkResponse(request: Request, response: Response) = Unit

	final override fun intercept(chain: Interceptor.Chain): Response {
		val sourceRequest = chain.request()
		val request = sourceRequest.newBuilder()
		addHeaders(request)
		val isAuthRequest = sourceRequest.url.pathSegments.contains(authPathSegment)
		if (!isAuthRequest) {
			storage.accessToken?.let {
				request.header(CommonHeaders.AUTHORIZATION, "Bearer $it")
			}
		}
		val response = chain.proceed(request.build())
		if (!isAuthRequest && response.code == HttpURLConnection.HTTP_UNAUTHORIZED) {
			response.closeQuietly()
			throw ScrobblerAuthRequiredException(service)
		}
		checkResponse(sourceRequest, response)
		return response
	}

	protected companion object {

		const val JSON = "application/json"
	}
}
