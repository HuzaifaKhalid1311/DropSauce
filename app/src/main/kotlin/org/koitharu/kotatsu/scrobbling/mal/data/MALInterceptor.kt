package org.koitharu.kotatsu.scrobbling.mal.data

import okhttp3.Request
import okhttp3.Response
import okio.IOException
import org.koitharu.kotatsu.core.network.CommonHeaders
import org.koitharu.kotatsu.parsers.util.mimeType
import org.koitharu.kotatsu.parsers.util.parseHtml
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblerInterceptor
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblerStorage
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService

private const val HTML = "text/html"

class MALInterceptor(
	storage: ScrobblerStorage,
) : ScrobblerInterceptor(ScrobblerService.MAL, storage, authPathSegment = "oauth2") {

	override fun addHeaders(request: Request.Builder) {
		request.header(CommonHeaders.CONTENT_TYPE, JSON)
		request.header(CommonHeaders.ACCEPT, JSON)
	}

	override fun checkResponse(request: Request, response: Response) {
		if (response.mimeType == HTML) {
			throw IOException(response.parseHtml().title())
		}
	}
}
