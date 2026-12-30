package org.koitharu.kotatsu.picker.ui.page

import android.os.Bundle
import android.view.MenuItem
import androidx.appcompat.view.ActionMode
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.os.NetworkState
import org.koitharu.kotatsu.core.ui.compose.ComposeHostBinding
import org.koitharu.kotatsu.core.ui.compose.ComposePageFragment
import org.koitharu.kotatsu.core.ui.list.ListSelectionController
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.details.ui.pager.PagesTabContent
import org.koitharu.kotatsu.details.ui.pager.pages.PageThumbnail
import org.koitharu.kotatsu.parsers.util.ifNullOrEmpty
import org.koitharu.kotatsu.picker.ui.PageImagePickActivity
import javax.inject.Inject

@AndroidEntryPoint
class PagePickerFragment : ComposePageFragment() {

	@Inject
	lateinit var networkState: NetworkState

	private val viewModel by viewModels<PagePickerViewModel>()

	// A tap picks the page right away, so nothing is ever selected here.
	override val selectionMenu = 0

	override fun onActionItemClicked(controller: ListSelectionController, mode: ActionMode?, item: MenuItem) = false

	override fun onViewBindingCreated(binding: ComposeHostBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		setPageContent { Content() }
		viewModel.onError.observeEvent(viewLifecycleOwner, SnackbarErrorObserver(binding.host.composeView, this))
		viewModel.manga.observe(viewLifecycleOwner, Lifecycle.State.RESUMED) {
			activity?.title = it?.toManga()?.title.ifNullOrEmpty { getString(R.string.pick_manga_page) }
		}
	}

	@Composable
	private fun Content() {
		val items by viewModel.thumbnails.collectAsStateWithLifecycle()
		val gridScale by viewModel.gridScale.collectAsStateWithLifecycle()
		val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
		val isLoadingDown by viewModel.isLoadingDown.collectAsStateWithLifecycle()
		val isNoChapters by viewModel.isNoChapters.collectAsStateWithLifecycle(false)
		val insets = pageInsets()
		PagesTabContent(
			items = items,
			gridScale = gridScale,
			isLoading = isLoading,
			isLoadingUp = false,
			isLoadingDown = isLoadingDown,
			emptyReason = null,
			selectedIds = emptySet(),
			scrollToTopTrigger = 0,
			startInset = insets.start,
			endInset = insets.end,
			bottomInset = insets.bottom,
			imageLoader = coil,
			onGridWidthChanged = {},
			onPageClick = ::onPageClick,
			onPageLongClick = null,
			onLoadPrevChapter = {},
			onLoadNextChapter = viewModel::loadNextChapter,
			cardSpacing = 16.dp,
			networkState = networkState,
		)
		if (isNoChapters) {
			Text(
				text = stringResource(R.string.chapters_empty),
				style = MaterialTheme.typography.bodyLarge,
				textAlign = TextAlign.Center,
				modifier = Modifier
					.fillMaxSize()
					.wrapContentSize()
					.padding(16.dp),
			)
		}
	}

	private fun onPageClick(item: PageThumbnail) {
		val manga = viewModel.manga.value?.toManga() ?: return
		(activity as PageImagePickActivity).onPagePicked(manga, item.page)
	}
}
