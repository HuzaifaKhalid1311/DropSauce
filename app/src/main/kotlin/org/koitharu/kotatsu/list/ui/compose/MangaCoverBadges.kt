package org.koitharu.kotatsu.list.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.integerResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.ProgressIndicatorMode
import org.koitharu.kotatsu.core.ui.compose.RollingNumber
import org.koitharu.kotatsu.list.domain.ReadingProgress
import kotlin.math.max
import kotlin.math.roundToInt

private val FrostedScrim = Color(0x99000000)

/**
 * Mirrors `CoverCornersLayout`: places the favourite/saved pill at top-start and the end stack
 * (progress / new-chapters counter) at top-end when they fit side by side, and drops the status
 * pill below the end column on narrow covers so badges never collide.
 */
@Composable
fun CoverTopOverlays(
	isSaved: Boolean,
	isFavorite: Boolean,
	progress: ReadingProgress?,
	counter: Int,
	isSmall: Boolean,
) {
	val hasStart = isSaved || isFavorite
	val hasProgress = progress != null && progress.isValid()
	val hasEnd = hasProgress || counter > 0
	if (!hasStart && !hasEnd) return

	val pad = dimensionResource(R.dimen.card_indicator_offset)
	Layout(
		content = {
			Box {
				if (hasStart) {
					MangaStatusPill(isSaved = isSaved, isFavorite = isFavorite, isSmall = isSmall)
				}
			}
			Box {
				if (hasEnd) {
					Column(
						horizontalAlignment = Alignment.End,
						verticalArrangement = Arrangement.spacedBy(4.dp),
					) {
						if (hasProgress) {
							ReadingProgressPill(progress = progress, isSmall = isSmall)
						}
						if (counter > 0) {
							NewChaptersBadge(counter = counter, isSmall = isSmall)
						}
					}
				}
			}
		},
		modifier = Modifier
			.fillMaxWidth()
			.padding(pad),
	) { measurables, constraints ->
		val gapPx = 4.dp.roundToPx()
		val childConstraints = Constraints(minWidth = 0, maxWidth = constraints.maxWidth)
		val startPlaceable = measurables[0].measure(childConstraints)
		val endPlaceable = measurables[1].measure(childConstraints)
		val sideBySide = !hasStart || !hasEnd || (startPlaceable.width + gapPx + endPlaceable.width <= constraints.maxWidth)
		val totalHeight = if (sideBySide) {
			max(startPlaceable.height, endPlaceable.height)
		} else {
			endPlaceable.height + gapPx + startPlaceable.height
		}
		layout(constraints.maxWidth, totalHeight) {
			if (hasEnd) {
				endPlaceable.placeRelative(constraints.maxWidth - endPlaceable.width, 0)
			}
			if (hasStart) {
				if (sideBySide) {
					startPlaceable.placeRelative(0, 0)
				} else {
					startPlaceable.placeRelative(
						constraints.maxWidth - startPlaceable.width,
						endPlaceable.height + gapPx,
					)
				}
			}
		}
	}
}

/**
 * Mirrors `IconsView`: frosted capsule matching [ReadingProgressPill] height, holding the
 * favourite heart and/or saved storage icon. Stays a clean circle when only one icon is shown.
 */
@Composable
fun MangaStatusPill(
	isSaved: Boolean,
	isFavorite: Boolean,
	isSmall: Boolean,
	modifier: Modifier = Modifier,
) {
	if (!isSaved && !isFavorite) return
	val savedColor = colorResource(R.color.list_badge_saved)
	val favouriteColor = colorResource(R.color.list_badge_favourite)
	val pillHeight = if (isSmall) 20.dp else 24.dp
	val iconSize = if (isSmall) 12.dp else 14.dp
	val bothShown = isSaved && isFavorite

	Row(
		modifier = modifier
			.defaultMinSize(minWidth = pillHeight)
			.height(pillHeight)
			.background(FrostedScrim, CircleShape)
			.then(if (bothShown) Modifier.padding(horizontal = if (isSmall) 5.dp else 6.dp) else Modifier),
		horizontalArrangement = Arrangement.spacedBy(if (isSmall) 3.dp else 4.dp, Alignment.CenterHorizontally),
		verticalAlignment = Alignment.CenterVertically,
	) {
		if (isFavorite) {
			Icon(
				painter = painterResource(R.drawable.ic_heart),
				contentDescription = null,
				tint = favouriteColor,
				modifier = Modifier.size(iconSize),
			)
		}
		if (isSaved) {
			Icon(
				painter = painterResource(R.drawable.ic_storage_filled),
				contentDescription = null,
				tint = savedColor,
				modifier = Modifier.size(iconSize),
			)
		}
	}
}

