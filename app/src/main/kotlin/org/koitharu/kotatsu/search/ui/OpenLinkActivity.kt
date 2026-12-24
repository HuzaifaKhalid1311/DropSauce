package org.koitharu.kotatsu.search.ui

import android.app.SearchManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.CloudFlareException
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.parser.MangaLinkResolver
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import javax.inject.Inject

/**
 * Opens the manga behind a site link: pasted into the search, shared from a browser, tapped in another app,
 * or passed on by an extension (Mihon's SEARCH intent). Text without a link is searched everywhere.
 */
@AndroidEntryPoint
class OpenLinkActivity : AppCompatActivity() {

	@Inject
	lateinit var linkResolver: MangaLinkResolver

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		val text = (intent.dataString ?: intent.getStringExtra(SearchManager.QUERY) ?: intent.getStringExtra(Intent.EXTRA_TEXT))
			?.trim()
		if (text.isNullOrEmpty()) {
			finish()
			return
		}
		val link = LINK_REGEX.find(text)?.value
		val pkgName = intent.getStringExtra(EXTRA_FILTER)
		if (link == null && pkgName == null) {
			router.openSearch(text)
			finish()
			return
		}
		setContent {
			DropSauceTheme {
				Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
					ContainedLoadingIndicator()
				}
			}
		}
		lifecycleScope.launch {
			val result = runCatchingCancellable {
				withContext(Dispatchers.Default) { linkResolver.resolve(link ?: text, pkgName) }
			}
			// Android ignores screens opened from the background, so a slow one waits until the user is back
			withResumed {
				result.onSuccess { manga ->
					router.openDetails(manga)
					finish()
				}.onFailure { e ->
					showError(e, link)
				}
			}
		}
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		setIntent(intent)
		recreate()
	}

	private fun showError(e: Throwable, link: String?) {
		showConfirmDialog(
			context = this,
			icon = R.drawable.ic_link_off,
			title = getString(R.string.nothing_found),
			message = e.getDisplayMessage(resources),
			confirmLabel = link?.let { getString(R.string.open_in_browser) },
		) {
			// With its extension, so a captcha solved there counts for the next try
			link?.let { router.openBrowser(it, (e as? CloudFlareException)?.source, null) }
		}.setOnDismissListener {
			// Recreated for the next link, which finish() would close instead
			if (!isDestroyed) finish()
		}
	}

	private companion object {
		const val EXTRA_FILTER = "filter"
		val LINK_REGEX = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
	}
}
