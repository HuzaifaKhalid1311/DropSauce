package org.koitharu.kotatsu.scrobbling.anilist.data

import okhttp3.Request
import org.koitharu.kotatsu.core.network.CommonHeaders
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblerInterceptor
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblerStorage
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService

class AniListInterceptor(storage: ScrobblerStorage) : ScrobblerInterceptor(ScrobblerService.ANILIST, storage) {

	override fun addHeaders(request: Request.Builder) {
		request.header(CommonHeaders.CONTENT_TYPE, JSON)
		request.header(CommonHeaders.ACCEPT, JSON)
	}
}
