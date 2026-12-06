package org.koitharu.kotatsu.reader.ui.epub

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.text.Layout
import android.text.NoCopySpan
import android.text.SpannableString
import android.text.Spanned
import android.text.TextPaint
import android.text.style.AlignmentSpan
import android.text.style.CharacterStyle
import android.text.style.ImageSpan
import android.text.style.LeadingMarginSpan
import android.text.style.LineBackgroundSpan
import android.text.style.LineHeightSpan
import android.text.style.MetricAffectingSpan
import android.text.style.RelativeSizeSpan
import android.text.style.ReplacementSpan
import android.text.style.UpdateAppearance
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import kotlin.math.roundToInt

/**
 * Marker span for multi-line boxes (`<fieldset>`, `<blockquote>`, status windows, tables, code).
 * Drawn in [drawBoxes] before text so boxes can outset symmetrically into margins, adapt live to
 * Light/Dark/Black/Custom themes (including 60fps `animateColors()`), and split cleanly across
 * paged boundaries via [openTop] / [openBottom].
 */
internal class BoxSpan(
	val style: BoxStyle,
	val openTop: Boolean = false,
	val openBottom: Boolean = false,
)

/** Extra breathing room above the first wrapped line of a [BoxSpan]. */
internal class BoxTopPadSpan(val padPx: Int) : LineHeightSpan {
	override fun chooseHeight(
		text: CharSequence,
		start: Int,
		end: Int,
		spanstartv: Int,
		v: Int,
		fm: Paint.FontMetricsInt,
	) {
		val spanned = text as? Spanned ?: return
		if (start <= spanned.getSpanStart(this)) {
			fm.ascent -= padPx
			fm.top -= padPx
		}
	}
}

/** Extra breathing room below the last wrapped line of a [BoxSpan]. */
internal class BoxBottomPadSpan(val padPx: Int) : LineHeightSpan {
	override fun chooseHeight(
		text: CharSequence,
		start: Int,
		end: Int,
		spanstartv: Int,
		v: Int,
		fm: Paint.FontMetricsInt,
	) {
		val spanned = text as? Spanned ?: return
		if (end >= spanned.getSpanEnd(this)) {
			fm.descent += padPx
			fm.bottom += padPx
		}
	}
}

/** Centered horizontal divider for `<hr>` and standalone `***` / `---` scene breaks. */
internal class HorizontalRuleSpan(private val density: Float) : LineBackgroundSpan {
	override fun drawBackground(
		canvas: Canvas,
		paint: Paint,
		left: Int,
		right: Int,
		top: Int,
		baseline: Int,
		bottom: Int,
		text: CharSequence,
		start: Int,
		end: Int,
		lineNumber: Int,
	) {
		val available = (right - left).toFloat()
		if (available <= 0f) return
		val ruleWidth = minOf(available * 0.42f, 148f * density)
		val cx = (left + right) / 2f
		val fm = paint.fontMetrics
		val cy = baseline + (fm.ascent + fm.descent) / 2f
		val savedColor = paint.color
		val savedStroke = paint.strokeWidth
		val savedCap = paint.strokeCap
		paint.color = ColorUtils.setAlphaComponent(savedColor, 84)
		paint.strokeWidth = 1.2f * density
		paint.strokeCap = Paint.Cap.ROUND
		canvas.drawLine(cx - ruleWidth / 2f, cy, cx + ruleWidth / 2f, cy, paint)
		paint.color = savedColor
		paint.strokeWidth = savedStroke
		paint.strokeCap = savedCap
	}
}

/**
 * Hides the raw separator glyphs (`***`, `---`) while keeping the underlying character indices
 * intact so copy-paste works and existing highlights/progress offsets never drift.
 */
internal class InvisibleSpan : ReplacementSpan() {
	override fun getSize(
		paint: Paint,
		text: CharSequence,
		start: Int,
		end: Int,
		fm: Paint.FontMetricsInt?,
	): Int = 0

	override fun draw(
		canvas: Canvas,
		text: CharSequence,
		start: Int,
		end: Int,
		x: Float,
		top: Int,
		y: Int,
		bottom: Int,
		paint: Paint,
	) = Unit
}

/**
 * Marker span for a hairline divider drawn edge-to-edge inside [drawBoxes] below a table row or
 * `<fieldset><legend>`, optically centered in the gap between consecutive rows.
 */
internal class RowDividerSpan(val isHeader: Boolean = false)

