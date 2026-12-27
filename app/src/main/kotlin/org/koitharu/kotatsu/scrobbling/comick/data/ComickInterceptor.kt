package org.koitharu.kotatsu.scrobbling.comick.data

import okhttp3.Request
import okhttp3.Response
import okio.IOException
import org.koitharu.kotatsu.core.network.CommonHeaders
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblerInterceptor
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblerStorage
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import java.net.HttpURLConnection

private const val ERROR_BODY_MAX = 300L

class ComickInterceptor(
	storage: ScrobblerStorage,
) : ScrobblerInterceptor(ScrobblerService.COMICK, storage, authPathSegment = "oauth2") {

	override fun addHeaders(request: Request.Builder) {
		request.header(CommonHeaders.ACCEPT, JSON)
	}

	override fun checkResponse(request: Request, response: Response) {
		// 404 means "not in the library" to ComickRepository, everything else is a real failure
		if (!response.isSuccessful && response.code != HttpURLConnection.HTTP_NOT_FOUND) {
			val body = response.use { it.peekBody(ERROR_BODY_MAX).string() }
			throw IOException("Comick: ${response.code} ${body.ifBlank { response.message }}")
		}
	}
}
