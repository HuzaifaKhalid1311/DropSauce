package org.koitharu.kotatsu.reader.ui.epub

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Layout
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.style.LeadingMarginSpan
import android.view.ContextThemeWrapper
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import org.koitharu.kotatsu.R

/** The text of a chapter or page: draws its own selection, boxes and, where Android can't, justified lines. */
internal class EpubSelectableTextView(context: Context) : AppCompatTextView(
	ContextThemeWrapper(context, R.style.ThemeOverlay_Kotatsu_EpubSelectableText),
) {
	var lockScroll = false
	private val selectionBackgroundColor = highlightColor
	private val selectionBackgroundPaint = Paint().apply { color = selectionBackgroundColor }
	private var suppressDoubleTap = false
	private var justifiedSource: Layout? = null
	private var justifiedLayout: Layout? = null
	private val boxFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
	private val boxStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
	private val boxRect = RectF()
	private val boxPath = Path()
	private val selectionClipRect = Rect()
	private val doubleTapDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
		override fun onDown(e: MotionEvent): Boolean = true

		override fun onDoubleTap(e: MotionEvent): Boolean {
			suppressDoubleTap = true
			return true
		}
	})

	init {
		setHighlightColor(Color.TRANSPARENT)
	}

	override fun onAttachedToWindow() {
		super.onAttachedToWindow()
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
			setTextSelectHandleLeft(createSelectionHandle())
			setTextSelectHandleRight(createSelectionHandle())
			setTextSelectHandle(createSelectionHandle())
		}
	}

	override fun scrollTo(x: Int, y: Int) {
		if (lockScroll) {
			if (scrollX != 0 || scrollY != 0) super.scrollTo(0, 0)
			return
		}
		super.scrollTo(x, y)
	}

	fun activeLayout(): Layout? = compatJustifiedLayout() ?: layout

	override fun onDraw(canvas: Canvas) {
		val justified = compatJustifiedLayout()
		val activeLayout = justified ?: layout
		if (activeLayout != null) {
			drawBoxes(canvas, this, activeLayout, boxFillPaint, boxStrokePaint, boxRect, boxPath)
			drawSelection(canvas, activeLayout)
		}
		if (justified == null) {
			super.onDraw(canvas)
			return
		}
		// What TextView.onDraw does for this view (top gravity, no drawables, never scrolled), minus
		// drawing its own unjustified layout. Selection is drawn above in drawSelection().
		paint.color = currentTextColor
		paint.drawableState = drawableState
		canvas.withClip(compoundPaddingLeft, 0, width - compoundPaddingRight, height - extendedPaddingBottom) {
			withTranslation(compoundPaddingLeft.toFloat(), extendedPaddingTop.toFloat()) { justified.draw(this) }
		}
	}

	private fun drawSelection(canvas: Canvas, activeLayout: Layout) {
		val selStart = selectionStart
		val selEnd = selectionEnd
		if (selStart < 0 || selEnd < 0 || selStart == selEnd) return
		val textLength = activeLayout.text.length
		if (textLength == 0) return
		val start = minOf(selStart, selEnd).coerceIn(0, textLength)
		val end = maxOf(selStart, selEnd).coerceIn(0, textLength)
		if (start >= end) return
		val firstLine = activeLayout.getLineForOffset(start)
		val lastLine = activeLayout.getLineForOffset(end)
		val padTop = extendedPaddingTop
		val hasClip = canvas.getClipBounds(selectionClipRect)
		val visibleFirst = if (hasClip) {
			maxOf(firstLine, activeLayout.getLineForVertical(selectionClipRect.top - padTop))
		} else {
			firstLine
		}
		val visibleLast = if (hasClip) {
			minOf(lastLine, activeLayout.getLineForVertical(selectionClipRect.bottom - padTop))
		} else {
			lastLine
		}
		if (visibleFirst > visibleLast) return
		val metrics = paint.fontMetrics
		canvas.withClip(compoundPaddingLeft, 0, width - compoundPaddingRight, height - extendedPaddingBottom) {
			withTranslation(compoundPaddingLeft.toFloat(), padTop.toFloat()) {
				for (line in visibleFirst..visibleLast) {
					val rangeStart = maxOf(activeLayout.getLineStart(line), start)
					val rangeEnd = minOf(activeLayout.getLineEnd(line), end)
					if (rangeStart >= rangeEnd) continue
					val x1 = correctedHorizontal(rangeStart, line)
					val x2 = selectionEndHorizontal(rangeEnd, line)
					val baseline = activeLayout.getLineBaseline(line)
					drawRect(
						minOf(x1, x2),
						baseline + metrics.ascent,
						maxOf(x1, x2),
						baseline + metrics.descent,
						selectionBackgroundPaint,
					)
				}
			}
		}
	}

	/**
	 * Android 8-14 never justify selectable text. Its DynamicLayout gives the justification mode to
	 * the line breaker - which then lets lines run up to a third of a space too long, expecting them
	 * to be squeezed back when drawn - but not to the drawing. So lines came out ragged, and the
	 * overlong ones lost their last letters past the edge. Draw a StaticLayout with the very same line
	 * breaks instead: it does justify. Android 15 fixed DynamicLayout itself.
	 */
	private fun compatJustifiedLayout(): Layout? {
		if (Build.VERSION.SDK_INT > Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
		if (justificationMode != Layout.JUSTIFICATION_MODE_INTER_WORD) return null
		// TextView swaps in a new layout on every text, width or style change, so identity is the key.
		val source = layout ?: return null
		if (source !== justifiedSource) {
			justifiedSource = source
			justifiedLayout = StaticLayout.Builder.obtain(source.text, 0, source.text.length, paint, source.width)
				.setAlignment(source.alignment)
				.setTextDirection(
					when {
						Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> textDirectionHeuristic
						textDirection == View.TEXT_DIRECTION_RTL -> TextDirectionHeuristics.RTL
						else -> TextDirectionHeuristics.FIRSTSTRONG_LTR
					},
				)
				.setLineSpacing(lineSpacingExtra, lineSpacingMultiplier)
				.setIncludePad(includeFontPadding)
				.setBreakStrategy(breakStrategy)
				.setHyphenationFrequency(hyphenationFrequency)
				.setJustificationMode(justificationMode)
				.apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) setUseLineSpacingFromFallbacks(isFallbackLineSpacing) }
				.build()
		}
		return justifiedLayout
	}

	override fun onTouchEvent(event: MotionEvent): Boolean {
		doubleTapDetector.onTouchEvent(event)
		if (suppressDoubleTap) {
			if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
				suppressDoubleTap = false
			}
			return true
		}
		return super.onTouchEvent(event)
	}

	private fun createSelectionHandle(): Drawable {
		val size = (14 * resources.displayMetrics.density).toInt()
		return GradientDrawable().apply {
			shape = GradientDrawable.OVAL
			setColor(ColorUtils.setAlphaComponent(selectionBackgroundColor, 255))
			setSize(size, size)
		}
	}

	override fun onSelectionChanged(selStart: Int, selEnd: Int) {
		super.onSelectionChanged(selStart, selEnd)
		// Draw selection in onDraw() instead of mutating spans here: setSpan/removeSpan triggers
		// TextView.spanChange() -> Editor.invalidateHandlesAndActionMode() -> Selection.setSelection(),
		// which re-enters onSelectionChanged() in an infinite loop on Android 16 (issue #206).
		invalidate()
	}

	fun correctedHorizontal(offset: Int, line: Int): Float {
		val textLayout = layout ?: return 0f
		if (line !in 0 until textLayout.lineCount) return 0f
		val horizontal = textLayout.getPrimaryHorizontal(offset)
		if (Build.VERSION.SDK_INT < 26 || justificationMode != Layout.JUSTIFICATION_MODE_INTER_WORD) return horizontal
		val lineStart = textLayout.getLineStart(line)
		val lineEnd = textLayout.getLineEnd(line)
		if (lineEnd >= text.length || text[lineEnd - 1] == '\n') return horizontal
		var visibleEnd = lineEnd
		while (visibleEnd > lineStart && text[visibleEnd - 1].isWhitespace()) visibleEnd--
		val spaces = (lineStart until visibleEnd).count { text[it] == ' ' }
		if (spaces == 0) return horizontal
		val availableWidth = (textLayout.width - lineLeadingMargin(textLayout, line)).coerceAtLeast(0)
		val extraPerSpace = (availableWidth - paint.measureText(text, lineStart, visibleEnd)) / spaces
		val spacesBefore = (lineStart until offset.coerceAtMost(visibleEnd)).count { text[it] == ' ' }
		return horizontal + textLayout.getParagraphDirection(line) * extraPerSpace * spacesBefore
	}

	private fun lineLeadingMargin(textLayout: Layout, line: Int): Int {
		val spanned = text as? Spanned ?: return 0
		val lineStart = textLayout.getLineStart(line)
		if (lineStart >= spanned.length) return 0
		val first = lineStart == 0 || spanned[lineStart - 1] == '\n'
		var total = 0
		for (span in spanned.getSpans(lineStart, lineStart + 1, LeadingMarginSpan::class.java)) {
			if (spanned.getSpanStart(span) <= lineStart && spanned.getSpanEnd(span) > lineStart) {
				total += span.getLeadingMargin(first)
			}
		}
		return total
	}

	fun selectionEndHorizontal(offset: Int, line: Int): Float {
		val textLayout = layout ?: return 0f
		if (line !in 0 until textLayout.lineCount) return 0f
		if (offset < textLayout.getLineEnd(line)) return correctedHorizontal(offset, line)
		return if (textLayout.getParagraphDirection(line) == Layout.DIR_RIGHT_TO_LEFT) {
			textLayout.getLineLeft(line)
		} else {
			textLayout.getLineRight(line)
		}
	}
}
