package org.koitharu.kotatsu.search.ui

import android.graphics.Rect
import android.view.View
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.core.ui.compose.windowBounds
import org.koitharu.kotatsu.core.ui.topbar.TitleMargin
import org.koitharu.kotatsu.core.ui.topbar.TopBarState
import kotlin.math.min
import kotlin.math.roundToInt

private const val SORT_BUTTON_MAX_WIDTH_FRACTION = 0.45f
private val EdgeMargin = 10.dp

// From the end of the title to the text of the language, and around that text
private val LanguageGap = 18.dp
private val LanguagePadding = 6.dp

/** What the sort button says. [hasBadge] puts a dot on it: a filter is applied. */
@Immutable
data class SortButtonState(
	val title: String,
	@DrawableRes val icon: Int,
	val hasBadge: Boolean,
)

/**
 * Beside the big title of a source, on its baseline: the active language right after the name (on a line of its
 * own when it doesn't fit there) and the sort order at the end. Tells [bar] how much room they leave the title.
 */
@Composable
fun MangaListTitleButtons(
	bar: TopBarState,
	language: String?,
	sort: SortButtonState?,
	onLanguageClick: (View, Rect) -> Unit,
	onSortClick: () -> Unit,
) {
	// Of the whole window, also when the bar shares it with the preview
	val sortMaxWidth = (LocalWindowInfo.current.containerSize.width * SORT_BUTTON_MAX_WIDTH_FRACTION).roundToInt()
	Layout(
		content = {
			Box { if (!language.isNullOrEmpty()) LanguageButton(language, onLanguageClick) }
			Box { sort?.let { SortButton(it, onSortClick) } }
		},
	) { measurables, constraints ->
		val width = constraints.maxWidth
		val height = constraints.maxHeight
		val edge = EdgeMargin.roundToPx()
		val gap = LanguageGap.roundToPx() - LanguagePadding.roundToPx()
		val room = (width - edge * 2).coerceAtLeast(0)
		val sortButton = measurables[1].measure(Constraints(maxWidth = min(sortMaxWidth, room)))
		val languageButton = measurables[0].measure(Constraints(maxWidth = room - sortButton.width))
		bar.titleEndMargin = (sortButton.width + edge * 2).toDp()
		bar.titleTrailingWidth = if (languageButton.width > 0) {
			gap + languageButton.width - LanguagePadding.roundToPx() // up to the end of its text
		} else {
			0
		}
		// At the bottom, or as far below it as it takes to put the label on the title's baseline
		fun top(button: Placeable) =
			height - min(button.height, button[FirstBaseline] + TitleMargin.roundToPx())
		layout(width, height) {
			if (sortButton.width > 0) {
				sortButton.placeRelative(width - edge - sortButton.width, top(sortButton))
			}
			if (languageButton.width > 0) {
				val start = if (bar.titleBottomSpace == 0.dp) bar.titleEnd + gap else edge
				languageButton.placeRelative(start, top(languageButton))
			}
		}
	}
}

@Composable
private fun LanguageButton(language: String, onClick: (View, Rect) -> Unit) {
	val view = LocalView.current
	val coordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
	TitleButton(
		text = language,
		inset = 11.dp,
		horizontalPadding = LanguagePadding,
		modifier = Modifier.onPlaced { coordinates[0] = it },
		onClick = { onClick(view, coordinates[0].windowBounds()) },
	)
}

@Composable
private fun SortButton(state: SortButtonState, onClick: () -> Unit) {
	Box {
		TitleButton(text = state.title, icon = state.icon, inset = 4.dp, horizontalPadding = 16.dp, onClick = onClick)
		if (state.hasBadge) {
			Box(
				Modifier
					.align(Alignment.TopEnd)
					.size(6.dp)
					.background(MaterialTheme.colorScheme.error, CircleShape),
			)
		}
	}
}

/** Material's text button, [inset] smaller than what can be tapped. */
@Composable
private fun TitleButton(
	text: String,
	inset: Dp,
	horizontalPadding: Dp,
	modifier: Modifier = Modifier,
	@DrawableRes icon: Int = 0,
	onClick: () -> Unit,
) {
	val interactionSource = remember { MutableInteractionSource() }
	val color = MaterialTheme.colorScheme.primary
	Row(
		horizontalArrangement = Arrangement.spacedBy(8.dp),
		verticalAlignment = Alignment.CenterVertically,
		modifier = modifier
			.heightIn(min = 48.dp)
			.clickable(interactionSource, indication = null, role = Role.Button, onClick = onClick)
			.padding(vertical = inset)
			.clip(CircleShape)
			.indication(interactionSource, ripple(color = color))
			.padding(horizontal = horizontalPadding),
	) {
		if (icon != 0) {
			Icon(painterResource(icon), contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
		}
		Text(
			text = text,
			style = MaterialTheme.typography.labelLarge,
			color = color,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
		)
	}
}
