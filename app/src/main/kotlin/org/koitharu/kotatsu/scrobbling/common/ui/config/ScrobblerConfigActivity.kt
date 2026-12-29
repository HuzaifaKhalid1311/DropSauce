package org.koitharu.kotatsu.scrobbling.common.ui.config

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import androidx.activity.viewModels
import androidx.appcompat.widget.Toolbar
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.compose.CollapsingComposeActivity
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.resolveDp
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import javax.inject.Inject

@AndroidEntryPoint
class ScrobblerConfigActivity : CollapsingComposeActivity() {

	@Inject
	lateinit var imageLoader: ImageLoader

	private val viewModel: ScrobblerConfigViewModel by viewModels()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		// The Comick filter can only match the whole scheme, so stray links of that scheme land here too
		if (intent.action == Intent.ACTION_VIEW && intent.data?.let(::serviceOf) == null) {
			finish()
			return
		}
		setTitle(viewModel.titleResId)
		addAvatar()
		setPageContent { bottomInset ->
			val items by viewModel.content.collectAsStateWithLifecycle()
			val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
			ScrobblerConfigScreen(
				items = items,
				isLoading = isLoading,
				bottomInset = bottomInset,
				imageLoader = imageLoader,
				onItemClick = { router.openDetails(it.mangaId) },
			)
		}

		viewModel.onError.observeEvent(this, SnackbarErrorObserver(viewBinding.composeView, null))
		viewModel.onLoggedOut.observeEvent(this) {
			finishAfterTransition()
		}

		processIntent(intent)
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		setIntent(intent)
		processIntent(intent)
	}

	private fun processIntent(intent: Intent) {
		if (intent.action == Intent.ACTION_VIEW) {
			val uri = intent.data ?: return
			val code = uri.getQueryParameter("code")
			if (!code.isNullOrEmpty()) {
				viewModel.onAuthCodeReceived(code)
			}
		}
	}

	private fun addAvatar() {
		val avatar = ComposeView(this).apply {
			setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
			setContent {
				DropSauceTheme {
					val user by viewModel.user.collectAsStateWithLifecycle()
					ScrobblerAvatar(user, imageLoader, onClick = ::showUserDialog)
				}
			}
		}
		val size = resources.resolveDp(48)
		viewBinding.toolbar.addView(avatar, Toolbar.LayoutParams(size, size, Gravity.CENTER_VERTICAL or Gravity.END))
	}

	private fun showUserDialog() {
		showConfirmDialog(
			context = this,
			icon = R.drawable.ic_account_circle,
			title = title.toString(),
			message = getString(R.string.logged_in_as, viewModel.user.value?.nickname),
			confirmLabel = getString(R.string.logout),
			onConfirm = viewModel::logout,
		)
	}

	companion object {
		const val HOST_SHIKIMORI_AUTH = "shikimori-auth"
		const val HOST_ANILIST_AUTH = "anilist-auth"
		const val HOST_MAL_AUTH = "mal-auth"
		const val HOST_KITSU_AUTH = "kitsu-auth"
		const val HOST_MANGABAKA_AUTH = "mangabaka-auth"
		const val HOST_COMICK_AUTH = "comick-auth"

		/** The service an auth redirect belongs to; Comick's redirect has no host, its name is the path. */
		fun serviceOf(uri: Uri): ScrobblerService? = when (uri.host ?: uri.path?.removePrefix("/")) {
			HOST_SHIKIMORI_AUTH -> ScrobblerService.SHIKIMORI
			HOST_ANILIST_AUTH -> ScrobblerService.ANILIST
			HOST_MAL_AUTH -> ScrobblerService.MAL
			HOST_KITSU_AUTH -> ScrobblerService.KITSU
			HOST_MANGABAKA_AUTH -> ScrobblerService.MANGABAKA
			HOST_COMICK_AUTH -> ScrobblerService.COMICK
			else -> null
		}
	}
}
