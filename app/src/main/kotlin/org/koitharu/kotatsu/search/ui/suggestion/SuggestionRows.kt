package org.koitharu.kotatsu.search.ui.suggestion

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.getSummary
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.ui.compose.RowActionButton
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.ui.widgets.ChipsView
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.coverCrossfade
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.core.util.ext.stableMangaCoverKey
import org.koitharu.kotatsu.list.ui.compose.CardJoinedGap
import org.koitharu.kotatsu.list.ui.compose.ExpressiveQuickFilterRow
import org.koitharu.kotatsu.list.ui.compose.MangaCompactCard
import org.koitharu.kotatsu.list.ui.compose.MangaItemActions
import org.koitharu.kotatsu.list.ui.compose.joinedRowShape
import org.koitharu.kotatsu.list.ui.model.MangaCompactListModel
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.search.ui.SearchSectionHeader
import org.koitharu.kotatsu.search.ui.SourceFavicon

private val SuggestionCoverWidth = 104.dp
private val SuggestionCoverAspectRatio = 13f / 18f
private val JoinedListRowMinHeight = 56.dp

@Composable
internal fun DirectLinkBanner(
	url: String,
	isLoading: Boolean,
	onClick: () -> Unit,
) {
	val colors = MaterialTheme.colorScheme
	Surface(
		onClick = onClick,
		shape = RoundedCornerShape(22.dp),
		color = colors.primaryContainer,
		contentColor = colors.onPrimaryContainer,
		modifier = Modifier.fillMaxWidth(),
	) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 14.dp, vertical = 12.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(12.dp),
		) {
			Box(
				modifier = Modifier
					.size(40.dp)
					.background(colors.primary, CircleShape),
				contentAlignment = Alignment.Center,
			) {
				if (isLoading) {
					LoadingIndicator(color = colors.onPrimary, modifier = Modifier.size(28.dp))
				} else {
					Icon(
						painter = painterResource(R.drawable.ic_link),
						contentDescription = null,
						tint = colors.onPrimary,
						modifier = Modifier.size(20.dp),
					)
				}
			}
			Column(modifier = Modifier.weight(1f)) {
				Text(
					text = stringResource(if (isLoading) R.string.loading_ else R.string.open_link),
					style = MaterialTheme.typography.titleSmall,
					fontWeight = FontWeight.SemiBold,
					color = colors.onPrimaryContainer,
				)
				Text(
					text = url,
					style = MaterialTheme.typography.bodySmall,
					color = colors.onPrimaryContainer.copy(alpha = 0.8f),
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
			Icon(
				painter = painterResource(R.drawable.ic_chevron_right),
				contentDescription = null,
				tint = colors.onPrimaryContainer,
				modifier = Modifier.size(20.dp),
			)
		}
	}
}

@Composable
internal fun QuickGenresSection(
	tags: List<String>,
	selectedTags: List<String>,
	imageLoader: ImageLoader,
	onToggleTag: (String) -> Unit,
	onLongClickTag: (String) -> Unit,
	onAddTagClick: () -> Unit,
	onClearTags: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val chips = remember(tags, selectedTags) {
		tags.map { ChipsView.ChipModel(title = it, isChecked = it in selectedTags, data = it) } +
			ChipsView.ChipModel(titleResId = R.string.add, icon = R.drawable.ic_quick_tag_add)
	}
	Column(modifier = modifier.fillMaxWidth()) {
		SearchSectionHeader(
			title = stringResource(R.string.genres),
			count = selectedTags.size.takeIf { it > 0 },
			actionLabel = if (selectedTags.isNotEmpty()) stringResource(R.string.clear) else null,
			onActionClick = if (selectedTags.isNotEmpty()) onClearTags else null,
		)

		ExpressiveQuickFilterRow(
			chips = chips,
			imageLoader = imageLoader,
			onFilterOptionClick = {},
			onOtherChipClick = { chip, _ -> (chip.data as? String)?.let(onToggleTag) ?: onAddTagClick() },
			onOtherChipLongClick = { chip -> (chip.data as? String)?.let(onLongClickTag) ?: onAddTagClick() },
			startPadding = ListMarginStart,
			endPadding = ListMarginEnd,
			bottomPadding = 2.dp,
		)
	}
}

@Composable
internal fun rememberMangaItemActions(onMangaClick: (Manga) -> Unit): MangaItemActions = remember(onMangaClick) {
	object : MangaItemActions {
		override fun onItemClick(item: MangaListModel) = onMangaClick(item.manga)
		override fun onItemLongClick(item: MangaListModel) = Unit
		override fun onReadClick(manga: Manga) = onMangaClick(manga)
	}
}

