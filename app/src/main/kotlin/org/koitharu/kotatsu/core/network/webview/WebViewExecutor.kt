package org.koitharu.kotatsu.core.network.webview

import android.content.Context
import android.util.AndroidRuntimeException
import android.webkit.WebSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.parsers.network.UserAgents
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WebViewExecutor @Inject constructor(
	@ApplicationContext private val context: Context,
) {

	val defaultUserAgent: String? by lazy {
		try {
			WebSettings.getDefaultUserAgent(context)
		} catch (e: AndroidRuntimeException) {
			e.printStackTraceDebug()
			// Probably WebView is not available
			null
		}
	}

	/**
	 * Browser-like UA matching [org.koitharu.kotatsu.core.util.ext.configureForParser].
	 * Cloudflare binds `cf_clearance` to the exact User-Agent string, so OkHttp requests
	 * (including downloads and LNReader fetches) must send the same normalized UA as the
	 * solver WebView.
	 */
	val browserUserAgent: String by lazy {
		normalizeUserAgent(defaultUserAgent ?: UserAgents.FIREFOX_MOBILE)
	}

	companion object {

		private val ANDROID_VERSION_REGEX = Regex("; Android .*?\\)")
		private val WEBVIEW_VERSION_REGEX = Regex("Version/.* Chrome/")
		private val CHROME_VERSION_REGEX = Regex("Chrome/(\\d+)[\\d.]*")

		/** What Chrome itself sends: a generic device and only the major version, never the WebView's exact one. */
		fun normalizeUserAgent(userAgent: String): String = userAgent
			.replace(ANDROID_VERSION_REGEX, "; Android 10; K)")
			.replace(WEBVIEW_VERSION_REGEX, "Chrome/")
			.replace(CHROME_VERSION_REGEX, "Chrome/$1.0.0.0")
	}
}
