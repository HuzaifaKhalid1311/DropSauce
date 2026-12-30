package org.koitharu.kotatsu.browser

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.WebView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.core.model.MangaSource
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.network.proxy.ProxyProvider
import org.koitharu.kotatsu.core.network.webview.adblock.AdBlock
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.ui.util.PredictiveBackCallback
import org.koitharu.kotatsu.core.ui.util.predictiveBackTarget
import org.koitharu.kotatsu.core.util.ext.configureForParser
import org.koitharu.kotatsu.core.util.ext.consumeAll
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.util.nullIfEmpty
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import javax.inject.Inject

@AndroidEntryPoint
abstract class BaseBrowserActivity : BaseActivity() {

	@Inject
	lateinit var proxyProvider: ProxyProvider

	@Inject
	lateinit var mangaRepositoryFactory: MangaRepository.Factory

	@Inject
	lateinit var adBlock: AdBlock

	protected lateinit var webView: WebView
		private set

	/** False when the phone has no WebView; the activity is closing then. */
	protected val hasWebView: Boolean
		get() = ::webView.isInitialized

	private var barTitle by mutableStateOf<CharSequence>("")
	private var barSubtitle by mutableStateOf<CharSequence?>(null)
	private var barInsets by mutableStateOf(Insets.NONE)
	private var keyboardHeight by mutableIntStateOf(0)
	private var isLoading by mutableStateOf(false)
	private var loadingProgress by mutableStateOf<Int?>(null)

	protected open val isTopBarVisible: Boolean
		get() = true

	private val onBackPressedCallback = object : PredictiveBackCallback(false) {
		override val backPreviewTarget: View?
			get() = predictiveBackTarget()

		override fun onBackConfirmed() {
			webView.goBack()
		}
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		val isContentSet = setContentViewWebViewSafe {
			webView = WebView(this).apply { layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT) }
			composeView
		}
		if (!isContentSet) {
			return
		}
		barTitle = title
		composeView.setContent {
			DropSauceTheme {
				BrowserScreen(webView, keyboardHeight, isLoading, loadingProgress) {
					if (isTopBarVisible) {
						BrowserTopBar(barTitle, barSubtitle, barInsets, ::onCloseClick) { TopBarAction() }
					}
				}
			}
		}
		webView.webChromeClient = ProgressChromeClient(this)
		onBackPressedCallback.isEnabled = webView.canGoBack()
		onBackPressedDispatcher.addCallback(onBackPressedCallback)

		val mangaSource = MangaSource(intent?.getStringExtra(AppRouter.KEY_SOURCE))
		val repository = mangaRepositoryFactory.create(mangaSource)
		val userAgent = intent?.getStringExtra(AppRouter.KEY_USER_AGENT)?.nullIfEmpty()
		webView.configureForParser(userAgent)

		onCreate2(mangaSource, repository)
	}

	protected abstract fun onCreate2(
		source: MangaSource,
		repository: MangaRepository?
	)

	/** The button at the end of the top bar. */
	@Composable
	protected abstract fun TopBarAction()

	private fun onCloseClick() {
		webView.stopLoading()
		finishAfterTransition()
	}

	override fun onApplyWindowInsets(
		v: View,
		insets: WindowInsetsCompat
	): WindowInsetsCompat {
		val type = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
		val barsInsets = insets.getInsets(type)
		barInsets = barsInsets
		// The page makes room for the keyboard. The padding only moves the scrollbars, WebView ignores it for the page.
		keyboardHeight = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
		webView.updatePadding(
			left = barsInsets.left,
			right = barsInsets.right,
			bottom = barsInsets.bottom - keyboardHeight,
		)
		return insets.consumeAll(type)
	}

	override fun onPause() {
		webView.onPause()
		super.onPause()
	}

	override fun onResume() {
		super.onResume()
		webView.onResume()
	}

	override fun onDestroy() {
		if (hasWebView) {
			webView.stopLoading()
			(webView.parent as? ViewGroup)?.removeView(webView)
			webView.destroy()
		}
		super.onDestroy()
	}

	open fun onLoadingStateChanged(isLoading: Boolean) {
		this.isLoading = isLoading
	}

	fun onProgressChanged(progress: Int) {
		if (isLoading) {
			loadingProgress = progress.takeIf { it in 1..99 }
		}
	}

	open fun onTitleChanged(title: CharSequence, subtitle: CharSequence?) {
		this.title = title
		barTitle = title
		barSubtitle = subtitle
	}

	fun onHistoryChanged() {
		onBackPressedCallback.isEnabled = webView.canGoBack()
	}
}
