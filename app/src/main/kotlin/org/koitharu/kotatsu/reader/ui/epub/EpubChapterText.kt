package org.koitharu.kotatsu.reader.ui.epub

import android.graphics.Paint
import android.graphics.Typeface
import android.text.Spannable
import android.text.SpannableString
import android.text.Spanned
import android.text.SpannedString
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.text.style.CharacterStyle
import android.text.style.ForegroundColorSpan
import android.text.style.LineHeightSpan
import android.text.style.StyleSpan
import android.text.style.TabStopSpan
import android.text.style.UpdateAppearance
import org.koitharu.kotatsu.bookmarks.domain.Bookmark
import org.koitharu.kotatsu.bookmarks.domain.epubHighlight
import kotlin.math.roundToInt

internal val EMPTY_CHAPTER_TEXT = SpannedString("\u2014")

/** Runs of letters/digits containing at least one letter - text-vide's word pattern. */
private val BIONIC_WORD = Regex("[\\p{L}\\p{Nd}]*\\p{L}[\\p{L}\\p{Nd}]*")
// ponytail: literal code-point ranges, not \p{IsHan}-style script names - the ICU on older
// Android (API 28 and below) rejects those and blows up the whole class in <clinit>.
private val BIONIC_UNSPACED_SCRIPT = Regex(
	"[\u3040-\u30FF\u3400-\u4DBF\u4E00-\u9FFF\uF900-\uFAFF" +
		"\u1100-\u11FF\uAC00-\uD7AF\u0E00-\u0EFF\u1780-\u17FF]",
)

internal class NativeChapter(
	val id: Long,
	val title: String,
	/** Local EPUB: `file:/path/book.epub#OEBPS/ch01.xhtml`. Remote text source: the chapter path. */
	val url: String,
) {
	@Volatile
	var content: Spanned? = null
	val text: Spanned get() = content ?: EMPTY_CHAPTER_TEXT

	@Volatile
	var legacyText: String? = null

	@Volatile
	var anchors: Map<String, Int> = emptyMap()

	@Volatile
	var footnotes: Map<String, EpubFootnote> = emptyMap()

	@Volatile
	var styledCache: StyledCache? = null

	/** Why the last load failed; null with [failedAttempts] > 0 means the source sent no text. */
	@Volatile
	var error: Throwable? = null

	@Volatile
	var failedAttempts = 0

	val isFailed: Boolean get() = content == null && failedAttempts > 0
}

internal data class StyledCache(val source: Spanned, val key: String, val text: Spanned)

internal data class StyleSpec(
	val publisherStyle: Boolean,
	val lineHeight: Int,
	val paragraphSpacing: Int,
	val bionicReading: Boolean,
	val highlightColor: Int,
	val highlightsRevision: Int,
	val highlights: List<Bookmark>,
	val density: Float,
	val availWidthPx: Int,
	val maxImageHeightPx: Int,
)

