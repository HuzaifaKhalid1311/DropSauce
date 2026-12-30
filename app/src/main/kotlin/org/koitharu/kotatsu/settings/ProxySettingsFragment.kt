package org.koitharu.kotatsu.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.network.BaseHttpClient
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.viewLifecycleScope
import org.koitharu.kotatsu.parsers.util.await
import org.koitharu.kotatsu.settings.compose.ActionSettingsItem
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.EditTextSettingsItem
import org.koitharu.kotatsu.settings.compose.SettingsGroup
import org.koitharu.kotatsu.settings.compose.SettingsScaffold
import org.koitharu.kotatsu.settings.compose.rememberStringPref
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException

@AndroidEntryPoint
class ProxySettingsFragment : BaseComposeSettingsFragment(R.string.proxy) {

	private var testJob: Job? = null
	private val isTesting = MutableStateFlow(false)

	@Inject
	@BaseHttpClient
	lateinit var okHttpClient: Lazy<OkHttpClient>

	@Composable
	override fun Content() = ProxyScreen(
		isTesting = isTesting.asStateFlow(),
		onTestConnection = ::testConnection,
	)

	private fun testConnection() {
		if (isTesting.value) return
		testJob?.cancel()
		testJob = viewLifecycleScope.launch {
			isTesting.value = true
			try {
				withContext(Dispatchers.Default) {
					val request = Request.Builder()
						.get()
						.url("http://neverssl.com")
						.build()
					okHttpClient.get().newCall(request).await().use { response ->
						check(response.isSuccessful) { response.message }
					}
				}
				showTestResult(null)
			} catch (e: CancellationException) {
				throw e
			} catch (e: Throwable) {
				e.printStackTraceDebug()
				showTestResult(e)
			} finally {
				isTesting.value = false
			}
		}
	}

	private fun showTestResult(error: Throwable?) {
		showConfirmDialog(
			context = requireContext(),
			icon = if (error == null) R.drawable.ic_web else R.drawable.ic_error_small,
			title = getString(R.string.proxy),
			message = error?.getDisplayMessage(resources) ?: getString(R.string.connection_ok),
			onConfirm = {},
		)
	}
}

@Composable
private fun ProxyScreen(
	isTesting: StateFlow<Boolean>,
	onTestConnection: () -> Unit,
) {
	val testing by isTesting.collectAsState()
	val proxyTypeValues = stringArrayResource(R.array.values_proxy_types).toList()

	val proxyType = rememberStringPref(AppSettings.KEY_PROXY_TYPE, "DIRECT")
	var address by rememberStringPref(AppSettings.KEY_PROXY_ADDRESS, "")
	var port by rememberStringPref(AppSettings.KEY_PROXY_PORT, "")
	var login by rememberStringPref(AppSettings.KEY_PROXY_LOGIN, "")
	var password by rememberStringPref(AppSettings.KEY_PROXY_PASSWORD, "")

	val proxyEnabled = proxyType.value != "DIRECT"

	SettingsScaffold {
		item {
			SettingsGroup {
				listItem(proxyType, R.string.type, R.drawable.ic_settings, R.array.proxy_types, proxyTypeValues)
				item { pos ->
					EditTextSettingsItem(
						title = stringResource(R.string.address),
						value = address,
						onValueChange = { address = it.trim() },
						icon = R.drawable.ic_web,
						shape = pos.shape,
						enabled = proxyEnabled,
						keyboardType = KeyboardType.Uri,
						isValid = { it.trim().none(Char::isWhitespace) },
					)
				}
				item { pos ->
					EditTextSettingsItem(
						title = stringResource(R.string.port),
						value = port,
						onValueChange = { port = it },
						icon = R.drawable.ic_plug_large,
						shape = pos.shape,
						enabled = proxyEnabled,
						keyboardType = KeyboardType.Number,
						isValid = { it.isEmpty() || it.toIntOrNull() in 1..65535 },
					)
				}
			}
		}
		gap()
		item {
			SettingsGroup(title = stringResource(R.string.authorization_optional)) {
				item { pos ->
					EditTextSettingsItem(
						title = stringResource(R.string.username),
						value = login,
						onValueChange = { login = it },
						icon = R.drawable.ic_user,
						shape = pos.shape,
						enabled = proxyEnabled,
					)
				}
				item { pos ->
					EditTextSettingsItem(
						title = stringResource(R.string.password),
						value = password,
						onValueChange = { password = it },
						icon = R.drawable.ic_lock,
						shape = pos.shape,
						enabled = proxyEnabled,
						mask = { if (it.isEmpty()) "" else "•".repeat(it.length.coerceAtMost(12)) },
						isPassword = true,
					)
				}
			}
		}
		gap()
		item {
			SettingsGroup {
				item { pos ->
					ActionSettingsItem(
						title = stringResource(R.string.test_connection),
						subtitle = if (testing) stringResource(R.string.loading_) else null,
						icon = R.drawable.ic_retry,
						shape = pos.shape,
						enabled = proxyEnabled && !testing,
						onClick = onTestConnection,
					)
				}
			}
		}
		gap(24.dp)
	}
}
