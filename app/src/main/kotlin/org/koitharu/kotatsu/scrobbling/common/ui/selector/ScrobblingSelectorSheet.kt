package org.koitharu.kotatsu.scrobbling.common.ui.selector

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.viewModels
import coil3.ImageLoader
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.core.exceptions.resolve.ExceptionResolver
import org.koitharu.kotatsu.core.ui.sheet.AdaptiveSheetBehavior.Companion.STATE_EXPANDED
import org.koitharu.kotatsu.core.ui.sheet.AdaptiveSheetCallback
import org.koitharu.kotatsu.core.ui.sheet.BaseAdaptiveSheet
import org.koitharu.kotatsu.core.ui.util.PredictiveBackCallback
import org.koitharu.kotatsu.core.util.ext.consume
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.viewLifecycleScope
import org.koitharu.kotatsu.databinding.SheetScrobblingBinding
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import javax.inject.Inject

@AndroidEntryPoint
class ScrobblingSelectorSheet : BaseAdaptiveSheet<SheetScrobblingBinding>(), AdaptiveSheetCallback {

	@Inject
	lateinit var coil: ImageLoader

	private val viewModel by viewModels<ScrobblingSelectorViewModel>()

	private val bottomInset = mutableIntStateOf(0)
	private val closeSearch = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

	private val searchBackCallback = object : PredictiveBackCallback(false) {
		override val backPreviewTarget: View?
			get() = view

		override fun onBackConfirmed() {
			closeSearch.tryEmit(Unit)
		}
	}

	override fun onCreateViewBinding(inflater: LayoutInflater, container: ViewGroup?): SheetScrobblingBinding {
		return SheetScrobblingBinding.inflate(inflater, container, false)
	}

	override fun onViewBindingCreated(binding: SheetScrobblingBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		disableFitToContents()
		addSheetCallback(this, viewLifecycleOwner)
		onBackPressedDispatcher.addCallback(viewLifecycleOwner, searchBackCallback)
		binding.composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		binding.composeView.setContent {
			DropSauceTheme {
				ScrobblingSelectorContent(
					viewModel = viewModel,
					imageLoader = coil,
					bottomInset = with(LocalDensity.current) { bottomInset.intValue.toDp() },
					closeSearch = closeSearch,
					onSearchFocusChanged = ::onSearchFocusChanged,
					onTabReselected = {
						if (!isExpanded) {
							setExpanded(isExpanded = true, isLocked = behavior?.isDraggable == false)
						}
					},
					onRetry = ::onRetry,
				)
			}
		}
		viewModel.onError.observeEvent(viewLifecycleOwner, ::onError)
		viewModel.onClose.observeEvent(viewLifecycleOwner) {
			dismiss()
		}
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val typeMask = WindowInsetsCompat.Type.systemBars()
		bottomInset.intValue = insets.getInsets(typeMask).bottom
		return insets.consume(v, typeMask, bottom = true)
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

	private fun onSearchFocusChanged(isFocused: Boolean) {
		setExpanded(isExpanded = isFocused, isLocked = isFocused)
		searchBackCallback.isEnabled = isFocused
	}

	private fun onRetry(error: Throwable) {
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

	private fun onError(e: Throwable) {
		Toast.makeText(requireContext(), e.getDisplayMessage(resources), Toast.LENGTH_LONG).show()
		if (viewModel.isEmpty) {
			dismissAllowingStateLoss()
		}
	}
}
