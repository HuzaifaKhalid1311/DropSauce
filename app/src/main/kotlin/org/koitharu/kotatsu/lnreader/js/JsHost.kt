package org.koitharu.kotatsu.lnreader.js

import android.annotation.SuppressLint
import android.content.Context
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.Jsoup
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.CloudFlareException
import org.koitharu.kotatsu.core.exceptions.CloudFlareProtectedException
import org.koitharu.kotatsu.core.network.CommonHeaders
import org.koitharu.kotatsu.core.network.MangaHttpClient
import org.koitharu.kotatsu.core.network.RateLimitInterceptor
import org.koitharu.kotatsu.core.network.proxy.ProxyProvider
import org.koitharu.kotatsu.core.network.webview.WebViewExecutor
import org.koitharu.kotatsu.lnreader.LnPluginManager
import org.koitharu.kotatsu.parsers.model.MangaSource
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * Runs LNReader novel plugins in a single headless [WebView].
 *
 * A WebView rather than the already-available QuickJS because the whole plugin contract is
 * Promise-based and `app.cash.quickjs` has no job-queue pump. It also shares the app's cookie jar,
 * so the existing Cloudflare resolver flow works for novels too.
 *
 * Plugin `fetch` is routed back into the app's OkHttp through [Bridge.httpRequest], which is why
 * CORS never applies and UA/DoH/proxy/rate-limiting all still hold.
 *
 * ponytail: one shared realm for every plugin, like LNReader itself. A misbehaving plugin can
 * poison a global; per-plugin realms would need one WebView each. Split only if that actually bites.
 */
