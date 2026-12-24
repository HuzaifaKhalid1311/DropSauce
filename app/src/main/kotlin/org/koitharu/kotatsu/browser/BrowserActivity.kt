package org.koitharu.kotatsu.browser

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.util.system.setUserAgent
import eu.kanade.tachiyomi.util.system.toWebViewHeaders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.InteractiveActionRequiredException
import org.koitharu.kotatsu.core.model.isNovelSource
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.network.CommonHeaders
import org.koitharu.kotatsu.core.parser.CachingMangaRepository
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.processLifecycleScope
import org.koitharu.kotatsu.lnreader.js.unwrapJsString
import org.koitharu.kotatsu.lnreader.model.LnMangaSource
import org.koitharu.kotatsu.mihon.MihonMangaRepository
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.util.nullIfEmpty
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable

import android.webkit.CookieManager

@AndroidEntryPoint
class BrowserActivity : BaseBrowserActivity() {

	private var successCookieUrl: String? = null
	private var successCookieName: String? = null
	private var novelRepository: CachingMangaRepository? = null

	override fun onCreate2(savedInstanceState: Bundle?, source: MangaSource, repository: MangaRepository?) {
		novelRepository = (repository as? CachingMangaRepository)?.takeIf { source.isNovelSource }
		successCookieUrl = intent?.getStringExtra(AppRouter.KEY_SUCCESS_COOKIE_URL)
		successCookieName = intent?.getStringExtra(AppRouter.KEY_SUCCESS_COOKIE_NAME)

		setDisplayHomeAsUp(isEnabled = true, showUpAsClose = true)
		viewBinding.webView.webViewClient = BrowserClient(this, adBlock)
		lifecycleScope.launch {
			try {
				proxyProvider.applyWebViewConfig()
			} catch (e: Exception) {
				e.printStackTraceDebug()
				Snackbar.make(viewBinding.webView, e.getDisplayMessage(resources), Snackbar.LENGTH_LONG).show()
			}
			// Like Mihon: the site has to see the same browser as the extension, or the cookies earned here
			// don't work for it. Built off the main thread, it's the extension's code.
			val headers = withContext(Dispatchers.IO) {
				runCatchingCancellable {
					((repository as? MihonMangaRepository)?.mihonSource as? HttpSource)?.headers
				}.getOrNull()
			}
			if (!intent.hasExtra(AppRouter.KEY_USER_AGENT)) {
				headers?.get(CommonHeaders.USER_AGENT)?.nullIfEmpty()?.let(viewBinding.webView::setUserAgent)
			}
			if (savedInstanceState == null) {
				val url = intent?.dataString
				if (url.isNullOrEmpty()) {
					finishAfterTransition()
				} else {
					onTitleChanged(
						intent?.getStringExtra(AppRouter.KEY_TITLE) ?: getString(R.string.loading_),
						url,
					)
					viewBinding.webView.loadUrl(url, headers?.toWebViewHeaders().orEmpty())
				}
			}
		}
	}

	override fun onCreateOptionsMenu(menu: Menu): Boolean {
		super.onCreateOptionsMenu(menu)
		menuInflater.inflate(R.menu.opt_browser, menu)
		return true
	}

	override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
		android.R.id.home -> {
			viewBinding.webView.stopLoading()
			finishAfterTransition()
			true
		}

		R.id.action_browser -> {
			if (!router.openExternalBrowser(viewBinding.webView.url.orEmpty(), item.title)) {
				Snackbar.make(viewBinding.webView, R.string.operation_not_supported, Snackbar.LENGTH_SHORT).show()
			}
			true
		}

		else -> super.onOptionsItemSelected(item)
	}

	override fun finish() {
		if (successCookieUrl != null && successCookieName != null) {
			// Flush before reading so cookies the WebView just set are visible.
			CookieManager.getInstance().flush()
			val currentValue = getCookieValue(successCookieUrl!!, successCookieName!!)
			// Don't require the value to *change* — the user may have renewed a cookie that
			// already existed but was invalid, producing the same token.  Just check it exists.
			setResult(if (!currentValue.isNullOrBlank()) RESULT_OK else RESULT_CANCELED)
		} else {
			setResult(RESULT_OK)
		}
		super.finish()
	}

	override fun onPause() {
		val isLeaving = isFinishing
		saveWebStorage { if (isLeaving) reloadNovelSource() }
		super.onPause()
	}

	/** The user may have logged in or unlocked chapters, so what was loaded before doesn't count any more. */
	private fun reloadNovelSource() {
		val repository = novelRepository ?: return
		processLifecycleScope.launch(Dispatchers.IO) {
			runCatchingCancellable { repository.invalidateCache() }.onFailure { it.printStackTraceDebug() }
		}
	}

	/** Like LNReader: some novel plugins sign in with what the site keeps in its web storage. */
	private fun saveWebStorage(onDone: () -> Unit) {
		val source = novelRepository?.source as? LnMangaSource
		if (!hasViewBinding() || source?.plugin?.usesWebStorage != true ||
			viewBinding.webView.url?.siteHost() != source.plugin.site.siteHost()
		) {
			onDone()
			return
		}
		viewBinding.webView.evaluateJavascript("JSON.stringify([localStorage,sessionStorage])") { result ->
			runCatching {
				val stores = JSONArray(result.unwrapJsString())
				applicationContext.getSharedPreferences("ln_${source.pluginId}_web", MODE_PRIVATE).edit {
					putString("local", stores.getJSONObject(0).toString())
					putString("session", stores.getJSONObject(1).toString())
				}
			}.onFailure { it.printStackTraceDebug() }
			onDone()
		}
	}

	private fun String.siteHost() = toHttpUrlOrNull()?.host?.removePrefix("www.")

	private fun getCookieValue(url: String, cookieName: String): String? {
		val cookies = CookieManager.getInstance().getCookie(url) ?: return null
		return cookies.split(";")
			.map { it.trim() }
			.firstOrNull { it.startsWith("$cookieName=") }
			?.substringAfter("=")
	}

	class Contract : ActivityResultContract<InteractiveActionRequiredException, Boolean>() {
		override fun createIntent(
			context: Context,
			input: InteractiveActionRequiredException
		): Intent = AppRouter.browserIntent(
			context = context,
			url = input.url,
			source = input.source,
			title = null,
		).apply {
			putExtra(AppRouter.KEY_SUCCESS_COOKIE_URL, input.successCookieUrl)
			putExtra(AppRouter.KEY_SUCCESS_COOKIE_NAME, input.successCookieName)
			if (input.userAgent != null) {
				putExtra(AppRouter.KEY_USER_AGENT, input.userAgent)
			}
		}

		override fun parseResult(resultCode: Int, intent: Intent?): Boolean {
			return resultCode == android.app.Activity.RESULT_OK
		}
	}

	companion object {

		const val TAG = "BrowserActivity"
	}
}
