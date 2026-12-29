package org.koitharu.kotatsu.reader.ui.epub

import android.text.Layout
import android.text.Spanned
import android.text.style.SuperscriptSpan
import android.text.style.URLSpan
import android.widget.TextView
import org.koitharu.kotatsu.core.util.ext.URI_SCHEME_ZIP
import org.koitharu.kotatsu.local.data.input.EpubParser
import java.net.URI
import kotlin.math.hypot

private const val LINK_THUMB_SLOP_DP = 16f
private const val LINK_NORMAL_SLOP_DP = 6f

internal data class LinkHit(val span: URLSpan, val label: String)

internal fun findLinkAt(textView: TextView, localX: Float, localY: Float): LinkHit? {
	val text = textView.text as? Spanned ?: return null
	if (text.isEmpty()) return null
	val selectable = textView as? EpubSelectableTextView
	val layout = selectable?.activeLayout() ?: textView.layout ?: return null
	val density = textView.resources.displayMetrics.density
	val maxSlop = LINK_THUMB_SLOP_DP * density
	val normalSlop = LINK_NORMAL_SLOP_DP * density
	val lx = localX - textView.totalPaddingLeft + textView.scrollX
	val ly = localY - textView.totalPaddingTop + textView.scrollY
	if (ly < -maxSlop || ly > layout.height + maxSlop) return null

	val centerLine = layout.getLineForVertical(ly.toInt().coerceIn(0, (layout.height - 1).coerceAtLeast(0)))
	val firstLine = (centerLine - 1).coerceAtLeast(0)
	val lastLine = (centerLine + 1).coerceAtMost(layout.lineCount - 1)
	val scanStart = layout.getLineStart(firstLine)
	val scanEnd = layout.getLineEnd(lastLine)
	val links = text.getSpans(scanStart, scanEnd, URLSpan::class.java)
	if (links.isEmpty()) return null

	var best: URLSpan? = null
	var bestDist = Float.MAX_VALUE
	var bestLabel = ""
	for (span in links) {
		val s = text.getSpanStart(span).coerceIn(0, text.length)
		val e = text.getSpanEnd(span).coerceIn(s, text.length)
		if (s >= e) continue
		val isCompactLink = (e - s) <= 14 || text.getSpans(s, e, SuperscriptSpan::class.java).isNotEmpty()
		val allowedSlop = if (isCompactLink) maxSlop else normalSlop
		val spanStartLine = layout.getLineForOffset(s).coerceAtLeast(firstLine)
		val spanEndLine = layout.getLineForOffset((e - 1).coerceAtLeast(s)).coerceAtMost(lastLine)
		for (line in spanStartLine..spanEndLine) {
			val segStart = maxOf(s, layout.getLineStart(line))
			val segEnd = minOf(e, layout.getLineEnd(line))
			if (segStart >= segEnd) continue
			val x1 = selectable?.correctedHorizontal(segStart, line) ?: layout.getPrimaryHorizontal(segStart)
			val x2 = if (segEnd < layout.getLineEnd(line)) {
				selectable?.correctedHorizontal(segEnd, line) ?: layout.getPrimaryHorizontal(segEnd)
			} else if (layout.getParagraphDirection(line) == Layout.DIR_RIGHT_TO_LEFT) {
				layout.getLineLeft(line)
			} else {
				layout.getLineRight(line)
			}
			val left = minOf(x1, x2)
			val right = maxOf(x1, x2)
			val top = layout.getLineTop(line).toFloat()
			val bottom = layout.getLineBottom(line).toFloat()
			val dx = when {
				lx < left -> left - lx
				lx > right -> lx - right
				else -> 0f
			}
			val dy = when {
				ly < top -> top - ly
				ly > bottom -> ly - bottom
				else -> 0f
			}
			val dist = hypot(dx, dy)
			if (dist <= allowedSlop && dist < bestDist) {
				bestDist = dist
				best = span
				bestLabel = text.subSequence(s, e).toString().trim()
			}
		}
	}
	return best?.let { LinkHit(it, bestLabel) }
}

internal fun findHighlightAt(textView: TextView, localX: Float, localY: Float): HighlightMarker? {
	val text = textView.text as? Spanned ?: return null
	val offset = offsetAt(textView, localX, localY, strictLineBounds = true) ?: return null
	return text.getSpans(offset, offset + 1, HighlightMarker::class.java).firstOrNull()
}

/** Character offset under the touch, in the text of [textView] itself. */
internal fun offsetAt(
	textView: TextView,
	localX: Float,
	localY: Float,
	strictLineBounds: Boolean = false,
): Int? {
	val text = textView.text
	if (text.isNullOrEmpty()) return null
	val layout = (textView as? EpubSelectableTextView)?.activeLayout() ?: textView.layout ?: return null
	val x = localX - textView.totalPaddingLeft + textView.scrollX
	val y = (localY - textView.totalPaddingTop + textView.scrollY).toInt()
	if (x < 0f || x > layout.width || y < 0 || y > layout.height) return null
	val line = layout.getLineForVertical(y)
	if (strictLineBounds && (x < layout.getLineLeft(line) || x > layout.getLineRight(line))) return null
	val offset = (textView as? EpubSelectableTextView)?.characterAt(localX, localY) ?: layout.getOffsetForHorizontal(line, x)
	return offset.coerceIn(0, text.length - 1)
}

internal fun resolveChapterLink(currentUrl: String, href: String, chapterUrls: List<String>): Int? {
	if (href.isBlank()) return null
	if (href.startsWith("#")) return chapterUrls.indexOf(currentUrl).takeIf { it >= 0 }
	// An epub chapter is addressed as `file+zip:///path/book.epub#OEBPS/ch1.xhtml`. Both halves come
	// straight off disk, so they may contain spaces or non-ascii that java.net.URI rejects — match on
	// plain strings, and only within the same archive so a link can't jump into another book.
	val scheme = currentUrl.substringBefore(':').lowercase()
	if (scheme == URI_SCHEME_ZIP || scheme == "file") {
		val archive = currentUrl.substringBeforeLast('#')
		val currentEntry = normalizeEpubEntry(currentUrl.substringAfterLast('#', ""))
		val rawTarget = href.substringBefore('#').substringBefore('?')
		val targetEntries = setOf(
			EpubParser.resolveHref(currentEntry.substringBeforeLast('/', ""), rawTarget),
			EpubParser.resolveHref("", rawTarget),
		)
		return chapterUrls.indexOfFirst {
			it.substringBeforeLast('#') == archive &&
				normalizeEpubEntry(it.substringAfterLast('#', "")) in targetEntries
		}.takeIf { it >= 0 }
	}
	val target = runCatching { URI(currentUrl).resolve(href).normalize().toString().substringBefore('#') }.getOrNull()
		?: return null
	return chapterUrls.indexOfFirst { url ->
		runCatching { URI(url).normalize().toString().substringBefore('#') == target }.getOrDefault(false)
	}.takeIf { it >= 0 }
}

private fun normalizeEpubEntry(value: String): String =
	EpubHtmlCompiler.decodeUriPart(value.trimStart('/')).replace('\\', '/')
