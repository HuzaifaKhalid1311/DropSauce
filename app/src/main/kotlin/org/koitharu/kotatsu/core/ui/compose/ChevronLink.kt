package org.koitharu.kotatsu.core.ui.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R

/** The "More >" link at the end of a section's title. */
@Composable
fun ChevronLink(
	text: String,
	onClick: () -> Unit,
	color: Color = MaterialTheme.colorScheme.primary,
	height: Dp = 36.dp,
) {
	Row(
		modifier = Modifier
			.height(height)
			.clip(CircleShape)
			.clickable(onClick = onClick)
			.padding(start = 10.dp, end = 4.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(2.dp),
	) {
		Text(
			text = text,
			style = MaterialTheme.typography.labelMedium,
			fontWeight = FontWeight.SemiBold,
			color = color,
			maxLines = 1,
			softWrap = false,
		)
		Icon(
			painter = painterResource(R.drawable.ic_chevron_right),
			contentDescription = null,
			tint = color,
			modifier = Modifier.size(16.dp),
		)
	}
}
