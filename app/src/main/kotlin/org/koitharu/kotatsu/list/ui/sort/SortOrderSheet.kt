package org.koitharu.kotatsu.list.ui.sort

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.WindowInsetsCompat
import org.koitharu.kotatsu.core.ui.sheet.BaseAdaptiveSheet
import org.koitharu.kotatsu.core.util.ext.padSheetContent
import org.koitharu.kotatsu.databinding.SheetSortOrderBinding
import org.koitharu.kotatsu.settings.compose.DropSauceTheme

/** A sheet of [SortRow]s. */
abstract class SortOrderSheet : BaseAdaptiveSheet<SheetSortOrderBinding>() {

	@Composable
	protected abstract fun Content()

	override fun onCreateViewBinding(
		inflater: LayoutInflater,
		container: ViewGroup?,
	) = SheetSortOrderBinding.inflate(inflater, container, false)

	override fun onViewBindingCreated(binding: SheetSortOrderBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		binding.composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		binding.composeView.setContent {
			DropSauceTheme {
				Content()
			}
		}
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat) = insets.padSheetContent(v, viewBinding?.scrollView)
}
