package org.koitharu.kotatsu.filter.ui.mihon

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import androidx.fragment.app.viewModels
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.withCreationCallback
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.databinding.SheetFilterMihonBinding
import org.koitharu.kotatsu.filter.ui.FilterCoordinator
import org.koitharu.kotatsu.filter.ui.PinnedButtonsSheet
import org.koitharu.kotatsu.settings.compose.DropSauceTheme

@AndroidEntryPoint
class MihonFilterSheetFragment : PinnedButtonsSheet<SheetFilterMihonBinding>() {

	override val headerBar get() = viewBinding?.headerBar
	override val layoutBottom get() = viewBinding?.layoutBottom

	private val viewModel by viewModels<MihonFilterViewModel>(
		extrasProducer = {
			defaultViewModelCreationExtras.withCreationCallback<MihonFilterViewModel.Factory> { factory ->
				factory.create(FilterCoordinator.require(this))
			}
		},
	)

	// Insets and sheet-offset driven padding for the Compose list, in pixels.
	private val listPaddingLeft = mutableIntStateOf(0)
	private val listPaddingRight = mutableIntStateOf(0)
	private val listPaddingBottom = mutableIntStateOf(0)

	// Height the filter list needs when it fits on screen, reported by the Compose list; null when
	// the content is taller than the viewport (or isn't measurable yet).
	private val listContentHeight = mutableStateOf<Int?>(null)

	override fun onCreateViewBinding(inflater: LayoutInflater, container: ViewGroup?): SheetFilterMihonBinding {
		return SheetFilterMihonBinding.inflate(inflater, container, false)
	}

	override fun onViewBindingCreated(binding: SheetFilterMihonBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		binding.composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		binding.composeView.setContent {
			DropSauceTheme {
				val items by viewModel.items.collectAsState()
				val isLoading by viewModel.isLoading.collectAsState()
				val isEmpty by viewModel.isEmptyState.collectAsState()
				val density = LocalDensity.current
				MihonFilterContent(
					items = items,
					isLoading = isLoading,
					isEmpty = isEmpty,
					listener = viewModel,
					contentPadding = with(density) {
						PaddingValues(
							start = listPaddingLeft.intValue.toDp(),
							end = listPaddingRight.intValue.toDp(),
							bottom = listPaddingBottom.intValue.toDp(),
						)
					},
					onContentHeight = ::onContentHeightChanged,
					onScrolledDown = ::onScrolledDownChanged,
				)
			}
		}
		setUpButtons(FilterCoordinator.require(this), binding.buttonSave, binding.buttonReset, onReset = viewModel::reset)
	}

	override fun onStart() {
		super.onStart()
		viewBinding?.root?.doOnLayout { adjustHeightToContent() }
	}

	/**
	 * A Compose list doesn't take part in the View nested-scroll chain, so BottomSheetBehavior would
	 * otherwise grab every downward drag and pull the sheet shut mid-list. Locking the drag while the
	 * list is scrolled hands those drags back to the list, and unlocking it at the top restores the
	 * normal swipe-down-to-dismiss.
	 */
	private fun onScrolledDownChanged(isScrolledDown: Boolean) {
		(dialog as? BottomSheetDialog)?.behavior?.isDraggable = !isScrolledDown
	}

	/** Re-fits the sheet whenever the list reports a different content height. */
	private fun onContentHeightChanged(height: Int?) {
		if (listContentHeight.value == height) {
			return
		}
		listContentHeight.value = height
		adjustHeightToContent()
	}

	/**
	 * Shrinks the half-expanded resting height when the filter list is shorter than the default
	 * half-page height, so short filter sets don't leave a large empty area. The sheet stays
	 * draggable to full screen either way.
	 */
	private fun adjustHeightToContent() {
		val sheetDialog = dialog as? BottomSheetDialog ?: return
		val sheet = bottomSheet ?: return
		val parentHeight = (sheet.parent as? View)?.height ?: return
		if (parentHeight <= 0) {
			return
		}
		val behavior = sheetDialog.behavior
		val desired = wrappedContentHeight()
		behavior.halfExpandedRatio = if (desired == null) {
			HALF_EXPANDED_RATIO
		} else {
			(desired.toFloat() / parentHeight).coerceIn(MIN_HEIGHT_RATIO, HALF_EXPANDED_RATIO)
		}
		if (behavior.state == BottomSheetBehavior.STATE_HALF_EXPANDED) {
			sheet.requestLayout()
		}
	}

	/**
	 * Height the sheet needs to show all filter items without scrolling,
	 * or null if the content doesn't fit (or isn't measurable yet).
	 */
	private fun wrappedContentHeight(): Int? {
		val binding = viewBinding ?: return null
		if (viewModel.isLoading.value || viewModel.isEmptyState.value) {
			return null
		}
		val content = listContentHeight.value ?: return null
		val basePadding = resources.getDimensionPixelOffset(R.dimen.margin_small)
		// layoutBottom already carries the navigation-bar inset in its own padding
		return binding.headerBar.height + content + basePadding + binding.layoutBottom.height
	}

	// A ratio change applied mid-settle doesn't retarget the running animation, so re-check
	// once the sheet comes to rest.
	override fun onSheetSettled() = adjustHeightToContent()

	// The sheet is match_parent tall, so at rest its bottom (with the button row) hangs below
	// the screen by `sheetTop` minus the overlaid button row — padding of that much is exactly what
	// lets the last item scroll clear of the pinned buttons, with no dead scroll range left over.
	override fun hiddenContentHeight(sheetTop: Int, barHeight: Int) = sheetTop

	override fun setContentBottomPadding(padding: Int) {
		listPaddingBottom.intValue = padding
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
		listPaddingLeft.intValue = bars.left
		listPaddingRight.intValue = bars.right
		return super.onApplyWindowInsets(v, insets)
	}

	private companion object {
		// Lower bound for the content-fitted sheet height so a couple of filters don't produce a sliver
		const val MIN_HEIGHT_RATIO = 0.2f
	}
}