/**
 * Marker span carrying proportional column tab-stop fractions for compact multi-column tables.
 * Materialized into pixel [android.text.style.TabStopSpan.Standard] stops at live text width.
 */
internal class TableTabStopsSpan(val fractions: FloatArray)

/** ImageSpan that optionally tints monochrome dark line-art SVGs to match the live reader text colour. */
internal class ThemedImageSpan(
	drawable: Drawable,
	private val tintWithTextColor: Boolean,
	val standalone: Boolean = false,
	val displayWidth: Int = drawable.bounds.width(),
	val displayHeight: Int = drawable.bounds.height(),
) : ImageSpan(drawable, ALIGN_BOTTOM) {
	private var lastTintColor: Int = Color.TRANSPARENT
	private var cachedFilter: PorterDuffColorFilter? = null

	fun resized(width: Int, height: Int): ThemedImageSpan =
		ThemedImageSpan(drawable, tintWithTextColor, standalone, width, height)

	override fun getSize(
		paint: Paint,
		text: CharSequence,
		start: Int,
		end: Int,
		fm: Paint.FontMetricsInt?,
	): Int {
		if (fm != null) {
			fm.ascent = -displayHeight
			fm.descent = 0
			fm.top = fm.ascent
			fm.bottom = 0
		}
		return displayWidth
	}

	override fun draw(
		canvas: Canvas,
		text: CharSequence,
		start: Int,
		end: Int,
		x: Float,
		top: Int,
		y: Int,
		bottom: Int,
		paint: Paint,
	) {
		val d = drawable
		val bounds = d.bounds
		val srcW = bounds.width()
		val srcH = bounds.height()
		if (srcW <= 0 || srcH <= 0 || displayWidth <= 0 || displayHeight <= 0) return
		if (tintWithTextColor) {
			val color = paint.color
			if (cachedFilter == null || lastTintColor != color) {
				lastTintColor = color
				cachedFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
			}
			d.colorFilter = cachedFilter
		}
		val transY = if (standalone) {
			top + ((bottom - top - displayHeight) / 2).coerceAtLeast(0)
		} else {
			val fm = paint.fontMetricsInt
			if (displayHeight <= fm.descent - fm.ascent) {
				y + (fm.ascent + fm.descent - displayHeight) / 2
			} else {
				y - displayHeight
			}
		}
		canvas.withTranslation(x, transY.toFloat()) {
			if (displayWidth != srcW || displayHeight != srcH) {
				scale(displayWidth / srcW.toFloat(), displayHeight / srcH.toFloat())
			}
			if (bounds.left != 0 || bounds.top != 0) {
				translate(-bounds.left.toFloat(), -bounds.top.toFloat())
			}
			d.draw(this)
		}
	}
}

internal fun fitImageSize(width: Int, height: Int, maxWidth: Int, maxHeight: Int): Pair<Int, Int> {
	if (width <= 0 || height <= 0) return width to height
	var scale = 1f
	if (maxWidth > 0 && width > maxWidth) scale = minOf(scale, maxWidth / width.toFloat())
	if (maxHeight > 0 && height > maxHeight) scale = minOf(scale, maxHeight / height.toFloat())
	if (scale >= 1f) return width to height
	return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
}

/**
 * Cancels Android's `lineSpacingMultiplier` inflation on standalone image lines (`\uFFFC`) so
 * illustrations keep their exact height instead of gaining huge empty gaps scaled by line spacing.
 */
internal class ImageLineHeightSpan(
	private val imageHeightPx: Int,
	private val lineSpacingMult: Float,
) : LineHeightSpan {
	override fun chooseHeight(
		text: CharSequence,
		start: Int,
		end: Int,
		spanstartv: Int,
		v: Int,
		fm: Paint.FontMetricsInt,
	) {
		val contentEnd = if (end > start && text[end - 1] == '\n') end - 1 else end
		if (contentEnd - start != 1 || text[start] != '\uFFFC') return
		val isLastLine = end == text.length && (text.isEmpty() || text[text.length - 1] != '\n')
		val targetHeight = if (lineSpacingMult > 1f && !isLastLine) {
			unscaledHeightForMultiplier(imageHeightPx, lineSpacingMult)
		} else {
			imageHeightPx
		}
		fm.ascent = -targetHeight
		fm.top = -targetHeight
		fm.descent = 0
		fm.bottom = 0
	}
}

