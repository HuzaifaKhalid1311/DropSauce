package org.koitharu.kotatsu.settings.sources.migration

import android.os.Bundle
import android.view.View
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.viewModels
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.list.SelectionController
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.ui.list.fastscroll.ScrollbarBox
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.ui.util.RoundedTopShape
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import javax.inject.Inject

@AndroidEntryPoint
class SourceMangaListFragment : BaseComposeSettingsFragment(0), SelectionController.Callback {

	@Inject
	lateinit var imageLoader: ImageLoader

	private val viewModel by viewModels<SourceMangaListViewModel>()
	private lateinit var selectionController: SelectionController
	private val selectedIds = mutableStateOf(emptySet<Long>())

	@Composable
	override fun Content() {
		val state by viewModel.state.collectAsState()
		SourceMangaListScreen(
			state = state,
			selectedIds = selectedIds.value,
			imageLoader = imageLoader,
			onMangaClick = { manga ->
				if (!selectionController.onItemClick(manga.id)) router.openDetails(manga)
			},
			onMangaLongClick = { manga ->
				if (!selectionController.onItemClick(manga.id)) selectionController.startSelection(manga.id)
			},
		)
	}

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		selectionController = SelectionController(
			bar = (requireActivity() as BaseActivity).selectionBar,
			registryOwner = this,
			callback = this,
		)
		viewModel.state.observe(viewLifecycleOwner) { selectionController.invalidate() }
	}

	override fun onDestroyView() {
		// A tablet can open another page beside the selection
		selectionController.clear()
		super.onDestroyView()
	}

	override fun onResume() {
		super.onResume()
		(activity as? org.koitharu.kotatsu.settings.SettingsActivity)?.setSectionTitle(viewModel.sourceTitle)
	}

	override fun onSelectionChanged(controller: SelectionController, count: Int) {
		selectedIds.value = controller.snapshot()
	}

	override fun selectionActions(controller: SelectionController): List<MenuAction> {
		val allIds = viewModel.state.value.manga.map { it.id }
		val checkedIds = controller.peekCheckedIds()
		val range = allIds.subList(
			allIds.indexOfFirst { it in checkedIds }.coerceAtLeast(0),
			allIds.indexOfLast { it in checkedIds } + 1,
		)
		return buildList {
			add(
				MenuAction(getString(R.string.remove_from_favourites_and_history), R.drawable.ic_delete) {
					confirmRemove(controller)
				},
			)
			if (range.size > controller.count) {
				add(MenuAction(getString(R.string.select_range), R.drawable.ic_select_range) { controller.addAll(range) })
			}
			if (controller.count < allIds.size) {
				add(MenuAction(getString(android.R.string.selectAll), R.drawable.ic_select_group) { controller.addAll(allIds) })
			}
		}
	}

	private fun confirmRemove(controller: SelectionController) {
		showConfirmDialog(
			context = requireContext(),
			icon = R.drawable.ic_delete,
			title = getString(R.string.remove_from_favourites_and_history),
			message = getString(R.string.remove_from_favourites_and_history_confirm),
			confirmLabel = getString(R.string.remove),
			destructive = true,
		) {
			viewModel.remove(controller.snapshot())
			controller.clear()
		}
	}

	companion object {
		const val ARG_SOURCE_KEYS = "source_keys"
		const val ARG_SOURCE_TITLE = "source_title"

		fun args(sourceKeys: Collection<String>, sourceTitle: String) = Bundle(2).apply {
			putStringArray(ARG_SOURCE_KEYS, sourceKeys.toTypedArray())
			putString(ARG_SOURCE_TITLE, sourceTitle)
		}
	}
}

@Composable
private fun SourceMangaListScreen(
	state: SourceMangaListState,
	selectedIds: Set<Long>,
	imageLoader: ImageLoader,
	onMangaClick: (Manga) -> Unit,
	onMangaLongClick: (Manga) -> Unit,
) {
	if (state.isLoading) {
		Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
			LoadingIndicator()
		}
		return
	}
	val listState = rememberLazyListState()
	ScrollbarBox(
		state = listState,
		modifier = Modifier.navigationBarsPadding(),
		sectionTitleAt = { state.manga.getOrNull(it)?.title },
	) {
		LazyColumn(
			state = listState,
			modifier = Modifier
				.fillMaxSize()
				// cut rows under the top bar with a row's own radius, at a row's own edges
				.clip(RoundedTopShape(radius = 12.dp, startInset = ListMarginStart, endInset = ListMarginEnd)),
		) {
			items(state.manga, key = Manga::id) { manga ->
				SourceMangaRow(
					manga = manga,
					imageLoader = imageLoader,
					isSelected = manga.id in selectedIds,
					onClick = { onMangaClick(manga) },
					onLongClick = { onMangaLongClick(manga) },
				)
				HorizontalDivider(
					modifier = Modifier.padding(start = 92.dp, end = ListMarginEnd),
					color = MaterialTheme.colorScheme.outlineVariant,
				)
			}
		}
	}
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SourceMangaRow(
	manga: Manga,
	imageLoader: ImageLoader,
	isSelected: Boolean,
	onClick: () -> Unit,
	onLongClick: () -> Unit,
) {
	val context = LocalContext.current
	val coverRequest = remember(manga.id, manga.coverUrl, manga.source) {
		manga.coverUrl?.takeIf { it.isNotBlank() }?.let { coverUrl ->
			ImageRequest.Builder(context)
				.data(coverUrl)
				.mangaSourceExtra(manga.source)
				.build()
		}
	}
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.padding(start = ListMarginStart, end = ListMarginEnd, top = 2.dp, bottom = 2.dp)
			.clip(RoundedCornerShape(12.dp))
			.heightIn(min = 84.dp)
			.background(
				if (isSelected) {
					MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
				} else {
					Color.Transparent
				},
			)
			.then(
				if (isSelected) {
					Modifier.border(
						width = 1.dp,
						color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
						shape = RoundedCornerShape(12.dp),
					)
				} else {
					Modifier
				},
			)
			.combinedClickable(onClick = onClick, onLongClick = onLongClick)
			.padding(horizontal = 8.dp, vertical = 6.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Box(
			modifier = Modifier
				.width(60.dp)
				.aspectRatio(0.72f)
				.clip(RoundedCornerShape(8.dp))
				.background(MaterialTheme.colorScheme.surfaceContainerHighest),
			contentAlignment = Alignment.Center,
		) {
			Icon(
				painter = painterResource(R.drawable.ic_placeholder),
				contentDescription = null,
				tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
				modifier = Modifier.size(36.dp),
			)
			if (coverRequest != null) {
				AsyncImage(
					model = coverRequest,
					imageLoader = imageLoader,
					contentDescription = null,
					contentScale = ContentScale.Crop,
					modifier = Modifier.fillMaxSize(),
				)
			}
		}
		Spacer(Modifier.width(16.dp))
		Column(modifier = Modifier.weight(1f)) {
			Text(
				text = manga.title,
				style = MaterialTheme.typography.titleMedium,
				color = MaterialTheme.colorScheme.onSurface,
				maxLines = 2,
			)
			manga.authors.firstOrNull()?.let { author ->
				Text(
					text = author,
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					maxLines = 1,
				)
			}
		}
	}
}
