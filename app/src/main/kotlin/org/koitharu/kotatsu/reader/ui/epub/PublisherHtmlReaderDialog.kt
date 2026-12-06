package org.koitharu.kotatsu.reader.ui.epub

import android.net.Uri
import android.webkit.MimeTypeMap
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile

internal data class PublisherHtmlChapter(val archive: File?, val entry: String, val title: String)

/**
 * Each archive has its own synthetic HTTPS origin. For a downloaded novel backed by one
 * archive, remote chapters share that origin under a reserved path so the sandboxed continuous
 * reader can measure both. Archive paths stay unchanged; only registered remote resources are
 * fetched through PublisherRemoteContent. No URL maps directly onto the device filesystem.
 * Zip streams are opened on WebView's request thread and closed by WebView after consumption.
 */
internal class PublisherHtmlResources(private val archives: List<File>, private val customFont: File? = null, private val remote: PublisherRemoteContent? = null, private val downloaded: Set<Pair<File, String>> = emptySet()) : java.io.Closeable {
	private val lock = Any()
	private val opened = HashMap<Int, ZipFile>()
	@Volatile private var closed = false
	private val sharedRemoteOrigin = archives.size == 1 && remote?.hasChapters == true
	val supportsContinuous: Boolean get() = archives.size <= 1

	fun urlFor(archive: File?, entry: String): Uri {
		val remoteChapter = archive == null && remote?.hasChapters == true
		val index = if (remoteChapter) if (sharedRemoteOrigin) 0 else archives.size else archives.indexOf(archive)
		require(index >= 0)
		val path = if (remoteChapter && sharedRemoteOrigin &&
			entry != SCROLL_DOCUMENT_PATH && entry != CUSTOM_FONT_PATH) mixedRemotePath(entry) else entry
		return Uri.Builder().scheme("https").authority(host(index)).apply {
			path.trimStart('/').split('/').forEach { appendPath(it) }
		}.build()
	}

	fun isLocal(uri: Uri): Boolean = archiveIndex(uri) != null
	/** Logical remote entry, not the synthetic routing path used by Chromium. */
	fun remoteChapterEntry(uri: Uri): String? {
		val index = archiveIndex(uri) ?: return null
		val entry = safeEntry(uri.path) ?: return null
		if (remote?.hasChapters != true) return null
		return if (sharedRemoteOrigin) mixedRemoteEntry(entry)
		else entry.takeIf { index == archives.size && it != SCROLL_DOCUMENT_PATH && it != CUSTOM_FONT_PATH }
	}

	private fun archiveIndex(uri: Uri): Int? {
		if (uri.scheme != "https" || uri.port != -1 || uri.userInfo != null) return null
		val count = archives.size + if (remote?.hasChapters == true && !sharedRemoteOrigin) 1 else 0
		return (0 until count).firstOrNull { uri.host == host(it) }
	}

	/** Read ahead only through the existing synthetic-origin resource provider. */
	fun prefetch(uri: Uri, keepGoing: () -> Boolean): Int {
		if (closed || !keepGoing()) return 0
		val index = archiveIndex(uri) ?: return 0
		val entry = safeEntry(uri.path) ?: return 0
		val remoteEntry = remoteChapterEntry(uri)
		if (remoteEntry != null) return remote?.prefetch(remoteEntry, keepGoing) ?: 0
		// Imported books never fetch remote assets. Downloaded extension chapters
		// are rewritten by response(), exactly as for a visible WebView request.
		if (remote == null || index !in archives.indices || (archives[index] to entry) !in downloaded) return 0
		val result = response(uri, "GET")
		if (result.statusCode != 200) { result.data?.close(); return 0 }
		val bytes = result.data?.use { input ->
			val out = java.io.ByteArrayOutputStream()
			val buffer = ByteArray(8192)
			while (keepGoing()) {
				val n = input.read(buffer)
				if (n < 0) break
				if (out.size() + n > MAX_XHTML_REPAIR_BYTES) return 0
				out.write(buffer, 0, n)
			}
			out.toByteArray()
		} ?: return 0
		return remote.prefetchAssets(bytes, keepGoing)
	}

	fun response(uri: Uri, method: String): WebResourceResponse {
		val index = archiveIndex(uri) ?: return error(403, "Forbidden")
		if (method != "GET") return error(403, "Forbidden")
		val entryName = safeEntry(uri.path) ?: return error(404, "Not Found")
		if (closed) return error(404, "Not Found")
		// Remote requests never hold the ZIP lock across network I/O.
		val remoteEntry = remoteChapterEntry(uri) ?: entryName.takeIf {
			remote != null && it.startsWith("__dropsauce_remote_asset__/")
		}
		if (remoteEntry != null) {
			val resource = remote?.load(remoteEntry) ?: return error(404, "Not Found")
			return WebResourceResponse(resource.mime, resource.encoding, 200, "OK", headers, ByteArrayInputStream(resource.bytes))
		}
		return synchronized(lock) {
			if (closed) return@synchronized error(404, "Not Found")
			if (entryName == SCROLL_DOCUMENT_PATH) {
				val html = "<!doctype html><html><head><meta name=\"viewport\" content=\"width=device-width,initial-scale=1,minimum-scale=1,maximum-scale=2.5,user-scalable=yes\"></head><body></body></html>"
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
				// Generated downloads keep online illustration URLs. Register those only
				// for known downloaded chapters; imported EPUBs remain completely offline.
				if (remote != null && (archives[index] to entryName) in downloaded &&
					entry.size in 1L..MAX_XHTML_REPAIR_BYTES && (mime == "application/xhtml+xml" || mime == "text/html")) {
					val bytes = zip.getInputStream(entry).use { input ->
						val data = ByteArray(entry.size.toInt())
						java.io.DataInputStream(input).readFully(data)
						data
					}
					val document = remote.rewriteDownloaded(bytes)
					return@synchronized WebResourceResponse(document.mime, document.encoding, 200, "OK", headers, ByteArrayInputStream(document.bytes))
				}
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
		private const val MIXED_REMOTE_PREFIX = "__dropsauce_remote_chapter__/"
		internal fun mixedRemotePath(entry: String): String = MIXED_REMOTE_PREFIX + entry.trimStart('/')
		internal fun mixedRemoteEntry(entry: String): String? =
			entry.takeIf { it.startsWith(MIXED_REMOTE_PREFIX) }?.removePrefix(MIXED_REMOTE_PREFIX)?.let(::safeEntry)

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
