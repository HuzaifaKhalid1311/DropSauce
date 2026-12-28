package org.koitharu.kotatsu.core.ui.widgets

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.animation.DecelerateInterpolator
import androidx.core.graphics.withTranslation
import androidx.core.view.marginBottom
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
) : CurvedTitleCollapsingToolbarLayout(context, attrs, defStyleAttr) {

	private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
	private val textColor = context.getThemeColor(materialR.attr.colorOnSurface)
	private val endGap = resources.displayMetrics.density * END_GAP_DP
	private val minCollapsedSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, MIN_COLLAPSED_SP, resources.displayMetrics)
	private val sizeInterpolator = DecelerateInterpolator() // the one Material uses for its title size

	/** Gives way to the current title early on as [titleProgress] goes from 0 to 1. */
	var previousTitle: String? = null

	var titleProgress = 1f
		set(value) {
			field = value
			invalidate()
		}

	init {
		setExpandedTitleColor(Color.TRANSPARENT)
		setCollapsedTitleTextColor(Color.TRANSPARENT)
	}

	override fun draw(canvas: Canvas) {
		super.draw(canvas)
		val text = title?.toString().orEmpty()
		if (titleProgress >= 1f || previousTitle == text) {
			drawTitle(canvas, text, 1f)
		} else {
			drawTitle(canvas, previousTitle.orEmpty(), 1f - titleProgress / 0.12f)
			drawTitle(canvas, text, ((titleProgress - 0.08f) / 0.14f).coerceAtMost(1f))
		}
	}

	private fun drawTitle(canvas: Canvas, text: String, opacity: Float) {
		if (text.isEmpty() || opacity <= 0f) return
		val toolbar = toolbar ?: return
		val anchor = titleAnchor
		paint.typeface = expandedTitleTypeface
		paint.textSize = expandedTitleTextSize
		paint.color = textColor
		val f = fraction
		paint.textAlign = if (isRtl) Paint.Align.RIGHT else Paint.Align.LEFT
		val expandedRoom = (width - expandedTitleMarginStart - expandedTitleMarginEnd).toFloat()
		val full = TextUtils.ellipsize(text, paint, expandedRoom, TextUtils.TruncateAt.END).toString()
		val metrics = paint.fontMetrics
		val expandedY = height - expandedTitleMarginBottom - metrics.descent
		if (anchor == null) {
			// While an inline search is open the toolbar hides its collapsed-title anchor; keep drawing
			// the expanded title in its exact same spot and fade it away as the bar collapses.
			val alpha = ((1f - f * 1.5f).coerceIn(0f, 1f) * opacity * 255).toInt()
			if (alpha <= 0) return
			paint.alpha = alpha
			canvas.drawText(full, expandedX, expandedY, paint)
			return
		}
		// the extra end gap matches the one after the back button, so the title doesn't touch the icon pill
		val collapsedRoom = anchor.width - toolbar.titleMarginStart - toolbar.titleMarginEnd - endGap
		// as Material places it: where the pinned toolbar sits fully collapsed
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
		val y = lerp(
			expandedY,
			collapsedCenter - (metrics.ascent + metrics.descent) * collapsedScale / 2f,
			f,
		)
		paint.alpha = (opacity * 255).toInt()
		canvas.withTranslation(curvedX(anchor), y) {
			scale(scale, scale)
			drawText(drawn, 0f, 0f, paint)
		}
	}

	private companion object {
		const val MIN_COLLAPSED_SP = 15f
		const val END_GAP_DP = 10f
	}
}
