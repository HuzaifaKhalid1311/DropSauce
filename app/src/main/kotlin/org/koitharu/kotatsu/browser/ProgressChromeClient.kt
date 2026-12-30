package org.koitharu.kotatsu.browser

import android.webkit.WebChromeClient
import android.webkit.WebView

class ProgressChromeClient(
	private val callback: BaseBrowserActivity,
) : WebChromeClient() {

	override fun onProgressChanged(view: WebView?, newProgress: Int) {
		super.onProgressChanged(view, newProgress)
		callback.onProgressChanged(newProgress)
	}
}
