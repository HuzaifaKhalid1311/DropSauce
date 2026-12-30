package org.koitharu.kotatsu.reader.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.preference.R as preferenceR

/** A page or chapter that failed to load: icon, message, a button to try again and one to copy the error. */
@Composable
fun ReaderErrorContent(
	message: String,
	@DrawableRes icon: Int,
	@StringRes retryText: Int,
	onRetry: () -> Unit,
	modifier: Modifier = Modifier,
	textColor: Color = LocalContentColor.current,
	isRetryEnabled: Boolean = true,
	onCopy: (() -> Unit)? = null,
) = Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
	Icon(painterResource(icon), contentDescription = null, tint = Color.Unspecified)
	Text(
		text = message,
		modifier = Modifier.padding(top = 12.dp),
		color = textColor,
		textAlign = TextAlign.Center,
		style = MaterialTheme.typography.bodyMedium.withFontPadding(),
	)
	Spacer(Modifier.height(16.dp))
	// The 4dp around each button, a part of it for touches, stand in for the minimum touch size
	CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
		FilledTonalButton(
			onClick = onRetry,
			shapes = ButtonDefaults.shapes(),
			modifier = Modifier.readerButton(isRetryEnabled),
			enabled = isRetryEnabled,
		) {
			ButtonText(stringResource(retryText))
		}
		if (onCopy != null) {
			TextButton(
				onClick = onCopy,
				shapes = ButtonDefaults.shapes(),
				modifier = Modifier.readerButton(true),
			) {
				ButtonText(stringResource(preferenceR.string.copy))
			}
		}
	}
}

private fun Modifier.readerButton(isEnabled: Boolean) = readerTouchTarget(isEnabled)
	.padding(vertical = 4.dp)
	.widthIn(min = 88.dp, max = 320.dp)

@Composable
private fun ButtonText(text: String) = Text(
	text = text,
	textAlign = TextAlign.Center,
	style = MaterialTheme.typography.labelLarge.withFontPadding(),
)

/** The style with the font's own space above and below it and the line breaks of a TextView. */
internal fun TextStyle.withFontPadding() = copy(
	platformStyle = PlatformTextStyle(includeFontPadding = true),
	lineHeightStyle = LineHeightStyle.Default,
	lineBreak = LineBreak.Simple.copy(strategy = LineBreak.Strategy.HighQuality),
)