internal fun unscaledHeightForMultiplier(desiredPx: Int, mult: Float): Int {
	if (desiredPx <= 0 || mult <= 1f) return desiredPx.coerceAtLeast(0)
	val base = (desiredPx / mult).roundToInt().coerceAtLeast(1)
	// Mirror StaticLayout.out()'s `extra = (int)(base * (mult - 1) + 0.5)` so we never clip 1px.
	val actual = base + (base * (mult - 1f).toDouble() + 0.5).toInt()
	return if (actual < desiredPx) base + 1 else base
}

/** Lower-emphasis text colour (captions, furigana, table separators) that follows theme fades. */
internal class MutedTextSpan : CharacterStyle(), UpdateAppearance {
	override fun updateDrawState(tp: TextPaint) {
		tp.color = ColorUtils.setAlphaComponent(tp.color, (Color.alpha(tp.color) * 0.68f).toInt())
	}
}

/** Tabular numerals (`tnum`) so numeric stat columns align neatly. */
internal class TabularNumbersSpan : MetricAffectingSpan() {
	override fun updateDrawState(tp: TextPaint) {
		tp.fontFeatureSettings = "tnum"
	}

	override fun updateMeasureState(tp: TextPaint) {
		tp.fontFeatureSettings = "tnum"
	}
}

/**
 * Publisher-only formatting spans: stripped when "Publisher style" is OFF while semantic spans
 * (headings, superscripts, monospace code, centered images/legends) remain intact.
 */
internal class PublisherAlignmentSpan(align: Layout.Alignment) : AlignmentSpan.Standard(align)
internal class PublisherSizeSpan(proportion: Float) : RelativeSizeSpan(proportion)
internal class PublisherIndentSpan(first: Int) : LeadingMarginSpan.Standard(first, 0)

/**
 * Slices [source] for one paged-mode page without triggering Android's `SPAN_PARAGRAPH` boundary
 * crash, and keeps exact height parity + open-edge visuals when a [BoxSpan] splits across pages.
 */
internal fun sliceForPage(source: Spanned, start: Int, end: Int): Spanned {
	val safeStart = start.coerceIn(0, source.length)
	val safeEnd = end.coerceIn(safeStart, source.length)
	val result = SpannableString(source.toString().substring(safeStart, safeEnd))
	if (safeStart == safeEnd) return result
	for (span in source.getSpans(safeStart, safeEnd, Any::class.java)) {
		if (span is NoCopySpan) continue
		val origStart = source.getSpanStart(span)
		val origEnd = source.getSpanEnd(span)
		var clippedStart = (origStart - safeStart).coerceIn(0, result.length)
		val clippedEnd = (origEnd - safeStart).coerceIn(clippedStart, result.length)
		if (clippedStart >= clippedEnd) continue
		val mapped = when (span) {
			is BoxTopPadSpan -> if (origStart < safeStart) continue else span
			is BoxBottomPadSpan -> if (origEnd > safeEnd) continue else span
			is RowDividerSpan -> if (origEnd > safeEnd) continue else span
			is PublisherIndentSpan -> if (origStart < safeStart) {
				// Keep first-line indent for any new paragraph starting after a line break on this page.
				val nextLine = result.indexOf('\n', clippedStart)
				if (nextLine in clippedStart until (clippedEnd - 1)) {
					clippedStart = nextLine + 1
					span
				} else {
					continue
				}
			} else {
				span
			}
			is LeadingMarginSpan.Standard -> if (origStart < safeStart) {
				val rest = span.getLeadingMargin(false)
				if (rest == 0) continue else LeadingMarginSpan.Standard(rest)
			} else {
				span
			}
			is BoxSpan -> {
				val openTop = span.openTop || origStart < safeStart
				val openBottom = span.openBottom || origEnd > safeEnd
				if (openTop == span.openTop && openBottom == span.openBottom) span
				else BoxSpan(span.style, openTop = openTop, openBottom = openBottom)
			}
			else -> span
		}
		val flags = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE or (source.getSpanFlags(span) and Spanned.SPAN_PRIORITY)
		result.setSpan(mapped, clippedStart, clippedEnd, flags)
	}
	return result
}

/**
 * Draws every visible [BoxSpan] and [RowDividerSpan] behind [textView]'s text before `TextView`
 * clips to its horizontal padding, giving transparent hairline cards with optically symmetric
 * 4-sided breathing room, edge-to-edge row dividers, and crisp leading accent bars on quotes.
 */
