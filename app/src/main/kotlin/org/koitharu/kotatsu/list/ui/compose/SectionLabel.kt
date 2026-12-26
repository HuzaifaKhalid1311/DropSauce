package org.koitharu.kotatsu.list.ui.compose

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Space between the last card of a section and the [SectionLabel] of the next one. */
internal val SectionTopGap = 10.dp

/** Date label above a block of cards in Downloads, Feed and History; its sides line up with the cards. */
@Composable
internal fun SectionLabel(
	title: String,
	modifier: Modifier = Modifier,
	color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
	topPadding: Dp = 8.dp,
) {
	Text(
		text = title,
		style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
		fontWeight = FontWeight.SemiBold,
		color = color,
		maxLines = 1,
		overflow = TextOverflow.Ellipsis,
		modifier = modifier
			.fillMaxWidth()
			.padding(start = 12.dp, end = 8.dp, top = topPadding, bottom = 8.dp)
			.semantics { heading() },
	)
}
