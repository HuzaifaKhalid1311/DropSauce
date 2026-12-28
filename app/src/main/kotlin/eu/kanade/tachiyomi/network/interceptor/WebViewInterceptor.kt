// From Mihon (Apache License 2.0, see assets/licenses/mihon.txt), changed for DropSauce.
package eu.kanade.tachiyomi.network.interceptor

import android.content.Context
import android.os.Build
import android.webkit.WebSettings
import android.webkit.WebView
import eu.kanade.tachiyomi.util.system.DeviceUtil
import eu.kanade.tachiyomi.util.system.WebViewUtil
import eu.kanade.tachiyomi.util.system.setDefaultSettings
import eu.kanade.tachiyomi.util.system.setUserAgent
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

abstract class WebViewInterceptor(
	private val context: Context,
	private val defaultUserAgentProvider: () -> String,
) : Interceptor {

	private val initWebView by lazy {
		if (DeviceUtil.isMiui || (Build.VERSION.SDK_INT == Build.VERSION_CODES.S && DeviceUtil.isSamsung)) {
			return@lazy
		}
		runCatching { WebSettings.getDefaultUserAgent(context) }
	}

	abstract fun shouldIntercept(response: Response): Boolean

	abstract fun intercept(chain: Interceptor.Chain, request: Request, response: Response): Response

	override fun intercept(chain: Interceptor.Chain): Response {
		val request = chain.request()
		val response = chain.proceed(request)
		if (!shouldIntercept(response) || !prepareWebView()) {
			return response
		}
		return intercept(chain, request, response)
	}

	/** Returns whether a WebView can be used, initializing it if so. */
	protected fun prepareWebView(): Boolean {
		if (!WebViewUtil.supportsWebView(context)) return false
		initWebView
		return true
	}

	fun CountDownLatch.awaitFor30Seconds() {
		await(30, TimeUnit.SECONDS)
	}

	fun createWebView(request: Request): WebView {
		return WebView(context).apply {
			setDefaultSettings()
			setUserAgent(request.header("User-Agent") ?: defaultUserAgentProvider())
		}
	}
}
