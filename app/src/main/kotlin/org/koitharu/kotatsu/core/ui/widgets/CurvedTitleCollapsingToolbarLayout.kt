package org.koitharu.kotatsu.core.ui.widgets

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.appcompat.widget.Toolbar
import androidx.core.graphics.withTranslation
import androidx.core.view.children
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.CollapsingToolbarLayout
import com.google.android.material.R as materialR

/**
 * A [CollapsingToolbarLayout] whose title moves along a curve: it swings sideways past the back button first,
 * then rises next to it. Material can only move it in a straight line, so the difference is added while drawing.
 */
open class CurvedTitleCollapsingToolbarLayout @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
	defStyleAttr: Int = materialR.attr.collapsingToolbarLayoutStyle,
) : CollapsingToolbarLayout(context, attrs, defStyleAttr), AppBarLayout.OnOffsetChangedListener {

	private val sidewaysInterpolator = DecelerateInterpolator(1.25f)
	private var titleShift = 0f

	/** 0 = expanded, 1 = collapsed */
	protected var fraction = 0f
		private set

	protected val isRtl: Boolean
		get() = layoutDirection == View.LAYOUT_DIRECTION_RTL

	protected val toolbar: Toolbar?
		get() = children.firstOrNull { it is Toolbar } as? Toolbar

	/** Material marks the toolbar's title spot with a plain View; it is hidden while a search is open */
	protected val titleAnchor: View?
		get() = toolbar?.children?.firstOrNull { it.javaClass == View::class.java }
			?.takeIf { it.isShown && it.width > 0 }

	protected val expandedX: Float
		get() = (if (isRtl) width - expandedTitleMarginStart else expandedTitleMarginStart).toFloat()

	override fun onAttachedToWindow() {
		super.onAttachedToWindow()
		(parent as? AppBarLayout)?.addOnOffsetChangedListener(this)
	}

	override fun onDetachedFromWindow() {
		(parent as? AppBarLayout)?.removeOnOffsetChangedListener(this)
		super.onDetachedFromWindow()
	}

	override fun onOffsetChanged(appBarLayout: AppBarLayout, verticalOffset: Int) {
		val range = height - minimumHeight
		fraction = if (range > 0) (-verticalOffset / range.toFloat()).coerceIn(0f, 1f) else 0f
		invalidate()
	}

	override fun draw(canvas: Canvas) {
		val anchor = titleAnchor
		titleShift = if (anchor == null) 0f else curvedX(anchor) - lerp(expandedX, collapsedX(anchor), fraction)
		canvas.withTranslation(x = titleShift) { super.draw(this) }
	}

	// only the title is shifted, not the toolbar and the other children
	override fun dispatchDraw(canvas: Canvas) {
		canvas.withTranslation(x = -titleShift) { super.dispatchDraw(this) }
	}

	protected fun curvedX(anchor: View): Float =
		lerp(expandedX, collapsedX(anchor), sidewaysInterpolator.getInterpolation(fraction))

	private fun collapsedX(anchor: View): Float {
		val toolbar = anchor.parent as Toolbar
		return toolbar.left + if (isRtl) {
			(anchor.right - toolbar.titleMarginStart).toFloat()
		} else {
			(anchor.left + toolbar.titleMarginStart).toFloat()
		}
	}

	protected fun lerp(from: Float, to: Float, f: Float) = from + (to - from) * f
}
