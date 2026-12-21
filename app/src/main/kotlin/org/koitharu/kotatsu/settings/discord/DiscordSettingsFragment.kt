package org.koitharu.kotatsu.settings.discord

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.processLifecycleScope
import org.koitharu.kotatsu.scrobbling.discord.data.DiscordRepository
import org.koitharu.kotatsu.settings.compose.ActionSettingsItem
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import org.koitharu.kotatsu.settings.compose.SettingsGroup
import org.koitharu.kotatsu.settings.compose.SettingsScaffold
import org.koitharu.kotatsu.settings.compose.SwitchSettingsItem
import org.koitharu.kotatsu.settings.compose.rememberBooleanPref
import org.koitharu.kotatsu.settings.compose.rememberStringPref
import javax.inject.Inject

@AndroidEntryPoint
class DiscordSettingsFragment : BaseComposeSettingsFragment(R.string.discord) {

	@Inject
	lateinit var repository: DiscordRepository

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = ComposeView(requireContext()).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		setContent {
			DropSauceTheme {
				val isSigningIn by repository.isSigningIn.collectAsState()
				DiscordScreen(
					isSigningIn = isSigningIn,
					onSignIn = { startDiscordSignIn(requireContext(), repository) },
					onSignOut = ::confirmSignOut,
				)
			}
		}
	}

	private fun confirmSignOut(user: String) {
		showConfirmDialog(
			context = requireContext(),
			icon = R.drawable.ic_discord,
			title = getString(R.string.discord),
			message = getString(R.string.logged_in_as, user),
			confirmLabel = getString(R.string.logout),
		) {
			processLifecycleScope.launch { repository.signOut() }
		}
	}
}

/** Opens Discord's sign-in page; [org.koitharu.kotatsu.scrobbling.discord.ui.DiscordAuthActivity] gets the answer. */
@SuppressLint("UnsafeImplicitIntentLaunch")
fun startDiscordSignIn(context: Context, repository: DiscordRepository) = runCatching {
	context.startActivity(Intent(Intent.ACTION_VIEW, repository.createAuthUrl().toUri()))
}.onFailure {
	Toast.makeText(context, it.getDisplayMessage(context.resources), Toast.LENGTH_LONG).show()
}

@Composable
private fun DiscordScreen(
	isSigningIn: Boolean,
	onSignIn: () -> Unit,
	onSignOut: (String) -> Unit,
) {
	var rpcEnabled by rememberBooleanPref(AppSettings.KEY_DISCORD_RPC, false)
	var skipNsfw by rememberBooleanPref(AppSettings.KEY_DISCORD_RPC_SKIP_NSFW, false)
	val user by rememberStringPref(AppSettings.KEY_DISCORD_USER, "")

	SettingsScaffold {
		item {
			SettingsGroup {
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.discord_rpc),
						subtitle = stringResource(R.string.discord_rpc_summary),
						checked = rpcEnabled,
						onCheckedChange = { rpcEnabled = it },
						icon = R.drawable.ic_discord,
						main = true,
					)
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			SettingsGroup {
				item { pos ->
					if (user.isEmpty()) {
						ActionSettingsItem(
							title = stringResource(R.string.discord_sign_in),
							subtitle = if (isSigningIn) stringResource(R.string.loading_) else null,
							icon = R.drawable.ic_login,
							shape = pos.shape,
							enabled = rpcEnabled && !isSigningIn,
							onClick = onSignIn,
						)
					} else {
						ActionSettingsItem(
							title = stringResource(R.string.logged_in_as, user),
							subtitle = stringResource(R.string.logout),
							icon = R.drawable.ic_person,
							shape = pos.shape,
							onClick = { onSignOut(user) },
						)
					}
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.disable_nsfw),
						subtitle = stringResource(R.string.rpc_skip_nsfw_summary),
						checked = skipNsfw,
						onCheckedChange = { skipNsfw = it },
						icon = R.drawable.ic_nsfw,
						shape = pos.shape,
						enabled = rpcEnabled,
					)
				}
			}
		}
		item { Spacer(Modifier.height(24.dp).fillMaxWidth()) }
	}
}
