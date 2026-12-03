package org.koitharu.kotatsu.reader.ui.epub

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.LineBackgroundSpan
import android.text.style.ReplacementSpan
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * A chapter title is a separate display layout, not a paragraph metric span.
 * Android may reuse FontMetricsInt across wrapped lines; altering ascent in a
 * LineHeightSpan for the first character can therefore expand the whole paragraph.
 * The caller reserves this height once, outside the body text layout.
 */
internal class NativeChapterHeading(
	title: String,
	bodyPaint: TextPaint,
	width: Int,
) {
	private val headingPaint = TextPaint(bodyPaint).apply {
		textSize *= 1.25f
		typeface = Typeface.create(typeface, Typeface.BOLD)
	}
	private val heading = StaticLayout.Builder.obtain(title, 0, title.length, headingPaint, width.coerceAtLeast(1))
		.setAlignment(Layout.Alignment.ALIGN_CENTER)
		.setIncludePad(false)
		.setMaxLines(4)
		.setEllipsize(TextUtils.TruncateAt.END)
		.build()
	private val above = ceil(bodyPaint.textSize * 1.1f).toInt()
	private val below = ceil(bodyPaint.textSize * 1.8f).toInt()
	val height = above + heading.height + below

	fun draw(canvas: Canvas, color: Int, left: Int, top: Int, width: Int) {
		headingPaint.color = color
		val saved = canvas.save()
		try {
			canvas.translate(left + (width - heading.width) / 2f, (top + above).toFloat())
			heading.draw(canvas)
		} finally {
			canvas.restoreToCount(saved)
		}
	}
}

/** Suppress only the drawing of asterisks, not their characters or measured width. */
internal class NativeSceneMarkerSpan : ReplacementSpan() {
	override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int =
		ceil(paint.measureText(text, start, end)).toInt()

	override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float,
		top: Int, y: Int, bottom: Int, paint: Paint) = Unit
}

/** Match the HTML scene break: inset, lower contrast, independent of chapter boundaries. */
internal class NativeSceneLineSpan(private val density: Float) : LineBackgroundSpan {
	override fun drawBackground(canvas: Canvas, paint: Paint, left: Int, right: Int, top: Int, baseline: Int,
		bottom: Int, text: CharSequence, start: Int, end: Int, lineNumber: Int) {
		val linePaint = Paint(paint).apply {
			alpha = (paint.alpha * .7f).roundToInt()
			strokeWidth = density
			style = Paint.Style.STROKE
			isAntiAlias = true
		}
		val inset = (right - left) * .1f
		// Use the actual text baseline rather than the entire line box, which
		// can include the user's adjustable paragraph spacing.
		val y = baseline + (paint.ascent() + paint.descent()) / 2f
		canvas.drawLine(left + inset, y, right - inset, y, linePaint)
	}
}
