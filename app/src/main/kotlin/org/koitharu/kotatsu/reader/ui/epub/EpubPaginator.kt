package org.koitharu.kotatsu.reader.ui.epub

import android.annotation.SuppressLint
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import kotlin.math.ceil

/** One screen of text in paged mode: the characters from [start] up to [end] of a chapter. */
internal data class NativePage(val chapter: Int, val start: Int, val end: Int)

internal data class PaginateSpec(
	val pageHeight: Int,
	val availWidth: Int,
	val scaledTextPx: Float,
	val foregroundColor: Int,
	val typeface: Typeface,
	val lineHeight: Int,
	val textAlignment: Layout.Alignment,
	val effectiveTextAlign: String,
	val isRtl: Boolean,
	val styleSpec: StyleSpec,
)

internal fun pagedTextHeight(
	viewHeight: Int,
	verticalTopPx: Int,
	verticalBottomPx: Int,
	textSizePx: Float,
	typeface: Typeface,
): Int {
	val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
		textSize = textSizePx
		this.typeface = typeface
	}
	val fm = paint.fontMetricsInt
	// Sliced pages regain top/bottom font padding (and a heading at the top can be taller).
	val padAllowance = ceil(((fm.ascent - fm.top).coerceAtLeast(0) + (fm.bottom - fm.descent).coerceAtLeast(0)) * 1.5f).toInt()
	return (viewHeight - verticalTopPx - verticalBottomPx - padAllowance).coerceAtLeast(1)
}

/** Callers load [range] on IO and snapshot [spec] on Main first, so this is safe for Dispatchers.Default. */
internal fun paginate(chapters: List<NativeChapter>, spec: PaginateSpec, range: IntRange): List<NativePage> {
	val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
		color = spec.foregroundColor
		textSize = spec.scaledTextPx
		typeface = spec.typeface
	}
	val height = spec.pageHeight
	val result = ArrayList<NativePage>()
	range.forEach { chapterIndex ->
		val chapterText = chapters[chapterIndex].styledText(spec.styleSpec)
		val layout = StaticLayout.Builder.obtain(chapterText, 0, chapterText.length, paint, spec.availWidth)
			.setAlignment(spec.textAlignment)
			.setTextDirection(if (spec.isRtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.FIRSTSTRONG_LTR)
			.setIncludePad(true)
			.setLineSpacing(0f, spec.lineHeight / 100f)
			.setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
			.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
			.apply {
				if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
					setUseLineSpacingFromFallbacks(true)
				}
				if (spec.effectiveTextAlign == "justify") {
					enableInterWordJustificationCompat()
				}
			}.build()
		var start = 0
		while (start < chapterText.length) {
			val visibleStart = (start until chapterText.length).firstOrNull { !chapterText[it].isWhitespace() } ?: start
			val firstLine = layout.getLineForOffset(visibleStart)
			val limit = layout.getLineTop(firstLine) + height
			var lastLine = layout.getLineForVertical((limit - 1).coerceIn(0, (layout.height - 1).coerceAtLeast(0)))
			while (lastLine > firstLine && layout.getLineBottom(lastLine) > limit) {
				lastLine--
			}
			val end = layout.getLineEnd(lastLine).coerceAtLeast(start + 1).coerceAtMost(chapterText.length)
			result += NativePage(chapterIndex, start, end)
			start = end
		}
	}
	return result.ifEmpty {
		val chapter = range.first.coerceIn(chapters.indices)
		listOf(NativePage(chapter, 0, chapters[chapter].text.length))
	}
}

@SuppressLint("WrongConstant")
private fun StaticLayout.Builder.enableInterWordJustificationCompat() {
	// StaticLayout supports this value from API 26, but its current annotation only names API 29 constants.
	setJustificationMode(1)
}
