package org.koitharu.kotatsu.settings.about

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.dialog.DialogCornerAction
import org.koitharu.kotatsu.core.ui.dialog.ExpressiveDialogCard
import org.koitharu.kotatsu.settings.compose.ActionSettingsItem
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import org.koitharu.kotatsu.settings.compose.SettingsGroup
import org.koitharu.kotatsu.settings.compose.SettingsScaffold

class LicensesFragment : BaseComposeSettingsFragment(R.string.licenses) {

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = ComposeView(requireContext()).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		setContent {
			DropSauceTheme { LicensesScreen() }
		}
	}
}

/** Code and fonts from other projects; [files] in assets/licenses are shown one after the other. */
private class License(val name: String, val type: String, vararg val files: String)

private val LICENSES = listOf(
	License("DropSauce, Kotatsu", "GPL 3.0", "gpl-3.0.txt"),
	License("Mihon, Tsundoku, Komikku", "Apache 2.0, MIT", "mihon.txt", "apache-2.0.txt"),
	License("LNReader", "MIT", "lnreader.txt"),
	License("cheerio, htmlparser2, parse5, Day.js, noble-ciphers", "MIT, BSD, ISC", "lnreader-libs.txt"),
	License("libjxl, Highway, skcms, Brotli", "BSD, MIT", "libjxl.txt"),
	License("Google Sans Flex", "OFL 1.1", "google-sans-flex.txt"),
	License("Material Symbols, RecyclerView fast scroller", "Apache 2.0", "google.txt", "apache-2.0.txt"),
)

// The files are wrapped at ~80 columns: join those lines again, so they fit any screen width.
private val INDENT = Regex("(?m)^[ \\t]+")
private val LINE_WRAP = Regex("(?<=[^\\n]{54}[^\\n-])\\n(?=[^\\n])")

@Composable
private fun LicensesScreen() {
	var opened by rememberSaveable { mutableStateOf<Int?>(null) }
	SettingsScaffold {
		item {
			SettingsGroup {
				LICENSES.forEachIndexed { index, license ->
					item { pos ->
						ActionSettingsItem(
							title = license.name,
							subtitle = license.type,
							shape = pos.shape,
							onClick = { opened = index },
						)
					}
				}
			}
		}
	}
	opened?.let { LicenseDialog(LICENSES[it], onDismiss = { opened = null }) }
}

@Composable
private fun LicenseDialog(license: License, onDismiss: () -> Unit) {
	val assets = LocalContext.current.assets
	val text = remember(license) {
		license.files.joinToString("\n\n") { file ->
			assets.open("licenses/$file").use { it.readBytes().decodeToString() }.trim('\n')
		}.replace(INDENT, "").replace(LINE_WRAP, " ")
	}
	Dialog(
		onDismissRequest = onDismiss,
		properties = DialogProperties(usePlatformDefaultWidth = false),
	) {
		ExpressiveDialogCard(
			icon = painterResource(R.drawable.ic_license),
			title = license.name,
			message = text,
			cornerAction = DialogCornerAction(
				icon = painterResource(R.drawable.ic_close),
				label = stringResource(R.string.close),
				onClick = onDismiss,
			),
		)
	}
}
