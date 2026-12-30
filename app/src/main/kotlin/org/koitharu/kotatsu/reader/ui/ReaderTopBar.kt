package org.koitharu.kotatsu.reader.ui

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.browser.BarText
import org.koitharu.kotatsu.browser.BrowserBarButton
import org.koitharu.kotatsu.core.ui.compose.TonalBackButton
import org.koitharu.kotatsu.core.ui.compose.topBarSidePadding
import org.koitharu.kotatsu.settings.compose.DropSauceFonts
import org.koitharu.kotatsu.settings.compose.asHero

@Stable
class ReaderTopBarState {
	var title by mutableStateOf("")
	var subtitle by mutableStateOf("")
	var isPeek by mutableStateOf(false)
	var isSearchVisible by mutableStateOf(false)
	var isUpscaleVisible by mutableStateOf(false)
}

private class BarAction(val icon: Int, val label: Int, val onClick: () -> Unit)

/** Same sizes as the app's other top bars. [actions] is where tablets have what's in the dock on phones. */
@Composable
fun ReaderTopBar(
	state: ReaderTopBarState,
	onBackClick: () -> Unit,
	onLongClick: () -> Unit,
	onSearchClick: () -> Unit,
	onUpscaleClick: () -> Unit,
	onMenuClick: () -> Unit,
	actions: (@Composable () -> Unit)?,
) {
	val configuration = LocalConfiguration.current
	val buttons = buildList {
		if (state.isSearchVisible) add(BarAction(R.drawable.ic_search, R.string.search_text, onSearchClick))
		if (state.isUpscaleVisible) add(BarAction(R.drawable.ic_sparkles, R.string.upscale_preview, onUpscaleClick))
		// In landscape it's the last of the actions instead
		if (configuration.orientation != Configuration.ORIENTATION_LANDSCAPE) {
			add(BarAction(R.drawable.ic_more_vert, R.string.options, onMenuClick))
		}
	}
	// Top bars of tablets are 8dp narrower on both sides, but the title doesn't move with the back button
	val isTablet = configuration.smallestScreenWidthDp >= 600
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.pointerInput(onLongClick) { detectTapGestures(onLongPress = { onLongClick() }) }
			.heightIn(min = 64.dp)
			.padding(
				start = topBarSidePadding(),
				end = topBarSidePadding() + if (isTablet && buttons.isEmpty()) 8.dp else 0.dp,
			),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
			TonalBackButton(
				onClick = onBackClick,
				containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f),
			)
			Spacer(Modifier.width(if (isTablet) 4.dp else 10.dp))
			Titles(
				state = state,
				modifier = Modifier
					.weight(1f)
					.padding(top = 4.dp, end = 8.dp, bottom = 4.dp)
					.semantics(mergeDescendants = true) {
						onLongClick {
							onLongClick()
							true
						}
					},
			)
			actions?.invoke()
		}
		// Side by side they look like one group: rounded outside, nearly square where they meet
		Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
			buttons.forEachIndexed { i, button ->
				val start = if (i == 0) 23.dp else 8.dp
				val end = if (i == buttons.lastIndex) 23.dp else 8.dp
				BrowserBarButton(
					icon = button.icon,
					label = button.label,
					width = if (buttons.size == 1) 46.dp else 42.dp,
					shape = RoundedCornerShape(topStart = start, topEnd = end, bottomEnd = end, bottomStart = start),
					onClick = { button.onClick() },
				)
			}
		}
	}
}

@Composable
private fun Titles(state: ReaderTopBarState, modifier: Modifier) {
	val typography = MaterialTheme.typography
	val colors = MaterialTheme.colorScheme
	Column(modifier) {
		if (state.title.isNotEmpty()) {
			BarText(
				text = state.title,
				// The heading font runs about a quarter wider than the body one, so it's set smaller to look the same size
				style = if (DropSauceFonts.useSystemFont) {
					typography.titleLarge
				} else {
					typography.titleLarge.asHero().copy(fontSize = 17.sp)
				},
				color = colors.onSurface,
			)
		}
		Row(verticalAlignment = Alignment.CenterVertically) {
			if (state.isPeek) {
				PeekBadge(Modifier.padding(end = if (state.subtitle.isEmpty()) 0.dp else 6.dp))
			}
			if (state.subtitle.isNotEmpty()) {
				BarText(state.subtitle, typography.labelMedium, colors.onSurfaceVariant)
			}
		}
	}
}

@Composable
private fun PeekBadge(modifier: Modifier) {
	val style = MaterialTheme.typography.labelMedium
	val verticalPadding = with(LocalDensity.current) { (style.fontSize * 0.11f).toDp() }
	Text(
		text = stringResource(R.string.peek_mode),
		style = style.copy(
			fontSize = style.fontSize * 0.78f,
			letterSpacing = style.letterSpacing * 0.78f,
			lineHeight = TextUnit.Unspecified,
			fontWeight = FontWeight.Bold,
		),
		color = MaterialTheme.colorScheme.onPrimary,
		maxLines = 1,
		overflow = TextOverflow.Ellipsis,
		modifier = modifier
			.background(MaterialTheme.colorScheme.primary, CircleShape)
			.padding(horizontal = 7.dp, vertical = verticalPadding),
	)
}
