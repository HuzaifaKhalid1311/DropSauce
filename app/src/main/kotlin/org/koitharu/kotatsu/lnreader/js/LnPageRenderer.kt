package org.koitharu.kotatsu.lnreader.js

import android.content.Context
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import eu.kanade.tachiyomi.util.system.setDefaultSettings
import eu.kanade.tachiyomi.util.system.setUserAgent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.io.IOException

/**
 * LNReader's `fetchViaWebview`: opens a page of the plugin's own site in a hidden WebView, for sites that build
 * or unlock their chapters with scripts, and returns the html it ends up with. One page at a time.
 */
internal class LnPageRenderer(private val context: Context) {

	private val mutex = Mutex()

	suspend fun render(url: String, site: String, options: JSONObject, userAgent: String): JSONObject = mutex.withLock {
		val pageUrl = url.toHttpUrl()
		val siteUrl = site.toHttpUrl()
		if (!pageUrl.isSameOrigin(siteUrl)) throw IOException("fetchViaWebview: $url is not on $site")
		val selector = options.optString("waitForSelector").takeIf { it.isNotEmpty() && it != "null" }
		val timeout = options.optLong("timeoutMs", DEFAULT_TIMEOUT).coerceIn(1_000L, MAX_TIMEOUT)
		withContext(Dispatchers.Main) {
			val view = WebView(context)
			val failure = CompletableDeferred<Nothing>()
			try {
				view.setDefaultSettings()
				view.settings.setSupportMultipleWindows(false)
				view.setUserAgent(userAgent)
				view.webViewClient = Client(siteUrl, isStatusIgnored = selector != null, failure)
				view.loadUrl(url)
				val isReady = withTimeoutOrNull(timeout) {
					while (view.eval(readyScript(selector), failure) != "true") delay(POLL_INTERVAL)
					delay(options.optLong("settleMs", DEFAULT_SETTLE).coerceIn(0L, MAX_SETTLE))
					true
				} ?: false
				val page = JSONObject(view.eval(PAGE_SCRIPT, failure).unwrapJsString())
				if (page.getString("url").toHttpUrlOrNull()?.isSameOrigin(siteUrl) != true) {
					throw IOException("fetchViaWebview: $url left the site")
				}
				page.put("ok", isReady)
			} finally {
				view.destroy()
			}
		}
	}

	private suspend fun WebView.eval(script: String, failure: CompletableDeferred<Nothing>): String {
		val result = CompletableDeferred<String>()
		evaluateJavascript(script) { result.complete(it ?: "null") }
		return select {
			failure.onAwait { it }
			result.onAwait { it }
		}
	}

	/** Without a [selector] a loaded page is enough; with one, it has to hold some text. */
	private fun readyScript(selector: String?): String {
		val condition = selector?.let {
			"Array.prototype.some.call(document.querySelectorAll(${JSONObject.quote(it)})," +
				"function(e){return (e.textContent||'').trim().length>0})"
		} ?: "true"
		return "(function(){return location.protocol!=='about:'&&document.readyState==='complete'&&$condition})()"
	}

	private class Client(
		private val site: HttpUrl,
		private val isStatusIgnored: Boolean,
		private val failure: CompletableDeferred<Nothing>,
	) : WebViewClient() {

		override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
			request.isForMainFrame && request.url.toString().toHttpUrlOrNull()?.isSameOrigin(site) != true

		override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
			// These may be a site check, which only the page itself tells
			if (request.isForMainFrame && !isStatusIgnored && response.statusCode !in CHECK_STATUSES) {
				failure.completeExceptionally(IOException("fetchViaWebview: HTTP ${response.statusCode}"))
			}
		}

		override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
			if (request.isForMainFrame) {
				failure.completeExceptionally(IOException("fetchViaWebview: ${error.description}"))
			}
		}

		override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
			// Not handling it kills the app
			failure.completeExceptionally(IOException("fetchViaWebview: the page crashed"))
			return true
		}
	}

	private companion object {

		const val DEFAULT_TIMEOUT = 15_000L
		const val MAX_TIMEOUT = 45_000L // leaves the plugin some of its minute, see JsHost.call
		const val DEFAULT_SETTLE = 300L
		const val MAX_SETTLE = 5_000L
		const val POLL_INTERVAL = 250L
		const val PAGE_SCRIPT = "JSON.stringify({url:location.href,title:document.title||''," +
			"html:document.documentElement?document.documentElement.outerHTML:''})"
		val CHECK_STATUSES = setOf(403, 429, 503)

		fun HttpUrl.isSameOrigin(other: HttpUrl) = scheme == other.scheme && host == other.host && port == other.port
	}
}
