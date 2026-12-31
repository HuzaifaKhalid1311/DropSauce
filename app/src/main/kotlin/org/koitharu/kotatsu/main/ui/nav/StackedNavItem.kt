package org.koitharu.kotatsu.main.ui.nav

import android.graphics.Path
import android.view.animation.PathInterpolator
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Badge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import java.text.NumberFormat
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import com.google.android.material.R as materialR

private const val MAX_BADGE_NUMBER = 999

private val PillWidth = 56.dp
private val PillHeight = 32.dp
private val WidePillHeight = 56.dp
private val IconSize = 24.dp

/** From the pill's start edge to the label beside the icon: 16dp, the icon, 8dp. */
private val WideLabelStart = 48.dp
private val WideLabelEnd = 16.dp

/** What a side bar item needs around its label once the label is beside the icon, incl. 20dp to both edges. */
internal val WideItemPadding = WideLabelStart + WideLabelEnd + 40.dp

private val BarItemMaxWidth = 168.dp

/** Material's emphasized easing, the curve its View components use. */
internal val EmphasizedInterpolator = PathInterpolator(
	Path().apply {
		cubicTo(0.05f, 0f, 0.133333f, 0.06f, 0.166666f, 0.4f)
		cubicTo(0.208333f, 0.82f, 0.25f, 1f, 1f, 1f)
	},
)
internal val EmphasizedEasing = Easing(EmphasizedInterpolator::getInterpolation)

private val LegacyBarHeight = 62.dp
private val LegacyBarHeightCompact = 52.dp

/**
 * Full-width navigation bar with softly rounded top corners and a calm Material 3 Expressive
 * in-place active pill (no cross-tab jumping), crisp filled/outlined icons, and compact spacing.
 */
@Composable
internal fun LegacyNavBar(state: NavBarState, modifier: Modifier = Modifier) {
	val items = state.items
	if (items.isEmpty()) return
	val barHeight = if (state.isLabeled) LegacyBarHeight else LegacyBarHeightCompact
	Row(
		modifier = modifier
			.fillMaxWidth()
			.wrapContentWidth()
			.widthIn(max = BarItemMaxWidth * items.size)
			.heightIn(min = barHeight)
			.selectableGroup(),
		verticalAlignment = Alignment.CenterVertically,
	) {
		for (item in items) {
			key(item.id) {
				val selected = item.id == state.selectedId
				LegacyNavItem(
					item = item,
					selected = selected,
					labeled = state.isLabeled,
					barHeight = barHeight,
					onClick = {
						if (selected) {
							state.onItemReselected(item.id)
						} else {
							state.onItemClick(item.id)
						}
					},
					modifier = Modifier.weight(1f),
				)
			}
		}
	}
}

@Composable
private fun LegacyNavItem(
	item: FloatingNavBarItem,
	selected: Boolean,
	labeled: Boolean,
	barHeight: Dp,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	val title = stringResource(item.titleRes)
	val description = navItemDescription(title, item.badgeCount)
	val interactionSource = remember { MutableInteractionSource() }
	val iconColor by animateColorAsState(
		targetValue = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
		animationSpec = motion.fastEffectsSpec(),
		label = "legacyIconColor",
	)
	val labelColor by animateColorAsState(
		targetValue = if (selected) colors.onSurface else colors.onSurfaceVariant,
		animationSpec = motion.fastEffectsSpec(),
		label = "legacyLabelColor",
	)
	val pillProgress by animateFloatAsState(
		targetValue = if (selected) 1f else 0f,
		animationSpec = tween(durationMillis = 320, easing = EmphasizedEasing),
		label = "legacyPill",
	)
	val pillColor = colors.primaryContainer
	NavTooltip(title, modifier) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.heightIn(min = barHeight)
				.selectable(
					selected = selected,
					interactionSource = interactionSource,
					indication = null,
					role = Role.Tab,
					onClick = onClick,
				)
				.semantics { contentDescription = description }
				.padding(
					top = if (labeled) 8.dp else 6.dp,
					bottom = if (labeled) 4.dp else 6.dp,
				),
			horizontalAlignment = Alignment.CenterHorizontally,
			verticalArrangement = Arrangement.Center,
		) {
			Box(
				modifier = Modifier
					.width(PillWidth)
					.height(PillHeight)
					.drawBehind {
						val alpha = (if (selected) pillProgress / 0.25f else (pillProgress - 0.75f) / 0.25f)
							.coerceIn(0f, 1f)
						if (alpha > 0f) {
							val stretch = lerp(0.45f, 1f, pillProgress)
							scale(scaleX = stretch, scaleY = 1f) {
								drawRoundRect(
									color = pillColor,
									alpha = alpha,
									cornerRadius = CornerRadius(size.height / 2f),
								)
							}
						}
					}
					.clip(CircleShape)
					.indication(interactionSource, ripple(color = colors.onPrimaryContainer)),
				contentAlignment = Alignment.Center,
			) {
				Box(Modifier.size(IconSize)) {
					NavIcon(
						resId = item.icon,
						selected = selected,
						tint = { iconColor },
						modifier = Modifier.size(IconSize),
						isFullyAnimated = true,
					)
					if (item.badgeCount != 0) {
						NavBadge(item.badgeCount, isEndFixed = false)
					}
				}
			}
			if (labeled) {
				Text(
					text = title,
					style = MaterialTheme.typography.labelMedium.copy(
						fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
						lineHeight = TextUnit.Unspecified,
					),
					color = labelColor,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
					textAlign = TextAlign.Center,
					modifier = Modifier
						.padding(top = 4.dp, start = 4.dp, end = 4.dp)
						.clearAndSetSemantics { },
				)
			}
		}
	}
}

