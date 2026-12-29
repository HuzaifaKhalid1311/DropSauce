package org.koitharu.kotatsu.settings

import android.os.Bundle
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.viewModels
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.network.DoHProvider
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.parsers.util.names
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.EditTextSettingsItem
import org.koitharu.kotatsu.settings.compose.NavigationSettingsItem
import org.koitharu.kotatsu.settings.compose.StorageUsageRow
import org.koitharu.kotatsu.settings.compose.SettingsGroup
import org.koitharu.kotatsu.settings.compose.SettingsScaffold
import org.koitharu.kotatsu.settings.compose.SwitchSettingsItem
import org.koitharu.kotatsu.settings.compose.groupItemShape
import org.koitharu.kotatsu.settings.compose.rememberBooleanPref
import org.koitharu.kotatsu.settings.compose.rememberStringPref
import org.koitharu.kotatsu.settings.userdata.storage.DataCleanupSettingsFragment
import org.koitharu.kotatsu.settings.userdata.storage.StorageUsage
import java.net.Proxy
import javax.inject.Inject

@AndroidEntryPoint
class StorageAndNetworkSettingsFragment : BaseComposeSettingsFragment(R.string.storage_and_network) {

	@Inject
	lateinit var settings: AppSettings

	private val viewModel by viewModels<StorageAndNetworkSettingsViewModel>()

	@Composable
	override fun Content() {
		val usage by viewModel.storageUsage.collectAsState(null)
		StorageNetworkScreen(
			usage = usage,
			onDataRemoval = { openPage(DataCleanupSettingsFragment::class.java) },
			onOpenProxy = { openPage(ProxySettingsFragment::class.java) },
			proxySummary = buildProxySummary(),
			onSslRestartHint = {
				Snackbar.make(
					requireView(),
					R.string.settings_apply_restart_required,
					Snackbar.LENGTH_INDEFINITE,
				).show()
			},
		)
	}

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		viewModel.onError.observeEvent(viewLifecycleOwner) { err ->
			Snackbar.make(requireView(), err.message ?: "", Snackbar.LENGTH_SHORT).show()
		}
	}


	private fun buildProxySummary(): String {
		val type = settings.proxyType
		val address = settings.proxyAddress
		val port = settings.proxyPort
		return when {
			type == Proxy.Type.DIRECT -> getString(R.string.disabled)
			address.isNullOrEmpty() || port == 0 -> getString(R.string.invalid_proxy_configuration)
			else -> "$address:$port"
		}
	}
}

@Composable
private fun StorageNetworkScreen(
	usage: StorageUsage?,
	onDataRemoval: () -> Unit,
	onOpenProxy: () -> Unit,
	proxySummary: String,
	onSslRestartHint: () -> Unit,
) {
	val networkPolicyValues = stringArrayResource(R.array.values_network_policy).toList()
	val imageProxyValues = stringArrayResource(R.array.values_image_proxies).toList()

	val prefetchContent = rememberStringPref(AppSettings.KEY_PREFETCH_CONTENT, "1")
	val doh = rememberStringPref(AppSettings.KEY_DOH, DoHProvider.NONE.name)
	// Blank = use the device WebView UA (kept in sync with Cloudflare challenge solving).
	var userAgent by rememberStringPref(AppSettings.KEY_MIHON_USER_AGENT, "")
	val imageProxy = rememberStringPref(AppSettings.KEY_IMAGES_PROXY, "-1")
	var sslBypass by rememberBooleanPref(AppSettings.KEY_SSL_BYPASS, false)
	val noOffline = rememberBooleanPref(AppSettings.KEY_OFFLINE_DISABLED, false)
	val adblock = rememberBooleanPref(AppSettings.KEY_ADBLOCK, false)

	SettingsScaffold {
		// Inline storage chart + legend (segmented bar). Replaces the simple Info row.
		item {
			StorageUsageRow(
				usage = usage,
				shape = groupItemShape(0, 2),
			)
		}
		gap(2.dp)
		item {
			NavigationSettingsItem(
				title = stringResource(R.string.data_removal),
				icon = R.drawable.ic_delete,
				shape = groupItemShape(1, 2),
				onClick = onDataRemoval,
			)
		}
		gap()
		item {
			SettingsGroup(title = "Network") {
				listItem(prefetchContent, R.string.prefetch_content, R.drawable.ic_downloading, R.array.network_policy, networkPolicyValues)
				item { pos ->
					NavigationSettingsItem(
						title = stringResource(R.string.proxy),
						subtitle = proxySummary,
						icon = R.drawable.ic_plug_large,
						shape = pos.shape,
						onClick = onOpenProxy,
					)
				}
				listItem(doh, R.string.dns_over_https, R.drawable.ic_web, R.array.doh_providers, DoHProvider.entries.names().toList())
				item { pos ->
					EditTextSettingsItem(
						title = stringResource(R.string.user_agent),
						value = userAgent,
						// Blank uses the device default; AppSettings.mihonUserAgentOverride returns null.
						hint = "Default (device WebView)",
						onValueChange = { userAgent = it.trim() },
						icon = R.drawable.ic_script,
						shape = pos.shape,
					)
				}
				listItem(imageProxy, R.string.images_proxy_title, R.drawable.ic_images, R.array.image_proxies, imageProxyValues)
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.ignore_ssl_errors),
						subtitle = stringResource(R.string.ignore_ssl_errors_summary),
						checked = sslBypass,
						onCheckedChange = {
							sslBypass = it
							onSslRestartHint()
						},
						icon = R.drawable.ic_lock,
						shape = pos.shape,
					)
				}
				switchItem(noOffline, R.string.disable_connectivity_check, R.drawable.ic_offline, R.string.disable_connectivity_check_summary)
				switchItem(adblock, R.string.adblock, R.drawable.ic_disable, R.string.adblock_summary)
			}
		}
		gap(24.dp)
	}
}
