package org.koitharu.kotatsu.list.ui.sort

import androidx.compose.runtime.Composable
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.sheet.BaseAdaptiveSheet

/** A sheet of [SortRow]s. */
abstract class SortOrderSheet : BaseAdaptiveSheet() {

	override val titleRes: Int
		get() = R.string.sort_order

	@Composable
	protected abstract fun Rows()

	@Composable
	final override fun Content() = ScrollingContent { Rows() }
}
