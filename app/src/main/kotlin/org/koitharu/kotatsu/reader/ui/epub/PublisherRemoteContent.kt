package org.koitharu.kotatsu.reader.ui.epub

import android.util.LruCache
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.nodes.DataNode
import java.io.ByteArrayOutputStream
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Extension HTML is exposed through the same synthetic origin as archive chapters.
 * Only explicitly referenced resources are registered; arbitrary WebView URLs never
 * become HTTP requests. The repository owns chapter fetching and source-specific headers.
 */
internal class PublisherRemoteContent(
	private val chapters: Map<String, String>,
	private val loadHtml: (String) -> String,
	private val chapterBase: (String) -> String?,
	private val fetch: (String) -> Response,
) {
	internal data class Resource(val mime: String, val encoding: String?, val bytes: ByteArray)
	private data class Asset(val url: String, val stylesheet: Boolean)
	private val assets = LruCache<String, Asset>(2048)
	private val failures = ConcurrentHashMap<String, Throwable>()
	// Bounded session-local cache shared by foreground requests and read-ahead.
	// Keep the registration allow-list authoritative, even for cached assets.
	private val prepared = object : LruCache<String, Resource>(24 * 1024 * 1024) {
		override fun sizeOf(key: String, value: Resource): Int = value.bytes.size.coerceAtLeast(1)
	}
	fun preparedBytes(): Int = prepared.size()
	fun clearPrepared() = prepared.evictAll()

	val hasChapters: Boolean get() = chapters.isNotEmpty()
	fun failed(entry: String) = failures.containsKey(entry)
	fun failure(entry: String) = failures[entry]

	fun load(entry: String): Resource? {
		chapters[entry]?.let { url ->
			prepared.get(entry)?.let { return it }
			return runCatching {
				val raw = loadHtml(url)
				require(raw.isNotBlank() && raw.length <= MAX_HTML_CHARS)
				val resource = rewriteDocument(raw, chapterBase(url), false)
				failures.remove(entry)
				prepared.put(entry, resource)
				resource
			}.getOrElse {
				failures[entry] = it
				// Never include the failed URL, exception, or source HTML in the error page.
				Resource("text/html", "UTF-8", "<html><body><p>Unable to load chapter.</p></body></html>".toByteArray())
			}
		}
		val asset = assets.get(entry) ?: return null
		prepared.get(entry)?.let { return it }
		return runCatching {
			fetch(asset.url).use { response ->
				if (!response.isSuccessful) return null
				val body = response.body ?: return null
				val cap = if (asset.stylesheet) MAX_CSS_BYTES else MAX_ASSET_BYTES
				if (body.contentLength() > cap) return null
				val bytes = body.byteStream().use { input ->
					val out = ByteArrayOutputStream()
					val buffer = ByteArray(8192)
					while (true) {
						val n = input.read(buffer)
						if (n < 0) break
						if (out.size() + n > cap) return null
						out.write(buffer, 0, n)
					}
					out.toByteArray()
				}
				if (asset.stylesheet) {
					val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
					val css = rewriteCss(response.request.url.toString(), bytes.toString(charset))
					Resource("text/css", "UTF-8", css.toByteArray(Charsets.UTF_8))
				} else {
					val declared = body.contentType()?.let { it.type + "/" + it.subtype }.orEmpty()
					val inferred = PublisherHtmlResources.resourceMime(URI(asset.url).path.orEmpty())
					val mime = if (isAssetMime(declared)) declared else inferred.takeIf(::isAssetMime) ?: return null
					Resource(mime, null, bytes)
				}
			}
		}.getOrNull()?.also { prepared.put(entry, it) }
	}

	/** Warm only assets already registered by the sanitized document/CSS.
	 * The bounded cache avoids duplicate download/decode work on chapter entry;
	 * no speculative request can bypass the source's existing HTTP policy.
	 */
	fun prefetch(entry: String, keepGoing: () -> Boolean): Int {
		if (!keepGoing()) return 0
		val document = load(entry) ?: return 0
		if (failed(entry)) return 0
		return prefetchAssets(document.bytes, keepGoing)
	}

	fun prefetchAssets(bytes: ByteArray, keepGoing: () -> Boolean): Int {
		if (bytes.size > MAX_HTML_CHARS * 4 || !keepGoing()) return 0
		val pending = ArrayDeque<String>()
		val seen = HashSet<String>()
		fun enqueue(value: String) {
			for (match in REGISTERED_ASSET.findAll(value)) {
				val key = match.value
				if (seen.add(key) && pending.size < 32) pending.addLast(key)
			}
		}
		enqueue(bytes.toString(Charsets.UTF_8))
		var loaded = 0
		while (pending.isNotEmpty() && loaded < 16 && keepGoing()) {
			val key = pending.removeFirst()
			val asset = load(key) ?: continue
			loaded++
			if (asset.mime == "text/css") enqueue(asset.bytes.toString(Charsets.UTF_8))
		}
		return loaded
	}

	/** Only called for chapters belonging to an extension's downloaded novel. */
	fun rewriteDownloaded(bytes: ByteArray): Resource = rewriteDocument(bytes.toString(Charsets.UTF_8), null, true)

	private fun rewriteDocument(raw: String, base: String?, keepArchivePaths: Boolean): Resource {
		val doc = Jsoup.parse(raw)
		doc.select("base,script,iframe,object,embed,form,meta[http-equiv]").remove()
		for (element in doc.select("img[src],image,source[src],video[poster]")) {
			for (attr in listOf("src", "href", "xlink:href", "poster")) {
				if (element.hasAttr(attr)) {
					val value = element.attr(attr)
					val mapped = reference(base, value, false, keepArchivePaths)
					if (mapped == null) element.removeAttr(attr) else element.attr(attr, mapped)
				}
			}
		}
		// Keep the fallback src, not an unregistered responsive network URL.
		doc.select("[srcset]").removeAttr("srcset")
		for (element in doc.select("link[href]")) {
			if (!element.attr("rel").split(' ').any { it.equals("stylesheet", true) }) {
				element.remove()
				continue
			}
			val mapped = reference(base, element.attr("href"), true, keepArchivePaths)
			if (mapped == null) element.remove() else element.attr("href", mapped)
		}
		for (element in doc.select("[style]")) element.attr("style", rewriteCss(base, element.attr("style"), keepArchivePaths))
		for (element in doc.select("style")) {
			val css = rewriteCss(base, element.data(), keepArchivePaths)
			element.empty().appendChild(DataNode(css))
		}
		return Resource("text/html", "UTF-8", doc.outerHtml().toByteArray(Charsets.UTF_8))
	}

	private fun isAssetMime(mime: String) = mime.startsWith("image/") || mime.startsWith("font/") ||
		mime == "application/font-woff" || mime == "application/vnd.ms-opentype"

	private fun reference(base: String?, value: String, stylesheet: Boolean, keepArchivePaths: Boolean = false): String? {
		val raw = value.trim()
		if (raw.startsWith("#") || (!stylesheet && raw.startsWith("data:", true))) return raw
		val url = resolveHttp(base, raw) ?: if (keepArchivePaths && raw.isNotBlank() &&
			!raw.startsWith("//") && runCatching { !URI(raw.replace(" ", "%20")).isAbsolute }.getOrDefault(false)) return raw else return null
		val key = MessageDigest.getInstance("SHA-256")
			.digest(("$stylesheet:$url").toByteArray(Charsets.UTF_8))
			.joinToString("") { "%02x".format(it.toInt() and 0xff) }
		val entry = "__dropsauce_remote_asset__/$key"
		assets.put(entry, Asset(url, stylesheet))
		return "/$entry" + URI(url).rawFragment?.let { "#$it" }.orEmpty()
	}

	private fun rewriteCss(base: String?, css: String, keepArchivePaths: Boolean = false): String {
		val imports = IMPORT.replace(css) { match ->
			val path = reference(base, match.groupValues[1].ifBlank { match.groupValues[2] }.ifBlank { match.groupValues[3] }, true, keepArchivePaths)
			if (path == null) "@import url('about:blank')" else "@import url('$path')"
		}
		return URL.replace(imports) { match ->
			val value = match.groupValues[1].ifBlank { match.groupValues[2] }.ifBlank { match.groupValues[3] }.trim()
			if (value.startsWith("/__dropsauce_remote_asset__/")) match.value
			else "url('" + (reference(base, value, false, keepArchivePaths) ?: "about:blank") + "')"
		}
	}

	companion object {
		private val REGISTERED_ASSET = Regex("__dropsauce_remote_asset__/[0-9a-f]{64}")
		private const val MAX_HTML_CHARS = 4 * 1024 * 1024
		private const val MAX_CSS_BYTES = 1024 * 1024
		private const val MAX_ASSET_BYTES = 16 * 1024 * 1024
		private val URL = Regex("""url\(\s*(?:"([^"]*)"|'([^']*)'|([^)]*))\s*\)""", RegexOption.IGNORE_CASE)
		private val IMPORT = Regex("""@import\s+(?:url\(\s*)?(?:"([^"]*)"|'([^']*)'|([^;\s)]+))\s*\)?""", RegexOption.IGNORE_CASE)

		internal fun resolveHttp(base: String?, value: String): String? = runCatching {
			val raw = URI(value.trim().replace(" ", "%20"))
			val uri = if (raw.isAbsolute) raw else base?.let { URI(it).resolve(raw) } ?: return null
			if ((uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) &&
				uri.host != null && uri.userInfo == null) uri.toASCIIString() else null
		}.getOrNull()
	}
}
