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
import android.text.SpanWatcher
import android.text.Spannable
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.style.LeadingMarginSpan
import android.text.style.MetricAffectingSpan
import android.view.ContextThemeWrapper
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import androidx.annotation.RequiresApi
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import org.koitharu.kotatsu.R
import kotlin.math.abs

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
	private var justifiedWidth: Int = -1
	private val boxFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
	private val boxStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
	private val boxRect = RectF()
	private val boxPath = Path()
	private val selectionClipRect = Rect()

	/** Off for line breaks and drawing: [WordSpacingSpan]s only count when Android asks where a selected character is. */
	private var isWordSpacingOn = true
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

	override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = withoutWordSpacing {
		super.onMeasure(widthMeasureSpec, heightMeasureSpec)
	}

	override fun performLongClick(x: Float, y: Float): Boolean {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) addWordSpacing()
		return super.performLongClick(x, y)
	}

	/**
	 * Which word a press selects. Android looks for it in the unjustified line, where everything is closer to the start
	 * by what justification adds to the spaces before it. How many those are isn't known yet, so try every number.
	 */
	override fun getOffsetForPosition(x: Float, y: Float): Int = withoutWordSpacing {
		val offset = super.getOffsetForPosition(x, y)
		val textLayout = layout
		val line = textLayout?.getLineForOffset(offset) ?: 0
		val spacing = if (textLayout == null) 0f else extraPerSpace(textLayout, line) * textLayout.getParagraphDirection(line)
		if (textLayout == null || spacing == 0f) {
			offset
		} else {
			(0..countSpaces(textLayout.getLineStart(line), visibleLineEnd(textLayout, line)))
				.map { super.getOffsetForPosition(x - spacing * it, y) }
				.minBy { abs(correctedHorizontal(it, line) - (x - totalPaddingLeft + scrollX)) }
		}
	}

	/** The character under the finger. [getOffsetForPosition] gives the nearest gap instead, which can be the one after it. */
	fun characterAt(x: Float, y: Float): Int? {
		val textLayout = layout ?: return null
		val offset = getOffsetForPosition(x, y)
		val line = textLayout.getLineForOffset(offset)
		if (offset <= textLayout.getLineStart(line)) return offset
		val distance = x - totalPaddingLeft + scrollX - correctedHorizontal(offset, line)
		val isBefore = if (textLayout.isRtlCharAt(offset - 1)) distance > 0 else distance < 0
		return if (isBefore) offset - 1 else offset
	}

	/**
	 * Android places the selection handles where the words would be without justification. Spans that widen the spaces
	 * of each line by what justification adds put them right. They go in before a selection starts, not while it
	 * changes: that loops (issue #206). A scrolled chapter is one long text, so only what is around the screen gets them.
	 */
	@RequiresApi(Build.VERSION_CODES.Q)
	private fun addWordSpacing() = withoutWordSpacing {
		val spannable = text as? Spannable
		val textLayout = layout
		if (spannable == null || textLayout == null || !getLocalVisibleRect(selectionClipRect)) return@withoutWordSpacing
		// Without its watchers Android doesn't lay out the paragraph again for every span, which took seconds.
		// It has no need to: these spans change neither the line breaks nor the drawing.
		val watchers = spannable.getSpans(0, spannable.length, SpanWatcher::class.java)
			.map { Triple(it, spannable.getSpanStart(it)..spannable.getSpanEnd(it), spannable.getSpanFlags(it)) }
		watchers.forEach { spannable.removeSpan(it.first) }
		spannable.getSpans(0, spannable.length, WordSpacingSpan::class.java).forEach(spannable::removeSpan)
		val margin = selectionClipRect.height()
		val firstLine = textLayout.getLineForVertical(selectionClipRect.top - margin)
		val lastLine = textLayout.getLineForVertical(selectionClipRect.bottom + margin)
		for (line in firstLine..lastLine) {
			val spacing = extraPerSpace(textLayout, line)
			if (spacing != 0f) {
				spannable.setSpan(
					WordSpacingSpan(spacing),
					textLayout.getLineStart(line),
					textLayout.getLineEnd(line),
					Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
				)
			}
		}
		for ((watcher, range, flags) in watchers) {
			spannable.setSpan(watcher, range.first, range.last, flags)
		}
	}

	private inline fun <T> withoutWordSpacing(block: () -> T): T {
		val wasOn = isWordSpacingOn
		isWordSpacingOn = false
		try {
			return block()
		} finally {
			isWordSpacingOn = wasOn
		}
	}

	@RequiresApi(Build.VERSION_CODES.Q)
	private inner class WordSpacingSpan(private val spacing: Float) : MetricAffectingSpan() {

		override fun updateMeasureState(textPaint: TextPaint) = updateDrawState(textPaint)

		override fun updateDrawState(textPaint: TextPaint) {
			if (isWordSpacingOn && hasSelection()) textPaint.wordSpacing = spacing
		}
	}

	override fun onDraw(canvas: Canvas) = withoutWordSpacing {
		val justified = compatJustifiedLayout()
		val activeLayout = justified ?: layout
		if (activeLayout != null) {
			drawBoxes(canvas, this, activeLayout, boxFillPaint, boxStrokePaint, boxRect, boxPath)
			drawSelection(canvas, activeLayout)
		}
		if (justified == null) {
			super.onDraw(canvas)
			return@withoutWordSpacing
		}
		// What TextView.onDraw does for this view (top gravity, no drawables, never scrolled), minus
		// drawing its own unjustified layout. Selection is drawn above in drawSelection().
		// Leave horizontal padding outside the clip so serif/italic glyph overhangs are never sliced off.
		paint.color = currentTextColor
		paint.drawableState = drawableState
		canvas.withClip(0, 0, width, height - extendedPaddingBottom) {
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
	 * Selectable TextViews use DynamicLayout, which passes JUSTIFICATION_MODE_INTER_WORD to the line
	 * breaker (allowing lines to run slightly past the margin expecting inter-word shrinking during draw)
	 * while failing to justify on Android 8–14 and several Android 15 OEM builds (e.g. Realme UI),
	 * leaving ragged lines with clipped trailing letters. Always draw a matching StaticLayout when
	 * justified so every device justifies cleanly without clipping.
	 */
	private fun compatJustifiedLayout(): Layout? {
		if (justificationMode != Layout.JUSTIFICATION_MODE_INTER_WORD) return null
		// TextView swaps in a new layout on every text, width or style change, so identity is the key.
		val source = layout ?: return null
		val availWidth = (width - compoundPaddingLeft - compoundPaddingRight)
			.takeIf { it > 0 } ?: source.width
		val layoutWidth = minOf(source.width, availWidth).coerceAtLeast(1)
		if (source !== justifiedSource || layoutWidth != justifiedWidth) {
			justifiedSource = source
			justifiedWidth = layoutWidth
			justifiedLayout = StaticLayout.Builder.obtain(source.text, 0, source.text.length, paint, layoutWidth)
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
				.apply {
					if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
						setUseLineSpacingFromFallbacks(isFallbackLineSpacing)
					}
					if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
						setUseBoundsForWidth(useBoundsForWidth)
					}
				}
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

	fun correctedHorizontal(offset: Int, line: Int): Float = withoutWordSpacing {
		val textLayout = activeLayout() ?: return 0f
		if (line !in 0 until textLayout.lineCount) return 0f
		if (textLayout === justifiedLayout) {
			textLayout.getPrimaryHorizontal(offset)
		} else {
			textLayout.getPrimaryHorizontal(offset) + justifiedShift(textLayout, offset, line)
		}
	}

	/** How far justification moves the character at [offset]. */
	private fun justifiedShift(textLayout: Layout, offset: Int, line: Int): Float {
		val extraPerSpace = extraPerSpace(textLayout, line)
		if (extraPerSpace == 0f) return 0f
		val spacesBefore = countSpaces(textLayout.getLineStart(line), offset.coerceAtMost(visibleLineEnd(textLayout, line)))
		return textLayout.getParagraphDirection(line) * extraPerSpace * spacesBefore
	}

	private fun countSpaces(start: Int, end: Int) = (start until end).count { text[it] == ' ' }

	private fun visibleLineEnd(textLayout: Layout, line: Int): Int {
		val lineStart = textLayout.getLineStart(line)
		var end = textLayout.getLineEnd(line)
		while (end > lineStart && text[end - 1].isWhitespace()) end--
		return end
	}

	/** What justification adds to every space of [line]. */
	private fun extraPerSpace(textLayout: Layout, line: Int): Float {
		if (justificationMode != Layout.JUSTIFICATION_MODE_INTER_WORD) return 0f
		val lineStart = textLayout.getLineStart(line)
		val lineEnd = textLayout.getLineEnd(line)
		if (lineEnd >= text.length || lineEnd <= lineStart || text[lineEnd - 1] == '\n') return 0f
		val visibleEnd = visibleLineEnd(textLayout, line)
		val spaces = countSpaces(lineStart, visibleEnd)
		if (spaces == 0) return 0f
		val availableWidth = (textLayout.width - lineLeadingMargin(textLayout, line)).coerceAtLeast(0)
		// Not Paint.measureText(): that ignores bold and other styles inside the line
		// After a dash there is no space and the next offset is on the next line, so the last character is added apart
		val measuredEnd = if (visibleEnd < lineEnd) visibleEnd else Character.offsetByCodePoints(text, visibleEnd, -1)
		val width = abs(textLayout.getPrimaryHorizontal(measuredEnd) - textLayout.getPrimaryHorizontal(lineStart)) +
			paint.measureText(text, measuredEnd, visibleEnd)
		return (availableWidth - width) / spaces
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
		val textLayout = activeLayout() ?: return 0f
		if (line !in 0 until textLayout.lineCount) return 0f
		if (offset < textLayout.getLineEnd(line)) return correctedHorizontal(offset, line)
		return if (textLayout.getParagraphDirection(line) == Layout.DIR_RIGHT_TO_LEFT) {
			textLayout.getLineLeft(line)
		} else {
			textLayout.getLineRight(line)
		}
	}
}
