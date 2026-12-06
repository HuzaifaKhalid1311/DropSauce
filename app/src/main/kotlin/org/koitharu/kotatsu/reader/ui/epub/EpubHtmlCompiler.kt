package org.koitharu.kotatsu.reader.ui.epub

import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.SpannedString
import android.text.style.AlignmentSpan
import android.text.style.LeadingMarginSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.SubscriptSpan
import android.text.style.SuperscriptSpan
import android.text.style.TypefaceSpan
import android.text.style.URLSpan
import android.text.style.UnderlineSpan
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.net.URLDecoder
import kotlin.math.roundToInt

internal data class LoadedEpubImage(
	val drawable: Drawable,
	val tintWithTextColor: Boolean = false,
)

internal data class EpubFootnote(
	val id: String,
	val text: String,
)

internal data class CompiledEpubChapter(
	val text: Spanned,
	val anchors: Map<String, Int>,
	val footnotes: Map<String, EpubFootnote>,
)

/**
 * Compiles raw EPUB / web-novel HTML directly from a Jsoup DOM + [EpubCssStylesheet] into an
 * Android [Spanned], preserving boxes, dividers, tables, lists, SVGs, ruby furigana, headings,
 * centered illustrations, CSS styles, `#id` anchor offsets, and footnote definitions.
 */
