package org.koitharu.kotatsu.lnreader.js

import android.content.Context
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koitharu.kotatsu.core.network.proxy.ProxyProvider
import org.koitharu.kotatsu.core.network.webview.WebViewExecutor
import org.koitharu.kotatsu.core.prefs.AppSettings

@RunWith(AndroidJUnit4::class)
class JsHostTest {

	private val context = ApplicationProvider.getApplicationContext<Context>()
	private val host = JsHost(context, { OkHttpClient() }, WebViewExecutor(context), ProxyProvider(AppSettings(context)))

	@Test
	fun rendererCrashFailsTheRunningCallAndTheNextOneWorks() = runBlocking {
		host.install(PLUGIN_ID, PLUGIN)
		assertEquals("pong", host.call(PLUGIN_ID, "ping", emptyList()))

		val running = async(Dispatchers.IO) { runCatching { host.call(PLUGIN_ID, "hang", emptyList()) } }
		delay(500)
		withContext(Dispatchers.Main) { currentWebView().loadUrl("chrome://crash") }

		assertTrue(running.await().exceptionOrNull() is JsException)
		assertFalse(host.isLoaded(PLUGIN_ID))

		host.install(PLUGIN_ID, PLUGIN)
		assertTrue(host.isLoaded(PLUGIN_ID))
		assertEquals("pong", host.call(PLUGIN_ID, "ping", emptyList()))
	}

	private fun currentWebView(): WebView {
		val realm = JsHost::class.java.getDeclaredField("realm").apply { isAccessible = true }.get(host)!!
		return realm.javaClass.getDeclaredField("view").apply { isAccessible = true }.get(realm) as WebView
	}

	private companion object {
		const val PLUGIN_ID = "test"
		const val PLUGIN = "exports.default = { id: 'test', name: 'Test', site: 'https://example.com', version: '1', " +
			"ping: async () => 'pong', hang: () => new Promise(() => {}) };"
	}
}
