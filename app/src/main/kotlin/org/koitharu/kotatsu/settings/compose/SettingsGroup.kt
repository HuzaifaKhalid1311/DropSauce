package org.koitharu.kotatsu.settings.compose

import androidx.annotation.ArrayRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.core.ui.list.scrollSection

/** Per-position corner radius — 24dp outer edges, 4dp internal seams. */
fun groupItemShape(index: Int, total: Int): Shape = when {
	total <= 1 -> RoundedCornerShape(24.dp)
	index == 0 -> RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
	index == total - 1 -> RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 24.dp, bottomEnd = 24.dp)
	else -> RoundedCornerShape(4.dp)
}

data class GroupItemPosition(val index: Int, val total: Int) {
	val shape: Shape get() = groupItemShape(index, total)
}

class SettingsGroupScope {
	internal val items = mutableListOf<@Composable (GroupItemPosition) -> Unit>()
	fun item(content: @Composable (GroupItemPosition) -> Unit) {
		items += content
	}

	/** The usual on/off row: shows the setting held by [state] and flips it. */
	fun switchItem(
		state: MutableState<Boolean>,
		@StringRes title: Int,
		@DrawableRes icon: Int,
		@StringRes subtitle: Int? = null,
		enabled: Boolean = true,
		main: Boolean = false,
	) = item { pos ->
		SwitchSettingsItem(
			title = stringResource(title),
			subtitle = subtitle?.let { stringResource(it) },
			checked = state.value,
			onCheckedChange = { state.value = it },
			icon = icon,
			shape = pos.shape,
			enabled = enabled,
			main = main,
		)
	}

	/** The usual row that opens a popup to pick one of [entries], stored as the matching one of [values]. */
	fun listItem(
		state: MutableState<String>,
		@StringRes title: Int,
		@DrawableRes icon: Int,
		@ArrayRes entries: Int,
		values: List<String>,
		enabled: Boolean = true,
	) = item { pos ->
		ListSettingsItem(
			title = stringResource(title),
			entries = stringArrayResource(entries).toList(),
			entryValues = values,
			selectedValue = state.value,
			onValueChange = { state.value = it },
			icon = icon,
			shape = pos.shape,
			enabled = enabled,
		)
	}
}

/**
 * Visual container for a stack of settings rows. Children render via [SettingsGroupScope.item]
 * and receive their position so they can pick the right shape. 2dp gaps between items keep the
 * grouped feel without breaking the visual block.
 */
@Composable
fun SettingsGroup(
	modifier: Modifier = Modifier,
	title: String? = null,
	content: SettingsGroupScope.() -> Unit,
) {
	val scope = SettingsGroupScope()
	scope.content()
	Column(modifier = modifier) {
		if (title != null) {
			SettingsGroupTitle(title, Modifier.scrollSection(title))
		}
		val total = scope.items.size
		scope.items.forEachIndexed { i, render ->
			render(GroupItemPosition(index = i, total = total))
			if (i < total - 1) Spacer(Modifier.height(2.dp))
		}
	}
}

/** Empty space above a title that's dropped while it stays at the top of the page. */
internal val SettingsTitleTopGap = 4.dp

@Composable
internal fun SettingsGroupTitle(
	title: String,
	modifier: Modifier = Modifier,
	topPadding: Dp = 8.dp + SettingsTitleTopGap,
) {
	Text(
		text = title,
		style = MaterialTheme.typography.titleSmall,
		fontWeight = FontWeight.SemiBold,
		color = MaterialTheme.colorScheme.primary,
		// Aligned with the title text of icon-less setting rows (12dp card padding)
		modifier = modifier.padding(start = 12.dp, top = topPadding, bottom = 8.dp),
	)
}
