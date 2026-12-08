package org.koitharu.kotatsu.search.ui

import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.inputmethod.EditorInfoCompat
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.CaptchaHandler.Companion.suppressCaptchaErrors
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.model.isExternalSource
import org.koitharu.kotatsu.core.model.isNovelSource
import org.koitharu.kotatsu.core.parser.favicon.faviconUri
import org.koitharu.kotatsu.core.ui.compose.topBarIconColor
import org.koitharu.kotatsu.core.ui.image.FaviconDrawable
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.main.ui.nav.DrawablePainter
import org.koitharu.kotatsu.parsers.model.MangaSource

internal val SearchGroupOuterCorner = 24.dp
internal val SearchGroupInnerCorner = 4.dp
internal val SearchGroupGap = 2.dp
internal val SearchBarPillHeight = 54.dp
internal val ActiveSearchBarHeight = 64.dp

/**
 * Wraps a Compose text input so IME personalised learning is disabled while incognito mode is on,
 * mirroring `EditorInfoCompat.IME_FLAG_NO_PERSONALIZED_LEARNING` on legacy `EditText`.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun IncognitoTextInput(
	isIncognito: Boolean,
	content: @Composable () -> Unit,
) {
	if (!isIncognito) {
		content()
		return
	}
	InterceptPlatformTextInput(
		interceptor = { request, nextHandler ->
			val modified = object : PlatformTextInputMethodRequest {
				override fun createInputConnection(outAttributes: EditorInfo): InputConnection {
					val ic = request.createInputConnection(outAttributes)
					outAttributes.imeOptions = outAttributes.imeOptions or
						EditorInfoCompat.IME_FLAG_NO_PERSONALIZED_LEARNING
					return ic
				}
			}
			nextHandler.startInputMethod(modified)
		},
		content = content,
	)
}

/**
 * Extension favicon styled identically to Explore's `SourceIcon`: edge-to-edge crop for external
 * sources, 0.8x inset for novel plugins, subtle outline container for built-ins, and letter fallback.
 */
@Composable
fun SourceFavicon(
	source: MangaSource,
	imageLoader: ImageLoader,
	modifier: Modifier = Modifier,
	shape: Shape = RoundedCornerShape(12.dp),
) {
	val context = LocalContext.current
	val uiMode = LocalConfiguration.current.uiMode
	val title = source.getTitle(context)
	val fallback = remember(context, uiMode, title) {
		DrawablePainter(FaviconDrawable(context, R.style.FaviconDrawable_Small, title))
	}
	val request = remember(context, source) {
		ImageRequest.Builder(context)
			.data(source.faviconUri())
			.mangaSourceExtra(source)
			.suppressCaptchaErrors()
			.build()
	}
	val isExternal = source.isExternalSource()
	Box(modifier) {
		AsyncImage(
			model = request,
			imageLoader = imageLoader,
			contentDescription = null,
			error = fallback,
			fallback = fallback,
			contentScale = if (isExternal) ContentScale.Crop else ContentScale.Fit,
			modifier = Modifier
				.fillMaxSize()
				.graphicsLayer {
					if (source.isNovelSource) {
						scaleX = 0.8f
						scaleY = 0.8f
					}
				}
				.clip(shape)
				.then(
					if (isExternal) {
						Modifier
					} else {
						Modifier
							.background(MaterialTheme.colorScheme.surfaceContainerHighest)
							.border(1.dp, MaterialTheme.colorScheme.outline, shape)
					},
				),
		)
	}
}

/**
 * Circular tonal button matching `TopBarNavigationButtonStyler` across the app (46dp diameter,
 * 22dp icon tinted with `colorTopBarIcon`, spring press scale).
 */
@Composable
fun TonalCircleIconButton(
	@DrawableRes icon: Int,
	@StringRes contentDescription: Int,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
	size: Dp = 46.dp,
	iconSize: Dp = 22.dp,
	containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
	contentColor: Color = topBarIconColor(),
) {
	val interactionSource = remember { MutableInteractionSource() }
	val isPressed by interactionSource.collectIsPressedAsState()
	val scale by animateFloatAsState(
		targetValue = if (isPressed) 0.90f else 1f,
		animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
		label = "tonalCircleScale",
	)
	Surface(
		onClick = onClick,
		shape = CircleShape,
		color = containerColor,
		interactionSource = interactionSource,
		modifier = modifier
			.size(size)
			.graphicsLayer {
				scaleX = scale
				scaleY = scale
			},
	) {
		Box(contentAlignment = Alignment.Center) {
			Icon(
				painter = painterResource(icon),
				contentDescription = stringResource(contentDescription),
				tint = contentColor,
				modifier = Modifier.size(iconSize),
			)
		}
	}
}

