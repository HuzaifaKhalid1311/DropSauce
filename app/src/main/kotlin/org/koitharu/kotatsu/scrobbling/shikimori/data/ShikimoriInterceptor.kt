package org.koitharu.kotatsu.scrobbling.shikimori.data

import okhttp3.Request
import okhttp3.Response
import okhttp3.internal.closeQuietly
import okio.IOException
import org.koitharu.kotatsu.core.network.CommonHeaders
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblerInterceptor
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblerStorage
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import java.net.HttpURLConnection

private const val USER_AGENT_SHIKIMORI = "Kotatsu"

class ShikimoriInterceptor(storage: ScrobblerStorage) : ScrobblerInterceptor(ScrobblerService.SHIKIMORI, storage) {

	override fun addHeaders(request: Request.Builder) {
		request.header(CommonHeaders.USER_AGENT, USER_AGENT_SHIKIMORI)
	}

	override fun checkResponse(request: Request, response: Response) {
		// A DELETE of an entry that is already gone is what the caller wanted; deleteRemote treats it as done
		val isGoneAlready = request.method == "DELETE" && response.code == HttpURLConnection.HTTP_NOT_FOUND
		if (!response.isSuccessful && !response.isRedirect && !isGoneAlready) {
			response.closeQuietly()
			throw IOException("${response.code} ${response.message}")
		}
	}
}