internal fun drawBoxes(
	canvas: Canvas,
	textView: TextView,
	layout: Layout,
	fillPaint: Paint,
	strokePaint: Paint,
	rect: RectF,
	path: Path,
) {
	val spanned = layout.text as? Spanned ?: return
	if (spanned.isEmpty()) return
	val boxes = spanned.getSpans(0, spanned.length, BoxSpan::class.java)
	val dividers = spanned.getSpans(0, spanned.length, RowDividerSpan::class.java)
	if (boxes.isEmpty() && dividers.isEmpty()) return

	// Paint outer containers before nested ones.
	if (boxes.size > 1) {
		boxes.sortWith(
			compareBy<BoxSpan> { spanned.getSpanStart(it) }
				.thenByDescending { spanned.getSpanEnd(it) },
		)
	}

	val density = textView.resources.displayMetrics.density
	val fg = textView.currentTextColor
	val bg = (textView.background as? ColorDrawable)?.color ?: Color.WHITE
	val isDark = ColorUtils.calculateLuminance(bg) < 0.5
	val padTop = textView.extendedPaddingTop.toFloat()
	val leftEdge = textView.compoundPaddingLeft.toFloat()
	val rightEdge = (textView.width - textView.compoundPaddingRight).toFloat()
	val maxOutset = minOf(
		14f * density,
		(leftEdge - 4f * density).coerceAtLeast(0f),
		(textView.compoundPaddingRight - 4f * density).coerceAtLeast(0f),
	)
	val baseFm = textView.paint.fontMetrics
	val lineSpacingMult = textView.lineSpacingMultiplier
	val lineSpacingExtra = textView.lineSpacingExtra

	val borderStroke = ColorUtils.setAlphaComponent(fg, if (isDark) 68 else 54)
	val headerDividerStroke = ColorUtils.setAlphaComponent(fg, if (isDark) 58 else 46)
	val rowDividerStroke = ColorUtils.setAlphaComponent(fg, if (isDark) 38 else 30)
	val accentBar = ColorUtils.setAlphaComponent(fg, if (isDark) 112 else 92)

	fillPaint.style = Paint.Style.FILL
	strokePaint.style = Paint.Style.STROKE
	strokePaint.strokeWidth = 1f * density

	for (box in boxes) {
		val s = spanned.getSpanStart(box).coerceIn(0, spanned.length - 1)
		val e = (spanned.getSpanEnd(box) - 1).coerceIn(s, spanned.length - 1)
		val firstLine = layout.getLineForOffset(s)
		val lastLine = layout.getLineForOffset(e)
		val rawTop = padTop + layout.getLineTop(firstLine)
		val rawBottom = padTop + layout.getLineBottom(lastLine)
		if (rawBottom <= rawTop) continue

		when (box.style) {
			BoxStyle.NONE -> continue

			BoxStyle.QUOTE, BoxStyle.CALLOUT -> {
				val barTop = maxOf(rawTop, padTop + layout.getLineBaseline(firstLine) + baseFm.ascent)
				val barBottom = minOf(rawBottom, padTop + layout.getLineBaseline(lastLine) + baseFm.descent)
				val top = if (barBottom > barTop) barTop else rawTop
				val bottom = if (barBottom > barTop) barBottom else rawBottom
				val isRtl = layout.getParagraphDirection(firstLine) == Layout.DIR_RIGHT_TO_LEFT
				val barWidth = 3f * density
				val barLeft = if (isRtl) rightEdge - barWidth else leftEdge
				rect.set(barLeft, top, barLeft + barWidth, bottom)
				@Suppress("DEPRECATION")
				if (canvas.quickReject(rect, Canvas.EdgeType.BW)) continue
				fillPaint.color = accentBar
				canvas.drawRoundRect(rect, barWidth / 2f, barWidth / 2f, fillPaint)
			}

			BoxStyle.CARD, BoxStyle.TABLE, BoxStyle.CODE -> {
				val left = leftEdge - maxOutset
				val right = rightEdge + maxOutset
				val top = rawTop
				val lastLineHasStandaloneImage = spanned.getSpans(
					layout.getLineStart(lastLine),
					layout.getLineEnd(lastLine),
					ThemedImageSpan::class.java,
				).any { it.standalone }
				val bottom = if (box.openBottom || lastLineHasStandaloneImage) {
					rawBottom
				} else {
					trimmedLineBottom(
						layout = layout,
						line = lastLine,
						padTop = padTop,
						lineSpacingMult = lineSpacingMult,
						lineSpacingExtra = lineSpacingExtra,
						baseDescent = baseFm.descent,
						minExtraPx = 10f * density,
					)
				}
				if (bottom <= top) continue
				rect.set(left, top, right, bottom)
				@Suppress("DEPRECATION")
				if (canvas.quickReject(rect, Canvas.EdgeType.BW)) continue
				val r = if (box.style == BoxStyle.CODE) 8f * density else 10f * density
				val topR = if (box.openTop) 0f else r
				val botR = if (box.openBottom) 0f else r
				val radii = floatArrayOf(topR, topR, topR, topR, botR, botR, botR, botR)
				path.reset()
				path.addRoundRect(rect, radii, Path.Direction.CW)
				strokePaint.color = borderStroke
				if (!box.openTop && !box.openBottom) {
					canvas.drawPath(path, strokePaint)
				} else {
					// Clip away only the open edge(s) so closed ends keep rounded corners cleanly.
					val stroke = strokePaint.strokeWidth
					val clipTop = if (box.openTop) top + stroke else top - stroke
					val clipBottom = if (box.openBottom) bottom - stroke else bottom + stroke
					canvas.withClip(left - stroke, clipTop, right + stroke, clipBottom) {
						drawPath(path, strokePaint)
					}
				}
			}
		}
	}

	if (dividers.isNotEmpty()) {
		val boxLeft = leftEdge - maxOutset
		val boxRight = rightEdge + maxOutset
		for (div in dividers) {
			val divStart = spanned.getSpanStart(div)
			val divEnd = spanned.getSpanEnd(div)
			if (divStart < 0 || divEnd <= divStart) continue
			val lastLine = layout.getLineForOffset((divEnd - 1).coerceIn(0, spanned.length - 1))
			val insideCard = boxes.any { b ->
				(b.style == BoxStyle.CARD || b.style == BoxStyle.TABLE || b.style == BoxStyle.CODE) &&
					spanned.getSpanStart(b) <= divStart && spanned.getSpanEnd(b) >= divEnd
			}
			val x1 = if (insideCard) boxLeft else leftEdge
			val x2 = if (insideCard) boxRight else rightEdge
			val rowInkBottom = padTop + layout.getLineBaseline(lastLine) + baseFm.descent
			val lineBottom = padTop + layout.getLineBottom(lastLine)
			val y = if (lastLine + 1 < layout.lineCount) {
				val nextInkTop = padTop + layout.getLineBaseline(lastLine + 1) + baseFm.ascent
				val minY = minOf(rowInkBottom, lineBottom)
				((rowInkBottom + nextInkTop) / 2f).coerceIn(minY, lineBottom)
			} else {
				lineBottom - 0.5f * density
			}
			rect.set(x1, y - density, x2, y + density)
			@Suppress("DEPRECATION")
			if (canvas.quickReject(rect, Canvas.EdgeType.BW)) continue
			strokePaint.color = if (div.isHeader) headerDividerStroke else rowDividerStroke
			canvas.drawLine(x1, y, x2, y, strokePaint)
		}
	}
}

