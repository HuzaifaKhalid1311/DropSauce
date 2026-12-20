package org.koitharu.kotatsu.reader.ui.pager.doublereversed

import org.koitharu.kotatsu.reader.ui.ReaderState
import org.koitharu.kotatsu.reader.ui.pager.ReaderPage
import org.koitharu.kotatsu.reader.ui.pager.doublepage.DoublePagesAdapter
import org.koitharu.kotatsu.reader.ui.pager.doublepage.DoubleReaderFragment

class ReversedDoubleReaderFragment : DoubleReaderFragment() {

	override fun onCreateAdapter() = DoublePagesAdapter(
		lifecycleOwner = viewLifecycleOwner,
		loader = pageLoader,
		readerSettingsProducer = viewModel.readerSettingsProducer,
		networkState = networkState,
		exceptionResolver = exceptionResolver,
		isReversed = true,
	)

	override fun switchPageBy(delta: Int) {
		super.switchPageBy(-delta)
	}

	override fun switchPageTo(position: Int, smooth: Boolean) {
		super.switchPageTo(reversed(position), smooth)
	}

	override suspend fun onPagesChanged(pages: List<ReaderPage>, pendingState: ReaderState?) {
		super.onPagesChanged(pages.reversed(), pendingState)
	}

	override fun notifyPageChanged(lowerPos: Int, upperPos: Int) {
		val range = readerAdapter?.toSourcePositionRange(lowerPos, upperPos) ?: return
		viewModel.onCurrentPageChanged(reversed(range.last), reversed(range.first))
	}

	private fun reversed(position: Int): Int {
		return ((readerAdapter?.sourceItemCount ?: 0) - position - 1).coerceAtLeast(0)
	}
}
