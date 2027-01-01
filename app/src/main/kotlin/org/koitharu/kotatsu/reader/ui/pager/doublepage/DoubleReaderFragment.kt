package org.koitharu.kotatsu.reader.ui.pager.doublepage

import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.os.NetworkState
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.list.lifecycle.RecyclerViewLifecycleDispatcher
import org.koitharu.kotatsu.core.util.ext.firstVisibleItemPosition
import org.koitharu.kotatsu.databinding.FragmentReaderDoubleBinding
import org.koitharu.kotatsu.reader.domain.PageLoader
import org.koitharu.kotatsu.reader.ui.ReaderState
import org.koitharu.kotatsu.reader.ui.pager.BaseReaderAdapter
import org.koitharu.kotatsu.reader.ui.pager.BaseReaderFragment
import org.koitharu.kotatsu.reader.ui.pager.ReaderPage
import javax.inject.Inject
import kotlin.math.absoluteValue

@AndroidEntryPoint
open class DoubleReaderFragment : BaseReaderFragment<FragmentReaderDoubleBinding>() {

	@Inject
	lateinit var networkState: NetworkState

	@Inject
	lateinit var pageLoader: PageLoader

	@Inject
	lateinit var settings: AppSettings

	private var recyclerLifecycleDispatcher: RecyclerViewLifecycleDispatcher? = null
	private var jumpTarget: ReaderPage? = null
	private var hasPendingSpreadAlign = false

	override fun onCreateViewBinding(
		inflater: LayoutInflater,
		container: ViewGroup?,
	) = FragmentReaderDoubleBinding.inflate(inflater, container, false)

	override fun onViewBindingCreated(
		binding: FragmentReaderDoubleBinding,
		savedInstanceState: Bundle?,
	) {
		super.onViewBindingCreated(binding, savedInstanceState)
		with(binding.recyclerView) {
			adapter = readerAdapter
			itemAnimator = null
			readerAdapter?.onSpreadChanged = ::realignVisibleSpread
			recyclerLifecycleDispatcher = RecyclerViewLifecycleDispatcher().also {
				addOnScrollListener(it)
			}
			addOnScrollListener(PageScrollListener())
			DoublePageSnapHelper(settings).attachToRecyclerView(this)
			bindPageCurl(binding.root) {
				(layoutManager as DoublePageLayoutManager).isCurlEnabled = binding.root.isCurlEnabled
			}
		}
	}

	override fun onDestroyView() {
		recyclerLifecycleDispatcher = null
		jumpTarget = null
		hasPendingSpreadAlign = false
		readerAdapter?.onSpreadChanged = null
		requireViewBinding().recyclerView.adapter = null
		super.onDestroyView()
	}

	override suspend fun onPagesChanged(pages: List<ReaderPage>, pendingState: ReaderState?) = coroutineScope {
		val items = launch {
			requireAdapter().setItems(pages)
			yield()
			viewBinding?.recyclerView?.let { rv ->
				recyclerLifecycleDispatcher?.invalidate(rv)
			}
		}
		if (pendingState != null) {
			hasPendingSpreadAlign = false
			val sourcePosition = pages.indexOfFirst {
				it.chapterId == pendingState.chapterId && it.index == pendingState.page
			}
			items.join()
			if (sourcePosition != -1) {
				jumpTarget = pages[sourcePosition]
				val position = requireAdapter().toAdapterPosition(sourcePosition).toPagePosition()
				with(requireViewBinding().recyclerView) {
					firstVisibleItemPosition = position
					awaitLayout()
				}
				val finalPosition = if (hasPendingSpreadAlign) {
					hasPendingSpreadAlign = false
					requireAdapter().toAdapterPosition(sourcePosition).toPagePosition().also { updated ->
						if (updated != position) scrollToAdapterPosition(updated)
					}
				} else {
					position
				}
				notifyPageChanged(finalPosition, finalPosition + 1)
			} else {
				Snackbar.make(requireView(), R.string.not_found_404, Snackbar.LENGTH_SHORT)
					.show()
			}
		} else {
			items.join()
		}
	}

	override fun onCreateAdapter() = DoublePagesAdapter(
		lifecycleOwner = viewLifecycleOwner,
		loader = pageLoader,
		readerSettingsProducer = viewModel.readerSettingsProducer,
		networkState = networkState,
		exceptionResolver = exceptionResolver,
	)

	override fun onZoomIn() {
		(viewBinding ?: return).recyclerView.visiblePageHolders()
			.forEach { it.onZoomIn() }
	}

	override fun onZoomOut() {
		(viewBinding ?: return).recyclerView.visiblePageHolders()
			.forEach { it.onZoomOut() }
	}

