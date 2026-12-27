package org.koitharu.kotatsu.scrobbling.kitsu.data

import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.internal.closeQuietly
import okio.IOException
import org.koitharu.kotatsu.core.network.CommonHeaders
import org.koitharu.kotatsu.parsers.util.mimeType
import org.koitharu.kotatsu.parsers.util.nullIfEmpty
import org.koitharu.kotatsu.parsers.util.parseHtml
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblerInterceptor
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblerStorage
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService

class KitsuInterceptor(storage: ScrobblerStorage) : ScrobblerInterceptor(ScrobblerService.KITSU, storage) {

	override fun addHeaders(request: Request.Builder) {
		request.header(CommonHeaders.CONTENT_TYPE, VND_JSON)
		request.header(CommonHeaders.ACCEPT, VND_JSON)
	}

	override fun checkResponse(request: Request, response: Response) {
		if (response.mimeType?.toMediaTypeOrNull()?.subtype == SUBTYPE_HTML) {
			val message = runCatchingCancellable {
				response.parseHtml().title().nullIfEmpty()
			}.onFailure {
				response.closeQuietly()
			}.getOrNull() ?: "Invalid response (${response.code})"
			throw IOException(message)
		}
	}

	companion object {

		const val VND_JSON = "application/vnd.api+json"
		const val SUBTYPE_HTML = "html"
	}
}
