package org.koitharu.kotatsu.scrobbling.common.ui.selector

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.graphics.drawable.DrawableWrapperCompat
import androidx.appcompat.widget.SearchView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.fragment.app.viewModels
import androidx.recyclerview.widget.AsyncListDiffer
import androidx.recyclerview.widget.RecyclerView.NO_ID
import com.google.android.material.tabs.TabLayout
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.ExceptionResolver
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.ui.list.OnListItemClickListener
import org.koitharu.kotatsu.core.ui.list.PaginationScrollListener
import org.koitharu.kotatsu.core.ui.sheet.AdaptiveSheetBehavior.Companion.STATE_EXPANDED
import org.koitharu.kotatsu.core.ui.sheet.AdaptiveSheetCallback
import org.koitharu.kotatsu.core.ui.sheet.BaseAdaptiveSheet
import org.koitharu.kotatsu.core.ui.util.PredictiveBackCallback
import org.koitharu.kotatsu.core.util.RecyclerViewScrollCallback
import org.koitharu.kotatsu.core.util.ext.consume
import org.koitharu.kotatsu.core.util.ext.firstVisibleItemPosition
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.setProgressIcon
import org.koitharu.kotatsu.core.util.ext.setTabsEnabled
import org.koitharu.kotatsu.core.util.ext.viewLifecycleScope
import org.koitharu.kotatsu.databinding.SheetScrobblingSelectorBinding
import org.koitharu.kotatsu.list.ui.adapter.ListStateHolderListener
import org.koitharu.kotatsu.list.ui.adapter.TypedListSpacingDecoration
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingFooter
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerManga
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerMangaType
import org.koitharu.kotatsu.scrobbling.common.ui.selector.adapter.ScrobblerMangaSelectionDecoration
import org.koitharu.kotatsu.scrobbling.common.ui.selector.adapter.ScrobblerSelectorAdapter