/** Library matches while the search is limited to Favourites or History, as the pages' own list cards. */
@Composable
internal fun ScopedResultsList(
	items: List<MangaListModel>?,
	bottomListPad: Dp,
	imageLoader: ImageLoader,
	onMangaClick: (Manga) -> Unit,
) {
	if (items?.isEmpty() == true) {
		Text(
			text = stringResource(R.string.nothing_found),
			style = MaterialTheme.typography.bodyLarge,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
			textAlign = TextAlign.Center,
			modifier = Modifier
				.fillMaxWidth()
				.padding(top = 48.dp),
		)
		return
	}
	val actions = rememberMangaItemActions(onMangaClick)
	val list = items.orEmpty()
	val listState = rememberLazyListState()
	LazyColumn(
		state = listState,
		modifier = Modifier.fillMaxSize(),
		contentPadding = PaddingValues(
			start = ListMarginStart,
			end = ListMarginEnd,
			top = 6.dp,
			bottom = bottomListPad,
		),
		verticalArrangement = Arrangement.spacedBy(CardJoinedGap),
	) {
		itemsIndexed(list, key = { _, item -> item.id }) { index, item ->
			MangaCompactCard(
				host = null,
				item = item as MangaCompactListModel,
				index = index,
				count = list.size,
				columns = 1,
				selection = 0,
				isSelecting = false,
				canDrag = false,
				isTitleTapToReadEnabled = false,
				imageLoader = imageLoader,
				actions = actions,
			)
		}
	}
	ComposeFastScroller(
		listState = listState,
		sectionTitleAt = { list.getOrNull(it)?.manga?.title },
	)
}

/** Names the group the row at [index] belongs to; rows and headers of a group share the start of their keys. */
internal fun suggestionSectionTitle(
	context: Context,
	listState: LazyListState,
	index: Int,
	isTyping: Boolean,
): String? {
	val key = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.key as? String ?: return null
	val title = when {
		key.startsWith("genres_") -> R.string.genres
		key.startsWith("manga_") -> if (isTyping) R.string.search_matches else R.string.suggestions
		key == "recent_sources_header" || key.startsWith("recent_src_") -> R.string.recent_sources
		key.startsWith("recent_") -> R.string.recent_queries
		key == "sources_header" || key.startsWith("src_") -> R.string.extensions
		key == "authors_header" || key.startsWith("author_") -> R.string.authors
		key == "hints_header" || key.startsWith("hint_") -> R.string.suggested_queries
		else -> return null
	}
	return context.getString(title)
}

@Composable
internal fun SuggestionMangaRow(
	items: List<Manga>,
	imageLoader: ImageLoader,
	onMangaClick: (Manga) -> Unit,
) {
	val density = LocalDensity.current
	val coverWidthPx = with(density) { SuggestionCoverWidth.roundToPx() }
	val coverHeightPx = (coverWidthPx * 18 / 13).coerceAtLeast(1)
	val coverCorner = dimensionResource(R.dimen.cover_corner_large)
	val coverShape = RoundedCornerShape(coverCorner)
	val colors = MaterialTheme.colorScheme
	val darkAccent = remember(colors.primary) { lerp(colors.primary, Color.Black, 0.86f) }
	val scrimBrush = remember(darkAccent) {
		Brush.verticalGradient(
			colorStops = arrayOf(
				0.00f to darkAccent.copy(alpha = 0.00f),
				0.30f to darkAccent.copy(alpha = 0.30f),
				0.65f to darkAccent.copy(alpha = 0.72f),
				1.00f to darkAccent.copy(alpha = 0.86f),
			),
		)
	}

	LazyRow(
		modifier = Modifier.padding(bottom = 16.dp).fillMaxWidth(),
		contentPadding = PaddingValues(start = ListMarginStart, end = ListMarginEnd),
		horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		items(items, key = { it.id }) { manga ->
			SuggestionMangaCard(
				manga = manga,
				coverWidthPx = coverWidthPx,
				coverHeightPx = coverHeightPx,
				shape = coverShape,
				scrimBrush = scrimBrush,
				imageLoader = imageLoader,
				onClick = { onMangaClick(manga) },
			)
		}
	}
}

