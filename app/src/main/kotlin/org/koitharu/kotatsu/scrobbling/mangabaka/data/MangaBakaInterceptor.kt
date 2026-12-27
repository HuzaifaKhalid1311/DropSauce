package org.koitharu.kotatsu.scrobbling.mangabaka.data

import okhttp3.Request
import org.koitharu.kotatsu.core.network.CommonHeaders
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblerInterceptor
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblerStorage
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService

class MangaBakaInterceptor(
	storage: ScrobblerStorage,
) : ScrobblerInterceptor(ScrobblerService.MANGABAKA, storage, authPathSegment = "oauth2") {

	override fun addHeaders(request: Request.Builder) {
		request.header(CommonHeaders.ACCEPT, JSON)
	}
}
