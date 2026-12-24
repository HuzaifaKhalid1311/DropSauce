package org.koitharu.kotatsu.reader.ui.pager

import android.os.Build
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import androidx.core.view.children
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import androidx.viewpager2.widget.ViewPager2.PageTransformer
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.os.NetworkState
import org.koitharu.kotatsu.core.prefs.ReaderAnimation
import org.koitharu.kotatsu.core.ui.list.lifecycle.PagerLifecycleDispatcher
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.doOnPageChanged
import org.koitharu.kotatsu.core.util.ext.findCurrentViewHolder
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.recyclerView
import org.koitharu.kotatsu.core.util.ext.resetTransformations
import org.koitharu.kotatsu.databinding.FragmentReaderPagerBinding
import org.koitharu.kotatsu.reader.domain.PageLoader
import org.koitharu.kotatsu.reader.ui.ReaderState
import org.koitharu.kotatsu.reader.ui.pager.standard.NoAnimPageTransformer
import org.koitharu.kotatsu.reader.ui.pager.standard.PageAnimTransformer
import org.koitharu.kotatsu.reader.ui.pager.standard.PageHolder
import org.koitharu.kotatsu.reader.ui.pager.standard.PagerEventSupplier
import org.koitharu.kotatsu.reader.ui.pager.standard.PagesAdapter
import javax.inject.Inject
import kotlin.math.absoluteValue
import kotlin.math.roundToInt
import kotlin.math.sign