@Singleton
class JsHost @Inject constructor(
	@ApplicationContext private val context: Context,
	@MangaHttpClient private val okHttpClientProvider: Provider<OkHttpClient>,
	private val webViewExecutor: WebViewExecutor,
	private val proxyProvider: ProxyProvider,
) {

	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
	private val pageRenderer = LnPageRenderer(context)
	private val bootMutex = Mutex()
	private val seq = AtomicLong()
	private val pending = ConcurrentHashMap<Long, CompletableDeferred<String>>()
	private val userAgent: String by lazy {
		webViewExecutor.browserUserAgent
	}

	// A browser `fetch` resolves on 429 and lets the plugin decide; Kotatsu's app-wide limiter
	// instead throws, which aborts plugins that legitimately hit a 429-happy site (LNReader has no
	// such limiter at all). Every other interceptor - Cloudflare, DoH, proxy, headers - is kept.
	private val fetchClient: OkHttpClient by lazy {
		okHttpClientProvider.get().newBuilder().apply {
			val kept = interceptors().filterNot { it is RateLimitInterceptor }
			interceptors().clear()
			interceptors().addAll(kept)
		}.build()
	}

	/** One WebView with everything loaded into it. All of it is lost when the renderer dies. */
	private class Realm(val view: WebView) {

		val plugins: MutableSet<String> = ConcurrentHashMap.newKeySet()

		/** Fails once the renderer is gone; nothing can reply after that. */
		val gone = CompletableDeferred<String>()

		suspend fun await(reply: CompletableDeferred<String>): String = select {
			reply.onAwait { it }
			gone.onAwait { it }
		}
	}

	@Volatile
	private var realm: Realm? = null

	// fetch is plugin-scoped, so concurrent failures cannot make one plugin open another site's
	// resolver. The real exception is retained because the JS bridge can only return plain JSON.
	private val cloudFlareErrors = ConcurrentHashMap<String, CloudFlareException>()

	@SuppressLint("SetJavaScriptEnabled")
	private suspend fun ensureReady(): Realm {
		realm?.let { return it }
		return bootMutex.withLock {
			realm?.let { return@withLock it }
			// Assets are read off the main thread; only the WebView itself is touched on it.
			val hostJs = context.assets.open(ASSET_HOST).use { it.readBytes().decodeToString() }
			val libsJs = context.assets.open(ASSET_LIBS).use { it.readBytes().decodeToString() }
			withContext(Dispatchers.Main) {
				val loaded = CompletableDeferred<String>()
				val view = WebView(context)
				val fresh = Realm(view)
				view.settings.javaScriptEnabled = true
				view.settings.domStorageEnabled = true
				view.webViewClient = object : WebViewClient() {
					override fun onPageFinished(view: WebView, url: String?) {
						loaded.complete("")
					}

					// Not handling it kills the app. The next call starts over with a new WebView.
					override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
						if (realm === fresh) realm = null
						fresh.gone.completeExceptionally(JsException(context.getString(R.string.error_occurred)))
						view.destroy()
						return true
					}
				}
				view.addJavascriptInterface(Bridge(fresh), "Native")
				// A real https origin rather than about:blank: DOM storage is unavailable on an opaque
				// origin, and some plugins build urls against location.
				view.loadDataWithBaseURL(BASE_URL, "<html><body></body></html>", "text/html", "utf-8", null)
				fresh.await(loaded)
				// Host glue first - it installs globalThis.fetch, and the libs bundle would otherwise
				// capture the real one and bypass OkHttp.
				view.evaluateJavascript(hostJs, null)
				view.evaluateJavascript(libsJs, null)
				if (fresh.gone.isCompleted) fresh.gone.await() // throws
				realm = fresh
				fresh
			}
		}
	}

	/** Evaluates [script] and returns its value, which the JS side must produce synchronously. */
	private suspend fun eval(script: String, realm: Realm? = null): String {
		val target = realm ?: ensureReady()
		return withContext(Dispatchers.Main) {
			val result = CompletableDeferred<String>()
			target.view.evaluateJavascript(script) { result.complete(it ?: "null") }
			target.await(result)
		}.unwrapJsString()
	}

	fun isLoaded(pluginId: String): Boolean = realm?.plugins?.contains(pluginId) == true

	/**
	 * Loads [rawCode] as plugin [pluginId] and returns the metadata the JS side extracted from it.
	 * @throws JsException when the plugin fails to evaluate or exports no default.
	 */
	suspend fun install(pluginId: String, rawCode: String): JSONObject {
		val target = ensureReady()
		return eval("__host.install(${JSONObject.quote(pluginId)},${JSONObject.quote(rawCode)})", target).requireOk()
			.also { target.plugins += pluginId }
	}

	/** Has the plugin created again before its next call. Calls already running finish with the old one. */
	fun unload(pluginId: String) {
		realm?.plugins?.remove(pluginId)
	}

	suspend fun uninstall(pluginId: String) {
		val target = realm ?: return
		if (target.plugins.remove(pluginId)) {
			eval("__host.uninstall(${JSONObject.quote(pluginId)});''", target)
		}
	}

	/** `resolveUrl` is sync in the plugin contract, so it needs no round trip through [pending]. */
	suspend fun resolveUrl(pluginId: String, path: String, isNovel: Boolean): String =
		eval("__host.resolveUrl(${JSONObject.quote(pluginId)},${JSONObject.quote(path)},$isNovel)")

	/**
	 * Invokes `pluginId.fn(...args)` and awaits the Promise it returns.
	 *
	 * `evaluateJavascript` is fire-and-forget, so calls multiplex for free: JS replies through
	 * [Bridge.resolve] with the id handed to it, and concurrent calls never queue behind each other.
	 */
	suspend fun call(
		pluginId: String,
		fn: String,
		args: List<Any?>,
		timeoutMs: Long = DEFAULT_TIMEOUT_MS,
	): Any? {
		val argsJson = args.toJsonArrayString()
		val target = ensureReady()
		val id = seq.incrementAndGet()
		val deferred = CompletableDeferred<String>()
		pending[id] = deferred
		try {
			withContext(Dispatchers.Main) {
				target.view.evaluateJavascript(
					"__host.call($id,${JSONObject.quote(pluginId)},${JSONObject.quote(fn)},${JSONObject.quote(argsJson)})",
					null,
				)
			}
			val reply = withTimeout(timeoutMs) { target.await(deferred) }
			val json = JSONObject(reply)
			json.optString("err").takeIf { it.isNotEmpty() }?.let { err ->
				cloudFlareErrors.remove(pluginId)?.let { cf ->
					throw cf
				}
				val message = if (err.contains(GENERIC_PLUGIN_CAPTCHA_ERROR, ignoreCase = true)) {
					"The extension could not load the website. It may be offline, changed, or require browser verification."
				} else {
					err
				}
				throw JsException("$pluginId.$fn: $message")
			}
			// A call that came back fine means the plugin handled its request — don't retain an error.
			cloudFlareErrors.remove(pluginId)
			return json.opt("ok").takeUnless { it == JSONObject.NULL }
		} finally {
			pending.remove(id)
		}
	}

	/** Replies go to the [realm] that asked: a new one counts its requests from the start again. */
	private inner class Bridge(private val realm: Realm) {

		@JavascriptInterface
		fun resolve(id: String, json: String) {
			pending[id.toLongOrNull() ?: return]?.complete(json)
		}

		@JavascriptInterface
		fun httpRequest(id: String, spec: String) {
			// Arrives on a JavaBridge thread, so the reply has to be posted back to Main.
			scope.launch {
				val reply = try {
					val request = JSONObject(spec)
					request.optJSONObject("webview")?.let { renderPage(request, it) } ?: performRequest(request)
				} catch (e: CloudFlareException) {
					JSONObject()
						.put("err", e.toString())
						.put("isCloudFlare", true)
				} catch (e: Exception) {
					JSONObject().put("err", e.toString())
				}
				withContext(Dispatchers.Main) {
					if (realm.gone.isCompleted) return@withContext
					realm.view.evaluateJavascript(
						"__host.httpResolve(${JSONObject.quote(id)},${JSONObject.quote(reply.toString())})",
						null,
					)
				}
			}
		}

		@JavascriptInterface
		fun storageGet(pluginId: String, ns: String, key: String): String? = when {
			ns != NS_SETTINGS || isSetting(pluginId, key) -> prefs(pluginId, ns).getString(key, null)
			else -> prefs(pluginId, NS_STATE).getString(key, null) ?: prefs(pluginId, ns).getString(key, null)
		}

		@JavascriptInterface
		fun storageSet(pluginId: String, ns: String, key: String, value: String?) {
			val target = if (isSetting(pluginId, key)) ns else NS_STATE
			if (value == null) {
				setOf(ns, target).forEach { prefs(pluginId, it).edit { remove(key) } }
			} else {
				prefs(pluginId, target).edit { putString(key, value) }
			}
		}

		@JavascriptInterface
		fun storageKeys(pluginId: String, ns: String): String =
			(prefs(pluginId, ns).all.keys + prefs(pluginId, NS_STATE).all.keys).toList().toJsonArrayString()

		@JavascriptInterface
		fun storageClear(pluginId: String, ns: String) {
			listOf(ns, NS_STATE).forEach { prefs(pluginId, it).edit { clear() } }
		}
	}

	/**
	 * Backups and sync take the settings file. What a plugin stores on its own may be a login, so that goes to
	 * another one; values stored before they were split are still read from the settings.
	 */
	private fun isSetting(pluginId: String, key: String) =
		LnPluginManager.findByPluginId(pluginId)?.plugin?.settingKeys?.contains(key) == true

	private fun prefs(pluginId: String, ns: String) =
		context.getSharedPreferences("ln_${pluginId}_$ns", Context.MODE_PRIVATE)

	private suspend fun renderPage(spec: JSONObject, options: JSONObject): JSONObject {
		val url = spec.getString("url")
		val pluginId = spec.getString("pluginId")
		val source = LnPluginManager.findByPluginId(pluginId) ?: throw JsException("Unknown plugin: $pluginId")
		proxyProvider.applyWebViewConfig()
		val page = pageRenderer.render(url, source.plugin.site, options, userAgent)
		if (Jsoup.parse(page.getString("html")).title() in CHALLENGE_TITLES) {
			// The plugin gets the page and gives up on it; then this is what the user can act on
			cloudFlareErrors[pluginId] = CloudFlareProtectedException(
				url = url,
				source = source,
				headers = Headers.headersOf(CommonHeaders.USER_AGENT, userAgent),
			)
		}
		return page
	}

	private fun performRequest(spec: JSONObject): JSONObject {
		val method = spec.optString("method", "GET").ifEmpty { "GET" }
		val headers = spec.optJSONObject("headers")
		val formData = spec.optJSONArray("formData")
		val body = when {
			formData != null -> MultipartBody.Builder()
				.setType(MultipartBody.FORM)
				.apply {
					for (i in 0 until formData.length()) {
						val entry = formData.getJSONArray(i)
						addFormDataPart(entry.getString(0), entry.getString(1))
					}
				}
				.build()

			!spec.isNull("body") -> {
				val rawBody = spec.optString("body")
				val bytes = if (spec.optBoolean("bodyIsBase64")) {
					Base64.decode(rawBody, Base64.DEFAULT)
				} else {
					rawBody.encodeToByteArray()
				}
				bytes.toRequestBody(headers?.optString("Content-Type")?.toMediaTypeOrNull())
			}

			method in METHODS_REQUIRING_BODY -> byteArrayOf().toRequestBody()
			else -> null
		}
		val url = spec.getString("url").toHttpUrl()
		val builder = Request.Builder().url(url).method(method, body)
		var hasUserAgent = false
		headers?.let { h ->
			h.keys().forEach { key ->
				hasUserAgent = hasUserAgent || key.equals(CommonHeaders.USER_AGENT, ignoreCase = true)
				builder.header(key, h.optString(key))
			}
		}
		if (!hasUserAgent) {
			// Cloudflare binds cf_clearance to this value. Add it before CloudFlareInterceptor so
			// the exception can hand the exact same UA to the resolver WebView.
			builder.header(CommonHeaders.USER_AGENT, userAgent)
		}
		// Tagging the source is what makes the shared interceptors work for novels: CommonHeaders can
		// resolve the repository, and a CloudFlareException carries the source the captcha flow keys on.
		val pluginId = spec.optString("pluginId").takeIf { it.isNotEmpty() }
		val source = pluginId?.let(LnPluginManager::findByPluginId)
			?: LnPluginManager.findBySiteHost(url.host)
		source?.let {
			builder.tag(MangaSource::class.java, source)
		}
		try {
			return performRequest(builder.build(), spec)
		} catch (e: CloudFlareException) {
			(pluginId ?: source?.pluginId)?.let { cloudFlareErrors[it] = e }
			throw e
		}
	}

	private fun performRequest(request: Request, spec: JSONObject): JSONObject {
		fetchClient.newCall(request).execute().use { response ->
			val responseHeaders = JSONObject()
			response.headers.forEach { (name, value) -> responseHeaders.put(name, value) }
			val result = JSONObject()
				.put("status", response.code)
				.put("statusText", response.message)
				.put("url", response.request.url.toString())
				.put("headers", responseHeaders)
			val bytes = response.body.bytes()
			// Legacy-charset and binary reads ask for base64 so the JS side picks the decoder;
			// everything else is plain utf-8 text.
			if (spec.optBoolean("wantBase64")) {
				result.put("base64", Base64.encodeToString(bytes, Base64.NO_WRAP))
			} else {
				result.put("body", bytes.decodeToString())
			}
			return result
		}
	}

	private companion object {

		const val ASSET_HOST = "lnreader-host.js"
		const val ASSET_LIBS = "lnreader-libs.js"
		const val BASE_URL = "https://lnreader.localhost/"
		const val DEFAULT_TIMEOUT_MS = 60_000L
		const val GENERIC_PLUGIN_CAPTCHA_ERROR = "Captcha error, please open in webview"
		const val NS_SETTINGS = "db" // see LnPluginSettings.storageName
		const val NS_STATE = "state"
		private val CHALLENGE_TITLES = setOf("Just a moment...", "Attention Required! | Cloudflare")
		private val METHODS_REQUIRING_BODY = setOf("POST", "PUT", "PATCH", "PROPPATCH", "REPORT")
	}
}

class JsException(message: String) : Exception(message)

/** `evaluateJavascript` hands back a JSON-encoded value, so a string result arrives quoted. */
internal fun String.unwrapJsString(): String = when (val value = runCatching { JSONTokener(this).nextValue() }.getOrNull()) {
	is String -> value
	null, JSONObject.NULL -> ""
	else -> value.toString()
}

private fun String.requireOk(): JSONObject {
	val json = JSONObject(this)
	json.optString("err").takeIf { it.isNotEmpty() }?.let { throw JsException(it) }
	return json.getJSONObject("ok")
}

private fun List<Any?>.toJsonArrayString(): String = JSONArray().also { array ->
	forEach { array.put(it ?: JSONObject.NULL) }
}.toString()
