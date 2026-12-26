package org.koitharu.kotatsu.settings.storage.directories

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.ui.util.RoundedTopShape
import org.koitharu.kotatsu.core.util.FileSize
import java.io.File

@Composable
internal fun MangaDirectoriesScreen(
	items: List<DirectoryConfigModel>,
	isLoading: Boolean,
	bottomInset: Dp,
	onRemoveClick: (File) -> Unit,
	onAddClick: () -> Unit,
) {
	val listState = rememberLazyListState()
	val tileCorner = dimensionResource(R.dimen.tile_corner)

	var fabExpanded by remember { mutableStateOf(true) }
	LaunchedEffect(listState) {
		var prevIndex = 0
		var prevOffset = 0
		snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
			.collect { (index, offset) ->
				fabExpanded = when {
					index == 0 && offset == 0 -> true
					index != prevIndex -> index < prevIndex
					else -> offset <= prevOffset
				}
				prevIndex = index
				prevOffset = offset
			}
	}

	Box(Modifier.fillMaxSize()) {
		if (isLoading && items.isEmpty()) {
			LoadingIndicator(
				modifier = Modifier
					.align(Alignment.Center)
					.padding(bottom = bottomInset),
			)
		} else {
			LazyColumn(
				state = listState,
				contentPadding = PaddingValues(top = 8.dp, bottom = bottomInset + 88.dp),
				verticalArrangement = Arrangement.spacedBy(10.dp),
				modifier = Modifier
					.fillMaxSize()
					.clip(RoundedTopShape(radius = tileCorner, startInset = ListMarginStart, endInset = ListMarginEnd))
					.nestedScroll(rememberNestedScrollInteropConnection()),
			) {
				items(
					items = items,
					key = { it.path.absolutePath },
				) { item ->
					DirectoryCard(
						item = item,
						onRemoveClick = { onRemoveClick(item.path) },
						modifier = Modifier
							.padding(start = ListMarginStart, end = ListMarginEnd)
							.animateItem(),
					)
				}
			}
		}

		AnimatedVisibility(
			visible = isLoading && items.isNotEmpty(),
			enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()),
			exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
			modifier = Modifier.align(Alignment.TopCenter),
		) {
			LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
		}

		ExtendedFloatingActionButton(
			onClick = onAddClick,
			expanded = fabExpanded,
			icon = {
				Icon(
					painter = painterResource(R.drawable.ic_add),
					contentDescription = if (fabExpanded) null else stringResource(R.string.pick_custom_directory),
				)
			},
			text = { Text(stringResource(R.string.add)) },
			modifier = Modifier
				.align(Alignment.BottomEnd)
				.padding(end = 16.dp, bottom = bottomInset + 16.dp),
		)
	}
}

@Composable
private fun DirectoryCard(
	item: DirectoryConfigModel,
	onRemoveClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val wide = LocalConfiguration.current.screenWidthDp >= 600
	val tileCorner = dimensionResource(R.dimen.tile_corner)
	val cardPad = if (wide) 16.dp else 14.dp

	val usageProgress = remember(item.size, item.available) {
		if (item.available > 0L) {
			(item.size.toDouble() / item.available.toDouble()).toFloat().coerceIn(0f, 1f)
		} else {
			0f
		}
	}
	val availableText = remember(context, item.available) {
		context.getString(R.string.available_pattern, FileSize.BYTES.format(context, item.available))
	}

	Column(
		modifier = modifier
			.fillMaxWidth()
			.clip(RoundedCornerShape(tileCorner))
			.background(colors.surfaceContainerHigh)
			.padding(cardPad),
	) {
		Row(
			modifier = Modifier.fillMaxWidth(),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Box(
				modifier = Modifier
					.size(40.dp)
					.clip(RoundedCornerShape(12.dp))
					.background(if (item.isDefault) colors.primaryContainer else colors.surfaceContainerHighest),
				contentAlignment = Alignment.Center,
			) {
				Icon(
					painter = painterResource(if (item.isAppPrivate) R.drawable.ic_storage else R.drawable.ic_folder_file),
					contentDescription = null,
					tint = if (item.isDefault) colors.onPrimaryContainer else colors.onSurfaceVariant,
					modifier = Modifier.size(22.dp),
				)
			}
			Column(
				modifier = Modifier
					.weight(1f)
					.padding(start = 12.dp),
			) {
				Text(
					text = item.title,
					style = MaterialTheme.typography.titleMedium,
					fontWeight = FontWeight.SemiBold,
					color = colors.onSurface,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
				Spacer(Modifier.height(2.dp))
				Text(
					text = item.path.absolutePath,
					style = MaterialTheme.typography.bodySmall,
					color = colors.onSurfaceVariant,
					maxLines = 3,
					overflow = TextOverflow.Ellipsis,
				)
			}
		}

		Spacer(Modifier.height(14.dp))

		Row(
			modifier = Modifier.fillMaxWidth(),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(
				text = availableText,
				style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
				color = colors.onSurfaceVariant,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier
					.weight(1f)
					.padding(end = 12.dp),
			)
			LinearProgressIndicator(
				progress = { usageProgress },
				color = colors.primary,
				trackColor = colors.surfaceContainerLowest,
				strokeCap = StrokeCap.Round,
				modifier = Modifier
					.width(if (wide) 180.dp else 140.dp)
					.height(8.dp),
			)
		}

		if (item.isDefault || !item.isAccessible || item.isAppPrivate) {
			Spacer(Modifier.height(10.dp))
			Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
				if (item.isDefault) {
					Text(
						text = stringResource(R.string.download_default_directory),
						style = MaterialTheme.typography.bodySmall,
						fontWeight = FontWeight.SemiBold,
						color = colors.primary,
					)
				}
				if (!item.isAccessible) {
					Text(
						text = stringResource(R.string.no_write_permission_to_file),
						style = MaterialTheme.typography.bodySmall,
						fontWeight = FontWeight.Medium,
						color = colors.error,
					)
				}
				if (item.isAppPrivate) {
					Text(
						text = stringResource(R.string.private_app_directory_warning),
						style = MaterialTheme.typography.bodySmall,
						color = colors.onSurfaceVariant,
					)
				}
			}
		}

		if (!item.isAppPrivate) {
			Spacer(Modifier.height(10.dp))
			Row(
				modifier = Modifier.fillMaxWidth(),
				horizontalArrangement = Arrangement.End,
			) {
				OutlinedButton(
					onClick = onRemoveClick,
					enabled = !item.isDefault,
					shape = CircleShape,
					border = BorderStroke(
						1.dp,
						if (item.isDefault) colors.outlineVariant.copy(alpha = 0.4f) else colors.outlineVariant,
					),
					colors = ButtonDefaults.outlinedButtonColors(
						contentColor = colors.error,
						disabledContentColor = colors.onSurfaceVariant.copy(alpha = 0.38f),
					),
					contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
					modifier = Modifier.height(38.dp),
				) {
					Icon(
						painter = painterResource(R.drawable.ic_delete),
						contentDescription = null,
						modifier = Modifier.size(18.dp),
					)
					Spacer(Modifier.width(6.dp))
					Text(
						text = stringResource(R.string.remove),
						style = MaterialTheme.typography.labelLarge,
					)
				}
			}
		}
	}
}
