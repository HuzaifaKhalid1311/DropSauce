package org.koitharu.kotatsu.settings.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * The one big button at the bottom of a step-by-step page, red while [isStop]. The page's fragment has to
 * call [BaseComposeSettingsFragment.keepBottomOnScreen].
 */
@Composable
internal fun BottomActionBar(
	label: String,
	onClick: () -> Unit,
	enabled: Boolean,
	isStop: Boolean,
) {
	Surface(
		tonalElevation = 3.dp,
		shadowElevation = 6.dp,
		color = MaterialTheme.colorScheme.surfaceContainer,
	) {
		Column(modifier = Modifier.navigationBarsPadding()) {
			HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
			Button(
				onClick = onClick,
				enabled = enabled,
				colors = if (isStop) {
					ButtonDefaults.buttonColors(
						containerColor = MaterialTheme.colorScheme.error,
						contentColor = MaterialTheme.colorScheme.onError,
					)
				} else {
					ButtonDefaults.buttonColors()
				},
				modifier = Modifier
					.fillMaxWidth()
					.padding(horizontal = 16.dp, vertical = 12.dp)
					.height(52.dp),
			) {
				Text(label)
			}
		}
	}
}
