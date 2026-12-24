package org.koitharu.kotatsu.bookmarks.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.view.ActionMode
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.recyclerview.widget.RecyclerView
import coil3.ImageLoader
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.bookmarks.domain.Bookmark
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.nav.ReaderIntent
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.BaseFragment
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.list.ListSelectionController
import org.koitharu.kotatsu.core.ui.list.decor.AbstractSelectionItemDecoration
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.consumeAll
import org.koitharu.kotatsu.core.util.ext.findAppCompatDelegate
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.systemBarsInsets
import org.koitharu.kotatsu.core.util.ext.toSet
import org.koitharu.kotatsu.history.ui.HistoryHostBinding
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.main.ui.BottomBlurFactorProvider
import org.koitharu.kotatsu.main.ui.bottomBlurFactor
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner
import org.koitharu.kotatsu.reader.ui.PageSaveHelper
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import javax.inject.Inject

@AndroidEntryPoint
class AllBookmarksFragment :
	BaseFragment<HistoryHostBinding>(),
	AllBookmarksActions,
	ListSelectionController.Callback,
	BottomBlurFactorProvider {

	@Inject
	lateinit var coil: ImageLoader

	@Inject
	lateinit var pageSaveHelperFactory: PageSaveHelper.Factory

	private lateinit var pageSaveHelper: PageSaveHelper
	private val viewModel by viewModels<AllBookmarksViewModel>()
	private var selectionController: ListSelectionController? = null
	private var lazyGridState: LazyGridState? = null
	private var composeScope: CoroutineScope? = null

	private val selectedIds = mutableStateOf(emptySet<Long>())
	private val leftInsetPx = mutableIntStateOf(0)
	private val rightInsetPx = mutableIntStateOf(0)
	private val bottomInsetPx = mutableIntStateOf(0)

	private val sections: List<BookmarkSection>
		get() = viewModel.content.value.filterIsInstance<BookmarkSection>()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		pageSaveHelper = pageSaveHelperFactory.create(this)
	}

	override fun onCreateViewBinding(
		inflater: LayoutInflater,
		container: ViewGroup?,
	) = HistoryHostBinding(MovingContainerComposeHost(inflater.context))

	override fun onViewBindingCreated(binding: HistoryHostBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		selectionController = ListSelectionController(
			appCompatDelegate = checkNotNull(findAppCompatDelegate()),
			decoration = object : AbstractSelectionItemDecoration() {
				override fun getItemId(parent: RecyclerView, child: View) = RecyclerView.NO_ID
			},
			registryOwner = this,
			callback = this,
		)
		binding.host.composeView.setContent {
			val items by viewModel.content.collectAsStateWithLifecycle()
			val gridScale by viewModel.gridScale.collectAsStateWithLifecycle()
			val gridState = rememberLazyGridState().also { lazyGridState = it }
			composeScope = rememberCoroutineScope()

			val density = LocalDensity.current
			val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
			val leftDp = with(density) { leftInsetPx.intValue.toDp() }
			val rightDp = with(density) { rightInsetPx.intValue.toDp() }

			DropSauceTheme {
				AllBookmarksScreen(
					host = binding.host,
					gridState = gridState,
					items = items,
					gridScale = gridScale,
					selectedIds = selectedIds.value,
					startInset = if (isRtl) rightDp else leftDp,
					endInset = if (isRtl) leftDp else rightDp,
					bottomInset = with(density) { bottomInsetPx.intValue.toDp() },
					imageLoader = coil,
					actions = this,
				)
			}
		}
		viewModel.content.observe(viewLifecycleOwner) { list ->
			if (list.none { it is LoadingState }) {
				selectionController?.retainAll(sections.flatMapTo(HashSet()) { it.ids })
			}
		}
		viewModel.onError.observeEvent(viewLifecycleOwner, SnackbarErrorObserver(binding.host.composeView, this))
		viewModel.onActionDone.observeEvent(viewLifecycleOwner, ReversibleActionObserver(binding.host.composeView))
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val bars = insets.systemBarsInsets
		val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
		leftInsetPx.intValue = maxOf(bars.left, cutout.left)
		rightInsetPx.intValue = maxOf(bars.right, cutout.right)
		bottomInsetPx.intValue = bars.bottom
		return insets.consumeAll(
			WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
		)
	}

	override fun onDestroyView() {
		selectionController = null
		lazyGridState = null
		composeScope = null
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
		composeScope?.launch {
			if (smooth) {
				if (state.firstVisibleItemIndex > 24) state.scrollToItem(24)
				state.animateScrollToItem(0)
			} else {
				state.scrollToItem(0)
			}
		}
	}

	// region AllBookmarksActions

	override fun onBookmarkClick(item: Bookmark) {
		val controller = selectionController ?: return
		if (controller.onItemClick(null, item.pageId)) {
			val isChecked = item.pageId in controller.peekCheckedIds()
			view?.hapticFeedback(if (isChecked) HapticEffect.LIGHT_CLICK else HapticEffect.DESELECT)
			return
		}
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

	override fun onSelectionChanged(controller: ListSelectionController, count: Int) {
		selectedIds.value = if (count == 0) emptySet() else controller.peekCheckedIds().toSet()
	}

	override fun onCreateActionMode(
		controller: ListSelectionController,
		menuInflater: MenuInflater,
		menu: Menu,
	): Boolean {
		menuInflater.inflate(R.menu.mode_bookmarks, menu)
		return true
	}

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
