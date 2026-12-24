package org.koitharu.kotatsu.reader.ui.pager

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.FrameLayout
import androidx.viewpager2.widget.ViewPager2
import org.koitharu.kotatsu.core.prefs.SwipeTolerance

/** Wraps a [ViewPager2] and filters touches with a [SwipeToleranceFilter] so accidental movements don't turn the page. */
class SwipeToleranceLayout @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

	private val filter = SwipeToleranceFilter(context, relaxedDeadZone = 8f, strictDeadZone = 24f)

	var tolerance: SwipeTolerance
		get() = filter.tolerance
		set(value) {
			filter.tolerance = value
		}

	/** Asked at the start of each gesture; true leaves that gesture untouched (e.g. a zoomed page being panned). */
	var isBypassed: () -> Boolean = { false }

	override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
		val vertical = (getChildAt(0) as? ViewPager2)?.orientation == ViewPager2.ORIENTATION_VERTICAL
		return filter.filter(ev, vertical, isBypassed) { super.dispatchTouchEvent(it) }
	}
}