@Composable
private fun SuggestionMangaCard(
	manga: Manga,
	coverWidthPx: Int,
	coverHeightPx: Int,
	shape: Shape,
	scrimBrush: Brush,
	imageLoader: ImageLoader,
	onClick: () -> Unit,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val interactionSource = remember { MutableInteractionSource() }
	val isPressed by interactionSource.collectIsPressedAsState()
	val scale by animateFloatAsState(
		targetValue = if (isPressed) 0.96f else 1f,
		animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
		label = "suggMangaScale",
	)
	Box(
		modifier = Modifier
			.width(SuggestionCoverWidth)
			.aspectRatio(SuggestionCoverAspectRatio)
			.graphicsLayer {
				scaleX = scale
				scaleY = scale
			}
			.clip(shape)
			.background(colors.surfaceContainer)
			.clickable(
				interactionSource = interactionSource,
				indication = ripple(color = Color.White),
				onClick = onClick,
			),
	) {
		AsyncImage(
			model = remember(manga.id, manga.coverUrl, coverWidthPx) {
				ImageRequest.Builder(context)
					.data(manga.coverUrl)
					.size(coverWidthPx, coverHeightPx)
					.mangaSourceExtra(manga.source)
					.stableMangaCoverKey(manga, manga.coverUrl)
					.coverCrossfade(context)
					.build()
			},
			imageLoader = imageLoader,
			contentDescription = manga.title,
			contentScale = ContentScale.Crop,
			modifier = Modifier.fillMaxSize(),
		)
		Box(
			modifier = Modifier
				.align(Alignment.BottomCenter)
				.fillMaxWidth()
				.height(74.dp)
				.background(scrimBrush),
		)
		Text(
			text = manga.title,
			style = MaterialTheme.typography.labelMedium.copy(
				fontSize = 12.sp,
				lineHeight = 14.sp,
				shadow = Shadow(
					color = Color(0x80000000),
					offset = Offset(0f, 1f),
					blurRadius = 3f,
				),
			),
			color = Color.White,
			maxLines = 2,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier
				.align(Alignment.BottomStart)
				.fillMaxWidth()
				.padding(horizontal = 8.dp, vertical = 7.dp),
		)
	}
}

/** The joined card every search suggestion sits in. */
@Composable
private fun SuggestionRow(
	index: Int,
	count: Int,
	onClick: () -> Unit,
	modifier: Modifier,
	startPadding: Dp = 16.dp,
	endPadding: Dp = 8.dp,
	content: @Composable RowScope.() -> Unit,
) {
	val interactionSource = remember { MutableInteractionSource() }
	Row(
		modifier = modifier
			.fillMaxWidth()
			.heightIn(min = JoinedListRowMinHeight)
			.clip(joinedRowShape(index > 0, index < count - 1, interactionSource))
			.background(MaterialTheme.colorScheme.surfaceContainer)
			.clickable(
				interactionSource = interactionSource,
				indication = LocalIndication.current,
				onClick = onClick,
			)
			.padding(start = startPadding, end = endPadding, top = 8.dp, bottom = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
		content = content,
	)
}

@Composable
private fun RowScope.SuggestionText(text: String) {
	Text(
		text = text,
		style = MaterialTheme.typography.bodyLarge,
		color = MaterialTheme.colorScheme.onSurface,
		maxLines = 1,
		overflow = TextOverflow.Ellipsis,
		modifier = Modifier.weight(1f),
	)
}

/** Where a row sits on the page, inside its group of [count]. */
internal fun Modifier.suggestionPadding(index: Int, count: Int) = padding(
	start = ListMarginStart,
	end = ListMarginEnd,
	top = if (index > 0) CardJoinedGap else 0.dp,
	bottom = if (index == count - 1) 16.dp else 0.dp,
)

@Composable
internal fun RecentQueryRow(
	query: String,
	index: Int,
	count: Int,
	onSubmitQuery: (String) -> Unit,
	onInsertQuery: (String) -> Unit,
	onRemoveQuery: (String) -> Unit,
	modifier: Modifier = Modifier,
) {
	val haptic = rememberHapticEffect()
	SuggestionRow(
		index = index,
		count = count,
		onClick = {
			haptic(HapticEffect.LIGHT_CLICK)
			onSubmitQuery(query)
		},
		modifier = modifier,
	) {
		Icon(
			painter = painterResource(R.drawable.ic_history),
			contentDescription = null,
			tint = MaterialTheme.colorScheme.onSurfaceVariant,
			modifier = Modifier.size(20.dp),
		)
		Spacer(Modifier.width(14.dp))
		SuggestionText(query)
		Spacer(Modifier.width(10.dp))
		// Exact grouped RowActionButton pair matching Explore's extension list rows.
		Row(
			horizontalArrangement = Arrangement.spacedBy(2.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			RowActionButton(
				icon = R.drawable.ic_search_insert,
				description = R.string.insert_search_query,
				shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp, topEnd = 6.dp, bottomEnd = 6.dp),
				onClick = {
					haptic(HapticEffect.LIGHT_CLICK)
					onInsertQuery(query)
				},
			)
			RowActionButton(
				icon = R.drawable.ic_close,
				description = R.string.delete,
				shape = RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp, topEnd = 20.dp, bottomEnd = 20.dp),
				onClick = {
					haptic(HapticEffect.LIGHT_CLICK)
					onRemoveQuery(query)
				},
			)
		}
	}
}

