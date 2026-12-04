package org.koitharu.kotatsu.details.ui.pager.chapters

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.ReaderIntent
import org.koitharu.kotatsu.core.prefs.ChaptersSortOrder
import org.koitharu.kotatsu.core.nav.dismissParentDialog
import org.koitharu.kotatsu.core.nav.dismissParentSheetWhenCovered
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.BaseFragment
import org.koitharu.kotatsu.core.ui.list.ListSelectionController
import org.koitharu.kotatsu.core.ui.list.OnListItemClickListener
import org.koitharu.kotatsu.core.ui.util.PagerNestedScrollHelper
import org.koitharu.kotatsu.core.ui.util.RecyclerViewOwner
import org.koitharu.kotatsu.core.ui.widgets.ChipsView
import org.koitharu.kotatsu.core.util.RecyclerViewScrollCallback
import org.koitharu.kotatsu.core.util.ext.findAppCompatDelegate
import org.koitharu.kotatsu.core.util.ext.findParentCallback
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.setTextAndVisible
import org.koitharu.kotatsu.databinding.FragmentChaptersBinding
import org.koitharu.kotatsu.details.ui.DetailsViewModel
import org.koitharu.kotatsu.details.ui.pager.ChaptersPagesSheet.Companion.detailsSheetInflater
import org.koitharu.kotatsu.details.ui.pager.ChaptersPagesSheet.Companion.detailsSheetSurfaceColor
import org.koitharu.kotatsu.details.ui.adapter.ChaptersAdapter
import org.koitharu.kotatsu.details.ui.adapter.ChaptersSelectionDecoration
import org.koitharu.kotatsu.details.ui.model.ChapterListItem
import org.koitharu.kotatsu.details.ui.pager.ChaptersPagesViewModel
import org.koitharu.kotatsu.details.ui.withVolumeHeaders
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.ui.adapter.TypedListSpacingDecoration
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.reader.ui.ReaderNavigationCallback
import org.koitharu.kotatsu.reader.ui.ReaderState
import org.koitharu.kotatsu.reader.ui.showChapterJumpDialog
import kotlin.math.roundToInt