/** One button inside [TonalConnectedActionGroup]. */
data class TonalActionItem(
	@DrawableRes val icon: Int,
	@StringRes val contentDescription: Int,
	val onClick: () -> Unit,
)

/**
 * Connected M3E tonal action button group matching DropSauce's top-bar action pill (46dp height,
 * 42dp per segment, 2dp gap, 8dp inner corners, full outer pill corners).
 */
@Composable
fun TonalConnectedActionGroup(
	actions: List<TonalActionItem>,
	modifier: Modifier = Modifier,
	containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
	contentColor: Color = topBarIconColor(),
) {
	if (actions.isEmpty()) return
	Row(
		modifier = modifier,
		horizontalArrangement = Arrangement.spacedBy(2.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		val count = actions.size
		actions.forEachIndexed { index, action ->
			val isFirst = index == 0
			val isLast = index == count - 1
			val interactionSource = remember { MutableInteractionSource() }
			val isPressed by interactionSource.collectIsPressedAsState()
			val innerCorner by animateDpAsState(
				targetValue = if (isPressed) 16.dp else 8.dp,
				animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
				label = "actionSegCorner",
			)
			val shape = RoundedCornerShape(
				topStart = if (isFirst) 23.dp else innerCorner,
				bottomStart = if (isFirst) 23.dp else innerCorner,
				topEnd = if (isLast) 23.dp else innerCorner,
				bottomEnd = if (isLast) 23.dp else innerCorner,
			)
			val width = if (count == 1) 46.dp else 42.dp
			Surface(
				onClick = action.onClick,
				shape = shape,
				color = containerColor,
				interactionSource = interactionSource,
				modifier = Modifier.size(width = width, height = 46.dp),
			) {
				Box(contentAlignment = Alignment.Center) {
					Icon(
						painter = painterResource(action.icon),
						contentDescription = stringResource(action.contentDescription),
						tint = contentColor,
						modifier = Modifier.size(22.dp),
					)
				}
			}
		}
	}
}

/**
 * Section header row matching Explore's `SuggestionsHeader`: fixed minimum 32dp height so showing
 * or hiding an action pill (like "Clear") never shifts content below it vertically.
 */
@Composable
fun SearchSectionHeader(
	title: String,
	modifier: Modifier = Modifier,
	count: Int? = null,
	actionLabel: String? = null,
	onActionClick: (() -> Unit)? = null,
) {
	val colors = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	Row(
		modifier = modifier
			.fillMaxWidth()
			.heightIn(min = 32.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Row(
			modifier = Modifier.weight(1f),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(8.dp),
		) {
			Text(
				text = title,
				style = MaterialTheme.typography.titleMedium,
				fontWeight = FontWeight.SemiBold,
				color = colors.onSurface,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
			if (count != null && count > 0) {
				Text(
					text = count.toString(),
					style = MaterialTheme.typography.labelSmall,
					fontWeight = FontWeight.SemiBold,
					color = colors.onSurfaceVariant,
					modifier = Modifier
						.background(colors.surfaceContainerHigh, CircleShape)
						.padding(horizontal = 7.dp, vertical = 2.dp),
				)
			}
		}
		AnimatedVisibility(
			visible = actionLabel != null && onActionClick != null,
			enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec(), initialScale = 0.85f),
			exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec(), targetScale = 0.85f),
		) {
			if (actionLabel != null && onActionClick != null) {
				Spacer(Modifier.width(8.dp))
				Surface(
					onClick = onActionClick,
					shape = CircleShape,
					color = colors.surfaceContainerHigh,
					modifier = Modifier.height(32.dp),
				) {
					Box(
						modifier = Modifier.padding(horizontal = 12.dp),
						contentAlignment = Alignment.Center,
					) {
						Text(
							text = actionLabel,
							style = MaterialTheme.typography.labelMedium,
							fontWeight = FontWeight.SemiBold,
							color = colors.primary,
							maxLines = 1,
							softWrap = false,
						)
					}
				}
			}
		}
	}
}

/**
 * Joined-card vertical item shape matching Explore / Feed / Settings: 24dp outer corners,
 * 4dp inner seams that soften to 14dp while pressed.
 */
@Composable
fun joinedListRowShape(
	index: Int,
	count: Int,
	interactionSource: MutableInteractionSource,
	outerCorner: Dp = SearchGroupOuterCorner,
	innerCorner: Dp = SearchGroupInnerCorner,
): Shape {
	val isPressed by interactionSource.collectIsPressedAsState()
	val seam by animateDpAsState(
		targetValue = if (isPressed) 14.dp else innerCorner,
		animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
		label = "rowSeamCorner",
	)
	val top = if (index == 0) outerCorner else seam
	val bottom = if (index >= count - 1) outerCorner else seam
	return RoundedCornerShape(
		topStart = top,
		topEnd = top,
		bottomStart = bottom,
		bottomEnd = bottom,
	)
}
