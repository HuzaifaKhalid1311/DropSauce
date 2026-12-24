package org.koitharu.kotatsu.lnreader

import eu.kanade.tachiyomi.source.NovelSource
import eu.kanade.tachiyomi.util.system.chromeBrandVersions
import eu.kanade.tachiyomi.source.RateLimited
import eu.kanade.tachiyomi.source.SourceTracker
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.core.network.webview.WebViewExecutor
import java.io.File

@Suppress("DEPRECATION")
class NovelExtensionCompatibilityTest {

	@Test
	fun `tsundoku novel source api 1_6 linkage surface exists`() {
		assertNotNull(NovelSource::class.java)
		assertNotNull(RateLimited::class.java)
		assertNotNull(SourceTracker::class.java)
		assertNotNull(SChapter::class.java.getMethod("getLocked"))
		assertNotNull(SChapter::class.java.getMethod("getRead"))
		assertNotNull(SChapter::class.java.getMethod("getLast_page_read"))
		assertNotNull(SManga::class.java.getMethod("getAltTitles"))
	}

	@Test
	fun `lnreader fetch keeps cloudflare error and plugin ownership`() {
		val host = File("src/main/assets/lnreader-host.js").readText()

		assertTrue(host.contains("pluginId: pluginId || null"))
		assertTrue(host.contains("error.isCloudFlare = !!r.isCloudFlare"))
		assertTrue(host.contains("if (e && e.isCloudFlare) throw e"))
	}

	@Test
	fun `lnreader fetch preserves browser request body semantics`() {
		val host = File("src/main/assets/lnreader-host.js").readText()
		val jsHost = File("src/main/kotlin/org/koitharu/kotatsu/lnreader/js/JsHost.kt").readText()

		assertTrue(host.contains("body instanceof FormData"))
		assertTrue(host.contains("formData.push([key, value])"))
		assertTrue(host.contains("body instanceof URLSearchParams"))
		assertTrue(host.contains("application/x-www-form-urlencoded;charset=UTF-8"))
		assertTrue(host.contains("headers.Referer = referrer"))
		assertTrue(jsHost.contains("MultipartBody.Builder()"))
		assertTrue(jsHost.contains("method in METHODS_REQUIRING_BODY"))
	}

	@Test
	fun `lnreader cloudflare resolver verifies an already usable webview session`() {
		val activity = File(
			"src/main/kotlin/org/koitharu/kotatsu/browser/cloudflare/CloudFlareActivity.kt",
		).readText()

		// Applies to every source now (lnreader included), not only LN_ ones.
		assertTrue(activity.contains("CloudFlareHelper.getClearanceCookie(cookieJar, it)"))
		assertTrue(activity.contains("onCheckPassed(silentFor = clearance)"))
	}

	@Test
	fun `lnreader fetch and cloudflare webview share one user agent`() {
		val jsHost = File("src/main/kotlin/org/koitharu/kotatsu/lnreader/js/JsHost.kt").readText()
		val images = File("src/main/kotlin/org/koitharu/kotatsu/core/image/MangaSourceHeaderInterceptor.kt").readText()
		val webView = File("src/main/kotlin/org/koitharu/kotatsu/core/util/ext/Android.kt").readText()

		assertTrue(jsHost.contains("webViewExecutor.browserUserAgent"))
		assertTrue(jsHost.contains("builder.header(CommonHeaders.USER_AGENT, userAgent)"))
		assertTrue(images.contains("set(CommonHeaders.USER_AGENT, lnUserAgent)"))
		assertTrue(images.contains("webViewExecutor.get().browserUserAgent"))
		assertTrue(webView.contains("userAgentOverride ?: WebViewExecutor.normalizeUserAgent"))
	}

	@Test
	fun `webview user agent matches mobile chrome without device or webview markers`() {
		val raw = "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/ABC; wv) AppleWebKit/537.36 " +
			"(KHTML, like Gecko) Version/4.0 Chrome/125.0.0.0 Mobile Safari/537.36"
		val expected = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 " +
			"(KHTML, like Gecko) Chrome/125.0.0.0 Mobile Safari/537.36"
		assertEquals(expected, WebViewExecutor.normalizeUserAgent(raw))
		assertEquals(expected, WebViewExecutor.normalizeUserAgent(expected))
		assertEquals(expected, WebViewExecutor.normalizeUserAgent(raw.replace("125.0.0.0", "125.0.6422.165")))
	}

	// As Chrome 158 sends them (Mihon's test)
	@Test
	fun `client hint brands follow the claimed chrome version`() {
		assertEquals(
			listOf(
				Triple("Chromium", "158", "158.0.8127.42"),
				Triple("Not.A/Brand", "24", "24.0.0.0"),
				Triple("Google Chrome", "158", "158.0.8127.42"),
			),
			chromeBrandVersions(158, "158.0.8127.42"),
		)
	}

	@Test
	fun `lnreader resolver opens protected document and avoids misleading plugin captcha text`() {
		val router = File("src/main/kotlin/org/koitharu/kotatsu/core/nav/AppRouter.kt").readText()
		val jsHost = File("src/main/kotlin/org/koitharu/kotatsu/lnreader/js/JsHost.kt").readText()

		assertTrue(router.contains("preservePage = exception.source.name.startsWith(\"LN_\")"))
		assertTrue(router.contains("if (preservePage && !isAsset)"))
		assertTrue(jsHost.contains("err.contains(GENERIC_PLUGIN_CAPTCHA_ERROR, ignoreCase = true)"))
		assertTrue(jsHost.contains("It may be offline, changed, or require browser verification."))
	}
}
