package org.koitharu.kotatsu.alternatives.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.ui.util.RoundedTopShape
import org.koitharu.kotatsu.core.util.ext.coverCrossfade
import org.koitharu.kotatsu.core.util.ext.getQuantityStringSafe
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.stableMangaCoverKey
import org.koitharu.kotatsu.list.ui.compose.CardOuterCorner
import org.koitharu.kotatsu.list.ui.compose.CoverTopOverlays
import org.koitharu.kotatsu.list.ui.compose.ExpressiveEmptyState
import org.koitharu.kotatsu.list.ui.compose.ItemFadeInSpec
import org.koitharu.kotatsu.list.ui.compose.ItemFadeOutSpec
import org.koitharu.kotatsu.list.ui.compose.ItemPlacementSpec
import org.koitharu.kotatsu.list.ui.compose.MangaListFooter
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingFooter
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.search.ui.SourceFavicon

private val CardPadding = 12.dp
private val CoverSize = DpSize(72.dp, 100.dp)

@Composable
internal fun AlternativesScreen(
	items: List<ListModel>,
	imageLoader: ImageLoader,
	bottomInset: Dp,
	onMangaClick: (Manga) -> Unit,
	onSourceClick: (Manga) -> Unit,
	onMigrateClick: (Manga) -> Unit,
) {
	val listState = rememberLazyListState()
	val cards = remember(items) { items.filterIsInstance<MangaAlternativeModel>().distinctBy { it.manga.id } }
	val state = items.singleOrNull()

	Box(
		modifier = Modifier
			.fillMaxSize()
			.nestedScroll(rememberNestedScrollInteropConnection()),
	) {
		LazyColumn(
			state = listState,
			contentPadding = PaddingValues(start = ListMarginStart, top = 8.dp, end = ListMarginEnd, bottom = bottomInset + 16.dp),
			verticalArrangement = Arrangement.spacedBy(8.dp),
			modifier = Modifier
				.fillMaxSize()
				.clip(RoundedTopShape(radius = CardOuterCorner, startInset = ListMarginStart, endInset = ListMarginEnd)),
		) {
			items(items = cards, key = { it.manga.id }, contentType = { "card" }) { item ->
				AlternativeCard(
					item = item,
					imageLoader = imageLoader,
					onClick = { onMangaClick(item.manga) },
					onSourceClick = { onSourceClick(item.manga) },
					onMigrateClick = { onMigrateClick(item.manga) },
					modifier = Modifier.animateItem(ItemFadeInSpec, ItemPlacementSpec, ItemFadeOutSpec),
				)
			}
			(items.lastOrNull() as? LoadingFooter)?.let { footer ->
				item(key = "footer", contentType = "footer") {
					Box(Modifier.animateItem(ItemFadeInSpec, ItemPlacementSpec, ItemFadeOutSpec)) {
						MangaListFooter(footer, onRetryClick = {}, onButtonClick = {})
					}
				}
			}
		}
		ComposeFastScroller(
			listState = listState,
			sectionTitleAt = { cards.getOrNull(it)?.manga?.title },
			topContentPadding = 8.dp,
		)
		when (state) {
			is LoadingState -> LoadingIndicator(
				modifier = Modifier
					.align(Alignment.Center)
					.padding(bottom = bottomInset),
			)

			is EmptyState -> ExpressiveEmptyState(
				state = state,
				onActionClick = {},
				modifier = Modifier
					.align(Alignment.Center)
					.verticalScroll(rememberScrollState())
					.padding(bottom = bottomInset),
			)
		}
	}
}

