// From Mihon (Apache License 2.0, see assets/licenses/mihon.txt), changed for DropSauce.
package eu.kanade.tachiyomi.network.interceptor

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.content.ContextCompat
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import eu.kanade.tachiyomi.network.AndroidCookieJar
import eu.kanade.tachiyomi.util.system.toWebViewHeaders
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/** Port of Mihon's CloudflareInterceptor. */
class CloudflareInterceptor(
	context: Context,
	private val cookieManager: AndroidCookieJar,
	defaultUserAgentProvider: () -> String,
) : WebViewInterceptor(context, defaultUserAgentProvider) {

	private val executor = ContextCompat.getMainExecutor(context)

	/**
	 * Requests to a host share its lock while a challenge is solved under it alone, so concurrent requests
	 * wait for one WebView instead of each opening their own.
	 */
	private class HostState {
		val lock = ReentrantReadWriteLock()

		@Volatile
		var failedAt = -1L
	}

	private val hosts = ConcurrentHashMap<String, HostState>()

	private val listenerScript = """
		addEventListener("message", ({data}) => {
			if (data?.source === "cloudflare-challenge") {
				mihon?.postMessage(data.event);
			}
		})
	""".trimIndent()

	// https://developers.cloudflare.com/cloudflare-challenges/challenge-types/challenge-pages/detect-response/
	override fun shouldIntercept(response: Response): Boolean =
		response.header("cf-mitigated") == "challenge" && response.header("Server") in SERVER_CHECK

	override fun intercept(chain: Interceptor.Chain): Response {
		val request = chain.request()
		val host = hosts.computeIfAbsent(request.url.host) { HostState() }
		val startedAt = SystemClock.elapsedRealtime()

		val (response, clearance) = host.lock.read {
			val response = chain.proceed(request)
			if (!shouldIntercept(response)) return response
			response to clearance(request.url)
		}

		// write releases the read hold of a request made from within another to the same host, like an
		// extension refreshing a token, which would otherwise wait on itself
		host.lock.write {
			when {
				// Another request may have solved the challenge while this one waited
				isCleared(request.url, clearance) -> response.close()
				// ...or failed to. Unlike Mihon, don't try again for each of the waiting requests: a page
				// of covers would queue up one WebView after another
				host.failedAt >= startedAt -> {
					response.close()
					throw bypassFailure(null)
				}
				!prepareWebView() -> return response
				else -> try {
					solve(request, response, clearance)
				} catch (e: IOException) {
					host.failedAt = SystemClock.elapsedRealtime()
					throw e
				}
			}
		}

		return chain.proceed(request)
	}

	override fun intercept(chain: Interceptor.Chain, request: Request, response: Response): Response {
		solve(request, response, clearance(request.url))
		return chain.proceed(request)
	}

	private fun clearance(url: HttpUrl): String? =
		cookieManager.get(url).firstOrNull { it.name == "cf_clearance" }?.value

	private fun isCleared(url: HttpUrl, previousClearance: String?): Boolean {
		val clearance = clearance(url)
		return !clearance.isNullOrBlank() && clearance != previousClearance
	}

	// OkHttp's enqueue only handles IOExceptions, anything else would crash the app
	private fun solve(request: Request, response: Response, clearance: String?) {
		try {
			response.close()
			cookieManager.remove(request.url, COOKIE_NAMES, 0)
			resolveWithWebView(request, clearance)
		} catch (e: CloudflareBypassException) {
			throw bypassFailure(e)
		} catch (e: Exception) {
			throw IOException(e)
		}
	}

	/** The message is matched by MihonMangaRepository to offer the captcha screen. */
	private fun bypassFailure(cause: Throwable?) = IOException("Cloudflare bypass failed", cause)

	@SuppressLint("SetJavaScriptEnabled")
	private fun resolveWithWebView(originalRequest: Request, originalClearance: String?) {
		// OkHttp doesn't support asynchronous interceptors, so this thread waits for the WebView
		val latch = CountDownLatch(1)

		var webView: WebView? = null
		var listenerScriptHandler: ScriptHandler? = null
		val useIsolatedWorld = WebViewFeature.isFeatureSupported(WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD)

		var challengeFound = false
		var cloudflareBypassed = false
		var challengeFailed = false
		var isRenderProcessGone = false

		// A WebView can only load a page with GET, and loading the url of another method usually reaches an
		// endpoint that answers GET without a challenge to solve. The clearance covers the whole site, so
		// it's earned on the site's root page instead.
		val challengeUrl = if (originalRequest.method == "GET") {
			originalRequest.url.toString()
		} else {
			originalRequest.url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString()
		}
		val headers = originalRequest.headers.toWebViewHeaders()

		executor.execute {
			val view = createWebView(originalRequest)
			webView = view

			fun onChallengeEvent(event: String) {
				when (event) {
					// The challenge needs a tap, so it can't be solved here
					"interactiveBegin" -> latch.countDown()
					"fail" -> {
						challengeFailed = true
						latch.countDown()
					}
				}
			}

			if (useIsolatedWorld) {
				// An isolated world keeps the bridge out of the page's reach
				val world = WebViewCompat.getExecutionWorld(view, BRIDGE_NAME)
				val origins = setOf(originalRequest.url.origin())
				WebViewCompat.addWebMessageListener(view, BRIDGE_NAME, origins, world) { _, message, _, isMainFrame, _ ->
					if (isMainFrame) message.data?.let(::onChallengeEvent)
				}
				listenerScriptHandler = WebViewCompat.addJavaScriptOnEvent(
					view,
					listenerScript,
					WebViewCompat.INJECTION_EVENT_DOCUMENT_START,
					origins,
					world,
				)
			} else {
				view.addJavascriptInterface(
					object {
						@Suppress("unused")
						@JavascriptInterface
						fun postMessage(event: String) = executor.execute { onChallengeEvent(event) }
					},
					BRIDGE_NAME,
				)
			}

			view.webViewClient = object : WebViewClient() {
				override fun onPageFinished(view: WebView, url: String) {
					if (!challengeFailed && isCleared(originalRequest.url, originalClearance)) {
						cloudflareBypassed = true
						latch.countDown()
					}
					if (url == challengeUrl) {
						if (!challengeFound) {
							// The first request didn't return the challenge
							latch.countDown()
						} else if (!useIsolatedWorld) {
							view.evaluateJavascript(listenerScript, null)
						}
					}
				}

				override fun onReceivedHttpError(
					view: WebView?,
					request: WebResourceRequest?,
					errorResponse: WebResourceResponse?,
				) {
					if (request?.isForMainFrame == true) {
						if (errorResponse?.responseHeaders?.get("cf-mitigated") == "challenge") {
							challengeFound = true
						} else {
							latch.countDown()
						}
					}
				}

				override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
					// Not handling it kills the app, failing the bypass is enough
					isRenderProcessGone = true
					latch.countDown()
					return true
				}
			}

			view.loadUrl(challengeUrl, headers)
		}

		latch.awaitFor30Seconds()

		executor.execute {
			webView?.run {
				// Only destroy can be called on a WebView whose renderer is gone
				if (!isRenderProcessGone) {
					if (useIsolatedWorld) {
						WebViewCompat.removeWebMessageListener(
							this,
							WebViewCompat.getExecutionWorld(this, BRIDGE_NAME),
							BRIDGE_NAME,
						)
					}
					listenerScriptHandler?.remove()
					stopLoading()
				}
				destroy()
			}
		}

		if (!cloudflareBypassed) {
			// A clearance from a failed challenge would only be rejected again
			cookieManager.remove(originalRequest.url, COOKIE_NAMES, 0)
			throw CloudflareBypassException()
		}
	}
}

// An origin rule without a port only matches the scheme's default one
private fun HttpUrl.origin(): String =
	if (port == HttpUrl.defaultPort(scheme)) "$scheme://$host" else "$scheme://$host:$port"

private const val BRIDGE_NAME = "mihon"
private val SERVER_CHECK = arrayOf("cloudflare-nginx", "cloudflare")
private val COOKIE_NAMES = listOf("cf_clearance")

private class CloudflareBypassException : Exception()