@AndroidEntryPoint
class ScrobblingSelectorSheet :
	BaseAdaptiveSheet<SheetScrobblingSelectorBinding>(),
	OnListItemClickListener<ScrobblerManga>,
	PaginationScrollListener.Callback,
	View.OnClickListener,
	SearchView.OnQueryTextListener,
	TabLayout.OnTabSelectedListener,
	ListStateHolderListener,
	AdaptiveSheetCallback,
	AsyncListDiffer.ListListener<ListModel> {

	private var paginationScrollListener: PaginationScrollListener? = null
	private val viewModel by viewModels<ScrobblingSelectorViewModel>()

	private val searchBackCallback = object : PredictiveBackCallback(false) {
		override val backPreviewTarget: View?
			get() = view

		override fun onBackConfirmed() {
			collapseSearch()
		}
	}

	override fun onCreateViewBinding(inflater: LayoutInflater, container: ViewGroup?): SheetScrobblingSelectorBinding {
		return SheetScrobblingSelectorBinding.inflate(inflater, container, false)
	}

	override fun onViewBindingCreated(binding: SheetScrobblingSelectorBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		disableFitToContents()
		addSheetCallback(this, viewLifecycleOwner)
		val listAdapter = ScrobblerSelectorAdapter(this, this)
		listAdapter.addListListener(this)
		val decoration = ScrobblerMangaSelectionDecoration(binding.root.context)
		with(binding.recyclerView) {
			scrollbarMargin = resources.getDimensionPixelOffset(R.dimen.list_margin_end)
			adapter = listAdapter
			fastScroller.setSectionIndexer { _, position ->
				(listAdapter.items.getOrNull(position) as? ScrobblerManga)?.name
			}
			addItemDecoration(decoration)
			addItemDecoration(TypedListSpacingDecoration(context, false))
			addOnScrollListener(
				PaginationScrollListener(4, this@ScrobblingSelectorSheet).also {
					paginationScrollListener = it
				},
			)
		}
		binding.buttonDone.setOnClickListener(this)
		setupSearch(binding)
		onBackPressedDispatcher.addCallback(viewLifecycleOwner, searchBackCallback)
		initTabs()
		initTypeTabs()
		if (viewModel.isBulkPick) {
			// Link your library works on one tracker: what is being linked, and where, takes the tabs' place
			binding.textViewBulkTitle.text = viewModel.manga.title
			viewModel.availableScrobblers.firstOrNull()?.let {
				binding.imageViewTracker.setImageResource(it.scrobblerService.iconResId)
			}
		}
		setSearchExpanded(false)

		viewModel.content.observe(viewLifecycleOwner, listAdapter)
		viewModel.selectedItemId.observe(viewLifecycleOwner) {
			decoration.checkedItemId = it
			binding.recyclerView.invalidateItemDecorations()
		}
		viewModel.onError.observeEvent(viewLifecycleOwner, ::onError)
		viewModel.onClose.observeEvent(viewLifecycleOwner) {
			dismiss()
		}
		viewModel.isLoading.observe(viewLifecycleOwner) { isLoading ->
			binding.buttonDone.isEnabled = !isLoading
			if (isLoading) {
				binding.buttonDone.setProgressIcon()
			} else {
				binding.buttonDone.icon = null
			}
			binding.tabs.setTabsEnabled(!isLoading)
			binding.tabsType.setTabsEnabled(!isLoading)
		}
		viewModel.selectedScrobblerIndex.observe(viewLifecycleOwner) { index ->
			val tab = binding.tabs.getTabAt(index)
			if (tab != null && !tab.isSelected) {
				tab.select()
			}
		}
	}

	override fun onDestroyView() {
		super.onDestroyView()
		paginationScrollListener = null
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val typeMask = WindowInsetsCompat.Type.systemBars()
		val basePadding = v.resources.getDimensionPixelOffset(R.dimen.list_spacing_normal)
		viewBinding?.recyclerView?.updatePadding(
			bottom = basePadding + insets.getInsets(typeMask).bottom,
		)
		return insets.consume(v, typeMask, bottom = true)
	}

	override fun onCurrentListChanged(previousList: MutableList<ListModel>, currentList: MutableList<ListModel>) {
		if (previousList.singleOrNull() is LoadingFooter) {
			val rv = viewBinding?.recyclerView ?: return
			val selectedId = viewModel.selectedItemId.value
			val target = if (selectedId == NO_ID) {
				0
			} else {
				currentList.indexOfFirst { it is ScrobblerManga && it.id == selectedId }.coerceAtLeast(0)
			}
			rv.post(RecyclerViewScrollCallback(rv, target, if (target == 0) 0 else rv.height / 3))
			paginationScrollListener?.postInvalidate(rv)
		}
	}

	override fun onClick(v: View) {
		when (v.id) {
			R.id.button_done -> viewModel.onDoneClick()
		}
	}

	override fun onItemClick(item: ScrobblerManga, view: View) {
		viewModel.selectItem(item.id)
	}

	override fun onRetryClick(error: Throwable) {
		if (ExceptionResolver.canResolve(error)) {
			viewLifecycleScope.launch {
				if (exceptionResolver.resolve(error)) {
					viewModel.retry()
				}
			}
		} else {
			viewModel.retry()
		}
	}

	override fun onEmptyActionClick() {
		openSearch()
	}

	override fun onScrolledToEnd() {
		viewModel.loadNextPage()
	}

	override fun onQueryTextSubmit(query: String?): Boolean {
		if (query == null || query.length < 3) {
			return false
		}
		viewModel.search(query)
		collapseSearch()
		return true
	}

	override fun onQueryTextChange(newText: String?): Boolean = false

	override fun onTabSelected(tab: TabLayout.Tab) {
		viewModel.setScrobblerIndex(tab.position)
	}

	override fun onTabUnselected(tab: TabLayout.Tab?) = Unit

	override fun onTabReselected(tab: TabLayout.Tab?) {
		if (!isExpanded) {
			setExpanded(isExpanded = true, isLocked = behavior?.isDraggable == false)
		}
		requireViewBinding().recyclerView.firstVisibleItemPosition = 0
	}

	private fun openSearch() {
		viewBinding?.searchView?.isIconified = false
	}

	private fun setupSearch(binding: SheetScrobblingSelectorBinding) {
		with(binding.searchView) {
			setIconifiedByDefault(true)
			setOnQueryTextListener(this@ScrobblingSelectorSheet)
			queryHint = getString(R.string.search)
			setOnSearchClickListener {
				setSearchExpanded(true)
				setExpanded(isExpanded = true, isLocked = true)
				searchBackCallback.isEnabled = true
			}
			setOnCloseListener {
				setSearchExpanded(false)
				setExpanded(isExpanded = false, isLocked = false)
				searchBackCallback.isEnabled = false
				false
			}
		}
	}

	// Collapsed: a search icon at the end of the bar next to the tabs and the done button. Expanded:
	// the field takes the whole bar (tabs and done step aside).
	private fun setSearchExpanded(expanded: Boolean) {
		val binding = viewBinding ?: return
		binding.tabs.isVisible = !expanded && !viewModel.isBulkPick
		binding.layoutBulkTitle.isVisible = !expanded && viewModel.isBulkPick
		binding.buttonDone.isVisible = !expanded
		binding.searchView.updateLayoutParams<LinearLayout.LayoutParams> {
			width = if (expanded) 0 else LinearLayout.LayoutParams.WRAP_CONTENT
			weight = if (expanded) 1f else 0f
		}
	}

	override fun onStateChanged(sheet: View, newState: Int) {
		// Snap the handle to its final state for programmatic moves, where no slide is dispatched.
		viewBinding?.headerBar?.setDragHandleCollapseProgress(if (newState == STATE_EXPANDED) 1f else 0f)
	}

	override fun onSlide(sheet: View, slideOffset: Float) {
		// Melt the drag handle away over the top of the drag, so reaching full screen is one upward
		// motion instead of a rise followed by a band of empty space where the handle used to be.
		viewBinding?.headerBar?.setDragHandleCollapseFromSlide(slideOffset)
	}

	private fun collapseSearch() {
		val searchView = viewBinding?.searchView ?: return
		searchView.setQuery("", false)
		if (!searchView.isIconified) {
			searchView.isIconified = true
		}
	}

	private fun onError(e: Throwable) {
		Toast.makeText(requireContext(), e.getDisplayMessage(resources), Toast.LENGTH_LONG).show()
		if (viewModel.isEmpty) {
			dismissAllowingStateLoss()
		}
	}

	private fun initTabs() {
		val entries = viewModel.availableScrobblers
		val tabs = requireViewBinding().tabs
		val selectedId = arguments?.getInt(AppRouter.KEY_ID, -1) ?: -1
		tabs.removeAllTabs()
		tabs.clearOnTabSelectedListeners()
		for (entry in entries) {
			val tab = tabs.newTab()
			tab.tag = entry.scrobblerService
			val iconRes = entry.scrobblerService.iconResId
			if (entry.scrobblerService.isBitmapIcon) {
				// TabLayout tints an icon as soon as it is set and again on every selection change,
				// flattening a colour logo; hand it an untouched copy that ignores tinting.
				val icon = ContextCompat.getDrawable(tabs.context, iconRes)?.mutate()
				tab.icon = icon?.let {
					object : DrawableWrapperCompat(it) {
						override fun setTintList(tint: ColorStateList?) = Unit
					}
				}
			} else {
				tab.setIcon(iconRes)
			}
			tab.setText(entry.scrobblerService.titleResId)
			tabs.addTab(tab)
			if (entry.scrobblerService.id == selectedId) {
				tab.select()
			}
		}
		// Listen only after the initial pick: re-selecting the auto-selected first tab counted as a
		// reselect tap, which expands the sheet to full screen right as it opens.
		viewModel.setScrobblerIndex(tabs.selectedTabPosition)
		tabs.addOnTabSelectedListener(this)
	}

	private fun initTypeTabs() {
		val tabs = requireViewBinding().tabsType
		tabs.removeAllTabs()
		tabs.clearOnTabSelectedListeners()
		for (type in ScrobblerMangaType.entries) {
			tabs.addTab(tabs.newTab().setText(type.titleResId))
		}
		// select before listening so restoring the initial tab does not kick off a redundant reload
		tabs.getTabAt(viewModel.selectedTypeIndex.value)?.select()
		tabs.addOnTabSelectedListener(
			object : TabLayout.OnTabSelectedListener {
				override fun onTabSelected(tab: TabLayout.Tab) = viewModel.setTypeIndex(tab.position)

				override fun onTabUnselected(tab: TabLayout.Tab?) = Unit

				override fun onTabReselected(tab: TabLayout.Tab?) = Unit
			},
		)
	}
}
