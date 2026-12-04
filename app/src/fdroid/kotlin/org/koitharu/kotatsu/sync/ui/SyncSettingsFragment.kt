package org.koitharu.kotatsu.sync.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.DropSauceTheme

/**
 * F-Droid version placeholder for Google Drive Sync: explains why Drive sync is omitted due to
 * F-Droid's policy against Google Play Services and links directly to the GitHub releases page.
 */
class SyncSettingsFragment : BaseComposeSettingsFragment(R.string.google_drive_sync) {

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = ComposeView(requireContext()).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		setContent {
			DropSauceTheme {
				SyncFdroidInfoScreen()
			}
		}
	}
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SyncFdroidInfoScreen() {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	Box(
		modifier = Modifier
			.fillMaxSize()
			.verticalScroll(rememberScrollState())
			.navigationBarsPadding()
			.padding(horizontal = 24.dp, vertical = 32.dp),
		contentAlignment = Alignment.Center,
	) {
		Column(
			modifier = Modifier.widthIn(max = 420.dp),
			horizontalAlignment = Alignment.CenterHorizontally,
			verticalArrangement = Arrangement.Center,
		) {
			Surface(
				shape = RoundedCornerShape(24.dp),
				color = colors.surfaceContainerHigh,
			) {
				Icon(
					painter = painterResource(R.drawable.ic_gdrive),
					contentDescription = null,
					tint = colors.primary,
					modifier = Modifier
						.padding(20.dp)
						.size(36.dp),
				)
			}
			Spacer(Modifier.height(20.dp))
			Text(
				text = stringResource(R.string.sync_fdroid_title),
				style = MaterialTheme.typography.titleLarge,
				color = colors.onSurface,
				textAlign = TextAlign.Center,
			)
			Spacer(Modifier.height(10.dp))
			Text(
				text = stringResource(R.string.sync_fdroid_message),
				style = MaterialTheme.typography.bodyMedium,
				color = colors.onSurfaceVariant,
				textAlign = TextAlign.Center,
			)
			Spacer(Modifier.height(24.dp))
			Button(
				onClick = {
					val url = "${context.getString(R.string.url_github)}/releases"
					runCatching {
						context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
					}
				},
				shapes = ButtonDefaults.shapes(),
			) {
				Text(text = stringResource(R.string.sync_fdroid_action))
			}
		}
	}
}
