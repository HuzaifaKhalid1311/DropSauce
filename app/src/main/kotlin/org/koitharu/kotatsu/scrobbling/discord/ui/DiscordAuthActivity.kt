package org.koitharu.kotatsu.scrobbling.discord.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.processLifecycleScope
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.scrobbling.discord.data.DiscordRepository
import org.koitharu.kotatsu.settings.SettingsActivity
import javax.inject.Inject

/**
 * Receives the Sign in with Discord redirect (kotatsu://discord-auth), finishes signing in and
 * brings back the Discord settings the sign-in was started from.
 */
@AndroidEntryPoint
class DiscordAuthActivity : ComponentActivity() {

	@Inject
	lateinit var repository: DiscordRepository

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		val uri = intent.data
		val code = uri?.getQueryParameter("code")
		if (savedInstanceState == null && !code.isNullOrEmpty()) {
			val context = applicationContext
			processLifecycleScope.launch {
				runCatchingCancellable {
					repository.signIn(code, uri.getQueryParameter("state"))
				}.onFailure {
					Toast.makeText(context, it.getDisplayMessage(context.resources), Toast.LENGTH_LONG).show()
				}
			}
		}
		startActivity(
			Intent(this, SettingsActivity::class.java)
				.setAction(AppRouter.ACTION_MANAGE_DISCORD)
				.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
		)
		finish()
	}
}
