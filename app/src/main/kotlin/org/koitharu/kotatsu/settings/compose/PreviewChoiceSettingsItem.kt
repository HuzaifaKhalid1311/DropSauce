package org.koitharu.kotatsu.settings.compose

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.ThemeSwitchCoverActivity
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect

/** One tile of a [PreviewChoiceSettingsItem]: a label and a tiny drawing of what the option looks like. */
class PreviewOption(
	val label: String,
	val draw: DrawScope.() -> Unit,
)

/**
 * Settings row whose options are picked from small illustrated tiles under the title — for the
 * few choices that are easier to recognise by look than by name (theme, list layout).
 */
@Composable
fun PreviewChoiceSettingsItem(
	title: String,
	options: List<PreviewOption>,
	selectedIndex: Int,
	onSelected: (Int) -> Unit,
	modifier: Modifier = Modifier,
	@DrawableRes icon: Int? = null,
	shape: Shape = MaterialTheme.shapes.medium,
	enabled: Boolean = true,
) {
	SettingsItem(
		title = title,
		modifier = modifier,
		icon = icon,
		shape = shape,
		enabled = enabled,
		below = { PreviewChoiceRow(options, selectedIndex, onSelected, enabled = enabled) },
	)
}

/** The tiles of a [PreviewChoiceSettingsItem] on their own, for places that have no card to put them in. */
@Composable
fun PreviewChoiceRow(
	options: List<PreviewOption>,
	selectedIndex: Int,
	onSelected: (Int) -> Unit,
	modifier: Modifier = Modifier,
	enabled: Boolean = true,
) {
	val haptic = rememberHapticEffect()
	Row(
		modifier = modifier.fillMaxWidth(),
		horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		options.forEachIndexed { index, option ->
			PreviewTile(
				label = option.label,
				selected = index == selectedIndex,
				enabled = enabled,
				onClick = {
					haptic(HapticEffect.CONFIRM)
					onSelected(index)
				},
				// Share the row on phones, stop growing on tablets.
				modifier = Modifier
					.weight(1f, fill = false)
					.widthIn(max = 96.dp),
			) {
				Canvas(modifier = Modifier.matchParentSize(), onDraw = option.draw)
			}
		}
	}
}

