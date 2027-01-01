package org.koitharu.kotatsu.reader.ui.pager.doublepage

import android.content.Context
import android.util.AttributeSet
import android.view.View
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.koitharu.kotatsu.reader.ui.pager.CURL_COMMIT_THRESHOLD

class DoublePageLayoutManager(
	context: Context,
	attrs: AttributeSet?,
	defStyleAttr: Int,
	defStyleRes: Int,
) : LinearLayoutManager(context, attrs, defStyleAttr, defStyleRes) {

	private var dragStart = RecyclerView.NO_POSITION

	var isCurlEnabled = false
		set(value) {
			if (field == value) return
			field = value
			requestLayout()
		}

	override fun onScrollStateChanged(state: Int) {
		super.onScrollStateChanged(state)
		if (isCurlEnabled && state == RecyclerView.SCROLL_STATE_DRAGGING) {
			dragStart = (findFirstVisibleItemPosition() + 1) and 1.inv()
		}
	}

	fun spreadOffset(start: Int): Float {
		val slot = findViewByPosition(start) ?: return 0f
		val distance = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) slot.right - width else -slot.left
		val span = 2 * slot.width
		return when {
			distance <= 1 || span == 0 -> 0f
			distance >= span - 1 -> 1f
			else -> distance.toFloat() / span
		}
	}

	fun curlTarget(first: Int): Int {
		val start = first and 1.inv()
		// A drag is measured against one page, while the list travels a whole spread.
		val distance = CURL_COMMIT_THRESHOLD / 2f
		val threshold = if (dragStart > start) 1f - distance else distance
		return if (spreadOffset(start) >= threshold) start + 2 else start
	}

	override fun checkLayoutParams(lp: RecyclerView.LayoutParams?): Boolean {
		lp?.width = width / 2
		return super.checkLayoutParams(lp)
	}

	override fun calculateExtraLayoutSpace(state: RecyclerView.State, extraLayoutSpace: IntArray) {
		val offscreenSpace = if (isCurlEnabled) width else width / 2
		extraLayoutSpace[0] = offscreenSpace
		extraLayoutSpace[1] = offscreenSpace
	}
}