/**
 * An icon in a pill with its label below: the legacy bar's item and, with a [motion], the side bar's,
 * whose label moves beside the icon as the bar opens.
 */
@Composable
internal fun StackedNavItem(
	item: FloatingNavBarItem,
	selected: Boolean,
	labeled: Boolean,
	minHeight: Dp,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
	motion: NavRailMotion? = null,
	showWideLabel: Boolean = false,
) {
	val colors = MaterialTheme.colorScheme
	val title = stringResource(item.titleRes)
	val description = navItemDescription(title, item.badgeCount)
	val interactionSource = remember { MutableInteractionSource() }
	val iconColor = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant
	val labelColor = if (selected) colors.secondary else colors.onSurfaceVariant
	// The side bar gives its items more room at large font sizes.
	val largeFont = if (motion != null) ((LocalDensity.current.fontScale - 1.3f) / 0.7f).coerceIn(0f, 1f) else 0f

	NavTooltip(title, modifier) {
		Layout(
			content = {
				NavPill(
					selected = selected,
					isRound = motion != null && !labeled,
					interactionSource = interactionSource,
				)
				Box(Modifier.size(IconSize)) {
					NavIcon(
						resId = item.icon,
						selected = selected,
						tint = { iconColor },
						modifier = Modifier.size(IconSize),
						isFullyAnimated = true,
					)
					if (item.badgeCount != 0) {
						NavBadge(item.badgeCount, isEndFixed = showWideLabel)
					}
				}
				// A single line takes the font's own height, as in a TextView.
				Text(
					text = if (labeled) title else "",
					style = MaterialTheme.typography.labelMedium.copy(lineHeight = TextUnit.Unspecified),
					color = labelColor,
					textAlign = TextAlign.Center,
					modifier = Modifier
						.graphicsLayer { alpha = motion?.narrowLabelAlpha ?: 1f }
						.padding(horizontal = if (motion != null) 2.dp else 0.dp)
						.clearAndSetSemantics { },
				)
				if (motion != null && showWideLabel) {
					Text(
						text = title,
						style = MaterialTheme.typography.labelLarge.copy(lineHeight = TextUnit.Unspecified),
						color = labelColor,
						modifier = Modifier
							.graphicsLayer {
								alpha = motion.wideLabelAlpha
								translationX = motion.wideLabelShift
							}
							.clearAndSetSemantics { },
					)
				}
			},
			modifier = Modifier
				.fillMaxWidth()
				.selectable(
					selected = selected,
					interactionSource = interactionSource,
					indication = null,
					role = Role.Tab,
					onClick = onClick,
				)
				.semantics { contentDescription = description },
		) { measurables, constraints ->
			val expansion = motion?.expansion ?: 0f
			val cellWidth = min(
				constraints.maxWidth,
				(if (motion != null) NavRailCollapsedWidth else BarItemMaxWidth).roundToPx(),
			)
			val loose = Constraints(maxWidth = cellWidth)
			val iconSize = IconSize.roundToPx()
			val narrowPillWidth = min(PillWidth.roundToPx(), cellWidth - 8.dp.roundToPx()).coerceAtLeast(0)
			val narrowPillHeight = if (motion != null && !labeled) narrowPillWidth else PillHeight.roundToPx()
			val paddingTop = lerp(6.dp.toPx(), 12.dp.toPx(), largeFont).roundToInt()
			val paddingBottom = lerp(6.dp.toPx(), 20.dp.toPx(), largeFont).roundToInt()
			val labelGap = 4.dp.roundToPx()

			val narrowLabel = measurables[2].measure(loose)
			val narrowHeight = max(
				minHeight.roundToPx(),
				paddingTop + narrowPillHeight +
					if (labeled) labelGap + narrowLabel.height + paddingBottom else paddingTop,
			)
			val wideLabel = measurables.getOrNull(3)?.measure(
				Constraints(maxWidth = (NavRailMaxWidth - WideItemPadding).roundToPx()),
			)
			val widePillWidth = (WideLabelStart + WideLabelEnd).roundToPx() + (wideLabel?.width ?: 0)
			val widePillHeight = max(WidePillHeight.roundToPx(), 32.dp.roundToPx() + (wideLabel?.height ?: 0))

			val pillWidth = lerp(narrowPillWidth, widePillWidth, expansion).coerceAtLeast(0)
			val pillHeight = lerp(narrowPillHeight, widePillHeight, expansion).coerceAtLeast(0)
			val pill = measurables[0].measure(Constraints.fixed(pillWidth, pillHeight))
			val icon = measurables[1].measure(Constraints())

			// The legacy bar's items sit too close to its top edge, so they are drawn a little lower
			// without making the bar taller.
			val top = lerp(paddingTop, 0, expansion) + if (motion == null && labeled) 8.dp.roundToPx() else 0
			val start = (cellWidth - narrowPillWidth) / 2
			val iconStart = start + (narrowPillWidth - iconSize) / 2
			val height = lerp(narrowHeight, widePillHeight, expansion).coerceAtLeast(0)
			layout(max(constraints.minWidth, cellWidth), height) {
				pill.placeRelative(start, top)
				icon.placeRelative(iconStart, top + (pillHeight - iconSize) / 2)
				if (labeled) {
					narrowLabel.placeRelative((cellWidth - narrowLabel.width) / 2, top + pillHeight + labelGap)
				}
				wideLabel?.placeRelative(
					start + WideLabelStart.roundToPx(),
					top + (pillHeight - wideLabel.height) / 2,
				)
			}
		}
	}
}

