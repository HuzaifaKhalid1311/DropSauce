package org.koitharu.kotatsu.reader.ui.pager.doublepage

import android.graphics.PointF
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.core.view.isVisible
import androidx.lifecycle.LifecycleOwner
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.ExceptionResolver
import org.koitharu.kotatsu.core.os.NetworkState
import org.koitharu.kotatsu.databinding.ItemPageBinding
import org.koitharu.kotatsu.reader.domain.PageLoader
import org.koitharu.kotatsu.reader.ui.config.ReaderSettings
import org.koitharu.kotatsu.reader.ui.pager.ReaderPage
import org.koitharu.kotatsu.reader.ui.pager.standard.PageHolder

class DoublePageHolder(
	owner: LifecycleOwner,
	binding: ItemPageBinding,
	override val isFirstHalfRight: Boolean,
	loader: PageLoader,
	readerSettingsProducer: ReaderSettings.Producer,
	networkState: NetworkState,
	exceptionResolver: ExceptionResolver,
) : PageHolder(
	owner = owner,
	binding = binding,
	loader = loader,
	readerSettingsProducer = readerSettingsProducer,
	networkState = networkState,
	exceptionResolver = exceptionResolver,
) {

	private val halfCenterGap: Int
		get() = (itemView.resources.getDimensionPixelOffset(R.dimen.reader_double_page_center_gap) / 2)
			.coerceAtLeast(1)

	private val isEven: Boolean
		get() = bindingAdapterPosition and 1 == 0

	init {
		binding.ssiv.panLimit = SubsamplingScaleImageView.PAN_LIMIT_INSIDE
		// Inserting a spread can move an already bound page to the opposite side.
		itemView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
			if (bindingAdapterPosition >= 0 && binding.ssiv.isReady) alignPageToCenterSeam()
		}
	}

	override val isDoublePage = true
	override fun pageOrientation() = SubsamplingScaleImageView.ORIENTATION_0

	override fun onBind(data: ReaderPage) {
		super.onBind(data)
		binding.textViewNumber.isVisible = settings.isPagesNumbersEnabled && !data.isSecondHalf
	}

	override fun onReady() {
		with(binding.ssiv) {
			maxScale = 2f * maxOf(
				width / sWidth.toFloat(),
				height / sHeight.toFloat(),
			)
			applyDoubleTapZoom()
			binding.ssiv.colorFilter = settings.colorFilter?.toColorFilter()
			minimumScaleType = SubsamplingScaleImageView.SCALE_TYPE_CENTER_INSIDE
			setScaleAndCenter(
				minScale,
				PointF(if (isEven) 0f else sWidth.toFloat(), sHeight / 2f),
			)
		}
		alignPageToCenterSeam()
		notifySplit()
	}

	private fun alignPageToCenterSeam() {
		val ssiv = binding.ssiv
		val gap = if (viewModel.isSplit) 0 else halfCenterGap
		binding.root.setPaddingRelative(if (isEven) 0 else gap, 0, if (isEven) gap else 0, 0)
		(binding.textViewNumber.layoutParams as FrameLayout.LayoutParams)
			.gravity = (if (isEven) Gravity.START else Gravity.END) or Gravity.BOTTOM
		val pageWidth = ssiv.sWidth * ssiv.minScale
		val extraSpace = ((ssiv.width - pageWidth) / 2f).coerceAtLeast(0f)
		val left = isEven != (itemView.layoutDirection == View.LAYOUT_DIRECTION_RTL)
		ssiv.translationX = if (left) extraSpace else -extraSpace
	}
}
