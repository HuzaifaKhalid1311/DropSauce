package org.koitharu.kotatsu.core.ui.widgets

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.appcompat.widget.Toolbar
import androidx.core.graphics.withTranslation
import androidx.core.view.children
import androidx.core.view.marginBottom
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.CollapsingToolbarLayout
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import com.google.android.material.R as materialR

/**
 * A [CollapsingToolbarLayout] whose title slides and shrinks into the top bar like Material's `scale` mode,
 * but stays whole: Material lays the big title out at the small bar's width, so a long one got "…" under
 * the icons with room to spare. Here it keeps its size under the icons and, in the top bar, shrinks just
 * enough to fit. Material still lays everything out; its own title is drawn transparent and this one over it.
 */
class FitTitleCollapsingToolbarLayout @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
	defStyleAttr: Int = materialR.attr.collapsingToolbarLayoutStyle,
) : CollapsingToolbarLayout(context, attrs, defStyleAttr), AppBarLayout.OnOffsetChangedListener {

	private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
	private val textColor = context.getThemeColor(materialR.attr.colorOnSurface)
	private val endGap = resources.displayMetrics.density * END_GAP_DP
	private val minCollapsedSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, MIN_COLLAPSED_SP, resources.displayMetrics)
	private val sizeInterpolator = DecelerateInterpolator() // the one Material uses for its title size
	private var fraction = 0f

	init {
		setExpandedTitleColor(Color.TRANSPARENT)
		setCollapsedTitleTextColor(Color.TRANSPARENT)
	}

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
		super.draw(canvas)
		val text = title?.toString()?.takeIf { it.isNotEmpty() } ?: return
		val toolbar = children.firstOrNull { it is Toolbar } as? Toolbar ?: return
		// Material marks the toolbar's title spot with a plain View; it is hidden while a search is open
		val anchor = toolbar.children.firstOrNull { it.javaClass == View::class.java }
			?.takeIf { it.isShown && it.width > 0 }
		paint.typeface = expandedTitleTypeface
		paint.textSize = expandedTitleTextSize
		paint.color = textColor
		val f = fraction
		val isRtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
		paint.textAlign = if (isRtl) Paint.Align.RIGHT else Paint.Align.LEFT
		val expandedX = if (isRtl) (width - expandedTitleMarginStart).toFloat() else expandedTitleMarginStart.toFloat()
		val expandedRoom = (width - expandedTitleMarginStart - expandedTitleMarginEnd).toFloat()
		val full = TextUtils.ellipsize(text, paint, expandedRoom, TextUtils.TruncateAt.END).toString()
		val metrics = paint.fontMetrics
		val expandedY = height - expandedTitleMarginBottom - metrics.descent
		if (anchor == null) {
			// While an inline search is open the toolbar hides its collapsed-title anchor; keep drawing
			// the expanded title in its exact same spot and fade it away as the bar collapses.
			val alpha = ((1f - f * 1.5f).coerceIn(0f, 1f) * 255).toInt()
			if (alpha <= 0) return
			paint.alpha = alpha
			canvas.drawText(full, expandedX, expandedY, paint)
			return
		}
		// both ends as Material places them: the top bar end is where the pinned toolbar sits fully collapsed
		val collapsedX = if (isRtl) {
			(toolbar.left + anchor.right - toolbar.titleMarginStart).toFloat()
		} else {
			(toolbar.left + anchor.left + toolbar.titleMarginStart).toFloat()
		}
		// the extra end gap matches the one after the back button, so the title doesn't touch the icon pill
		val collapsedRoom = anchor.width - toolbar.titleMarginStart - toolbar.titleMarginEnd - endGap
		val collapsedCenter = height - toolbar.marginBottom - toolbar.height + anchor.top + anchor.height / 2f
		// in the top bar it shrinks just enough to fit, down to a floor; a title too long even then gets "…"
		val minScale = minCollapsedSize / expandedTitleTextSize
		val fitScale = collapsedRoom / paint.measureText(full)
		val collapsedScale = minOf(collapsedTitleTextSize / expandedTitleTextSize, fitScale).coerceAtLeast(minScale)
		val drawn = if (fitScale >= minScale || f < 0.5f) {
			full
		} else {
			TextUtils.ellipsize(text, paint, collapsedRoom / minScale, TextUtils.TruncateAt.END).toString()
		}
		val scale = lerp(1f, collapsedScale, sizeInterpolator.getInterpolation(f))
		val x = lerp(expandedX, collapsedX, f)
		val y = lerp(
			expandedY,
			collapsedCenter - (metrics.ascent + metrics.descent) * collapsedScale / 2f,
			f,
		)
		canvas.withTranslation(x, y) {
			scale(scale, scale)
			drawText(drawn, 0f, 0f, paint)
		}
	}

	private fun lerp(from: Float, to: Float, f: Float) = from + (to - from) * f

	private companion object {
		const val MIN_COLLAPSED_SP = 15f
		const val END_GAP_DP = 10f
	}
}
