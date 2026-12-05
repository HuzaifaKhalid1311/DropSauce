package org.koitharu.kotatsu.reader.ui.epub

import android.net.Uri
import android.webkit.MimeTypeMap
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile

internal data class PublisherHtmlChapter(val archive: File, val entry: String, val title: String)

/**
 * Each archive has its own synthetic HTTPS origin. Relative and root-relative links resolve as
 * usual, but no URL is ever fetched from the network or mapped onto the device filesystem.
 * Zip streams are opened on WebView's request thread and closed by WebView after consumption.
 */
internal class PublisherHtmlResources(private val archives: List<File>, private val customFont: File? = null) : java.io.Closeable {
	private val lock = Any()
	private val opened = HashMap<Int, ZipFile>()
	private var closed = false

	fun urlFor(archive: File, entry: String): Uri {
		val index = archives.indexOf(archive)
		require(index >= 0)
		return Uri.Builder().scheme("https").authority(host(index)).apply {
			entry.trimStart('/').split('/').forEach { appendPath(it) }
		}.build()
	}

	fun isLocal(uri: Uri): Boolean = archiveIndex(uri) != null

	private fun archiveIndex(uri: Uri): Int? {
		if (uri.scheme != "https" || uri.port != -1 || uri.userInfo != null) return null
		return archives.indices.firstOrNull { uri.host == host(it) }
	}

	fun response(uri: Uri, method: String): WebResourceResponse {
		val index = archiveIndex(uri) ?: return error(403, "Forbidden")
		if (method != "GET") return error(403, "Forbidden")
		val entryName = safeEntry(uri.path) ?: return error(404, "Not Found")
		return synchronized(lock) {
			if (closed) return@synchronized error(404, "Not Found")
			if (entryName == SCROLL_DOCUMENT_PATH) {
				val html = "<!doctype html><html><head><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"></head><body></body></html>"
				return@synchronized WebResourceResponse("text/html", "UTF-8", 200, "OK",
					headers + ("Content-Security-Policy" to "default-src 'none'; style-src 'unsafe-inline'; frame-src 'self'; script-src 'none'; base-uri 'none'; form-action 'none'"),
					ByteArrayInputStream(html.toByteArray(Charsets.UTF_8)))
			}
			if (entryName == CUSTOM_FONT_PATH) {
				val font = customFont?.takeIf { it.isFile && it.length() in 1..MAX_RESOURCE_BYTES }
				return@synchronized runCatching {
					if (font == null) error(404, "Not Found") else WebResourceResponse("font/ttf", null, 200, "OK", headers, font.inputStream())
				}.getOrElse { error(404, "Not Found") }
			}
			runCatching {
				val zip = opened.getOrPut(index) { ZipFile(archives[index]) }
				val entry = zip.getEntry(entryName) ?: zip.getEntry("/" + entryName)
				if (entry == null || entry.isDirectory || entry.size > MAX_RESOURCE_BYTES) {
					return@synchronized error(404, "Not Found")
				}
				val mime = resourceMime(entryName)
				// Repair only small XHTML documents. Artwork, fonts, CSS and larger resources
				// retain the streaming path, and archive entries are never changed on disk.
				val stream = if (mime == "application/xhtml+xml" && entry.size in 1L..MAX_XHTML_REPAIR_BYTES) {
					val bytes = zip.getInputStream(entry).use { input ->
						val buffer = ByteArray(entry.size.toInt())
						var offset = 0
						while (offset < buffer.size) {
							val count = input.read(buffer, offset, buffer.size - offset)
							if (count <= 0) break
							offset += count
						}
						if (offset == buffer.size && input.read() == -1) buffer else null
					}
					if (bytes == null) zip.getInputStream(entry)
					else ByteArrayInputStream(PublisherXhtmlCompatibility.repair(bytes))
				} else zip.getInputStream(entry)
				// Null encoding lets Chromium use the original encoding declaration.
				WebResourceResponse(mime, null, 200, "OK", headers, stream)
			}.getOrElse { error(404, "Not Found") }
		}
	}

	override fun close() {
		synchronized(lock) {
			closed = true
			opened.values.forEach { runCatching { it.close() } }
			opened.clear()
		}
	}

	private fun error(code: Int, reason: String): WebResourceResponse = WebResourceResponse(
		"text/plain", "UTF-8", code, reason, headers, ByteArrayInputStream(reason.toByteArray(Charsets.UTF_8)),
	)

	companion object {
		internal const val SCROLL_DOCUMENT_PATH = "__dropsauce_reader_internal__/scroll.html"
		internal const val CUSTOM_FONT_PATH = "__dropsauce_reader_internal__/custom-font.ttf"
		private const val MAX_XHTML_REPAIR_BYTES = 4L * 1024 * 1024
		private const val MAX_RESOURCE_BYTES = 64L * 1024 * 1024
		private fun host(index: Int) = "epub-" + index + ".invalid"
		private val headers = mapOf(
			"Content-Security-Policy" to "default-src 'none'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; font-src 'self' data:; media-src 'self' data:; script-src 'none'; object-src 'none'; frame-src 'none'; connect-src 'none'; base-uri 'none'; form-action 'none'",
			"X-Content-Type-Options" to "nosniff",
			"Cache-Control" to "no-store",
		)

		// Uri.path is already percent-decoded. Never decode a second time or turn + into a space.
		internal fun safeEntry(path: String?): String? {
			val entry = path?.removePrefix("/") ?: return null
			if (entry.isBlank() || entry.contains('\\') || entry.contains('\u0000')) return null
			if (entry.split('/').any { it.isEmpty() || it == "." || it == ".." }) return null
			return entry
		}

		internal fun resourceMime(entry: String): String {
			val extension = entry.substringAfterLast('.', "").lowercase(Locale.ROOT)
			return when (extension) {
				"xhtml", "xht" -> "application/xhtml+xml"
				"html", "htm" -> "text/html"
				"css" -> "text/css"
				"svg", "svgz" -> "image/svg+xml"
				"woff" -> "font/woff"
				"woff2" -> "font/woff2"
				"ttf" -> "font/ttf"
				"otf" -> "font/otf"
				"png" -> "image/png"
				"jpg", "jpeg" -> "image/jpeg"
				"gif" -> "image/gif"
				"webp" -> "image/webp"
				else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
			}
		}
	}
}
