package org.koitharu.kotatsu.core.network

import android.util.Log
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.Buffer
import okio.Sink
import okio.Timeout
import okio.buffer
import org.koitharu.kotatsu.core.network.CommonHeaders.ACCEPT_ENCODING

class CurlLoggingInterceptor(
	private val curlOptions: String? = null
) : Interceptor {

	private val escapeRegex = Regex("([\\[\\]\"])")

	override fun intercept(chain: Interceptor.Chain): Response = chain.proceed(chain.request()).also {
		logRequest(it.networkResponse?.request ?: it.request)
	}

	private fun logRequest(request: Request) {
		var isCompressed = false

		val curlCmd = StringBuilder()
		curlCmd.append("curl")
		if (curlOptions != null) {
			curlCmd.append(' ').append(curlOptions)
		}
		curlCmd.append(" -X ").append(request.method)

		for ((name, value) in request.headers) {
			if (name.equals(ACCEPT_ENCODING, ignoreCase = true) && value.equals("gzip", ignoreCase = true)) {
				isCompressed = true
			}
			curlCmd.append(" -H \"").append(name).append(": ").append(value.escape()).append('\"')
		}

		request.body?.let { body ->
			appendBody(curlCmd, body)
		}
		if (isCompressed) {
			curlCmd.append(" --compressed")
		}
		curlCmd.append(" \"").append(request.url.toString().escape()).append('"')

		log("---cURL (" + request.url + ")")
		log(curlCmd.toString())
	}

	private fun appendBody(curlCmd: StringBuilder, body: RequestBody) {
		if (body.isDuplex() || body.isOneShot()) {
			return
		}
		val contentType = body.contentType()
		if (contentType != null && !contentType.isTextual()) {
			return
		}
		val contentLength = runCatching { body.contentLength() }.getOrDefault(-1L)
		if (contentLength > MAX_BODY_BYTES) {
			return
		}
		val sink = BoundedBufferSink(MAX_BODY_BYTES)
		runCatching {
			sink.buffer().use { buffered ->
				body.writeTo(buffered)
			}
		}.onFailure {
			return
		}
		if (sink.truncated) {
			return
		}
		val charset = contentType?.charset() ?: Charsets.UTF_8
		val text = sink.buffer.readString(charset)
		if (contentType == null && !isLikelyText(text)) {
			return
		}
		curlCmd.append(" --data-raw '")
			.append(text.replace("\n", "\\n"))
			.append("'")
	}

	private fun MediaType.isTextual(): Boolean {
		if (type.equals("text", ignoreCase = true)) return true
		val sub = subtype.lowercase()
		return sub == "json" ||
			sub == "xml" ||
			sub == "html" ||
			sub == "x-www-form-urlencoded" ||
			sub == "javascript" ||
			sub == "plain" ||
			sub.endsWith("+json") ||
			sub.endsWith("+xml")
	}

	private fun isLikelyText(text: String): Boolean {
		for (ch in text) {
			if (ch == '\u0000' || (ch < ' ' && ch != '\n' && ch != '\r' && ch != '\t')) {
				return false
			}
		}
		return true
	}

	private fun String.escape() = replace(escapeRegex) { match ->
		"\\" + match.value
	}

	private fun log(msg: String) {
		Log.d("CURL", msg)
	}

	private class BoundedBufferSink(private val limit: Long) : Sink {
		val buffer = Buffer()
		var truncated = false
			private set

		override fun write(source: Buffer, byteCount: Long) {
			if (truncated) {
				source.skip(byteCount)
				return
			}
			val remaining = limit - buffer.size
			if (byteCount <= remaining) {
				buffer.write(source, byteCount)
			} else {
				truncated = true
				source.skip(byteCount)
			}
		}

		override fun flush() = Unit

		override fun timeout(): Timeout = Timeout.NONE

		override fun close() = Unit
	}

	private companion object {
		const val MAX_BODY_BYTES = 4096L
	}
}