	override fun switchPageBy(delta: Int) {
		if (delta.absoluteValue > 1 || !isAnimationEnabled()) {
			// not switchPageTo: the reversed subclass would map this adapter position a second time
			scrollToAdapterPosition(getCurrentItem() + delta + delta)
			return
		}
		val rv = viewBinding?.recyclerView ?: return
		val distance = rv.width * delta
		rv.smoothScrollBy(distance, 0, AccelerateDecelerateInterpolator())
	}

	override fun switchPageTo(position: Int, smooth: Boolean) {
		val target = readerAdapter?.toAdapterPosition(position) ?: position
		jumpTarget = readerAdapter?.getItemOrNull(target)
		scrollToAdapterPosition(target)
	}

	private fun realignVisibleSpread() {
		if (isRestoringPosition) {
			hasPendingSpreadAlign = true
			return
		}
		val rv = viewBinding?.recyclerView ?: return
		if (rv.scrollState != RecyclerView.SCROLL_STATE_IDLE) return
		val lm = rv.layoutManager as LinearLayoutManager
		val first = lm.findFirstCompletelyVisibleItemPosition()
		val last = lm.findLastCompletelyVisibleItemPosition()
		val start = rv.findViewHolderForLayoutPosition(first)
		val end = rv.findViewHolderForLayoutPosition(last)
		val startPage = (start as? DoublePageHolder)?.boundData
		val endPage = (end as? DoublePageHolder)?.boundData
		val isReversed = (readerAdapter as? DoublePagesAdapter)?.isReversed == true
		val anchor = when {
			startPage == null && endPage == null -> if (isReversed) end ?: start else start ?: end
			startPage == null -> end
			endPage == null -> start
			startPage == jumpTarget -> start
			endPage == jumpTarget -> end
			isReversed -> end
			else -> start
		}
		val position = anchor?.bindingAdapterPosition ?: RecyclerView.NO_POSITION
		if (position >= 0) {
			scrollToAdapterPosition(position)
			notifyPageChanged(position.toPagePosition(), position.toPagePosition() + 1)
		}
	}

	private fun scrollToAdapterPosition(position: Int) {
		val lm = viewBinding?.recyclerView?.layoutManager as? LinearLayoutManager ?: return
		val targetPosition = position.toPagePosition()
		lm.scrollToPositionWithOffset(targetPosition, 0)
	}

	override fun getCurrentState(): ReaderState? = viewBinding?.run {
		val adapter = recyclerView.adapter as? BaseReaderAdapter<*>
		val page = adapter?.getNearestPageOrNull(getCurrentItem()) ?: return@run null
		ReaderState(
			chapterId = page.chapterId,
			page = page.index,
			scroll = 0,
		)
	}

	protected open fun notifyPageChanged(lowerPos: Int, upperPos: Int) {
		val range = readerAdapter?.toSourcePositionRange(lowerPos, upperPos) ?: return
		viewModel.onCurrentPageChanged(range.first, range.last)
	}

	private fun getCurrentItem() = (requireViewBinding().recyclerView.layoutManager as LinearLayoutManager)
		.findFirstCompletelyVisibleItemPosition().toPagePosition()

	private fun Int.toPagePosition() = this and 1.inv()

	private inner class PageScrollListener : RecyclerView.OnScrollListener() {

		private var firstPos = RecyclerView.NO_POSITION
		private var lastPos = RecyclerView.NO_POSITION

		override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
			super.onScrolled(recyclerView, dx, dy)
			val lm = recyclerView.layoutManager as? DoublePageLayoutManager
			if (lm == null) {
				firstPos = RecyclerView.NO_POSITION
				lastPos = RecyclerView.NO_POSITION
				return
			}
			if (dx != 0 && !isRestoringPosition) jumpTarget = null
			val newFirstPos = lm.findFirstVisibleItemPosition()
			val newLastPos = lm.findLastVisibleItemPosition()
			if (lm.isCurlEnabled) {
				val start = newFirstPos.toPagePosition()
				val idle = recyclerView.scrollState == RecyclerView.SCROLL_STATE_IDLE
				viewBinding?.root?.showSpreadTurn(recyclerView, start, if (idle) 0f else lm.spreadOffset(start), dx)
				// Loading adjacent pages can shift the visible pair by one slot without a swipe.
				if (idle && newFirstPos >= 0 && newFirstPos != start) {
					recyclerView.post { realignVisibleSpread() }
					return
				}
			}
			if (!isRestoringPosition && (newFirstPos != firstPos || newLastPos != lastPos)) {
				firstPos = newFirstPos
				lastPos = newLastPos
				notifyPageChanged(newFirstPos, newLastPos)
			}
		}
	}
}
