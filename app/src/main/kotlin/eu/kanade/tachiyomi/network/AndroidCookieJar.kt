// From Mihon (Apache License 2.0, see assets/licenses/mihon.txt), changed for DropSauce.
package eu.kanade.tachiyomi.network

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

class AndroidCookieJar : CookieJar {

	// Null without a WebView (turned off or missing): extensions then work without cookies instead of crashing the app
	private val manager = runCatching { CookieManager.getInstance() }.getOrNull()

	override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
		val urlString = url.toString()
		cookies.forEach { manager?.setCookie(urlString, it.toString()) }
	}

	override fun loadForRequest(url: HttpUrl): List<Cookie> = get(url)

	fun get(url: HttpUrl): List<Cookie> {
		val cookies = manager?.getCookie(url.toString())
		return if (cookies.isNullOrEmpty()) {
			emptyList()
		} else {
			cookies.split(";").mapNotNull { Cookie.parse(url, it) }
		}
	}

	fun remove(url: HttpUrl, cookieNames: List<String>? = null, maxAge: Int = -1): Int {
		val urlString = url.toString()
		val cookies = manager?.getCookie(urlString) ?: return 0
		return cookies.split(";")
			.map { it.substringBefore("=").trim() }
			.filter { cookieNames == null || it in cookieNames }
			.onEach { manager.setCookie(urlString, "$it=;Max-Age=$maxAge") }
			.count()
	}

	fun removeAll() {
		manager?.removeAllCookies {}
	}
}