@Composable
internal fun QueryHintRow(
	query: String,
	index: Int,
	count: Int,
	onSubmit: () -> Unit,
	onInsert: () -> Unit,
	modifier: Modifier = Modifier,
) {
	SuggestionRow(index, count, onSubmit, modifier) {
		Icon(
			painter = painterResource(R.drawable.ic_suggestion),
			contentDescription = null,
			tint = MaterialTheme.colorScheme.primary,
			modifier = Modifier.size(20.dp),
		)
		Spacer(Modifier.width(14.dp))
		SuggestionText(query)
		Spacer(Modifier.width(10.dp))
		RowActionButton(
			icon = R.drawable.ic_search_insert,
			description = R.string.insert_search_query,
			onClick = onInsert,
		)
	}
}

@Composable
internal fun AuthorSuggestionRow(
	author: String,
	index: Int,
	count: Int,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	SuggestionRow(index, count, onClick, modifier, endPadding = 12.dp) {
		Box(
			modifier = Modifier
				.size(34.dp)
				.background(colors.secondaryContainer, CircleShape),
			contentAlignment = Alignment.Center,
		) {
			Icon(
				painter = painterResource(R.drawable.ic_search_kind_author),
				contentDescription = null,
				tint = colors.onSecondaryContainer,
				modifier = Modifier.size(18.dp),
			)
		}
		Spacer(Modifier.width(14.dp))
		SuggestionText(author)
		Icon(
			painter = painterResource(R.drawable.ic_chevron_right),
			contentDescription = null,
			tint = colors.onSurfaceVariant,
			modifier = Modifier.size(20.dp),
		)
	}
}

@Composable
internal fun SearchSourceSuggestionRow(
	source: MangaSource,
	index: Int,
	count: Int,
	imageLoader: ImageLoader,
	actionIcon: Int,
	actionDescription: Int,
	onClick: () -> Unit,
	onActionClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val title = remember(context, source) { source.getTitle(context) }
	val summary = remember(context, source) { source.getSummary(context).orEmpty() }

	SuggestionRow(index, count, onClick, modifier, startPadding = 12.dp) {
		SourceFavicon(
			source = source,
			imageLoader = imageLoader,
			shape = RoundedCornerShape(10.dp),
			modifier = Modifier.size(36.dp),
		)
		Column(
			modifier = Modifier
				.weight(1f)
				.padding(horizontal = 12.dp),
		) {
			Text(
				text = title,
				style = MaterialTheme.typography.titleSmall,
				color = colors.onSurface,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
			if (summary.isNotEmpty()) {
				Text(
					text = summary,
					style = MaterialTheme.typography.bodySmall,
					color = colors.onSurfaceVariant,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
		}
		RowActionButton(
			icon = actionIcon,
			description = actionDescription,
			onClick = onActionClick,
		)
	}
}

internal fun LazyListScope.errorRows(errors: List<Throwable>) = itemsIndexed(
	items = errors,
	key = { idx, e -> "err_${idx}_${e.javaClass.simpleName}_${e.message}" },
) { _, error ->
	SuggestionErrorRow(error)
}

@Composable
private fun SuggestionErrorRow(error: Throwable) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	Row(
		modifier = Modifier
			.padding(start = ListMarginStart, end = ListMarginEnd, top = 4.dp, bottom = 4.dp)
			.fillMaxWidth()
			.clip(RoundedCornerShape(16.dp))
			.background(colors.errorContainer.copy(alpha = 0.6f))
			.padding(horizontal = 14.dp, vertical = 10.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Icon(
			painter = painterResource(R.drawable.ic_error_small),
			contentDescription = null,
			tint = colors.onErrorContainer,
			modifier = Modifier.size(18.dp),
		)
		Text(
			text = error.getDisplayMessage(context.resources),
			style = MaterialTheme.typography.bodySmall,
			color = colors.onErrorContainer,
		)
	}
}