/** The chapter's text with the reader's own styling and highlights on top, cached until [spec] changes. */
internal fun NativeChapter.styledText(spec: StyleSpec): Spanned {
	val content = content ?: return EMPTY_CHAPTER_TEXT
	val hasTables = content.getSpans(0, content.length, TableTabStopsSpan::class.java).isNotEmpty()
	val images = content.getSpans(0, content.length, ThemedImageSpan::class.java)
	val hasStandaloneImages = images.any { it.standalone }
	val widthKey = if (hasTables || images.isNotEmpty()) spec.availWidthPx else 0
	val imageHeightKey = if (images.isNotEmpty()) spec.maxImageHeightPx else 0
	val lineHeightKey = if (hasStandaloneImages) spec.lineHeight else 0
	val key = "${spec.publisherStyle}:${spec.paragraphSpacing}:" +
		"${spec.bionicReading}:${spec.highlightColor}:${spec.highlightsRevision}:$widthKey:$imageHeightKey:$lineHeightKey"
	styledCache?.takeIf { it.source === content && it.key == key }?.let { return it.text }
	val text = SpannableString(content)
	text.getSpans(0, text.length, ForegroundColorSpan::class.java).forEach(text::removeSpan)
	text.getSpans(0, text.length, BackgroundColorSpan::class.java).forEach(text::removeSpan)
	if (!spec.publisherStyle) {
		text.getSpans(0, text.length, PublisherAlignmentSpan::class.java).forEach(text::removeSpan)
		text.getSpans(0, text.length, PublisherSizeSpan::class.java).forEach(text::removeSpan)
		text.getSpans(0, text.length, PublisherIndentSpan::class.java).forEach(text::removeSpan)
	}
	if (hasTables && spec.availWidthPx > 0) {
		for (tabSpan in text.getSpans(0, text.length, TableTabStopsSpan::class.java)) {
			val s = text.getSpanStart(tabSpan)
			val e = text.getSpanEnd(tabSpan)
			if (s < 0 || e <= s) continue
			for (fraction in tabSpan.fractions) {
				val stop = (spec.availWidthPx * fraction).roundToInt().coerceAtLeast(1)
				text.setSpan(TabStopSpan.Standard(stop), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			}
		}
	}
	if (images.isNotEmpty()) {
		val lineSpacingMult = spec.lineHeight / 100f
		val boxPadPx = (28f * spec.density).roundToInt()
		for (img in text.getSpans(0, text.length, ThemedImageSpan::class.java)) {
			val s = text.getSpanStart(img)
			val e = text.getSpanEnd(img)
			if (s < 0 || e <= s) continue
			val maxH = if (spec.maxImageHeightPx > 0) {
				val insideBox = text.getSpans(s, e, BoxSpan::class.java).isNotEmpty()
				if (insideBox) (spec.maxImageHeightPx - boxPadPx).coerceAtLeast(1) else spec.maxImageHeightPx
			} else {
				0
			}
			val (fitW, fitH) = fitImageSize(img.displayWidth, img.displayHeight, spec.availWidthPx, maxH)
			if (fitW != img.displayWidth || fitH != img.displayHeight) {
				val flags = text.getSpanFlags(img)
				text.removeSpan(img)
				text.setSpan(img.resized(fitW, fitH), s, e, flags)
			}
			if (img.standalone && fitH > 0) {
				text.setSpan(
					ImageLineHeightSpan(fitH, lineSpacingMult),
					s,
					e,
					Spanned.SPAN_EXCLUSIVE_EXCLUSIVE or Spanned.SPAN_PRIORITY,
				)
			}
		}
	}
	applyParagraphSpacing(text, spec.paragraphSpacing, spec.density)
	if (spec.bionicReading) applyBionicReading(text)
	spec.highlights.forEach { bookmark ->
		if (bookmark.chapterId != id) return@forEach
		val highlight = bookmark.epubHighlight ?: return@forEach
		val range = resolveHighlightRange(text, highlight.start, highlight.end, highlight.text) ?: return@forEach
		text.setSpan(HighlightColorSpan(spec.highlightColor), range.first, range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
		text.setSpan(HighlightMarker(bookmark.pageId), range.first, range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
	}
	styledCache = StyledCache(content, key, text)
	return text
}

/**
 * Bionic reading: bold the leading letters of every word so the eye can skim on the word shapes.
 * The prefix length comes from [bionicPrefixLength], the table text-vide uses at its default
 * fixation point, so the result matches other readers rather than a guessed percentage.
 */
private fun applyBionicReading(text: Spannable) {
	BIONIC_WORD.findAll(text).forEach { match ->
		val word = match.value
		// Scripts without word spacing have no leading letters to fix on - the whole run reads as
		// one "word" and would come out almost entirely bold.
		if (BIONIC_UNSPACED_SCRIPT.containsMatchIn(word)) return@forEach
		val prefix = bionicPrefixLength(word.length)
		if (prefix == 0) return@forEach
		val start = match.range.first
		text.setSpan(StyleSpan(Typeface.BOLD), start, start + prefix, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
	}
}

/**
 * How many leading letters of a word bionic reading bolds: the word length minus the index of the
 * first boundary it fits into, or minus the table size when it is longer than every boundary.
 * The table is text-vide's, at the default fixation point, so output matches other readers.
 */
internal fun bionicPrefixLength(wordLength: Int): Int {
	val bounds = intArrayOf(0, 4, 12, 17, 24, 29, 35, 42, 48)
	val boundary = bounds.indexOfFirst { wordLength <= it }
	val prefix = if (boundary < 0) wordLength - bounds.size else wordLength - boundary
	return prefix.coerceIn(0, wordLength)
}

private fun applyParagraphSpacing(text: Spannable, paragraphSpacing: Int, density: Float) {
	val extra = (paragraphSpacing * density).toInt()
	if (extra == 0) return
	var index = text.indexOf('\n')
	while (index >= 0) {
		var end = index + 1
		while (end < text.length && text[end] == '\n') end++
		if (end - index > 1) {
			text.setSpan(ParagraphSpacingSpan(extra), end - 1, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
		}
		index = text.indexOf('\n', end)
	}
}

internal class HighlightColorSpan(var color: Int) : CharacterStyle(), UpdateAppearance {
	override fun updateDrawState(tp: TextPaint) {
		tp.bgColor = color
	}
}

internal class HighlightMarker(val bookmarkId: Long) : CharacterStyle() {
	override fun updateDrawState(tp: TextPaint) = Unit
}

private class ParagraphSpacingSpan(private val extra: Int) : LineHeightSpan {
	override fun chooseHeight(
		text: CharSequence,
		start: Int,
		end: Int,
		spanstartv: Int,
		v: Int,
		fm: Paint.FontMetricsInt,
	) {
		// Negative extra shrinks the blank line the source markup already puts between paragraphs,
		// clamped at collapsing it entirely — past that the line would take negative height.
		val delta = if (extra < 0) -minOf(-extra, fm.descent - fm.ascent) else extra
		fm.descent += delta
		fm.bottom += delta
	}
}
