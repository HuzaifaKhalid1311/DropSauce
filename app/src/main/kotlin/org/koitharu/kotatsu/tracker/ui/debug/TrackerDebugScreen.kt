package org.koitharu.kotatsu.tracker.ui.debug

import android.text.format.DateUtils
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toDrawable
import coil3.ImageLoader
import coil3.asImage
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.error
import coil3.request.fallback
import coil3.request.placeholder
import coil3.request.transformations
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.os.NetworkState
import org.koitharu.kotatsu.core.ui.image.AnimatedPlaceholderDrawable
import org.koitharu.kotatsu.core.ui.image.TrimTransformation
import org.koitharu.kotatsu.core.ui.list.fastscroll.ScrollbarBox
import org.koitharu.kotatsu.core.util.ext.coverCrossfade
import org.koitharu.kotatsu.core.util.ext.isNetworkError
import org.koitharu.kotatsu.core.util.ext.mangaExtra
import org.koitharu.kotatsu.core.util.ext.stableMangaCoverKey
import org.koitharu.kotatsu.image.ui.getShortMessage
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.tracker.data.TrackEntity

private val CoverSize = 44.dp

/** Keeps the full line height around single lines too, so rows are as tall as their text says. */
private val FullLineHeight = LineHeightStyle(LineHeightStyle.Alignment.Proportional, LineHeightStyle.Trim.None)

@Composable
internal fun TrackerDebugScreen(
	items: List<TrackDebugItem>,
	imageLoader: ImageLoader,
	networkState: NetworkState,
	bottomInset: Dp,
	onItemClick: (TrackDebugItem) -> Unit,
) {
	val listState = rememberLazyListState()
	ScrollbarBox(listState, Modifier.fillMaxSize()) {
		LazyColumn(
			state = listState,
			contentPadding = PaddingValues(top = 8.dp, bottom = bottomInset),
			modifier = Modifier
				.fillMaxSize()
				.nestedScroll(rememberNestedScrollInteropConnection()),
		) {
			// One track per manga id; the same title listed twice comes from two sources.
			items(items, key = { it.manga.id }) { item ->
				TrackRow(
					item = item,
					imageLoader = imageLoader,
					networkState = networkState,
					onClick = { onItemClick(item) },
					modifier = Modifier.animateItem(),
				)
			}
		}
	}
}

@Composable
private fun TrackRow(
	item: TrackDebugItem,
	imageLoader: ImageLoader,
	networkState: NetworkState,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val typography = MaterialTheme.typography
	val interactionSource = remember { MutableInteractionSource() }
	val checkTime = remember(item) {
		item.lastCheckTime?.let {
			DateUtils.getRelativeDateTimeString(
				context,
				it.toEpochMilli(),
				DateUtils.MINUTE_IN_MILLIS,
				DateUtils.WEEK_IN_MILLIS,
				0,
			).toString()
		}
	} ?: stringResource(R.string.never)
	val isFailed = item.lastResult == TrackEntity.RESULT_FAILED
	val note = if (isFailed) {
		item.lastError ?: stringResource(R.string.error)
	} else {
		item.skipReasonRes?.let { stringResource(it) }
	}

	// The whole row takes the tap, the press highlight is inset from its edges.
	Box(modifier.clickable(interactionSource, indication = null, onClick = onClick)) {
		Box(
			Modifier
				.matchParentSize()
				.padding(2.dp)
				.clip(RoundedCornerShape(dimensionResource(R.dimen.list_selector_corner)))
				.indication(interactionSource, LocalIndication.current),
		)
		Row(
			Modifier
				.fillMaxWidth()
				.heightIn(min = 72.dp)
				.padding(start = 12.dp, top = 16.dp, end = 8.dp),
		) {
			TrackCover(item.manga, imageLoader, networkState)
			Column(Modifier.padding(start = 16.dp, bottom = 16.dp)) {
				Row(verticalAlignment = Alignment.CenterVertically) {
					if (item.newChapters > 0) {
						Icon(
							painter = painterResource(R.drawable.ic_new),
							contentDescription = null,
							tint = colors.error,
							modifier = Modifier
								.padding(end = 8.dp)
								.size(8.dp),
						)
					}
					Text(
						text = item.manga.title,
						style = typography.titleSmall.copy(lineHeightStyle = FullLineHeight),
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
					)
				}
				Text(
					text = buildAnnotatedString {
						append(checkTime)
						if (note != null) {
							append(" - ")
							withStyle(
								SpanStyle(
									color = if (isFailed) colors.error else colors.outline,
									fontWeight = FontWeight.Bold,
								),
							) {
								append(note)
							}
						}
					},
					style = typography.bodySmall.copy(lineHeightStyle = FullLineHeight),
					color = colors.onSurfaceVariant,
					modifier = Modifier.padding(top = 2.dp),
				)
			}
		}
	}
}

/** Says why a cover is missing, and loads it again once the network is back. */
@Composable
private fun TrackCover(manga: Manga, imageLoader: ImageLoader, networkState: NetworkState) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val sizePx = with(LocalDensity.current) { CoverSize.roundToPx() }
	var isOffline by remember { mutableStateOf(false) }
	var errorText by remember { mutableStateOf<String?>(null) }
	var retries by remember { mutableIntStateOf(0) }
	LaunchedEffect(isOffline) {
		if (isOffline) {
			networkState.awaitForConnection()
			isOffline = false
			retries++
		}
	}
	Box(contentAlignment = Alignment.Center) {
		key(retries) {
			AsyncImage(
				model = remember(manga.id, manga.coverUrl, sizePx) {
					ImageRequest.Builder(context)
						.data(manga.coverUrl)
						.size(sizePx)
						.mangaExtra(manga)
						.stableMangaCoverKey(manga, manga.coverUrl)
						.transformations(TrimTransformation())
						.placeholder(AnimatedPlaceholderDrawable(context).asImage())
						.error(
							ColorUtils.blendARGB(colors.errorContainer.toArgb(), colors.surface.toArgb(), 0.25f)
								.toDrawable().asImage(),
						)
						.fallback(colors.surfaceContainer.toArgb().toDrawable().asImage())
						.coverCrossfade(context)
						.build()
				},
				imageLoader = imageLoader,
				contentDescription = null,
				contentScale = ContentScale.Crop,
				onLoading = {
					isOffline = false
					errorText = null
				},
				onError = {
					val error = it.result.throwable
					isOffline = error.isNetworkError() && !networkState.isOnline()
					errorText = if (isOffline) null else error.getShortMessage()
				},
				modifier = Modifier
					.size(CoverSize)
					.clip(RoundedCornerShape(8.dp)),
			)
		}
		if (isOffline) {
			Icon(
				painter = painterResource(R.drawable.ic_offline),
				contentDescription = null,
				tint = colorResource(R.color.dim_lite),
			)
		}
		errorText?.let {
			Text(
				text = it,
				style = MaterialTheme.typography.titleSmall,
				modifier = Modifier.clearAndSetSemantics { },
			)
		}
	}
}
