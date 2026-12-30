package org.koitharu.kotatsu.browser

import android.content.Context
import android.graphics.Rect
import android.view.ViewGroup
import android.webkit.WebView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.Insets
import androidx.viewbinding.ViewBinding
import org.koitharu.kotatsu.core.ui.compose.topBarSidePadding
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.compose.TonalBackButton
import org.koitharu.kotatsu.core.ui.compose.topBarIconColor
import org.koitharu.kotatsu.core.ui.compose.windowBounds

/** The one [WebView] of the page, driven by the activity, and the Compose screen it is shown in. */
class BrowserBinding(context: Context) : ViewBinding {

	// First, so that a missing WebView is noticed before anything else is made
	val webView = WebView(context).apply {
		layoutParams = ViewGroup.LayoutParams(
			ViewGroup.LayoutParams.MATCH_PARENT,
			ViewGroup.LayoutParams.MATCH_PARENT,
		)
	}
	private val composeView = ComposeView(context)

	override fun getRoot(): ComposeView = composeView
}

/** [progress] is in percent, null when it isn't known. */
@Composable
fun BrowserScreen(
	webView: WebView,
	keyboardHeight: Int,
	isLoading: Boolean,
	progress: Int?,
	topBar: @Composable () -> Unit,
) {
	Column(Modifier.fillMaxSize()) {
		topBar()
		Box(
			Modifier
				.weight(1f)
				.fillMaxWidth()
				.padding(bottom = with(LocalDensity.current) { keyboardHeight.toDp() }),
		) {
			AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())
			if (isLoading) {
				LoadingBar(progress)
			}
		}
	}
}

@Composable
private fun LoadingBar(progress: Int?) {
	if (progress == null) {
		LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), strokeCap = StrokeCap.Butt)
	} else {
		val fraction = remember { Animatable(0f) }
		LaunchedEffect(progress) {
			fraction.animateTo(progress / 100f, ProgressIndicatorDefaults.ProgressAnimationSpec)
		}
		LinearProgressIndicator(
			progress = { fraction.value },
			modifier = Modifier.fillMaxWidth(),
			strokeCap = StrokeCap.Butt,
		)
	}
}

/** Same sizes and colours as the app's toolbars. */
@Composable
fun BrowserTopBar(
	title: CharSequence,
	subtitle: CharSequence?,
	insets: Insets,
	onCloseClick: () -> Unit,
	action: @Composable () -> Unit,
) {
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.background(MaterialTheme.colorScheme.background)
			.windowInsetsPadding(WindowInsets(left = insets.left, top = insets.top, right = insets.right))
			.heightIn(min = 64.dp)
			.padding(horizontal = topBarSidePadding()),
		verticalAlignment = Alignment.CenterVertically,
	) {
		TonalBackButton(onClick = onCloseClick, icon = R.drawable.ic_close, containerColor = buttonColor())
		Column(
			Modifier
				.weight(1f)
				.padding(start = 10.dp, top = 4.dp, end = 8.dp, bottom = 4.dp),
		) {
			if (title.isNotEmpty()) {
				BarText(title, MaterialTheme.typography.titleLarge, MaterialTheme.colorScheme.onSurface)
			}
			if (!subtitle.isNullOrEmpty()) {
				BarText(subtitle, MaterialTheme.typography.labelMedium, MaterialTheme.colorScheme.onSurfaceVariant)
			}
		}
		action()
	}
}

@Composable
internal fun BarText(text: CharSequence, style: TextStyle, color: Color) = Text(
	text = text.toString(),
	// Toolbars don't use the line height, but keep the font's own padding
	style = style.copy(
		lineHeight = TextUnit.Unspecified,
		platformStyle = PlatformTextStyle(includeFontPadding = true),
	),
	color = color,
	maxLines = 1,
	overflow = TextOverflow.Ellipsis,
)

/** [onClick] gets the button's place in the window, to open a menu from it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserBarButton(
	@DrawableRes icon: Int,
	@StringRes label: Int,
	width: Dp = 46.dp,
	shape: Shape = CircleShape,
	onClick: (Rect) -> Unit,
) {
	val text = stringResource(label)
	val coordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
	TooltipBox(
		positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
		tooltip = { PlainTooltip { Text(text) } },
		state = rememberTooltipState(),
	) {
		Box(
			contentAlignment = Alignment.Center,
			modifier = Modifier
				.size(width, 46.dp)
				.onGloballyPositioned { coordinates[0] = it }
				.clip(shape)
				.background(buttonColor())
				.clickable(role = Role.Button) { onClick(coordinates[0].windowBounds()) },
		) {
			Icon(
				painter = painterResource(icon),
				contentDescription = text,
				tint = topBarIconColor(),
				modifier = Modifier.size(22.dp),
			)
		}
	}
}

/** Slightly see-through, like the toolbars' buttons. */
@Composable
private fun buttonColor() = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f)
