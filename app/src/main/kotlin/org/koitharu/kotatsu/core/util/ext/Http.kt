package org.koitharu.kotatsu.core.util.ext

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.internal.closeQuietly
import okio.IOException
import org.jetbrains.annotations.Blocking
import org.json.JSONObject
import org.jsoup.HttpStatusException
import java.io.File
import java.net.HttpURLConnection

private val TYPE_JSON = "application/json".toMediaType()

fun JSONObject.toRequestBody() = toString().toRequestBody(TYPE_JSON)

fun Response.parseJsonOrNull(): JSONObject? {
	return try {
		when {
			!isSuccessful -> throw IOException(body.string())
			code == HttpURLConnection.HTTP_NO_CONTENT -> null
			else -> JSONObject(body.string())
		}
	} finally {
		closeQuietly()
	}
}

/** Downloads next to [destination] first, so a half-finished file never takes its place. */
@Blocking
fun OkHttpClient.downloadTo(url: String, destination: File) {
	val tmp = File(destination.parentFile, "${destination.name}.tmp")
	try {
		newCall(Request.Builder().url(url).build()).execute().use { response ->
			if (!response.isSuccessful) {
				throw IOException("HTTP ${response.code}")
			}
			response.body.byteStream().use { input ->
				tmp.outputStream().buffered().use { output ->
					input.copyTo(output)
				}
			}
		}
		if (!tmp.renameTo(destination)) {
			tmp.copyTo(destination, overwrite = true)
		}
	} finally {
		tmp.delete()
	}
}

fun Response.ensureSuccess() = apply {
	if (!isSuccessful || code == HttpURLConnection.HTTP_NO_CONTENT) {
		closeQuietly()
		throw HttpStatusException(message, code, request.url.toString())
	}
}
