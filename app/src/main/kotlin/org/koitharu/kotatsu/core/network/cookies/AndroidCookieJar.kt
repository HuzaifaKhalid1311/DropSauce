package org.koitharu.kotatsu.core.network.cookies

import android.content.Context
import android.webkit.CookieManager
import androidx.annotation.WorkerThread
import androidx.core.util.Predicate
import okhttp3.Cookie
import okhttp3.HttpUrl
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

class AndroidCookieJar(
	context: Context,
) : MutableCookieJar {

	private val appContext = context.applicationContext

	// Defer Chromium WebView initialization until the first network/cookie call so local/cached
	// startup never loads the WebView APK or cookie SQLite database.
	private val delegate: MutableCookieJar by lazy {
		runCatching {
			SystemCookieJar(CookieManager.getInstance())
		}.getOrElse { e ->
			e.printStackTraceDebug()
			// WebView is not available
			PreferencesCookieJar(appContext)
		}
	}

	@WorkerThread
	override fun loadForRequest(url: HttpUrl): List<Cookie> = delegate.loadForRequest(url)

	@WorkerThread
	override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = delegate.saveFromResponse(url, cookies)

	@WorkerThread
	override fun removeCookies(url: HttpUrl, predicate: Predicate<Cookie>?) = delegate.removeCookies(url, predicate)

	override suspend fun clear(): Boolean = delegate.clear()

	private class SystemCookieJar(
		private val cookieManager: CookieManager,
	) : MutableCookieJar {

		@WorkerThread
		override fun loadForRequest(url: HttpUrl): List<Cookie> {
			val rawCookie = cookieManager.getCookie(url.toString()) ?: return emptyList()
			return rawCookie.split(';').mapNotNull {
				Cookie.parse(url, it)
			}
		}

		@WorkerThread
		override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
			if (cookies.isEmpty()) {
				return
			}
			val urlString = url.toString()
			for (cookie in cookies) {
				cookieManager.setCookie(urlString, cookie.toString())
			}
		}

		@WorkerThread
		override fun removeCookies(url: HttpUrl, predicate: Predicate<Cookie>?) {
			val cookies = loadForRequest(url)
			if (cookies.isEmpty()) {
				return
			}
			val urlString = url.toString()
			for (c in cookies) {
				if (predicate != null && !predicate.test(c)) {
					continue
				}
				val nc = c.newBuilder()
					.expiresAt(System.currentTimeMillis() - 100000)
					.build()
				cookieManager.setCookie(urlString, nc.toString())
			}
		}

		override suspend fun clear() = suspendCoroutine<Boolean> { continuation ->
			cookieManager.removeAllCookies(continuation::resume)
		}
	}
}