/** The titles are nearly all the same, so the extension and its chapter count are what stands out. */
@Composable
private fun AlternativeCard(
	item: MangaAlternativeModel,
	imageLoader: ImageLoader,
	onClick: () -> Unit,
	onSourceClick: () -> Unit,
	onMigrateClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	Surface(
		onClick = onClick,
		shape = RoundedCornerShape(CardOuterCorner),
		color = colors.surfaceContainer,
		modifier = modifier.fillMaxWidth(),
	) {
		Row(Modifier.padding(CardPadding)) {
			Cover(item, imageLoader)
			Column(
				verticalArrangement = Arrangement.SpaceBetween,
				modifier = Modifier
					.weight(1f)
					.padding(start = 14.dp)
					.heightIn(min = CoverSize.height),
			) {
				Column {
					SourceLine(item.manga, imageLoader, onSourceClick)
					Text(
						text = item.mangaModel.title,
						style = MaterialTheme.typography.bodyMedium,
						color = colors.onSurfaceVariant,
						maxLines = 2,
						overflow = TextOverflow.Ellipsis,
					)
				}
				// The button moves to its own line when a long translation or large text needs the space.
				FlowRow(
					horizontalArrangement = Arrangement.SpaceBetween,
					itemVerticalAlignment = Alignment.CenterVertically,
					modifier = Modifier
						.fillMaxWidth()
						.padding(top = 4.dp),
				) {
					ChaptersCount(item, Modifier.padding(end = 8.dp))
					FilledTonalButton(
						onClick = onMigrateClick,
						shape = RoundedCornerShape(18.dp),
						contentPadding = PaddingValues(horizontal = 14.dp),
						modifier = Modifier.heightIn(min = 38.dp),
					) {
						Icon(
							painter = painterResource(R.drawable.ic_swap),
							contentDescription = null,
							modifier = Modifier.size(18.dp),
						)
						Spacer(Modifier.width(6.dp))
						Text(
							text = stringResource(R.string.migrate),
							style = MaterialTheme.typography.labelLarge,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
						)
					}
				}
			}
		}
	}
}

@Composable
private fun Cover(item: MangaAlternativeModel, imageLoader: ImageLoader) {
	val context = LocalContext.current
	val density = LocalDensity.current
	val manga = item.manga
	Box(
		modifier = Modifier
			.size(CoverSize)
			.clip(RoundedCornerShape(CardOuterCorner - CardPadding))
			.background(MaterialTheme.colorScheme.surfaceContainerHighest),
	) {
		AsyncImage(
			model = remember(manga.id, manga.coverUrl, density) {
				ImageRequest.Builder(context)
					.data(manga.coverUrl)
					.size(with(density) { CoverSize.width.roundToPx() }, with(density) { CoverSize.height.roundToPx() })
					.mangaSourceExtra(manga.source)
					.stableMangaCoverKey(manga, manga.coverUrl)
					.coverCrossfade(context)
					.build()
			},
			imageLoader = imageLoader,
			contentDescription = null,
			contentScale = ContentScale.Crop,
			modifier = Modifier.fillMaxSize(),
		)
		CoverTopOverlays(
			isSaved = item.mangaModel.isSaved,
			isFavorite = item.mangaModel.isFavorite,
			progress = item.mangaModel.progress,
			counter = 0,
			isSmall = true,
		)
	}
}

/** The extension; a tap searches for the title there. */
@Composable
private fun SourceLine(manga: Manga, imageLoader: ImageLoader, onClick: () -> Unit) {
	val title = manga.source.getTitle(LocalContext.current)
	Row(
		verticalAlignment = Alignment.CenterVertically,
		modifier = Modifier
			.clip(RoundedCornerShape(8.dp))
			.clickable(
				onClickLabel = stringResource(R.string.search_on_s, title),
				role = Role.Button,
				onClick = onClick,
			)
			.padding(vertical = 2.dp),
	) {
		SourceFavicon(
			source = manga.source,
			imageLoader = imageLoader,
			shape = RoundedCornerShape(8.dp),
			modifier = Modifier.size(24.dp),
		)
		Text(
			text = title,
			style = MaterialTheme.typography.titleMedium,
			fontWeight = FontWeight.SemiBold,
			maxLines = 2,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier
				.weight(1f, fill = false)
				.padding(start = 8.dp, end = 2.dp),
		)
		Icon(
			painter = painterResource(R.drawable.ic_chevron_right),
			contentDescription = null,
			tint = MaterialTheme.colorScheme.onSurfaceVariant,
			modifier = Modifier.size(18.dp),
		)
	}
}

/** How many chapters it has, and in green or red how many more or fewer than the current one. */
@Composable
private fun ChaptersCount(item: MangaAlternativeModel, modifier: Modifier = Modifier) {
	val count = item.chaptersCount
	val diff = item.chaptersDiff
	val diffColor = colorResource(if (diff > 0) R.color.common_green else R.color.common_red)
	val countText = if (count > 0) {
		LocalResources.current.getQuantityStringSafe(R.plurals.chapters, count, count)
	} else {
		stringResource(R.string.no_chapters)
	}
	Text(
		text = buildAnnotatedString {
			append(countText)
			if (diff != 0) {
				withStyle(SpanStyle(color = diffColor)) {
					append(if (diff > 0) "  ▲ +$diff" else "  ▼ $diff")
				}
			}
		},
		style = MaterialTheme.typography.titleSmall,
		fontWeight = FontWeight.SemiBold,
		modifier = modifier,
	)
}