/** A pickable tile with its [label] underneath; [content] is what the tile shows. */
@Composable
internal fun PreviewTile(
	label: String,
	selected: Boolean,
	enabled: Boolean,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
	aspectRatio: Float = 0.85f,
	content: @Composable BoxScope.() -> Unit,
) {
	val cs = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	// The picked tile gets a thick accent outline.
	val borderWidth by animateDpAsState(if (selected) 3.dp else 1.dp, motion.fastSpatialSpec(), label = "tileBorder")
	val borderColor by animateColorAsState(
		if (selected) cs.primary else cs.outlineVariant,
		motion.fastEffectsSpec(),
		label = "tileBorderColor",
	)
	val tileShape = RoundedCornerShape(24.dp)
	val interactionSource = remember { MutableInteractionSource() }
	val pressed by interactionSource.collectIsPressedAsState()
	val pressScale by animateFloatAsState(
		targetValue = if (pressed) 0.96f else 1f,
		animationSpec = motion.fastSpatialSpec(),
		label = "tilePressScale",
	)
	val centerHolder = remember { arrayOf(Offset.Unspecified) }
	Column(
		modifier = modifier
			.onGloballyPositioned { coords ->
				centerHolder[0] = coords.boundsInWindow().center
			}
			.alpha(if (enabled) 1f else 0.38f)
			.graphicsLayer {
				scaleX = pressScale
				scaleY = pressScale
			}
			.clip(RoundedCornerShape(16.dp))
			.clickable(
				interactionSource = interactionSource,
				indication = LocalIndication.current,
				enabled = enabled,
				role = Role.RadioButton,
				onClick = {
					val c = centerHolder[0]
					if (c != Offset.Unspecified) {
						ThemeSwitchCoverActivity.recordRevealOrigin(c.x, c.y)
					}
					onClick()
				},
			)
			.padding(vertical = 4.dp, horizontal = 2.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
	) {
		Box(
			modifier = Modifier
				.fillMaxWidth()
				.aspectRatio(aspectRatio)
				.clip(tileShape)
				.background(cs.surfaceContainerHighest)
				.border(borderWidth.coerceAtLeast(1.dp), borderColor, tileShape),
			content = content,
		)
		Spacer(Modifier.height(6.dp))
		Text(
			text = label,
			style = MaterialTheme.typography.labelSmall,
			fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
			color = if (selected) cs.primary else cs.onSurfaceVariant,
			textAlign = TextAlign.Center,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
		)
	}
}

/** A rounded block placed in fractions of the tile (0..1 on both axes). */
private fun DrawScope.block(color: Color, x: Float, y: Float, w: Float, h: Float, radius: Float = 0.04f) {
	drawRoundRect(
		color = color,
		topLeft = Offset(x * size.width, y * size.height),
		size = Size(w * size.width, h * size.height),
		cornerRadius = CornerRadius(radius * size.width),
	)
}

/** An arrow between two points given in fractions of the tile. */
private fun DrawScope.arrow(color: Color, x1: Float, y1: Float, x2: Float, y2: Float) {
	val start = Offset(x1 * size.width, y1 * size.height)
	val end = Offset(x2 * size.width, y2 * size.height)
	val stroke = size.width * 0.06f
	val head = size.width * 0.13f
	val dir = (end - start) / (end - start).getDistance()
	val normal = Offset(-dir.y, dir.x)
	drawLine(color, start, end, stroke, StrokeCap.Round)
	drawLine(color, end, end - dir * head + normal * head, stroke, StrokeCap.Round)
	drawLine(color, end, end - dir * head - normal * head, stroke, StrokeCap.Round)
}

/** Standard / Right-to-left / Vertical / Webtoon as pages with the reading direction; [labels] in that order. */
@Composable
fun readerModePreviewOptions(labels: List<String>): List<PreviewOption> {
	val page = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
	val accent = MaterialTheme.colorScheme.primary
	fun DrawScope.sideBySide() {
		block(page, 0.12f, 0.2f, 0.35f, 0.6f)
		block(page, 0.53f, 0.2f, 0.35f, 0.6f)
	}
	return listOf(
		PreviewOption(labels[0]) {
			sideBySide()
			arrow(accent, 0.3f, 0.5f, 0.7f, 0.5f)
		},
		PreviewOption(labels[1]) {
			sideBySide()
			arrow(accent, 0.7f, 0.5f, 0.3f, 0.5f)
		},
		PreviewOption(labels[2]) {
			block(page, 0.22f, 0.1f, 0.56f, 0.37f)
			block(page, 0.22f, 0.53f, 0.56f, 0.37f)
			arrow(accent, 0.5f, 0.3f, 0.5f, 0.7f)
		},
		PreviewOption(labels[3]) {
			// One endless strip, no gaps between pages.
			block(page, 0.27f, 0f, 0.46f, 1f, radius = 0f)
			arrow(accent, 0.5f, 0.3f, 0.5f, 0.7f)
		},
	)
}

/** The four theme modes shown in Appearance settings (Chocola-style cookie icon tiles). */
enum class ThemeModeChoice {
	SYSTEM,
	LIGHT,
	DARK,
	BLACK,
}

/**
 * Chocola-inspired 4-option theme switcher adjusted to DropSauce's Material 3 Expressive surface:
 * System, Light, Dark, and Black (AMOLED) shown as expressive scalloped cookie icon tiles.
 */
@Composable
fun ThemeModePickerItem(
	selected: ThemeModeChoice,
	onSelected: (ThemeModeChoice) -> Unit,
	modifier: Modifier = Modifier,
	shape: Shape = MaterialTheme.shapes.medium,
) {
	val cs = MaterialTheme.colorScheme
	val isSystemDark = isSystemInDarkTheme()
	val lightTileBg = remember(cs.primary) { lerp(Color(0xFFECE6F0), cs.primary, 0.06f) }
	val lightTileIcon = Color(0xFF1D1B20)
	val darkTileBg = remember(cs.primary) { lerp(Color(0xFF2B2930), cs.primary, 0.07f) }
	val darkTileIcon = Color(0xFFE6E0E9)

	val options = listOf(
		ThemeCookieOption(
			choice = ThemeModeChoice.SYSTEM,
			label = stringResource(R.string.follow_system),
			icon = R.drawable.ic_theme_system,
			containerColor = if (isSystemDark) darkTileBg else lightTileBg,
			iconColor = if (isSystemDark) darkTileIcon else lightTileIcon,
		),
		ThemeCookieOption(
			choice = ThemeModeChoice.LIGHT,
			label = stringResource(R.string.light),
			icon = R.drawable.ic_theme_light,
			containerColor = lightTileBg,
			iconColor = lightTileIcon,
		),
		ThemeCookieOption(
			choice = ThemeModeChoice.DARK,
			label = stringResource(R.string.dark),
			icon = R.drawable.ic_theme_dark,
			containerColor = darkTileBg,
			iconColor = darkTileIcon,
		),
		ThemeCookieOption(
			choice = ThemeModeChoice.BLACK,
			label = stringResource(R.string.black_dark_theme),
			icon = R.drawable.ic_theme_amoled,
			containerColor = Color.Black,
			iconColor = Color.White,
		),
	)

	SettingsItem(
		title = stringResource(R.string.theme),
		modifier = modifier,
		icon = R.drawable.ic_appearance,
		shape = shape,
		below = {
			val haptic = rememberHapticEffect()
			Row(
				modifier = Modifier.fillMaxWidth(),
				horizontalArrangement = Arrangement.spacedBy(6.dp),
			) {
				options.forEach { option ->
					ThemeCookieTile(
						option = option,
						selected = option.choice == selected,
						onClick = {
							haptic(HapticEffect.CONFIRM)
							onSelected(option.choice)
						},
						modifier = Modifier
							.weight(1f, fill = false)
							.widthIn(max = 104.dp),
					)
				}
			}
		},
	)
}

private data class ThemeCookieOption(
	val choice: ThemeModeChoice,
	val label: String,
	@DrawableRes val icon: Int,
	val containerColor: Color,
	val iconColor: Color,
)

@Composable
private fun ThemeCookieTile(
	option: ThemeCookieOption,
	selected: Boolean,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val cs = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	val cookieShape = MaterialShapes.Cookie9Sided.toShape()
	val interactionSource = remember { MutableInteractionSource() }
	val pressed by interactionSource.collectIsPressedAsState()
	val scale by animateFloatAsState(
		targetValue = when {
			pressed -> 0.92f
			selected -> 1.04f
			else -> 1f
		},
		animationSpec = motion.fastSpatialSpec(),
		label = "themeCookieScale",
	)
	val borderWidth by animateDpAsState(
		targetValue = if (selected) 2.5.dp else 1.dp,
		animationSpec = motion.fastSpatialSpec(),
		label = "themeCookieBorderWidth",
	)
	val borderColor by animateColorAsState(
		targetValue = if (selected) cs.primary else cs.outlineVariant.copy(alpha = 0.65f),
		animationSpec = motion.fastEffectsSpec(),
		label = "themeCookieBorderColor",
	)
	val labelColor by animateColorAsState(
		targetValue = if (selected) cs.primary else cs.onSurfaceVariant,
		animationSpec = motion.fastEffectsSpec(),
		label = "themeCookieLabelColor",
	)
	val centerHolder = remember { arrayOf(Offset.Unspecified) }

	Column(
		modifier = modifier
			.clip(RoundedCornerShape(16.dp))
			.clickable(
				interactionSource = interactionSource,
				indication = LocalIndication.current,
				role = Role.RadioButton,
				onClick = {
					val c = centerHolder[0]
					if (c != Offset.Unspecified) {
						ThemeSwitchCoverActivity.recordRevealOrigin(c.x, c.y)
					}
					onClick()
				},
			)
			.padding(vertical = 8.dp, horizontal = 4.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
	) {
		Box(
			modifier = Modifier
				.size(56.dp)
				.onGloballyPositioned { coords ->
					centerHolder[0] = coords.boundsInWindow().center
				}
				.graphicsLayer {
					scaleX = scale
					scaleY = scale
				}
				.clip(cookieShape)
				.background(option.containerColor)
				.border(borderWidth.coerceAtLeast(1.dp), borderColor, cookieShape),
			contentAlignment = Alignment.Center,
		) {
			Icon(
				painter = painterResource(option.icon),
				contentDescription = null,
				tint = option.iconColor,
				modifier = Modifier.size(24.dp),
			)
		}
		Spacer(Modifier.height(8.dp))
		Text(
			text = option.label,
			style = MaterialTheme.typography.labelMedium,
			fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
			color = labelColor,
			textAlign = TextAlign.Center,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
		)
	}
}

/** List / Detailed list / Grid / Cover only as mini layouts; [labels] in that order. */
@Composable
fun listModePreviewOptions(labels: List<String>): List<PreviewOption> {
	val cover = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)
	val line = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
	val faint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f)
	return listOf(
		PreviewOption(labels[0]) {
			repeat(4) { i ->
				val y = 0.15f + i * 0.19f
				block(cover, 0.14f, y, 0.15f, 0.13f)
				block(line, 0.36f, y + 0.04f, 0.48f, 0.05f)
			}
		},
		PreviewOption(labels[1]) {
			repeat(2) { i ->
				val y = 0.14f + i * 0.4f
				block(cover, 0.14f, y, 0.26f, 0.32f)
				block(line, 0.47f, y + 0.03f, 0.38f, 0.05f)
				block(faint, 0.47f, y + 0.13f, 0.3f, 0.05f)
				block(faint, 0.47f, y + 0.23f, 0.2f, 0.05f)
			}
		},
		PreviewOption(labels[2]) {
			repeat(4) { i ->
				val x = 0.14f + (i % 2) * 0.39f
				val y = 0.12f + (i / 2) * 0.41f
				block(cover, x, y, 0.33f, 0.27f)
				block(line, x, y + 0.3f, 0.24f, 0.04f)
			}
		},
		PreviewOption(labels[3]) {
			repeat(4) { i ->
				block(cover, 0.14f + (i % 2) * 0.39f, 0.12f + (i / 2) * 0.4f, 0.33f, 0.36f)
			}
		},
	)
}