/** Shows [text] on a long press or under the mouse, as a view's tooltip does. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NavTooltip(
	text: String,
	modifier: Modifier = Modifier,
	enabled: Boolean = true,
	content: @Composable () -> Unit,
) {
	// TooltipBox puts its modifier on an inner box, where a weight would do nothing.
	Box(modifier) {
		TooltipBox(
			positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
			tooltip = { PlainTooltip { Text(text) } },
			state = rememberTooltipState(),
			enableUserInput = enabled,
			content = content,
		)
	}
}

/** The selected item's background; it also shows the touch feedback of the whole item. */
@Composable
private fun NavPill(selected: Boolean, isRound: Boolean, interactionSource: MutableInteractionSource) {
	val color = MaterialTheme.colorScheme.secondaryContainer
	val progress by animateFloatAsState(
		targetValue = if (selected) 1f else 0f,
		animationSpec = tween(durationMillis = 500, easing = EmphasizedEasing),
		label = "navPill",
	)
	Box(
		Modifier
			.drawBehind {
				// Appears in the first fifth of the way in and is gone in the first fifth of the way out.
				val alpha = (if (selected) progress / 0.2f else (progress - 0.8f) / 0.2f).coerceIn(0f, 1f)
				if (alpha > 0f) {
					val stretch = lerp(0.4f, 1f, progress)
					scale(scaleX = stretch, scaleY = if (isRound) stretch else 1f) {
						drawRoundRect(color, alpha = alpha, cornerRadius = CornerRadius(size.minDimension / 2f))
					}
				}
			}
			.clip(CircleShape)
			.indication(interactionSource, ripple(color = MaterialTheme.colorScheme.onSecondaryContainer)),
	)
}

/** Sits on the icon's top end corner. With [isEndFixed] a long number grows towards the icon. */
@Composable
private fun NavBadge(count: Int, isEndFixed: Boolean) {
	val position = Modifier.layout { measurable, _ ->
		val badge = measurable.measure(Constraints())
		val iconSize = IconSize.roundToPx()
		val x = when {
			count < 0 -> iconSize - badge.width
			isEndFixed -> iconSize + 4.dp.roundToPx() - badge.width
			else -> iconSize - 12.dp.roundToPx()
		}
		val y = if (count < 0) 0 else 14.dp.roundToPx() - badge.height
		layout(iconSize, iconSize) {
			badge.place(if (layoutDirection == LayoutDirection.Rtl) iconSize - x - badge.width else x, y)
		}
	}
	if (count < 0) {
		Badge(position)
	} else {
		val text = remember(count) {
			NumberFormat.getInstance().format(min(count, MAX_BADGE_NUMBER)) + if (count > MAX_BADGE_NUMBER) "+" else ""
		}
		Badge(position.clearAndSetSemantics { }) { Text(text) }
	}
}

@Composable
private fun navItemDescription(title: String, badgeCount: Int): String {
	if (badgeCount == 0) return title
	val badge = when {
		badgeCount < 0 -> stringResource(materialR.string.mtrl_badge_numberless_content_description)
		badgeCount > MAX_BADGE_NUMBER ->
			stringResource(materialR.string.mtrl_exceed_max_badge_number_content_description, MAX_BADGE_NUMBER)

		else -> pluralStringResource(materialR.plurals.mtrl_badge_content_description, badgeCount, badgeCount)
	}
	return "$title, $badge"
}
