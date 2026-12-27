package org.koitharu.kotatsu.bookmarks.ui

import android.os.Bundle
import android.view.MenuItem
import android.widget.Toast
import androidx.appcompat.view.ActionMode
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.getValue
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.bookmarks.domain.Bookmark
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.nav.ReaderIntent
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.compose.ComposeHostBinding
import org.koitharu.kotatsu.core.ui.compose.ComposePageFragment
import org.koitharu.kotatsu.core.ui.compose.scrollToTop
import org.koitharu.kotatsu.core.ui.list.ListSelectionController
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.main.ui.BottomBlurFactorProvider
import org.koitharu.kotatsu.main.ui.bottomBlurFactor
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner
import org.koitharu.kotatsu.reader.ui.PageSaveHelper
import javax.inject.Inject

@AndroidEntryPoint
class AllBookmarksFragment :
	ComposePageFragment(),
	AllBookmarksActions,
	BottomBlurFactorProvider {

	@Inject
	lateinit var pageSaveHelperFactory: PageSaveHelper.Factory

	private lateinit var pageSaveHelper: PageSaveHelper
	private val viewModel by viewModels<AllBookmarksViewModel>()
	override val selectionMenu = R.menu.mode_bookmarks
	private var lazyGridState: LazyGridState? = null

	private val sections: List<BookmarkSection>
		get() = viewModel.content.value.filterIsInstance<BookmarkSection>()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		pageSaveHelper = pageSaveHelperFactory.create(this)
	}

	override fun onViewBindingCreated(binding: ComposeHostBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		setPageContent {
			val items by viewModel.content.collectAsStateWithLifecycle()
			val gridScale by viewModel.gridScale.collectAsStateWithLifecycle()
			val insets = pageInsets()
			AllBookmarksScreen(
				host = binding.host,
				gridState = rememberLazyGridState().also { lazyGridState = it },
				items = items,
				gridScale = gridScale,
				selectedIds = selectedIds.value,
				startInset = insets.start,
				endInset = insets.end,
				bottomInset = insets.bottom,
				imageLoader = coil,
				actions = this,
			)
		}
		viewModel.content.observe(viewLifecycleOwner) { list ->
			if (list.none { it is LoadingState }) {
				selectionController?.retainAll(sections.flatMapTo(HashSet()) { it.ids })
			}
		}
		viewModel.onError.observeEvent(viewLifecycleOwner, SnackbarErrorObserver(binding.host.composeView, this))
		viewModel.onActionDone.observeEvent(viewLifecycleOwner, ReversibleActionObserver(binding.host.composeView))
	}

	override fun onDestroyView() {
		lazyGridState = null
		super.onDestroyView()
	}

	override fun getBottomBlurFactor(screenBottomInContainer: Float, barOverlap: Float): Float {
		if (sections.isEmpty()) return 0f
		return lazyGridState?.bottomBlurFactor(screenBottomInContainer, barOverlap) ?: 0f
	}

	/** Back to the top (and re-expands a hidden top bar), for tab switches and reselecting its nav item. */
	fun scrollToTop(smooth: Boolean) {
		(activity as? AppBarOwner)?.appBar?.setExpanded(true, smooth)
		val state = lazyGridState ?: return
		composeScope?.launch { state.scrollToTop(smooth) }
	}

	// region AllBookmarksActions

	override fun onBookmarkClick(item: Bookmark) {
		if (toggleSelection(item.pageId)) return
		val context = context ?: return
		router.openReader(ReaderIntent.Builder(context).bookmark(item).incognito().build())
		Toast.makeText(context, R.string.incognito_mode, Toast.LENGTH_SHORT).show()
	}

	// The card itself plays the long-press haptic.
	override fun onBookmarkLongClick(item: Bookmark) {
		selectionController?.onItemLongClick(null, item.pageId)
	}

	/** Opens the title, or while selecting, picks (or drops) all of its bookmarks. */
	override fun onSectionClick(section: BookmarkSection) {
		if (selectedIds.value.isEmpty()) router.openDetails(section.manga) else onSectionLongClick(section)
	}

	override fun onSectionLongClick(section: BookmarkSection) {
		val controller = selectionController ?: return
		val checked = controller.snapshot()
		if (checked.containsAll(section.ids)) {
			controller.retainAll(checked - section.ids.toSet())
			view?.hapticFeedback(HapticEffect.DESELECT)
		} else {
			controller.addAll(section.ids)
			view?.hapticFeedback(if (checked.isEmpty()) HapticEffect.LONG_PRESS else HapticEffect.CLICK)
		}
	}

	// endregion

	// region Selection

	override fun onActionItemClicked(controller: ListSelectionController, mode: ActionMode?, item: MenuItem): Boolean {
		when (item.itemId) {
			R.id.action_remove -> viewModel.removeBookmarks(controller.snapshot())
			R.id.action_save -> viewModel.savePages(pageSaveHelper, controller.snapshot())
			else -> return false
		}
		mode?.finish()
		return true
	}

	// endregion
}