@AndroidEntryPoint
class ChaptersFragment :
	BaseFragment<FragmentChaptersBinding>(),
	OnListItemClickListener<ChapterListItem>,
	RecyclerViewOwner,
	ChipsView.OnChipClickListener {

	private val viewModel by ChaptersPagesViewModel.ActivityVMLazy(this)

	private var chaptersAdapter: ChaptersAdapter? = null
	private var selectionController: ListSelectionController? = null

	// When the user toggles "reverse list" we keep the scrollbar where it was instead of letting the
	// RecyclerView follow the (now relocated) anchor item all the way to the bottom of the list.
	private var isInitialReverseValue = true
	private var pendingReverseScroll: Pair<Int, Int>? = null

	override val recyclerView: RecyclerView?
		get() = viewBinding?.recyclerViewChapters

	override fun onCreateViewBinding(
		inflater: LayoutInflater,
		container: ViewGroup?,
	) = FragmentChaptersBinding.inflate(detailsSheetInflater(inflater), container, false)

	override fun onViewBindingCreated(binding: FragmentChaptersBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		applyDetailsSheetBackground(binding)
		chaptersAdapter = ChaptersAdapter(this)
		selectionController = ListSelectionController(
			appCompatDelegate = checkNotNull(findAppCompatDelegate()),
			decoration = ChaptersSelectionDecoration(binding.root.context),
			registryOwner = this,
			callback = ChaptersSelectionCallback(viewModel, router, binding.recyclerViewChapters),
		)
		viewModel.isChaptersInGridView.observe(viewLifecycleOwner) { chaptersInGridView ->
			binding.recyclerViewChapters.layoutManager = if (chaptersInGridView) {
				GridLayoutManager(context, ChapterGridSpanHelper.getSpanCount(binding.recyclerViewChapters)).apply {
					spanSizeLookup = ChapterGridSpanHelper.SpanSizeLookup(binding.recyclerViewChapters)
				}
			} else {
				LinearLayoutManager(context)
			}
		}
		with(binding.recyclerViewChapters) {
			addItemDecoration(TypedListSpacingDecoration(context, true))
			checkNotNull(selectionController).attachToRecyclerView(this)
			setHasFixedSize(true)
			PagerNestedScrollHelper(this).bind(viewLifecycleOwner)
			adapter = chaptersAdapter
			ChapterGridSpanHelper.attach(this)
		}
		binding.chipsFilter.onChipClickListener = this
		viewModel.isLoading.observe(viewLifecycleOwner, this::onLoadingStateChanged)
		viewModel.isChaptersReversed.observe(viewLifecycleOwner) {
			// Skip the initial value; only react to actual toggles.
			if (isInitialReverseValue) {
				isInitialReverseValue = false
			} else {
				captureScrollForReverse()
			}
		}
		kotlinx.coroutines.flow.combine(
			viewModel.chapters,
			viewModel.chaptersQuery,
			viewModel.isDownloadedOnly,
			viewModel.chaptersSortOrder,
		) { list, query, downloadedOnly, sortOrder ->
			// Volume headers and "missing chapters" gaps only describe the source's own ordering, so
			// they are dropped once the list is re-sorted.
			if (sortOrder != ChaptersSortOrder.SOURCE) {
				ArrayList<ListModel>(list)
			} else {
				list.withVolumeHeaders(requireContext(), showMissingChapters = query.isEmpty() && !downloadedOnly)
			}
		}
			.flowOn(Dispatchers.Default)
			.observe(viewLifecycleOwner, this::onChaptersChanged)
		viewModel.quickFilter.observe(viewLifecycleOwner, this::onFilterChanged)
		viewModel.emptyReason.observe(viewLifecycleOwner) {
			binding.textViewHolder.setTextAndVisible(it?.msgResId ?: 0)
		}
		viewModel.onOpenChapterInBrowser.observeEvent(viewLifecycleOwner) { url ->
			val manga = viewModel.getMangaOrNull()
			router.openBrowser(url = url, source = manga?.source, title = manga?.title)
		}
	}

	private fun applyDetailsSheetBackground(binding: FragmentChaptersBinding) {
		if (viewModel !is DetailsViewModel) return
		val color = detailsSheetSurfaceColor()
		binding.root.setBackgroundColor(color)
		binding.scrollViewFilter.setBackgroundColor(color)
		binding.recyclerViewChapters.setBackgroundColor(color)
	}

	override fun onDestroyView() {
		chaptersAdapter = null
		selectionController = null
		super.onDestroyView()
	}

	override fun onItemClick(item: ChapterListItem, view: View) {
		if (selectionController?.onItemClick(view, item.chapter.id) == true) {
			view.postDelayed({
				view.isPressed = false
				view.jumpDrawablesToCurrentState()
			}, 250)
			view.clearFocus()
			return
		}
		val listener = findParentCallback(ReaderNavigationCallback::class.java)
		if (listener != null && listener.onChapterSelected(item.chapter)) {
			dismissParentDialog()
		} else {
			val state = if (item.isCurrent && viewModel.readingState.value?.chapterId == item.chapter.id) {
				viewModel.readingState.value!!
			} else {
				ReaderState(item.chapter.id, 0, 0)
			}
			val manga = viewModel.getMangaOrNull() ?: return
			val context = view.context
			viewLifecycleOwner.lifecycleScope.launch {
				val openReader = { peek: Boolean ->
					router.openReader(
						ReaderIntent.Builder(context)
							.manga(manga)
							.state(state)
							.apply { if (peek) peek() }
							.build(),
					)
					dismissParentSheetWhenCovered()
				}
				when (viewModel.getChapterOpenMode(item.chapter.id)) {
					ChaptersPagesViewModel.ChapterOpenMode.NORMAL -> openReader(false)
					ChaptersPagesViewModel.ChapterOpenMode.ASK -> showChapterJumpDialog(
						activity = requireActivity(),
						onPeek = { openReader(true) },
						onMoveProgress = { openReader(false) },
						onDisable = { viewModel.disableChapterJumpDialog() },
					)
				}
			}
		}
	}

	override fun onItemLongClick(item: ChapterListItem, view: View): Boolean {
		return selectionController?.onItemLongClick(view, item.chapter.id) == true
	}

	override fun onItemContextClick(item: ChapterListItem, view: View): Boolean {
		return selectionController?.onItemContextClick(view, item.chapter.id) == true
	}

	override fun onChipClick(chip: Chip, data: Any?) {
		if (data !is ListFilterOption.Branch) return
		viewModel.setSelectedBranch(data.titleText)
	}

	override fun onApplyWindowInsets(
		v: View,
		insets: WindowInsetsCompat
	): WindowInsetsCompat {
		viewBinding?.run {
			val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
			recyclerViewChapters.updatePadding(
				left = bars.left,
				right = bars.right,
				bottom = bars.bottom,
			)
			chipsFilter.updatePadding(
				left = bars.left,
				right = bars.right,
			)
		}
		return WindowInsetsCompat.CONSUMED
	}

	private fun onChaptersChanged(list: List<ListModel>) {
		val adapter = chaptersAdapter ?: return
		val reverseScroll = pendingReverseScroll
		when {
			adapter.itemCount == 0 -> {
				val position = list.indexOfFirst { it is ChapterListItem && it.isCurrent } - 1
				if (position > 0) {
					val offset = (resources.getDimensionPixelSize(R.dimen.chapter_list_item_height) * 0.6).roundToInt()
					adapter.setItems(
						list,
						RecyclerViewScrollCallback(requireViewBinding().recyclerViewChapters, position, offset),
					)
				} else {
					adapter.items = list
				}
			}

			reverseScroll != null -> {
				// Reverse toggled: restore the previous scrollbar position rather than chasing the
				// anchor item, which the diff moves to the opposite end of the list.
				pendingReverseScroll = null
				adapter.setItems(
					list,
					RecyclerViewScrollCallback(
						requireViewBinding().recyclerViewChapters,
						reverseScroll.first,
						reverseScroll.second,
					),
				)
			}

			else -> adapter.items = list
		}
	}

	private fun captureScrollForReverse() {
		val rv = viewBinding?.recyclerViewChapters ?: return
		val lm = rv.layoutManager as? LinearLayoutManager ?: return
		val position = lm.findFirstVisibleItemPosition()
		if (position == RecyclerView.NO_POSITION) {
			return
		}
		val offset = (lm.findViewByPosition(position)?.top ?: 0) - rv.paddingTop
		pendingReverseScroll = position to offset
	}

	private fun onFilterChanged(list: List<ChipsView.ChipModel>) {
		viewBinding?.chipsFilter?.run {
			setChips(list)
			isGone = list.isEmpty()
		}
	}

	private fun onLoadingStateChanged(isLoading: Boolean) {
		val binding = requireViewBinding()
		binding.progressBar.isVisible = isLoading
	}
}
