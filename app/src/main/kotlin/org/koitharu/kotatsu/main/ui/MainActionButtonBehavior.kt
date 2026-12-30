package org.koitharu.kotatsu.main.ui

import android.content.Context
import android.util.AttributeSet
import android.view.View
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.ViewCompat
import org.koitharu.kotatsu.main.ui.nav.BottomNavView
import org.koitharu.kotatsu.main.ui.nav.ContinueFabView

/** Keeps the Continue button on the legacy bar's edge and on screen; its label hides while scrolling down. */
class MainActionButtonBehavior : CoordinatorLayout.Behavior<ContinueFabView> {

	constructor() : super()
	constructor(context: Context?, attrs: AttributeSet?) : super(context, attrs)

	override fun layoutDependsOn(parent: CoordinatorLayout, child: ContinueFabView, dependency: View): Boolean {
		return dependency is BottomNavView
	}

	override fun onDependentViewChanged(
		parent: CoordinatorLayout,
		child: ContinueFabView,
		dependency: View
	): Boolean {
		val bottom = child.bottom
		val bottomLine = parent.height
		return if (bottom > bottomLine) {
			ViewCompat.offsetTopAndBottom(child, bottomLine - bottom)
			true
		} else {
			false
		}
	}

	override fun onStartNestedScroll(
		coordinatorLayout: CoordinatorLayout,
		child: ContinueFabView,
		directTargetChild: View,
		target: View,
		axes: Int,
		type: Int
	): Boolean {
		return axes == ViewCompat.SCROLL_AXIS_VERTICAL
	}

	override fun onNestedScroll(
		coordinatorLayout: CoordinatorLayout,
		child: ContinueFabView,
		target: View,
		dxConsumed: Int,
		dyConsumed: Int,
		dxUnconsumed: Int,
		dyUnconsumed: Int,
		type: Int,
		consumed: IntArray
	) {
		if (dyConsumed != 0) {
			child.isExtended = dyConsumed < 0
		}
	}
}