@AndroidEntryPoint
abstract class BasePagerReaderFragment : BaseReaderFragment<FragmentReaderPagerBinding>(),
	View.OnGenericMotionListener {

	@Inject
	lateinit var networkState: NetworkState

	@Inject
	lateinit var pageLoader: PageLoader

	private var pagerLifecycleDispatcher: PagerLifecycleDispatcher? = null

	override fun onCreateViewBinding(
		inflater: LayoutInflater,
		container: ViewGroup?,
	) = FragmentReaderPagerBinding.inflate(inflater, container, false)

	override fun onViewBindingCreated(
		binding: FragmentReaderPagerBinding,
		savedInstanceState: Bundle?,
	) {
		super.onViewBindingCreated(binding, savedInstanceState)
		with(binding.pager) {
			onInitPager(this)
			doOnPageChanged {
				if (!isRestoringPosition) notifyPageChanged(it)
				zoomLeftPagesToHalf(it)
				// A swipe picks its target before it settles; splitting then would put the other half in
				// that target slot, so the swipe lands on it. Jumps without a swipe are already idle.
				if (scrollState == ViewPager2.SCROLL_STATE_IDLE) splitLeftPage(it)
				updateSpread()
			}
			registerOnPageChangeCallback(
				object : ViewPager2.OnPageChangeCallback() {
					override fun onPageScrollStateChanged(state: Int) {
						if (state == ViewPager2.SCROLL_STATE_IDLE) splitLeftPage(currentItem)
					}
				},
			)
			setOnGenericMotionListener(this@BasePagerReaderFragment)
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
				recyclerView?.defaultFocusHighlightEnabled = false
			}
			PagerEventSupplier(this).attach()
			pagerLifecycleDispatcher = PagerLifecycleDispatcher(this).also {
				registerOnPageChangeCallback(it)
			}
			adapter = readerAdapter
		}
		readerAdapter?.onPageShown = ::updateSpread

		viewModel.pageAnimation.observe(viewLifecycleOwner) {
			val transformer = when (it) {
				ReaderAnimation.NONE -> NoAnimPageTransformer(binding.pager.orientation)
				ReaderAnimation.DEFAULT -> null
				ReaderAnimation.ADVANCED -> onCreateAdvancedTransformer()
			}
			binding.pager.setPageTransformer(transformer)
			if (transformer == null) {
				binding.pager.recyclerView?.children?.forEach { view ->
					view.resetTransformations()
				}
			}
		}
		viewModel.pageSensitivity.observe(viewLifecycleOwner) { binding.pager.setSwipeSensitivity(it) }
		viewModel.readerSettingsProducer.map { it.isSplitWideEnabled }.distinctUntilChanged()
			.observe(viewLifecycleOwner) { isSplit ->
				if (!isSplit) readerAdapter?.clearSplits()
			}
	}

	override fun onDestroyView() {
		viewModel.pageSpread.value = null
		pagerLifecycleDispatcher = null
		requireViewBinding().pager.adapter = null
		super.onDestroyView()
	}

	override fun onZoomIn() {
		(viewBinding?.pager?.findCurrentViewHolder() as? PageHolder)?.onZoomIn()
	}

	override fun onZoomOut() {
		(viewBinding?.pager?.findCurrentViewHolder() as? PageHolder)?.onZoomOut()
	}

	override fun toggleWholeSpread() {
		val holder = viewBinding?.pager?.findCurrentViewHolder() as? PageHolder ?: return
		holder.showWhole(holder.spreadState == false)
		// Shown whole, its two halves become one pager item until the page is left.
		readerAdapter?.setWholePage(holder.boundData?.takeIf { holder.spreadState == true })
		updateSpread()
	}

	/**
	 * Leaving a page shown whole zooms it back into its half during the slide, the same way the button does.
	 * Pages are compared, not positions: merging the halves shifts positions and re-selects the same page.
	 */
	private fun zoomLeftPagesToHalf(position: Int) {
		if (viewModel.readerSettingsProducer.value.isSplitWideManual) return // pages rest whole there
		val page = readerAdapter?.getItemOrNull(position)?.copy(isSecondHalf = false)
		val list = viewBinding?.pager?.recyclerView ?: return
		for (child in list.children) {
			val holder = list.getChildViewHolder(child) as? PageHolder ?: continue
			if (holder.boundData?.copy(isSecondHalf = false) != page) holder.showWhole(false)
		}
	}

	/** Once settled on a different page, the page shown whole gets its other half back in the pager. */
	private fun splitLeftPage(position: Int) {
		val adapter = readerAdapter ?: return
		val page = adapter.getItemOrNull(position)?.copy(isSecondHalf = false)
		if (adapter.wholePage?.copy(isSecondHalf = false) != page) adapter.setWholePage(null)
		if (!viewModel.readerSettingsProducer.value.isSplitWideManual) return
		// Manual splitting: a page split from the button is whole again once left.
		adapter.retainSplit(page)
		val list = viewBinding?.pager?.recyclerView ?: return
		for (child in list.children) {
			val holder = list.getChildViewHolder(child) as? PageHolder ?: continue
			if (holder.boundData?.copy(isSecondHalf = false) != page) holder.restoreWhole()
		}
	}

	/** Publishes the current page's spread state for the reader's button. */
	private fun updateSpread() {
		viewModel.pageSpread.value = (viewBinding?.pager?.findCurrentViewHolder() as? PageHolder)?.spreadState
	}

	override fun onGenericMotion(v: View?, event: MotionEvent): Boolean {
		if (event.source and InputDevice.SOURCE_CLASS_POINTER != 0) {
			if (event.actionMasked == MotionEvent.ACTION_SCROLL) {
				val axisValue = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
				val withCtrl = event.metaState and KeyEvent.META_CTRL_MASK != 0
				if (!withCtrl) {
					onWheelScroll(axisValue)
					return true
				}
			}
		}
		return false
	}

	override suspend fun onPagesChanged(pages: List<ReaderPage>, pendingState: ReaderState?) = coroutineScope {
		val items = launch {
			requireAdapter().setItems(pages)
			yield()
			pagerLifecycleDispatcher?.postInvalidate()
		}
		if (pendingState != null) {
			val position = pages.indexOfFirst {
				it.chapterId == pendingState.chapterId && it.index == pendingState.page
			}
			items.join()
			if (position != -1) {
				val adapterPosition = requireAdapter().toAdapterPosition(position)
				with(requireViewBinding().pager) {
					setCurrentItem(adapterPosition, false)
					awaitLayout()
				}
				notifyPageChanged(adapterPosition)
			} else {
				Snackbar.make(requireView(), R.string.not_found_404, Snackbar.LENGTH_SHORT)
					.show()
			}
		} else {
			items.join()
		}
	}

	override fun onCreateAdapter(): BaseReaderAdapter<*> = PagesAdapter(
		lifecycleOwner = viewLifecycleOwner,
		loader = pageLoader,
		readerSettingsProducer = viewModel.readerSettingsProducer,
		networkState = networkState,
		exceptionResolver = exceptionResolver,
	)

	override fun switchPageBy(delta: Int) {
		with(requireViewBinding().pager) {
			val target = currentItem + delta
			val lastIndex = (adapter?.itemCount ?: 0) - 1
			if (lastIndex >= 0 && target !in 0..lastIndex) {
				// Trying to page past the very first / last loaded page — give a "blocked" cue
				// instead of silently doing nothing.
				hapticFeedback(HapticEffect.REJECT)
			}
			setCurrentItem(target, isAnimationEnabled())
		}
	}

	override fun switchPageTo(position: Int, smooth: Boolean) {
		val target = requireAdapter().toAdapterPosition(position)
		with(requireViewBinding().pager) {
			setCurrentItem(
				target,
				smooth && isAnimationEnabled() && (currentItem - target).absoluteValue < SMOOTH_SCROLL_LIMIT,
			)
		}
	}

	override fun getCurrentState(): ReaderState? = viewBinding?.run {
		val adapter = pager.adapter as? BaseReaderAdapter<*>
		val page = adapter?.getNearestPageOrNull(pager.currentItem) ?: return@run null
		ReaderState(
			chapterId = page.chapterId,
			page = page.index,
			scroll = 0,
		)
	}

	/** How far a swipe goes before the pager follows it: 1 is the system's own distance, lower needs a longer swipe. */
	private fun ViewPager2.setSwipeSensitivity(sensitivity: Float) {
		val extra = (1f - sensitivity) * MAX_EXTRA_SWIPE_DP * resources.displayMetrics.density
		val slop = ViewConfiguration.get(context).scaledPagingTouchSlop + extra.roundToInt()
		// RecyclerView only offers two fixed distances and has no setter for others
		runCatching {
			RecyclerView::class.java.getDeclaredField("mTouchSlop").apply {
				isAccessible = true
				setInt(recyclerView, slop)
			}
		}.onFailure { it.printStackTraceDebug() }
	}

	protected open fun onWheelScroll(axisValue: Float) {
		switchPageBy(-axisValue.sign.toInt())
	}

	protected open fun onCreateAdvancedTransformer(): PageTransformer = PageAnimTransformer()

	protected open fun onInitPager(pager: ViewPager2) {
		pager.offscreenPageLimit = 2
	}

	/** [page] is a pager position; the reader counts pages without split second halves or chapter breaks. */
	protected open fun notifyPageChanged(page: Int) {
		val pos = readerAdapter?.toSourcePositionOrNull(page) ?: return
		viewModel.onCurrentPageChanged(pos, pos)
	}

	companion object {

		const val SMOOTH_SCROLL_LIMIT = 3
		private const val MAX_EXTRA_SWIPE_DP = 80
	}
}
