package org.koitharu.kotatsu.filter.ui

import android.view.View
import android.view.ViewTreeObserver
import androidx.annotation.CallSuper
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import androidx.core.view.updatePadding
import androidx.viewbinding.ViewBinding
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.sheet.AdaptiveSheetBehavior.Companion.STATE_DRAGGING
import org.koitharu.kotatsu.core.ui.sheet.AdaptiveSheetBehavior.Companion.STATE_EXPANDED
import org.koitharu.kotatsu.core.ui.sheet.AdaptiveSheetBehavior.Companion.STATE_SETTLING
import org.koitharu.kotatsu.core.ui.sheet.AdaptiveSheetCallback
import org.koitharu.kotatsu.core.ui.sheet.AdaptiveSheetHeaderBar
import org.koitharu.kotatsu.core.ui.sheet.BaseAdaptiveSheet
import org.koitharu.kotatsu.core.util.ext.consume
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.core.util.ext.observe
import com.google.android.material.R as materialR

/** A filter sheet whose Save and Reset buttons stay at the bottom of the screen while the sheet is dragged. */
abstract class PinnedButtonsSheet<B : ViewBinding> : BaseAdaptiveSheet<B>(), AdaptiveSheetCallback {

	protected abstract val headerBar: AdaptiveSheetHeaderBar?
	protected abstract val layoutBottom: View?

	protected val bottomSheet: View?
		get() = dialog?.findViewById(materialR.id.design_bottom_sheet)

	protected var systemBarsBottom = 0
		private set

	// The pinned button row is positioned from the sheet's live top offset. Sheet callbacks alone
	// don't cover every frame that offset can change (first layout, settle, the row's own height
	// arriving late), which left the row sitting low or entirely off-screen — so it re-syncs before
	// each draw and the work is skipped when nothing moved.
	private var offsetSyncListener: ViewTreeObserver.OnPreDrawListener? = null
	private var syncedSheetTop = Int.MIN_VALUE
	private var syncedBarHeight = -1
	private var syncedBarsBottom = -1

	/** How much of the content's end is out of reach at this offset, below the screen or under the buttons. */
	protected abstract fun hiddenContentHeight(sheetTop: Int, barHeight: Int): Int

	protected abstract fun setContentBottomPadding(padding: Int)

	/** The sheet came to rest after a drag or an animation. */
	protected open fun onSheetSettled() = Unit

	protected fun setUpButtons(filter: FilterCoordinator, buttonSave: View, buttonReset: View, onReset: () -> Unit) {
		buttonSave.setOnClickListener { showSaveFilterDialog(filter) }
		buttonReset.setOnClickListener { onReset() }
		filter.canSaveFilter.observe(viewLifecycleOwner) {
			buttonSave.isEnabled = it
			buttonReset.isEnabled = it
		}
		addSheetCallback(this, viewLifecycleOwner)
		layoutBottom?.doOnLayout { bottomSheet?.let(::updateLayoutForOffset) }
	}

	@CallSuper
	override fun onStart() {
		super.onStart()
		setHalfExpanded()
		attachOffsetSync()
	}

	override fun onStop() {
		detachOffsetSync()
		super.onStop()
	}

	private fun attachOffsetSync() {
		if (offsetSyncListener != null) {
			return
		}
		val sheet = bottomSheet ?: return
		val listener = ViewTreeObserver.OnPreDrawListener {
			updateLayoutForOffset(sheet)
			true
		}
		offsetSyncListener = listener
		sheet.viewTreeObserver.addOnPreDrawListener(listener)
	}

	private fun detachOffsetSync() {
		val listener = offsetSyncListener ?: return
		offsetSyncListener = null
		bottomSheet?.viewTreeObserver?.removeOnPreDrawListener(listener)
	}

	final override fun onStateChanged(sheet: View, newState: Int) {
		updateLayoutForOffset(sheet)
		if (newState == STATE_DRAGGING || newState == STATE_SETTLING) {
			return
		}
		onSheetSettled()
		// Snap the drag handle to its resting state for programmatic moves; manual drags drive it via onSlide.
		headerBar?.setDragHandleCollapseProgress(if (newState == STATE_EXPANDED) 1f else 0f)
	}

	final override fun onSlide(sheet: View, slideOffset: Float) {
		updateLayoutForOffset(sheet)
		// Melt the drag handle away over the top stretch of the drag so reaching full screen is one
		// seamless motion rather than the handle snapping out once expanded.
		headerBar?.setDragHandleCollapseFromSlide(slideOffset)
	}

	private fun updateLayoutForOffset(sheet: View) {
		val bar = layoutBottom ?: return
		val top = sheet.top
		val barHeight = bar.height
		// Called before every draw, so bail out unless something that feeds the layout actually moved.
		if (top == syncedSheetTop && barHeight == syncedBarHeight && systemBarsBottom == syncedBarsBottom) {
			return
		}
		syncedSheetTop = top
		syncedBarHeight = barHeight
		syncedBarsBottom = systemBarsBottom
		bar.translationY = -top.toFloat()
		bar.setBackgroundColor(sheetSurfaceColor(sheet))
		setContentBottomPadding(
			resources.getDimensionPixelOffset(R.dimen.margin_small) + hiddenContentHeight(top, barHeight),
		)
	}

	@CallSuper
	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val typeMask = WindowInsetsCompat.Type.systemBars()
		systemBarsBottom = insets.getInsets(typeMask).bottom
		// The action buttons sit at the bottom, so the navigation-bar inset must keep them clear.
		// Preserve the layout's own vertical breathing room on top of the system inset.
		val basePadding = resources.getDimensionPixelOffset(R.dimen.margin_small)
		layoutBottom?.updatePadding(bottom = basePadding + systemBarsBottom)
		val sheet = bottomSheet
		if (sheet != null) {
			updateLayoutForOffset(sheet)
		} else {
			// A tablet's side sheet doesn't move, so the buttons just stay at its end.
			layoutBottom?.run {
				setBackgroundColor(requireContext().getThemeColor(android.R.attr.colorBackground))
				setContentBottomPadding(basePadding + systemBarsBottom + height)
			}
		}
		return insets.consume(v, typeMask, bottom = true)
	}
}
