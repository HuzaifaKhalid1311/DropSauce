package org.koitharu.kotatsu.filter.ui.mihon

import android.view.View
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import androidx.fragment.app.viewModels
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.withCreationCallback
import org.koitharu.kotatsu.core.ui.sheet.AdaptiveSheetBehavior.Companion.STATE_DRAGGING
import org.koitharu.kotatsu.core.ui.sheet.AdaptiveSheetBehavior.Companion.STATE_SETTLING
import org.koitharu.kotatsu.core.util.ext.systemBarsInsets
import org.koitharu.kotatsu.filter.ui.FilterCoordinator
import org.koitharu.kotatsu.filter.ui.PinnedButtonsSheet

@AndroidEntryPoint
class MihonFilterSheetFragment : PinnedButtonsSheet() {

	private val viewModel by viewModels<MihonFilterViewModel>(
		extrasProducer = {
			defaultViewModelCreationExtras.withCreationCallback<MihonFilterViewModel.Factory> { factory ->
				factory.create(FilterCoordinator.require(this))
			}
		},
	)

	private var sideInsets by mutableStateOf(Insets.NONE)

	// Height the filter list needs when it fits on screen, reported by the Compose list; null when
	// the content is taller than the viewport (or isn't measurable yet).
	private var listContentHeight: Int? = null

	@Composable
	override fun Filters(modifier: Modifier) {
		val items by viewModel.items.collectAsState()
		val isLoading by viewModel.isLoading.collectAsState()
		val isEmpty by viewModel.isEmptyState.collectAsState()
		val density = LocalDensity.current
		MihonFilterContent(
			items = items,
			isLoading = isLoading,
			isEmpty = isEmpty,
			listener = viewModel,
			contentPadding = remember(density) { FilterPadding(density) },
			onContentHeight = ::onContentHeightChanged,
			onScrolledDown = ::onScrolledDownChanged,
			modifier = modifier,
		)
	}

	/** The list asks for it when it is laid out, so a drag of the sheet doesn't recompose anything. */
	private inner class FilterPadding(private val density: Density) : PaddingValues {
		override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp = with(density) { sideInsets.left.toDp() }
		override fun calculateTopPadding(): Dp = 0.dp
		override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp = with(density) { sideInsets.right.toDp() }
		override fun calculateBottomPadding(): Dp = with(density) { filtersEndSpace().toDp() }
	}

	override fun onResetClick() = viewModel.reset()

	override fun onStart() {
		super.onStart()
		view?.doOnLayout { adjustHeightToContent() }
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
		if (listContentHeight == height) {
			return
		}
		listContentHeight = height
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
		if (viewModel.isLoading.value || viewModel.isEmptyState.value) {
			return null
		}
		val content = listContentHeight ?: return null
		// The buttons already carry the navigation bar's height
		return with(Density(requireContext())) { handleHeight.roundToPx() + 8.dp.roundToPx() } + content + buttonsHeight
	}

	override fun onStateChanged(sheet: View, newState: Int) {
		super.onStateChanged(sheet, newState)
		// A ratio change applied mid-settle doesn't retarget the running animation, so re-check
		// once the sheet comes to rest.
		if (newState != STATE_DRAGGING && newState != STATE_SETTLING) {
			adjustHeightToContent()
		}
	}

	// The sheet is match_parent tall, so at rest its bottom (with the button row) hangs below
	// the screen by `sheetTop` minus the overlaid button row — padding of that much is exactly what
	// lets the last item scroll clear of the pinned buttons, with no dead scroll range left over.
	override fun Density.hiddenContentHeight() = if (dialog is BottomSheetDialog) sheetTop else bottomInset

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		sideInsets = insets.systemBarsInsets
		return super.onApplyWindowInsets(v, insets)
	}

	private companion object {
		// Lower bound for the content-fitted sheet height so a couple of filters don't produce a sliver
		const val MIN_HEIGHT_RATIO = 0.2f
	}
}