@Composable
fun ReadingProgressPill(
	progress: ReadingProgress,
	isSmall: Boolean,
	modifier: Modifier = Modifier,
) {
	val isCompleted = progress.isCompleted() || (
		progress.mode == ProgressIndicatorMode.CHAPTERS_READ &&
			progress.totalChapters > 0 &&
			(progress.percent * progress.totalChapters).roundToInt() >= progress.totalChapters
		)
	val pillHeight = if (isSmall) 20.dp else 24.dp

	if (isCompleted) {
		Box(
			modifier = modifier
				.size(pillHeight)
				.background(FrostedScrim, CircleShape),
			contentAlignment = Alignment.Center,
		) {
			Icon(
				painter = painterResource(R.drawable.ic_check),
				contentDescription = null,
				tint = Color.White,
				modifier = Modifier.size(if (isSmall) 13.dp else 15.dp),
			)
		}
		return
	}

	val label = when (progress.mode) {
		ProgressIndicatorMode.NONE -> ""
		ProgressIndicatorMode.PERCENT_READ -> stringResource(
			R.string.percent_string_pattern,
			ReadingProgress.percentToString(progress.percent),
		)

		ProgressIndicatorMode.CHAPTERS_READ -> {
			val read = (progress.percent * progress.totalChapters).roundToInt()
			"$read/${progress.totalChapters}"
		}
	}
	if (label.isEmpty()) return

	Box(
		modifier = modifier
			.height(pillHeight)
			.background(FrostedScrim, CircleShape)
			.padding(horizontal = if (isSmall) 7.dp else 8.dp),
		contentAlignment = Alignment.Center,
	) {
		Text(
			text = label,
			style = MaterialTheme.typography.labelSmall.copy(
				fontSize = if (isSmall) 10.sp else 11.5.sp,
				lineHeight = if (isSmall) 12.sp else 14.sp,
				fontWeight = FontWeight.Bold,
				fontFeatureSettings = "tnum",
			),
			color = Color.White,
			maxLines = 1,
			softWrap = false,
		)
	}
}

@Composable
fun NewChaptersBadge(
	counter: Int,
	isSmall: Boolean,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	val maxChars = integerResource(R.integer.manga_badge_max_character_count)
	val formatted = remember(counter, maxChars) {
		val raw = counter.toString()
		if (raw.length > maxChars) {
			buildString(maxChars) {
				repeat((maxChars - 1).coerceAtLeast(1)) { append('9') }
				append('+')
			}
		} else {
			raw
		}
	}
	Box(
		modifier = modifier
			.defaultMinSize(
				minWidth = if (isSmall) 18.dp else 20.dp,
				minHeight = if (isSmall) 18.dp else 20.dp,
			)
			.background(colors.error, CircleShape)
			.padding(horizontal = if (isSmall) 5.dp else 6.dp, vertical = 1.dp),
		contentAlignment = Alignment.Center,
	) {
		RollingNumber(
			value = counter,
			text = formatted,
			style = MaterialTheme.typography.labelSmall.copy(
				fontSize = if (isSmall) 10.sp else 11.sp,
				lineHeight = if (isSmall) 12.sp else 14.sp,
				fontFeatureSettings = "tnum",
			),
			fontWeight = FontWeight.Bold,
			color = colors.onError,
		)
	}
}
