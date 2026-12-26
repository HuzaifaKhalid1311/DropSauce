package org.koitharu.kotatsu.list.ui.preview

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import org.koitharu.kotatsu.core.ui.list.ScrollSections
import org.koitharu.kotatsu.core.ui.list.fastscroll.ScrollbarBox
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.util.ext.coverCrossfade
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.stableMangaCoverKey
import org.koitharu.kotatsu.details.ui.DescriptionCard
import org.koitharu.kotatsu.details.ui.SCREEN_PADDING
import org.koitharu.kotatsu.details.ui.TagsSection
import org.koitharu.kotatsu.filter.ui.FilterCoordinator
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.parsers.util.ifNullOrEmpty
import org.koitharu.kotatsu.search.ui.MangaListActivity
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import javax.inject.Inject

/** The title shown beside the list on tablets, built from the details page's own parts. */
@AndroidEntryPoint
class PreviewFragment : Fragment() {

	@Inject
	lateinit var coil: ImageLoader

	private val viewModel: PreviewViewModel by viewModels()

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = ComposeView(inflater.context).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		setContent {
			DropSauceTheme {
				val scrollState = rememberScrollState()
				val manga by viewModel.manga.collectAsStateWithLifecycle()
				ScrollbarBox(scrollState, bottomPadding = SCREEN_PADDING, topTitle = manga.title) { sections ->
					Content(scrollState, sections)
				}
			}
		}
	}

	@Composable
	private fun Content(scrollState: ScrollState, sections: ScrollSections) {
		val manga by viewModel.manga.collectAsStateWithLifecycle()
		val footer by viewModel.footer.collectAsStateWithLifecycle()
		val tags by viewModel.tagsChips.collectAsStateWithLifecycle()
		val description by viewModel.description.collectAsStateWithLifecycle()
		val context = LocalContext.current
		val colors = MaterialTheme.colorScheme
		val coverUrl = manga.largeCoverUrl.ifNullOrEmpty { manga.coverUrl }

		Column(
			modifier = Modifier
				.fillMaxSize()
				.verticalScroll(scrollState)
				.then(sections.content)
				.padding(bottom = SCREEN_PADDING),
		) {
			Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
				AsyncImage(
					model = remember(manga.id, coverUrl) {
						ImageRequest.Builder(context)
							.data(coverUrl)
							.mangaSourceExtra(manga.source)
							.stableMangaCoverKey(manga, coverUrl)
							.coverCrossfade(context)
							.build()
					},
					imageLoader = coil,
					contentDescription = null,
					contentScale = ContentScale.Crop,
					modifier = Modifier
						.padding(start = SCREEN_PADDING, top = SCREEN_PADDING)
						.fillMaxWidth(0.32f)
						.aspectRatio(13f / 18f)
						.clip(RoundedCornerShape(dimensionResource(R.dimen.cover_corner_large)))
						.background(colors.surfaceContainerHighest)
						.clickable(enabled = coverUrl != null) {
							router.openImage(url = coverUrl ?: return@clickable, source = manga.source)
						},
				)
				Column(
					modifier = Modifier
						.weight(1f)
						.padding(top = SCREEN_PADDING),
					verticalArrangement = Arrangement.spacedBy(4.dp),
				) {
					Text(
						text = manga.title,
						style = MaterialTheme.typography.headlineSmall,
						color = colors.onSurface,
						maxLines = 5,
						overflow = TextOverflow.Ellipsis,
					)
					manga.altTitles.firstOrNull()?.let {
						Text(
							text = it,
							style = MaterialTheme.typography.bodyMedium,
							color = colors.onSurfaceVariant,
							maxLines = 3,
							overflow = TextOverflow.Ellipsis,
						)
					}
					manga.authors.firstOrNull()?.let { author ->
						Text(
							text = author,
							style = MaterialTheme.typography.bodyMedium,
							fontWeight = FontWeight.Bold,
							color = colors.tertiary,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
							modifier = Modifier
								.clip(RoundedCornerShape(6.dp))
								.clickable { router.showAuthorDialog(author = author, source = manga.source) }
								.padding(vertical = 2.dp),
						)
					}
				}
				IconButton(
					onClick = ::closeSelf,
					modifier = Modifier.padding(top = 4.dp, end = 4.dp),
				) {
					Icon(
						painter = painterResource(R.drawable.ic_close),
						contentDescription = stringResource(R.string.close),
						tint = colors.onSurfaceVariant,
					)
				}
			}
			Row(
				modifier = Modifier.padding(horizontal = SCREEN_PADDING, vertical = 16.dp),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(8.dp),
			) {
				Button(
					onClick = { router.openReader(manga) },
					enabled = footer != null,
					modifier = Modifier.weight(1f),
				) {
					Text(
						text = stringResource(
							when {
								footer == null -> R.string.loading_
								footer?.isIncognito == true -> R.string.incognito
								footer?.isInProgress() == true -> R.string._continue
								else -> R.string.read
							},
						),
					)
				}
				FilledTonalIconButton(onClick = { router.openDetails(manga) }) {
					Icon(
						painter = painterResource(R.drawable.ic_expand),
						contentDescription = stringResource(R.string.details),
					)
				}
			}
			TagsSection(tags = tags, accent = colors.primary, onTagClick = ::onTagClick)
			if (description != null) {
				DescriptionCard(description = description, manga = manga, details = null, accent = colors.primary)
			} else {
				Box(
					modifier = Modifier
						.fillMaxWidth()
						.padding(24.dp),
					contentAlignment = Alignment.Center,
				) {
					LoadingIndicator()
				}
			}
		}
	}

	private fun onTagClick(tag: MangaTag) {
		val filter = FilterCoordinator.find(this)
		if (filter == null) {
			router.openList(tag)
		} else {
			filter.toggleTag(tag, true)
			closeSelf()
		}
	}

	private fun closeSelf() {
		(activity as? MangaListActivity)?.hidePreview()
	}
}
