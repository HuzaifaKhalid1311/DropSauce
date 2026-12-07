package org.koitharu.kotatsu.core.image

import coil3.intercept.Interceptor
import coil3.network.httpHeaders
import coil3.request.ImageResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.koitharu.kotatsu.core.model.unwrap
import org.koitharu.kotatsu.core.network.CommonHeaders
import org.koitharu.kotatsu.core.network.webview.WebViewExecutor
import org.koitharu.kotatsu.core.util.ext.mangaSourceKey
import org.koitharu.kotatsu.lnreader.model.LnMangaSource
import org.koitharu.kotatsu.parsers.network.UserAgents
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Provider

class MangaSourceHeaderInterceptor(
	private val webViewExecutor: Provider<WebViewExecutor>,
) : Interceptor {

	@Volatile
	private var cachedLnUserAgent: String? = null

	private val lnUserAgent: String by lazy {
		(webViewExecutor.get().defaultUserAgent ?: UserAgents.FIREFOX_MOBILE)
			.replace(ANDROID_VERSION_REGEX, "; Android 10; K)")
			.replace(WEBVIEW_VERSION_REGEX, "Chrome/")
			.also { cachedLnUserAgent = it }
	}

	private val parsedHeaderCache = ConcurrentHashMap<String, CachedPluginHeaders>()

	override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
		val mangaSource = chain.request.extras[mangaSourceKey]?.unwrap() ?: return chain.proceed()
		val request = chain.request
		// Interceptors run on the caller's (main) thread; only the first WebView UA init hops off-main.
		val resolvedLnUa = if (mangaSource is LnMangaSource) {
			cachedLnUserAgent ?: withContext(Dispatchers.Default) { lnUserAgent }
		} else {
			null
		}
		val newHeaders = request.httpHeaders.newBuilder()
			.set(CommonHeaders.MANGA_SOURCE, mangaSource.name)
			.apply {
				// Novel plugins declare cover headers (usually a Referer) as fetch-style imageRequestInit.
				(mangaSource as? LnMangaSource)?.let { source ->
					// Cloudflare cookies are UA-bound; match LN fetches and the resolver WebView.
					// An extension-declared User-Agent below intentionally overrides this default.
					val lnUserAgent = resolvedLnUa!!
					set(CommonHeaders.USER_AGENT, lnUserAgent)
					for ((key, value) in getPluginHeaders(source)) {
						set(key, value)
					}
				}
			}
			.build()
		val newRequest = request.newBuilder()
			.httpHeaders(newHeaders)
			.build()
		return chain.withRequest(newRequest).proceed()
	}

	private fun getPluginHeaders(source: LnMangaSource): List<Pair<String, String>> {
		val raw = source.plugin.imageRequestInit ?: return emptyList()
		parsedHeaderCache[source.pluginId]?.takeIf { it.raw == raw }?.let { return it.headers }
		val parsed = runCatching { JSONObject(raw).optJSONObject("headers") }.getOrNull()?.let { headers ->
			buildList(headers.length()) {
				for (key in headers.keys()) {
					add(key to headers.optString(key))
				}
			}
		}.orEmpty()
		parsedHeaderCache[source.pluginId] = CachedPluginHeaders(raw, parsed)
		return parsed
	}

	private data class CachedPluginHeaders(
		val raw: String,
		val headers: List<Pair<String, String>>,
	)

	private companion object {
		val ANDROID_VERSION_REGEX = Regex("; Android .*?\\)")
		val WEBVIEW_VERSION_REGEX = Regex("Version/.* Chrome/")
	}
}