internal class EpubHtmlCompiler(
	private val density: Float,
	private val baseTextPx: Float,
	private val loadCss: (href: String) -> String?,
	private val loadImage: (source: String?, inlineSvgXml: String?, widthHintPx: Int?) -> LoadedEpubImage?,
) {
	private val out = SpannableStringBuilder()
	private val anchors = LinkedHashMap<String, Int>()
	private val footnotes = LinkedHashMap<String, EpubFootnote>()
	private var stylesheet: EpubCssStylesheet = EpubCssStylesheet.EMPTY
	private var totalChapterChars = 0
	private var boxDepth = 0
	private var listDepth = 0
	private var preformatted = false
	private var insideLink = false
	private var suppressNextParagraphGap = false

	fun compile(rawHtml: String, emptyFallback: Spanned): CompiledEpubChapter {
		val document = Jsoup.parse(rawHtml)
		// 1. Collect local CSS + inline <style> before stripping non-content tags.
		val cssBlocks = ArrayList<String>()
		for (link in document.select("link[href]")) {
			val rel = link.attr("rel").lowercase()
			if (rel.split(WHITESPACE).any { it == "stylesheet" }) {
				val href = link.attr("href").trim()
				if (href.isNotEmpty()) loadCss(href)?.let(cssBlocks::add)
			}
		}
		for (style in document.select("style")) {
			val data = style.data()
			if (data.isNotBlank()) cssBlocks.add(data)
		}
		stylesheet = EpubCssStylesheet.parse(cssBlocks)
		document.select("script,style,noscript").remove()

		val body = document.body()
		// 2. Link detached EPUB `[NOTE N]` noterefs onto the preceding paragraph's superscript word.
		attachDetachedNoteRefs(body)
		// 3. Remove standalone scraped "Click to read chapter comments" footers.
		stripChapterCommentFooters(body)
		// 4. Extract footnote definitions before skipping `display: none` elements.
		extractFootnotes(body)

		totalChapterChars = body.text().length.coerceAtLeast(1)
		walkChildren(body)

		val (trimmed, leadingTrim) = trimBuilder()
		if (trimmed.isEmpty()) {
			return CompiledEpubChapter(emptyFallback, emptyMap(), footnotes)
		}
		val adjustedAnchors = HashMap<String, Int>(anchors.size)
		for ((id, pos) in anchors) {
			adjustedAnchors[id] = (pos - leadingTrim).coerceIn(0, trimmed.length - 1)
		}
		return CompiledEpubChapter(trimmed, adjustedAnchors, footnotes)
	}

	private fun walkChildren(parent: Element) {
		for (child in parent.childNodes()) {
			walkNode(child)
		}
	}

	private fun walkNode(node: Node) {
		when (node) {
			is TextNode -> appendText(node)
			is Element -> walkElement(node)
		}
	}

	private fun appendText(node: TextNode) {
		val raw = node.wholeText.replace('\u00A0', ' ')
		if (preformatted) {
			out.append(raw)
			return
		}
		// Collapse HTML whitespace runs into a single space, skipping leading space at line starts.
		var prevSpace = out.isEmpty() || out.last() == '\n' || out.last() == ' ' || out.last() == '\t'
		for (c in raw) {
			if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
				if (!prevSpace) {
					out.append(' ')
					prevSpace = true
				}
			} else {
				out.append(c)
				prevSpace = false
			}
		}
	}

	private fun walkElement(el: Element) {
		val tag = el.normalName()
		val css = stylesheet.resolve(el)
		if (css.displayNone == true) return

		when (tag) {
			"br" -> {
				recordAnchor(el)
				trimTrailingSpace()
				out.append('\n')
				return
			}
			"hr" -> {
				recordAnchor(el)
				emitHorizontalRule()
				return
			}
			"img" -> {
				recordAnchor(el)
				emitImage(el.attr("src").trim(), null, el)
				return
			}
			"svg" -> {
				recordAnchor(el)
				emitSvg(el)
				return
			}
			"table" -> {
				emitTable(el)
				return
			}
			"ul", "ol" -> {
				emitList(el, ordered = tag == "ol")
				return
			}
			"dl" -> {
				emitDefinitionList(el)
				return
			}
			"fieldset" -> {
				emitFieldset(el)
				return
			}
			"blockquote" -> {
				emitBox(el, BoxStyle.QUOTE, css)
				return
			}
			"pre" -> {
				emitPreformatted(el)
				return
			}
			"figure" -> {
				emitFigure(el)
				return
			}
			"ruby" -> {
				recordAnchor(el)
				emitRuby(el)
				return
			}
			"h1", "h2", "h3", "h4", "h5", "h6" -> {
				emitHeading(el, tag, css)
				return
			}
			"p", "div", "section", "article", "aside", "header", "footer", "main", "center", "figcaption" -> {
				emitBlock(el, tag, css)
				return
			}
			else -> {
				recordAnchor(el)
				emitInline(el, tag, css)
			}
		}
	}

	private fun recordAnchor(el: Element, offset: Int = out.length) {
		val id = el.id().trim()
		if (id.isNotEmpty()) anchors.putIfAbsent(id, offset)
		if (el.normalName() == "a") {
			val name = el.attr("name").trim()
			if (name.isNotEmpty()) anchors.putIfAbsent(name, offset)
		}
	}

	private fun ensureBlockBreak(paragraphGap: Boolean = true) {
		val effectiveGap = if (paragraphGap && suppressNextParagraphGap) {
			suppressNextParagraphGap = false
			false
		} else {
			paragraphGap
		}
		trimTrailingSpace()
		if (out.isEmpty()) return
		var trailingNewlines = 0
		var i = out.length - 1
		while (i >= 0 && out[i] == '\n') {
			trailingNewlines++
			i--
		}
		val wanted = if (effectiveGap) 2 else 1
		repeat((wanted - trailingNewlines).coerceAtLeast(0)) { out.append('\n') }
	}

	private fun trimTrailingSpace() {
		if (preformatted) return
		while (out.isNotEmpty() && out.last() == ' ') {
			out.delete(out.length - 1, out.length)
		}
	}

	private fun trimTrailingBlankLines(from: Int): Int {
		var end = out.length
		while (end > from && (out[end - 1] == '\n' || out[end - 1] == ' ')) end--
		return end
	}

	private fun deleteTrailingWhitespace(from: Int) {
		while (out.length > from && (out.last() == '\n' || out.last() == ' ')) {
			out.delete(out.length - 1, out.length)
		}
	}

	private fun emitHorizontalRule() {
		ensureBlockBreak(paragraphGap = true)
		val start = out.length
		// Zero-width space is non-whitespace so PageAdapter never trims the rule off the top of a page.
		out.append('\u200B')
		out.setSpan(HorizontalRuleSpan(density), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
		ensureBlockBreak(paragraphGap = true)
	}

	private fun emitBlock(el: Element, tag: String, css: CssProps) {
		// Standalone scene-break paragraph (`***`, `---`, `===`, `━━━`, etc.)
		if (isSceneBreakBlock(el)) {
			ensureBlockBreak(paragraphGap = true)
			val start = out.length
			recordAnchor(el, start)
			out.append(el.text().trim())
			out.setSpan(InvisibleSpan(), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			out.setSpan(HorizontalRuleSpan(density), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			ensureBlockBreak(paragraphGap = true)
			return
		}

		// Styled CSS box (`<div>`/`<section>`/`<aside>` with border or shaded fill).
		val boxKind = css.boxStyle
		if (boxKind != null && boxKind != BoxStyle.NONE && shouldRenderAsBox(el, tag)) {
			emitBox(el, boxKind, css)
			return
		}

		// Does this container only wrap other block elements? Avoid double blank lines.
		val hasBlockChildren = el.children().any { it.normalName() in BLOCK_TAGS }
		val hasDirectInline = hasBlockChildren && el.childNodes().any { node ->
			(node is TextNode && !node.isBlank) ||
				(node is Element && node.normalName() !in BLOCK_TAGS)
		}
		if (!hasBlockChildren || hasDirectInline || tag == "p" || tag == "center" || tag == "figcaption") {
			ensureBlockBreak(paragraphGap = true)
		}

		val start = out.length
		recordAnchor(el, start)

		val onlyVisual = isSoleVisualElement(el)
		walkChildren(el)
		val contentEnd = trimTrailingBlankLines(start)
		if (contentEnd > start) {
			val effectiveAlign = if (tag == "center") "center" else css.textAlign
			applyBlockSpans(
				start = start,
				end = contentEnd,
				css = css,
				forcedAlign = when {
					tag == "figcaption" -> "center"
					onlyVisual -> "center"
					else -> effectiveAlign
				},
				semanticAlign = tag == "center" || tag == "figcaption" || onlyVisual ||
					effectiveAlign == "center" || effectiveAlign == "right" || effectiveAlign == "end",
			)
			if (tag == "figcaption") {
				out.setSpan(StyleSpan(Typeface.ITALIC), start, contentEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
				out.setSpan(RelativeSizeSpan(0.9f), start, contentEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
				out.setSpan(MutedTextSpan(), start, contentEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			}
		}
		if (!hasBlockChildren || hasDirectInline || tag == "p" || tag == "center" || tag == "figcaption") {
			ensureBlockBreak(paragraphGap = true)
		}
	}

	private fun emitHeading(el: Element, tag: String, css: CssProps) {
		ensureBlockBreak(paragraphGap = true)
		val start = out.length
		recordAnchor(el, start)
		walkChildren(el)
		val end = trimTrailingBlankLines(start)
		if (end > start) {
			val scale = when (tag) {
				"h1" -> 1.45f
				"h2" -> 1.3f
				"h3" -> 1.18f
				"h4" -> 1.08f
				"h5" -> 1.0f
				else -> 0.94f
			}
			out.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			out.setSpan(RelativeSizeSpan(scale), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			applyBlockSpans(
				start = start,
				end = end,
				css = css,
				forcedAlign = css.textAlign,
				semanticAlign = css.textAlign == "center" || css.textAlign == "right" || css.textAlign == "end",
			)
		}
		ensureBlockBreak(paragraphGap = true)
	}

	private fun emitFieldset(el: Element) {
		ensureBlockBreak(paragraphGap = true)
		val boxStart = out.length
		recordAnchor(el, boxStart)
		val isOuterBox = boxDepth == 0
		boxDepth++
		try {
			val legend = el.children().firstOrNull { it.normalName() == "legend" }
				?.takeUnless { stylesheet.resolve(it).displayNone == true }
			var legendStart = -1
			var legendEnd = -1
			if (legend != null && legend.text().isNotBlank()) {
				legendStart = out.length
				recordAnchor(legend, legendStart)
				walkChildren(legend)
				legendEnd = trimTrailingBlankLines(legendStart)
				if (legendEnd > legendStart) {
					out.setSpan(StyleSpan(Typeface.BOLD), legendStart, legendEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
				}
				ensureBlockBreak(paragraphGap = false)
				// Prevent the first <p> after <legend> from adding an extra empty line below the divider.
				suppressNextParagraphGap = true
			}
			val bodyStart = out.length
			for (child in el.childNodes()) {
				if (child === legend) continue
				walkNode(child)
			}
			suppressNextParagraphGap = false
			val bodyEnd = trimTrailingBlankLines(bodyStart)
			if (legendStart >= 0 && legendEnd > legendStart && bodyEnd > bodyStart) {
				out.setSpan(RowDividerSpan(isHeader = true), legendStart, legendEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
				out.setSpan(BoxBottomPadSpan((10f * density).roundToInt()), legendStart, legendEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			}
		} finally {
			boxDepth--
		}
		val boxEnd = trimTrailingBlankLines(boxStart)
		if (boxEnd > boxStart && isOuterBox) {
			applyBoxSpans(boxStart, boxEnd, BoxStyle.CARD)
		}
		ensureBlockBreak(paragraphGap = true)
	}

	private fun emitBox(el: Element, style: BoxStyle, css: CssProps) {
		ensureBlockBreak(paragraphGap = true)
		val boxStart = out.length
		recordAnchor(el, boxStart)
		val isOuterBox = boxDepth == 0 || style == BoxStyle.QUOTE || style == BoxStyle.CALLOUT
		boxDepth++
		try {
			walkChildren(el)
		} finally {
			boxDepth--
		}
		val boxEnd = trimTrailingBlankLines(boxStart)
		if (boxEnd > boxStart) {
			if (isOuterBox) {
				applyBoxSpans(boxStart, boxEnd, style)
			}
			if (css.textAlign == "center" || css.textAlign == "right" || css.textAlign == "end") {
				applyAlignmentSpan(boxStart, boxEnd, css.textAlign, semantic = true)
			}
			applyInlineCssSpans(boxStart, boxEnd, css)
		}
		ensureBlockBreak(paragraphGap = true)
	}

	private fun emitPreformatted(el: Element) {
		ensureBlockBreak(paragraphGap = true)
		val start = out.length
		recordAnchor(el, start)
		val isOuterBox = boxDepth == 0
		val wasPre = preformatted
		preformatted = true
		boxDepth++
		try {
			walkChildren(el)
		} finally {
			boxDepth--
			preformatted = wasPre
		}
		val end = trimTrailingBlankLines(start)
		if (end > start) {
			out.setSpan(TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			out.setSpan(RelativeSizeSpan(0.9f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			if (isOuterBox) {
				applyBoxSpans(start, end, BoxStyle.CODE)
			}
		}
		ensureBlockBreak(paragraphGap = true)
	}

	private fun emitFigure(el: Element) {
		ensureBlockBreak(paragraphGap = true)
		val start = out.length
		recordAnchor(el, start)
		walkChildren(el)
		val end = trimTrailingBlankLines(start)
		if (end > start) {
			applyAlignmentSpan(start, end, "center", semantic = true)
		}
		ensureBlockBreak(paragraphGap = true)
	}

	private fun emitTable(table: Element) {
		val caption = table.children().firstOrNull { it.normalName() == "caption" }
			?.takeUnless { stylesheet.resolve(it).displayNone == true }
		val rows = collectTableRows(table)
		if (rows.isEmpty()) return
		val maxCols = rows.maxOf { it.cells.size }
		val isOuterBox = boxDepth == 0
		val rowDividerPadPx = (10f * density).roundToInt()

		// 1-column tables are overwhelmingly used by web novels for status/system windows.
		if (maxCols == 1) {
			ensureBlockBreak(paragraphGap = true)
			val boxStart = out.length
			recordAnchor(table, boxStart)
			boxDepth++
			try {
				if (caption != null && caption.text().isNotBlank()) {
					val capStart = out.length
					recordAnchor(caption, capStart)
					walkChildren(caption)
					val capEnd = trimTrailingBlankLines(capStart)
					if (capEnd > capStart) {
						out.setSpan(StyleSpan(Typeface.BOLD), capStart, capEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
						applyAlignmentSpan(capStart, capEnd, "center", semantic = true)
						out.setSpan(RowDividerSpan(isHeader = true), capStart, capEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
						out.setSpan(BoxBottomPadSpan(rowDividerPadPx), capStart, capEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
					}
					ensureBlockBreak(paragraphGap = false)
					suppressNextParagraphGap = true
				}
				rows.forEachIndexed { idx, row ->
					val cell = row.cells.firstOrNull() ?: return@forEachIndexed
					val rowStart = out.length
					recordAnchor(row.tr, rowStart)
					recordAnchor(cell, rowStart)
					walkChildren(cell)
					suppressNextParagraphGap = false
					val rowEnd = trimTrailingBlankLines(rowStart)
					if (rowEnd > rowStart && row.isHeader) {
						out.setSpan(StyleSpan(Typeface.BOLD), rowStart, rowEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
					}
					if (idx < rows.lastIndex && rowEnd > rowStart) {
						out.setSpan(RowDividerSpan(isHeader = row.isHeader), rowStart, rowEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
						out.setSpan(BoxBottomPadSpan(rowDividerPadPx), rowStart, rowEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
						ensureBlockBreak(paragraphGap = false)
						suppressNextParagraphGap = true
					}
				}
				suppressNextParagraphGap = false
			} finally {
				boxDepth--
			}
			val boxEnd = trimTrailingBlankLines(boxStart)
			if (boxEnd > boxStart && isOuterBox) {
				applyBoxSpans(boxStart, boxEnd, BoxStyle.CARD)
			}
			ensureBlockBreak(paragraphGap = true)
			return
		}

		// Multi-column table: render inside a clean TABLE card with aligned tab columns and dividers.
		ensureBlockBreak(paragraphGap = true)
		val boxStart = out.length
		recordAnchor(table, boxStart)
		boxDepth++
		try {
			if (caption != null && caption.text().isNotBlank()) {
				val capStart = out.length
				recordAnchor(caption, capStart)
				walkChildren(caption)
				val capEnd = trimTrailingBlankLines(capStart)
				if (capEnd > capStart) {
					out.setSpan(StyleSpan(Typeface.BOLD), capStart, capEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
					applyAlignmentSpan(capStart, capEnd, "center", semantic = true)
					out.setSpan(RowDividerSpan(isHeader = true), capStart, capEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
					out.setSpan(BoxBottomPadSpan(rowDividerPadPx), capStart, capEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
				}
				ensureBlockBreak(paragraphGap = false)
			}

			val headerLabels = rows.firstOrNull { it.isHeader }?.cells?.map { it.text().trim() }.orEmpty()
			val hasHeader = headerLabels.isNotEmpty()
			val maxRowChars = rows.maxOf { row -> row.cells.sumOf { it.text().trim().length } }
			val stackedRecords = maxCols >= 3 && (maxCols > 4 || maxRowChars > 42) && headerLabels.size >= maxCols
			val maxCol2Chars = if (maxCols == 2) {
				rows.maxOf { row -> row.cells.getOrNull(1)?.text()?.trim()?.length ?: 0 }
			} else {
				0
			}
			val keyValuePairs = maxCols == 2 && !hasHeader && maxCol2Chars > 24

			// Compute proportional tab-stop fractions for compact multi-column grids.
			val columnFractions = if (!stackedRecords && !keyValuePairs && maxCols in 2..4) {
				val weights = IntArray(maxCols) { col ->
					val maxLen = rows.maxOf { row -> row.cells.getOrNull(col)?.text()?.trim()?.length ?: 0 }
					maxLen.coerceAtLeast(4) + 2
				}
				val total = weights.sum().toFloat()
				var running = 0
				FloatArray(maxCols - 1) { col ->
					running += weights[col]
					(running / total).coerceIn(0.15f, 0.88f)
				}
			} else {
				null
			}

			val dataRows = if (stackedRecords) rows.filterNot { it.isHeader } else rows
			dataRows.forEachIndexed { rowIdx, row ->
				val rowStart = out.length
				recordAnchor(row.tr, rowStart)
				if (stackedRecords) {
					row.cells.forEachIndexed { colIdx, cell ->
						val valueText = cell.text().trim()
						if (valueText.isEmpty() && cell.selectFirst("img,svg") == null) return@forEachIndexed
						if (out.length > rowStart) out.append('\n')
						recordAnchor(cell)
						val label = headerLabels.getOrNull(colIdx).orEmpty()
						if (label.isNotEmpty()) {
							val labelStart = out.length
							out.append(label).append(": ")
							out.setSpan(StyleSpan(Typeface.BOLD), labelStart, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
						}
						emitCellInline(cell)
					}
				} else if (keyValuePairs && row.cells.size == 2) {
					val leftCell = row.cells[0]
					val rightCell = row.cells[1]
					val leftText = leftCell.text().trim()
					val rightText = rightCell.text().trim()
					val rightHasMedia = rightCell.selectFirst("img,svg") != null
					val leftStart = out.length
					recordAnchor(leftCell, leftStart)
					emitCellInline(leftCell)
					deleteTrailingWhitespace(leftStart)
					val leftEnd = out.length
					if (leftEnd > leftStart && (leftCell.normalName() == "th" || leftText.length <= 24)) {
						out.setSpan(StyleSpan(Typeface.BOLD), leftStart, leftEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
					}
					if (rightText.isNotEmpty() || rightHasMedia) {
						if (leftEnd > leftStart) {
							val sepStart = out.length
							out.append(if (leftText.endsWith(":")) " " else ": ")
							out.setSpan(MutedTextSpan(), sepStart, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
						}
						val valStart = out.length
						recordAnchor(rightCell, valStart)
						emitCellInline(rightCell)
						deleteTrailingWhitespace(valStart)
						val valEnd = out.length
						if (valEnd > valStart && NUMERIC_CELL.matches(rightText)) {
							out.setSpan(TabularNumbersSpan(), valStart, valEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
						}
					}
				} else {
					row.cells.forEachIndexed { colIdx, cell ->
						if (colIdx > 0) {
							if (columnFractions != null) {
								out.append('\t')
							} else {
								val sepStart = out.length
								out.append("  ·  ")
								out.setSpan(MutedTextSpan(), sepStart, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
							}
						}
						val cellStart = out.length
						recordAnchor(cell, cellStart)
						emitCellInline(cell)
						deleteTrailingWhitespace(cellStart)
						val cellEnd = out.length
						if (cellEnd > cellStart) {
							if (row.isHeader || cell.normalName() == "th") {
								out.setSpan(StyleSpan(Typeface.BOLD), cellStart, cellEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
							}
							if (NUMERIC_CELL.matches(cell.text().trim())) {
								out.setSpan(TabularNumbersSpan(), cellStart, cellEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
							}
						}
					}
				}
				val rowEnd = trimTrailingBlankLines(rowStart)
				if (rowEnd > rowStart) {
					out.setSpan(RelativeSizeSpan(0.94f), rowStart, rowEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
					if (columnFractions != null) {
						out.setSpan(TableTabStopsSpan(columnFractions), rowStart, rowEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
					}
					if (rowIdx < dataRows.lastIndex) {
						out.setSpan(RowDividerSpan(isHeader = row.isHeader), rowStart, rowEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
						out.setSpan(BoxBottomPadSpan(rowDividerPadPx), rowStart, rowEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
					}
				}
				if (rowIdx < dataRows.lastIndex) {
					ensureBlockBreak(paragraphGap = false)
				}
			}
		} finally {
			boxDepth--
		}
		val boxEnd = trimTrailingBlankLines(boxStart)
		if (boxEnd > boxStart && isOuterBox) {
			applyBoxSpans(boxStart, boxEnd, BoxStyle.TABLE)
		}
		ensureBlockBreak(paragraphGap = true)
	}

	private fun emitCellInline(cell: Element) {
		val before = out.length
		for (child in cell.childNodes()) {
			when {
				child is Element && child.normalName() == "p" -> {
					if (stylesheet.resolve(child).displayNone == true) continue
					if (out.length > before) {
						trimTrailingSpace()
						out.append('\n')
					}
					recordAnchor(child)
					walkChildren(child)
				}
				else -> walkNode(child)
			}
		}
		deleteTrailingWhitespace(before)
	}

	private data class TableRow(val tr: Element, val cells: List<Element>, val isHeader: Boolean)

	private fun collectTableRows(table: Element): List<TableRow> {
		val rows = ArrayList<TableRow>()
		fun visit(container: Element, inThead: Boolean) {
			for (child in container.children()) {
				if (stylesheet.resolve(child).displayNone == true) continue
				when (child.normalName()) {
					"thead" -> visit(child, inThead = true)
					"tbody", "tfoot" -> visit(child, inThead = false)
					"tr" -> {
						val cells = child.children().filter {
							(it.normalName() == "td" || it.normalName() == "th") &&
								stylesheet.resolve(it).displayNone != true
						}
						if (cells.isNotEmpty() && cells.any { it.text().isNotBlank() || it.selectFirst("img,svg") != null }) {
							val header = inThead || cells.all { it.normalName() == "th" }
							rows.add(TableRow(child, cells, header))
						}
					}
				}
			}
		}
		visit(table, inThead = false)
		return rows
	}

	private fun emitList(list: Element, ordered: Boolean) {
		val outerList = listDepth == 0
		ensureBlockBreak(paragraphGap = outerList)
		recordAnchor(list)
		listDepth++
		try {
			var counter = if (ordered) list.attr("start").toIntOrNull() ?: 1 else 1
			// LeadingMarginSpans stack additively in StaticLayout, so indent incrementally per level.
			val indentPx = (20f * density).roundToInt()
			val firstPx = if (listDepth == 1) (4f * density).roundToInt() else (16f * density).roundToInt()
			for (item in list.children()) {
				if (item.normalName() != "li") continue
				if (stylesheet.resolve(item).displayNone == true) continue
				ensureBlockBreak(paragraphGap = false)
				val itemStart = out.length
				recordAnchor(item, itemStart)
				val marker = if (ordered) "${counter++}. " else if (listDepth == 1) "• " else "◦ "
				out.append(marker)
				walkChildren(item)
				val itemEnd = trimTrailingBlankLines(itemStart)
				if (itemEnd > itemStart) {
					out.setSpan(
						LeadingMarginSpan.Standard(firstPx, indentPx),
						itemStart,
						itemEnd,
						Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
					)
				}
			}
		} finally {
			listDepth--
		}
		if (outerList) ensureBlockBreak(paragraphGap = true)
	}

	private fun emitDefinitionList(dl: Element) {
		ensureBlockBreak(paragraphGap = true)
		recordAnchor(dl)
		val ddIndent = (18f * density).roundToInt()
		for (child in dl.children()) {
			if (stylesheet.resolve(child).displayNone == true) continue
			when (child.normalName()) {
				"dt" -> {
					ensureBlockBreak(paragraphGap = false)
					val start = out.length
					recordAnchor(child, start)
					walkChildren(child)
					val end = trimTrailingBlankLines(start)
					if (end > start) {
						out.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
					}
				}
				"dd" -> {
					ensureBlockBreak(paragraphGap = false)
					val start = out.length
					recordAnchor(child, start)
					walkChildren(child)
					val end = trimTrailingBlankLines(start)
					if (end > start) {
						out.setSpan(LeadingMarginSpan.Standard(ddIndent), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
					}
				}
			}
		}
		ensureBlockBreak(paragraphGap = true)
	}

	private fun emitRuby(ruby: Element) {
		for (child in ruby.childNodes()) {
			if (child is Element) {
				if (stylesheet.resolve(child).displayNone == true) continue
				when (child.normalName()) {
					"rp" -> continue
					"rt" -> {
						val rtText = child.text().trim()
						if (rtText.isNotEmpty()) {
							val start = out.length
							out.append('(').append(rtText).append(')')
							out.setSpan(RelativeSizeSpan(0.68f), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
							out.setSpan(MutedTextSpan(), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
						}
					}
					else -> walkNode(child)
				}
			} else {
				walkNode(child)
			}
		}
	}

	private fun emitInline(el: Element, tag: String, css: CssProps) {
		if (tag == "q") out.append('\u201C')
		val start = out.length
		val wasInLink = insideLink
		if (tag == "a" && el.hasAttr("href")) insideLink = true
		walkChildren(el)
		insideLink = wasInLink
		val end = out.length
		if (tag == "q") out.append('\u201D')
		if (end <= start) return

		when (tag) {
			"b", "strong" -> out.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			"i", "em", "cite", "var", "dfn" -> out.setSpan(StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			"u", "ins" -> out.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			"s", "del", "strike" -> out.setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			"sup" -> {
				out.setSpan(SuperscriptSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
				out.setSpan(RelativeSizeSpan(0.75f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			}
			"sub" -> {
				out.setSpan(SubscriptSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
				out.setSpan(RelativeSizeSpan(0.75f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			}
			"small" -> out.setSpan(RelativeSizeSpan(0.85f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			"big" -> out.setSpan(RelativeSizeSpan(1.2f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			"code", "kbd", "samp", "tt" -> {
				out.setSpan(TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
				out.setSpan(RelativeSizeSpan(0.92f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			}
			"a" -> {
				val href = el.attr("href").trim()
				if (href.isNotEmpty()) {
					out.setSpan(URLSpan(href), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
					if (isNoteRefLink(el) && el.parents().none { it.normalName() == "sup" } &&
						!el.hasAttr("data-dropsauce-inline-note")
					) {
						out.setSpan(SuperscriptSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
						out.setSpan(RelativeSizeSpan(0.75f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
					}
				}
			}
		}
		applyInlineCssSpans(start, end, css)
	}

	private fun emitImage(source: String, inlineSvgXml: String?, el: Element) {
		val widthHint = parseImageWidthHintPx(el)
		val loaded = loadImage(source.ifEmpty { null }, inlineSvgXml, widthHint) ?: return
		val standalone = isStandaloneImage(el, loaded.drawable)
		if (standalone) {
			ensureBlockBreak(paragraphGap = false)
		}
		val start = out.length
		out.append('\uFFFC')
		out.setSpan(
			ThemedImageSpan(loaded.drawable, loaded.tintWithTextColor, standalone),
			start,
			out.length,
			Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
		)
		if (standalone) {
			out.setSpan(
				AlignmentSpan.Standard(Layout.Alignment.ALIGN_CENTER),
				start,
				out.length,
				Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
			)
			ensureBlockBreak(paragraphGap = false)
		}
	}

	private fun isStandaloneImage(el: Element, drawable: Drawable): Boolean {
		val parent = el.parent() ?: return true
		val container = if (parent.normalName() == "a" || parent.normalName() == "span") {
			parent.parent() ?: parent
		} else {
			parent
		}
		val hasInlineTextSibling = container.childNodes().any { node ->
			when (node) {
				is TextNode -> !node.isBlank
				is Element -> node !== el && node !== parent &&
					node.normalName() !in BLOCK_TAGS && node.normalName() != "br" &&
					node.text().isNotBlank()
				else -> false
			}
		}
		if (!hasInlineTextSibling) return true
		val bounds = drawable.bounds
		return bounds.width() >= (96f * density).roundToInt() && bounds.height() >= (48f * density).roundToInt()
	}

	private fun emitSvg(svg: Element) {
		// Calibre/InDesign full-page cover wrappers: `<svg><rect .../><image xlink:href="cover.jpg"/></svg>`.
		// AndroidSVG cannot resolve relative zip image hrefs, so extract `<image>` unless real vector art exists.
		val embeddedImage = svg.selectFirst("image")
		val hasComplexVectors = svg.selectFirst("path,circle,polygon,polyline,line,ellipse,text") != null
		if (embeddedImage != null && !hasComplexVectors) {
			val source = embeddedImage.attr("href").ifBlank { embeddedImage.attr("xlink:href") }.trim()
			if (source.isNotEmpty()) {
				emitImage(source, null, svg)
				return
			}
		}
		val hasAnyVector = hasComplexVectors || svg.selectFirst("rect") != null
		if (!hasAnyVector) return
		val xml = serializeSvgAsXml(svg)
		emitImage("", xml, svg)
	}

	private fun serializeSvgAsXml(svg: Element): String {
		val doc = Document.createShell("")
		doc.outputSettings().syntax(Document.OutputSettings.Syntax.xml).prettyPrint(false)
		val clone = svg.clone()
		if (!clone.hasAttr("xmlns")) {
			clone.attr("xmlns", "http://www.w3.org/2000/svg")
		}
		if (clone.outerHtml().contains("xlink:") && !clone.hasAttr("xmlns:xlink")) {
			clone.attr("xmlns:xlink", "http://www.w3.org/1999/xlink")
		}
		doc.body().appendChild(clone)
		return doc.body().html()
	}

	private fun parseImageWidthHintPx(el: Element): Int? {
		val raw = el.attr("width").trim().lowercase()
		if (raw.isNotEmpty() && !raw.endsWith("%")) {
			val px = when {
				raw.endsWith("px") -> raw.dropLast(2).trim().toFloatOrNull()?.times(density)
				raw.endsWith("em") -> raw.dropLast(2).trim().toFloatOrNull()?.times(baseTextPx)
				else -> raw.toFloatOrNull()?.times(density)
			}
			px?.roundToInt()?.takeIf { it > 0 }?.let { return it }
		}
		if (el.normalName() == "svg") {
			val viewBox = el.attr("viewBox").ifBlank { el.attr("viewbox") }.trim()
			val parts = viewBox.split(VIEWBOX_SEP).filter { it.isNotEmpty() }
			val vbWidth = parts.getOrNull(2)?.toFloatOrNull()
			if (vbWidth != null && vbWidth > 0f) {
				return (vbWidth * density).roundToInt().takeIf { it > 0 }
			}
		}
		return null
	}

	private fun applyBoxSpans(start: Int, end: Int, style: BoxStyle) {
		out.setSpan(BoxSpan(style), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
		if (style == BoxStyle.QUOTE || style == BoxStyle.CALLOUT) {
			val indent = (16f * density).roundToInt()
			out.setSpan(LeadingMarginSpan.Standard(indent), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
		} else if (style != BoxStyle.NONE) {
			out.setSpan(BoxTopPadSpan((14f * density).roundToInt()), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			out.setSpan(BoxBottomPadSpan((12f * density).roundToInt()), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
		}
	}

	private fun applyBlockSpans(
		start: Int,
		end: Int,
		css: CssProps,
		forcedAlign: String?,
		semanticAlign: Boolean,
	) {
		if (forcedAlign != null) {
			applyAlignmentSpan(start, end, forcedAlign, semantic = semanticAlign)
		}
		val indentEm = css.textIndentEm
		if (indentEm != null && indentEm > 0.2f && forcedAlign != "center" && forcedAlign != "right" && forcedAlign != "end") {
			val clampedPx = (indentEm.coerceIn(0.8f, 2.5f) * baseTextPx).roundToInt()
			out.setSpan(PublisherIndentSpan(clampedPx), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
		}
		applyInlineCssSpans(start, end, css)
	}

	/**
	 * Applies alignment only to sub-ranges within `[start, end)` that do not already carry an
	 * inner [AlignmentSpan], since Android's `Layout` lets the last-attached `AlignmentSpan` win
	 * and an outer `text-align: left` container must never un-center inner images, headings, or figures.
	 */
	private fun applyAlignmentSpan(start: Int, end: Int, align: String, semantic: Boolean) {
		val layoutAlign = when (align) {
			"center" -> Layout.Alignment.ALIGN_CENTER
			"right", "end" -> Layout.Alignment.ALIGN_OPPOSITE
			"left", "start" -> Layout.Alignment.ALIGN_NORMAL
			else -> return
		}
		val existing = out.getSpans(start, end, AlignmentSpan::class.java)
		if (existing.isEmpty()) {
			out.setSpan(newAlignmentSpan(layoutAlign, semantic), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			return
		}
		val covered = existing.map {
			out.getSpanStart(it).coerceIn(start, end) to out.getSpanEnd(it).coerceIn(start, end)
		}.filter { it.first < it.second }.sortedBy { it.first }
		var cursor = start
		for ((cs, ce) in covered) {
			if (cs > cursor) {
				out.setSpan(newAlignmentSpan(layoutAlign, semantic), cursor, cs, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			}
			if (ce > cursor) cursor = ce
		}
		if (cursor < end) {
			out.setSpan(newAlignmentSpan(layoutAlign, semantic), cursor, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
		}
	}

	private fun newAlignmentSpan(layoutAlign: Layout.Alignment, semantic: Boolean): AlignmentSpan =
		if (semantic) AlignmentSpan.Standard(layoutAlign) else PublisherAlignmentSpan(layoutAlign)

	private fun applyInlineCssSpans(start: Int, end: Int, css: CssProps) {
		if (css.fontWeightBold == true) {
			out.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
		}
		if (css.fontStyleItalic == true) {
			out.setSpan(StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
		}
		if (css.underline == true) {
			out.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
		}
		if (css.strikeThrough == true) {
			out.setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
		}
		if (css.monospace == true) {
			out.setSpan(TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
		}
		css.fontSizeScale?.let { scale ->
			if (scale != 1.0f) {
				out.setSpan(PublisherSizeSpan(scale), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			}
		}
	}

	private fun shouldRenderAsBox(el: Element, tag: String): Boolean {
		if (tag == "body" || tag == "main" || tag == "article") return false
		if (boxDepth > 0) return false // Avoid double-boxing nested styled divs inside a card.
		val textLen = el.text().trim().length
		if (textLen == 0) return false
		// Never turn a full-chapter wrapper div into a card.
		if (totalChapterChars > 200 && textLen > totalChapterChars * 0.65) return false
		return true
	}

	private fun isSoleVisualElement(el: Element): Boolean {
		if (el.text().isNotBlank()) return false
		return el.selectFirst("img,svg") != null
	}

	private fun isSceneBreakBlock(el: Element): Boolean {
		if (preformatted || insideLink) return false
		val tag = el.normalName()
		if (tag != "p" && tag != "div" && tag != "center") return false
		if (hasForbiddenSceneBreakDescendant(el)) return false
		return isSceneBreakText(el.text())
	}

	private fun hasForbiddenSceneBreakDescendant(el: Element): Boolean {
		for (child in el.children()) {
			if (child.normalName() in SCENE_BREAK_FORBIDDEN_TAGS || hasForbiddenSceneBreakDescendant(child)) {
				return true
			}
		}
		return false
	}

	/**
	 * Some EPUBs emit `<a epub:type="noteref" href="#note3">[NOTE 3]</a>` immediately after a
	 * paragraph whose text already contains a printed superscript marker (`term²`). Attach the
	 * clickable link straight onto `term²` so it reads naturally inline.
	 */
	private fun attachDetachedNoteRefs(body: Element) {
		for (link in body.select("a[href^=#]")) {
			if (!isNoteRefLink(link)) continue
			if (!DETACHED_NOTE_LABEL.matches(link.text().trim())) continue
			val prev = link.previousElementSibling() ?: continue
			if (prev.normalName() != "p") continue
			val targetId = decodeUriPart(link.attr("href").removePrefix("#"))
			if (targetId.isEmpty() || body.getElementById(targetId) == null) continue

			val textNodes = prev.textNodes().filter { it.parent() !is Element || (it.parent() as Element).normalName() != "a" }
			var matchNode: TextNode? = null
			var matchResult: MatchResult? = null
			var totalMatches = 0
			for (tn in textNodes) {
				for (m in SUPERSCRIPT_WORD.findAll(tn.wholeText)) {
					totalMatches++
					matchNode = tn
					matchResult = m
				}
			}
			if (totalMatches != 1 || matchNode == null || matchResult == null) continue
			val raw = matchNode.wholeText
			val before = raw.substring(0, matchResult.range.first)
			val word = matchResult.value
			val after = raw.substring(matchResult.range.last + 1)
			val inlineLink = link.clone().attr("data-dropsauce-inline-note", "true").text(word)
			if (before.isNotEmpty()) matchNode.before(TextNode(before))
			matchNode.before(inlineLink)
			if (after.isNotEmpty()) matchNode.after(TextNode(after))
			matchNode.remove()
			link.remove()
		}
	}

	private fun stripChapterCommentFooters(body: Element) {
		for (link in body.select("a[href]")) {
			val label = link.text().trim().removePrefix("[").removeSuffix("]").trim().lowercase()
			if (label != "click to read chapter comments") continue
			if (!link.attr("href").trim().endsWith("#comments", ignoreCase = true)) continue
			val parent = link.parent()
			if (parent != null && parent.normalName() == "p" &&
				parent.childrenSize() == 1 && parent.text().trim() == link.text().trim()
			) {
				val before = parent.previousElementSibling()
				val after = parent.nextElementSibling()
				if (before?.normalName() == "hr" && after?.normalName() == "hr") {
					before.remove()
					after.remove()
				}
				parent.remove()
			} else {
				link.remove()
			}
		}
	}

	private fun extractFootnotes(body: Element) {
		// Collect IDs referenced by footnote-like links in this chapter.
		val noteLinkTargets = HashSet<String>()
		for (a in body.select("a[href]")) {
			val href = a.attr("href").trim()
			val rawFragment = href.substringAfter('#', "")
			if (rawFragment.isEmpty()) continue
			val role = (a.attr("epub:type") + " " + a.attr("role")).lowercase()
			if ("backlink" in role || isBacklinkText(a.text())) continue
			if (isNoteRefLink(a) || isLikelyFootnoteLinkText(a)) {
				noteLinkTargets.add(decodeUriPart(rawFragment))
			}
		}

		for (el in body.select("[id], a[name]")) {
			val id = el.id().trim().ifEmpty { if (el.normalName() == "a") el.attr("name").trim() else "" }
			if (id.isEmpty() || id in footnotes) continue
			if (BACKLINK_ID_PATTERN.containsMatchIn(id)) continue
			val epubType = (el.attr("epub:type") + " " + el.attr("role")).lowercase()
			if ("noteref" in epubType || "doc-noteref" in epubType) continue
			val explicitFootnote = el.normalName() == "aside" ||
				"footnote" in epubType || "endnote" in epubType || "rearnote" in epubType ||
				"doc-footnote" in epubType || "doc-endnote" in epubType ||
				FOOTNOTE_ID_PATTERN.matches(id) ||
				hasFootnoteBacklink(el)
			if (!explicitFootnote && id !in noteLinkTargets) continue
			if (el.normalName() in HEADING_TAGS) continue
			val sourceEl = resolveFootnoteContainer(el)
			val cleaned = extractCleanFootnoteText(sourceEl)
			if (cleaned.isNotEmpty() && cleaned.length <= MAX_FOOTNOTE_CHARS) {
				footnotes[id] = EpubFootnote(id = id, text = cleaned)
			}
		}
	}

	/**
	 * Many EPUB 2 files place the footnote `id`/`name` on an empty or label-only inline anchor
	 * inside the note paragraph (`<p><a id="fn1">1.</a> Actual explanation…</p>`). Climb to the
	 * enclosing block element so the popup shows the full note text rather than `"1."` or `""`.
	 */
	private fun resolveFootnoteContainer(el: Element): Element {
		val tag = el.normalName()
		if (tag !in INLINE_ANCHOR_TAGS) return el
		val ownText = el.text().trim()
		val isLabelOnly = ownText.isEmpty() || FOOTNOTE_LABEL.matches(ownText) ||
			FOOTNOTE_LABEL.matches(ownText.removeSuffix("."))
		if (!isLabelOnly) return el
		val parent = el.parent() ?: return el
		return if (parent.normalName() in FOOTNOTE_CONTAINER_TAGS) parent else el
	}

	private fun hasFootnoteBacklink(el: Element): Boolean {
		if (el.normalName() !in FOOTNOTE_CONTAINER_TAGS) return false
		if (el.text().length > MAX_FOOTNOTE_CHARS) return false
		return el.select("a[href]").any { a ->
			val role = (a.attr("epub:type") + " " + a.attr("role")).lowercase()
			"backlink" in role || isBacklinkText(a.text())
		}
	}

	private fun extractCleanFootnoteText(el: Element): String {
		val clone = el.clone()
		// Strip footnote back-links (`↩`, `↑`, `[back]`) so popup text reads cleanly.
		for (a in clone.select("a[href]")) {
			val role = (a.attr("epub:type") + " " + a.attr("role")).lowercase()
			val t = a.text().trim()
			if (t.isEmpty() || "backlink" in role || isBacklinkText(t)) {
				a.remove()
			}
		}
		return clone.text().replace('\u00A0', ' ').replace(WHITESPACE, " ").trim()
	}

	private fun isNoteRefLink(el: Element): Boolean {
		val type = (el.attr("epub:type") + " " + el.attr("role")).lowercase()
		return "noteref" in type || "doc-noteref" in type
	}

	private fun isLikelyFootnoteLinkText(a: Element): Boolean {
		val label = a.text().trim()
		if (label.isEmpty() || label.length > 14) return false
		if (a.parents().any { it.normalName() == "sup" }) return true
		return FOOTNOTE_LABEL.matches(label)
	}

	private fun trimBuilder(): Pair<SpannedString, Int> {
		var start = 0
		var end = out.length
		while (start < end && out[start].isWhitespace()) start++
		while (end > start && out[end - 1].isWhitespace()) end--
		val result = if (start == 0 && end == out.length) {
			SpannedString(out)
		} else {
			SpannedString(out.subSequence(start, end))
		}
		return result to start
	}

	companion object {
		private const val MAX_FOOTNOTE_CHARS = 1200

		internal fun isSceneBreakText(raw: String): Boolean {
			val text = raw.trim()
			if (text.length !in 3..40) return false
			return SCENE_BREAK_REPEATED.matches(text) || SCENE_BREAK_MIXED.matches(text)
		}

		internal fun isBacklinkText(raw: String): Boolean =
			BACKLINK_TEXT.matches(raw.trim().lowercase())

		internal fun decodeUriPart(raw: String): String =
			runCatching { URLDecoder.decode(raw.replace("+", "%2B"), Charsets.UTF_8.name()) }.getOrDefault(raw)

		private val WHITESPACE = Regex("\\s+")
		private val VIEWBOX_SEP = Regex("""[\s,]+""")
		private val BLOCK_TAGS = setOf(
			"p", "div", "section", "article", "aside", "header", "footer", "main", "center",
			"blockquote", "fieldset", "table", "ul", "ol", "dl", "pre", "figure", "figcaption",
			"hr", "h1", "h2", "h3", "h4", "h5", "h6",
		)
		private val HEADING_TAGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
		private val SCENE_BREAK_FORBIDDEN_TAGS = setOf("p", "div", "center", "img", "svg", "table", "a", "hr", "br")
		private val INLINE_ANCHOR_TAGS = setOf("a", "span", "sup")
		private val FOOTNOTE_CONTAINER_TAGS = setOf("p", "li", "div", "dd")
		private val NUMERIC_CELL = Regex("""^[+\-]?\d[\d,.\s/%]*$""")
		// Matches 3+ decorative break symbols (`***`, `* * *`, `---`, `———`, `===`, `___`, `━━━`, `~~~`, `•••`, `◆ ◆ ◆`).
		// Never matches 2-char dialogue dashes (`——`, `--`) or ellipses (`...`).
		private val SCENE_BREAK_REPEATED = Regex("""^([*\-—–=_~━─•·◆◇✦✧❖♦★☆])(?:\s*\1){2,}$""")
		private val SCENE_BREAK_MIXED = Regex("""^[*\-—–=_~━─•·◆◇✦✧❖♦★☆\s]{3,}$""")
		private val DETACHED_NOTE_LABEL = Regex("""^\[note\s+\d+]$""", RegexOption.IGNORE_CASE)
		private val SUPERSCRIPT_WORD = Regex("""([\p{L}\p{M}\p{N}-]+?)([⁰¹²³⁴⁵⁶⁷⁸⁹]+)(?![⁰¹²³⁴⁵⁶⁷⁸⁹])""")
		private val FOOTNOTE_LABEL = Regex("""^(\[?\d+]?|\(\d+\)|[*†‡§]+|\[?note\s*\d+]?|\[?tln\s*\d*]?)$""", RegexOption.IGNORE_CASE)
		private val FOOTNOTE_ID_PATTERN = Regex("""^(?:fn|footnote|note|endnote|en|tln|tn|ftn|rearnote)[-_:]?\d+[a-z0-9_-]*$""", RegexOption.IGNORE_CASE)
		private val BACKLINK_ID_PATTERN = Regex("""(?:^|[-_:])(?:ref|back|src|anchor|link)(?:$|[-_:\d])""", RegexOption.IGNORE_CASE)
		private val BACKLINK_TEXT = Regex("""^([↩↵↑▲^←]|\[?back]?|return)$""")
	}
}
