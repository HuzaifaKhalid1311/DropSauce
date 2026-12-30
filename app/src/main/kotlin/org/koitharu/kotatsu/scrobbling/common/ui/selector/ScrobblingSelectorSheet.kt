package org.koitharu.kotatsu.scrobbling.common.ui.selector

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.fragment.app.viewModels
import coil3.ImageLoader
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.ExceptionResolver
import org.koitharu.kotatsu.core.ui.sheet.BaseAdaptiveSheet
import org.koitharu.kotatsu.core.ui.util.PredictiveBackCallback
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.viewLifecycleScope
import javax.inject.Inject

@AndroidEntryPoint
class ScrobblingSelectorSheet : BaseAdaptiveSheet() {

	@Inject
	lateinit var coil: ImageLoader

	private val viewModel by viewModels<ScrobblingSelectorViewModel>()

	private val closeSearch = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

	private val searchBackCallback = object : PredictiveBackCallback(false) {
		override val backPreviewTarget: View?
			get() = view

		override fun onBackConfirmed() {
			closeSearch.tryEmit(Unit)
		}
	}

	override val titleRes: Int
		get() = R.string.tracking

	override val isHandleCollapsible: Boolean
		get() = true

	override fun onSheetCreated(savedInstanceState: Bundle?) {
		disableFitToContents()
		onBackPressedDispatcher.addCallback(viewLifecycleOwner, searchBackCallback)
		viewModel.onError.observeEvent(viewLifecycleOwner, ::onError)
		viewModel.onClose.observeEvent(viewLifecycleOwner) {
			dismiss()
		}
	}

	@Composable
	override fun Content() = ScrobblingSelectorContent(
		viewModel = viewModel,
		imageLoader = coil,
		bottomInset = with(LocalDensity.current) { bottomInset.toDp() },
		closeSearch = closeSearch,
		onSearchFocusChanged = ::onSearchFocusChanged,
		onTabReselected = {
			if (!isExpanded) {
				setExpanded(isExpanded = true, isLocked = behavior?.isDraggable == false)
			}
		},
		onRetry = ::onRetry,
		modifier = Modifier.sheetScrollArea(),
	)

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