/**
 * Strips extra `lineSpacingMultiplier` slack that Android's `StaticLayout` appends below non-final
 * lines so a box's bottom border sits at the same optical distance below the last baseline as its
 * top border sits above the first line's cap height.
 */
private fun trimmedLineBottom(
	layout: Layout,
	line: Int,
	padTop: Float,
	lineSpacingMult: Float,
	lineSpacingExtra: Float,
	baseDescent: Float,
	minExtraPx: Float,
): Float {
	val lineTop = padTop + layout.getLineTop(line)
	val lineBottom = padTop + layout.getLineBottom(line)
	if (line >= layout.lineCount - 1 || (lineSpacingMult <= 1f && lineSpacingExtra <= 0f)) {
		return lineBottom
	}
	val baseline = padTop + layout.getLineBaseline(line)
	val rawAbove = (baseline - lineTop).coerceAtLeast(0f)
	val rawBelow = (lineBottom - baseline).coerceAtLeast(0f)
	val mult = lineSpacingMult.coerceAtLeast(1f)
	val unspacedBelow = (rawBelow - rawAbove * (mult - 1f) - lineSpacingExtra) / mult
	val minBelow = minOf(baseDescent + minExtraPx, rawBelow)
	return baseline + unspacedBelow.coerceIn(minBelow, rawBelow)
}
