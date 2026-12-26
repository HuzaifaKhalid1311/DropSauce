package org.koitharu.kotatsu.list.ui.sort

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.sheet.SheetContentPadding

/** A sort option row: tapping the active row flips the direction, like Mihon's sort pickers. */
@Composable
internal fun SortRow(
	title: String,
	isSelected: Boolean,
	isAscending: Boolean,
	onClick: () -> Unit,
	hasDirection: Boolean = true,
	@DrawableRes icon: Int = 0,
) {
	val color = if (isSelected) {
		MaterialTheme.colorScheme.primary
	} else {
		MaterialTheme.colorScheme.onSurfaceVariant
	}
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.padding(horizontal = SheetContentPadding)
			.heightIn(min = 56.dp)
			.clip(RoundedCornerShape(16.dp))
			.clickable(onClick = onClick)
			.padding(horizontal = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		if (icon != 0) {
			Icon(
				painter = painterResource(icon),
				contentDescription = null,
				tint = color,
				modifier = Modifier.size(24.dp),
			)
			Spacer(Modifier.size(16.dp))
		}
		Text(
			text = title,
			style = MaterialTheme.typography.bodyLarge,
			color = color,
			maxLines = 2,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier.weight(1f),
		)
		Spacer(Modifier.size(16.dp))
		// The icon keeps its slot when unselected so the labels don't shift as the sort moves.
		// Options without a direction get a check mark instead of the arrow.
		Icon(
			painter = painterResource(if (hasDirection) R.drawable.ic_arrow_up else R.drawable.ic_check),
			contentDescription = null,
			tint = color,
			modifier = Modifier
				.size(24.dp)
				.alpha(if (isSelected) 1f else 0f)
				.rotate(if (isAscending || !hasDirection) 0f else 180f),
		)
	}
}
