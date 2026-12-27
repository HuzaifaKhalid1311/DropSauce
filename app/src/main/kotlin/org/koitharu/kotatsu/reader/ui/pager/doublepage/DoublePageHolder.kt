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
			if (bindingAdapterPosition >= 0) {
				applySlotChrome()
				if (binding.ssiv.isReady) alignImageToCenterSeam()
			}
		}
	}

	override val isDoublePage = true
	override fun pageOrientation() = SubsamplingScaleImageView.ORIENTATION_0

	override fun onBind(data: ReaderPage) {
		super.onBind(data)
		binding.textViewNumber.isVisible = settings.isPagesNumbersEnabled && !data.isSecondHalf
		if (bindingAdapterPosition >= 0) applySlotChrome()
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
		releaseFrame()
		applySlotChrome()
		alignImageToCenterSeam()
		notifySplit()
	}

	private fun applySlotChrome() {
		val gap = if (viewModel.isSplit) 0 else halfCenterGap
		val padStart = if (isEven) 0 else gap
		val padEnd = if (isEven) gap else 0
		var needsLayout = false
		if (binding.root.paddingStart != padStart || binding.root.paddingEnd != padEnd) {
			binding.root.setPaddingRelative(padStart, 0, padEnd, 0)
			needsLayout = true
		}
		val numberLp = binding.textViewNumber.layoutParams as FrameLayout.LayoutParams
		val targetGravity = (if (isEven) Gravity.START else Gravity.END) or Gravity.BOTTOM
		if (numberLp.gravity != targetGravity) {
			numberLp.gravity = targetGravity
			binding.textViewNumber.layoutParams = numberLp
			needsLayout = true
		}
		if (needsLayout && itemView.isInLayout) {
			itemView.post { itemView.requestLayout() }
		}
	}

	private fun alignImageToCenterSeam() {
		val ssiv = binding.ssiv
		val pageWidth = ssiv.sWidth * ssiv.minScale
		val extraSpace = ((ssiv.width - pageWidth) / 2f).coerceAtLeast(0f)
		val left = isEven != (itemView.layoutDirection == View.LAYOUT_DIRECTION_RTL)
		ssiv.translationX = if (left) extraSpace else -extraSpace
	}
}
