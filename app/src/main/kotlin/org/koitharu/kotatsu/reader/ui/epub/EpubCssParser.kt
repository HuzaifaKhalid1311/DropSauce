package org.koitharu.kotatsu.reader.ui.epub

import org.jsoup.nodes.Element

internal enum class BoxStyle {
	NONE,
	CARD,
	QUOTE,
	CALLOUT,
	TABLE,
	CODE,
}

internal data class CssProps(
	val displayNone: Boolean? = null,
	val fontWeightBold: Boolean? = null,
	val fontStyleItalic: Boolean? = null,
	val underline: Boolean? = null,
	val strikeThrough: Boolean? = null,
	val monospace: Boolean? = null,
	val textAlign: String? = null,
	val textIndentEm: Float? = null,
	val fontSizeScale: Float? = null,
	val boxStyle: BoxStyle? = null,
) {
	fun merge(other: CssProps): CssProps = CssProps(
		displayNone = other.displayNone ?: displayNone,
		fontWeightBold = other.fontWeightBold ?: fontWeightBold,
		fontStyleItalic = other.fontStyleItalic ?: fontStyleItalic,
		underline = other.underline ?: underline,
		strikeThrough = other.strikeThrough ?: strikeThrough,
		monospace = other.monospace ?: monospace,
		textAlign = other.textAlign ?: textAlign,
		textIndentEm = other.textIndentEm ?: textIndentEm,
		fontSizeScale = other.fontSizeScale ?: fontSizeScale,
		boxStyle = other.boxStyle ?: boxStyle,
	)

	val isEmpty: Boolean
		get() = displayNone == null && fontWeightBold == null && fontStyleItalic == null &&
			underline == null && strikeThrough == null && monospace == null &&
			textAlign == null && textIndentEm == null && fontSizeScale == null && boxStyle == null
}

/**
 * Lightweight CSS subset parser for EPUB stylesheets, embedded `<style>` blocks, and inline
 * `style="..."` attributes. Extracts only safe presentation properties (alignment, emphasis,
 * monospace, indentation, relative size, box borders/fills, and `display: none`) while ignoring
 * raw colours so DropSauce's Light/Dark/Black/Custom themes always stay legible.
 */
internal class EpubCssStylesheet private constructor(
	private val byId: Map<String, List<Rule>>,
	private val byClass: Map<String, List<Rule>>,
	private val byTag: Map<String, List<Rule>>,
) {
	private data class SimpleSelector(
		val tag: String?,
		val id: String?,
		val classes: List<String>,
	) {
		val specificity: Int
			get() = (if (id != null) 100 else 0) + classes.size * 10 + (if (tag != null) 1 else 0)

		fun matches(element: Element, tagName: String, elementId: String, elementClasses: Set<String>): Boolean {
			if (tag != null && !tagName.equals(tag, ignoreCase = true)) return false
			if (id != null && elementId != id) return false
			for (cls in classes) {
				if (cls !in elementClasses) return false
			}
			return true
		}

		fun matches(element: Element): Boolean {
			if (tag != null && !element.normalName().equals(tag, ignoreCase = true)) return false
			if (id != null && element.id() != id) return false
			if (classes.isNotEmpty()) {
				val elementClasses = element.classNames()
				for (cls in classes) {
					if (cls !in elementClasses) return false
				}
			}
			return true
		}
	}

	private data class Rule(
		val parent: SimpleSelector?,
		val directChild: Boolean,
		val target: SimpleSelector,
		val props: CssProps,
		val order: Int,
	) {
		val specificity: Int get() = (parent?.specificity ?: 0) + target.specificity

		fun matches(element: Element, tagName: String, elementId: String, elementClasses: Set<String>): Boolean {
			if (!target.matches(element, tagName, elementId, elementClasses)) return false
			val p = parent ?: return true
			return if (directChild) {
				val parentEl = element.parent() ?: return false
				p.matches(parentEl)
			} else {
				var cur = element.parent()
				while (cur != null) {
					if (p.matches(cur)) return true
					cur = cur.parent()
				}
				false
			}
		}
	}

	fun resolve(element: Element): CssProps {
		var matched: MutableList<Rule>? = null
		if (byId.isNotEmpty() || byClass.isNotEmpty() || byTag.isNotEmpty()) {
			val tagName = element.normalName()
			val elementId = element.id()
			val elementClasses = if (byClass.isNotEmpty() && element.hasAttr("class")) element.classNames() else emptySet()
			fun checkList(list: List<Rule>?) {
				if (list == null) return
				for (rule in list) {
					if (rule.matches(element, tagName, elementId, elementClasses)) {
						val target = matched ?: ArrayList<Rule>(4).also { matched = it }
						target.add(rule)
					}
				}
			}
			if (elementId.isNotEmpty()) checkList(byId[elementId])
			for (cls in elementClasses) checkList(byClass[cls])
			checkList(byTag[tagName])
		}
		var result = CssProps()
		val hits = matched
		if (hits != null) {
			if (hits.size > 1) {
				hits.sortWith(compareBy<Rule> { it.specificity }.thenBy { it.order })
			}
			for (rule in hits) {
				result = result.merge(rule.props)
			}
		}
		val inline = element.attr("style")
		if (inline.isNotBlank()) {
			val inlineProps = parseDeclarations(inline)
			if (!inlineProps.isEmpty) result = result.merge(inlineProps)
		}
		return result
	}

	companion object {
		val EMPTY = EpubCssStylesheet(emptyMap(), emptyMap(), emptyMap())

		fun parse(cssBlocks: Iterable<String>): EpubCssStylesheet {
			val rules = ArrayList<Rule>()
			var order = 0
			for (raw in cssBlocks) {
				if (raw.isBlank()) continue
				parseBlock(stripComments(raw), rules) { order++ }
			}
			if (rules.isEmpty()) return EMPTY
			val byId = HashMap<String, MutableList<Rule>>()
			val byClass = HashMap<String, MutableList<Rule>>()
			val byTag = HashMap<String, MutableList<Rule>>()
			for (rule in rules) {
				val t = rule.target
				when {
					t.id != null -> byId.getOrPut(t.id) { ArrayList() }.add(rule)
					t.classes.isNotEmpty() -> byClass.getOrPut(t.classes[0]) { ArrayList() }.add(rule)
					t.tag != null -> byTag.getOrPut(t.tag) { ArrayList() }.add(rule)
				}
			}
			return EpubCssStylesheet(byId, byClass, byTag)
		}

		private fun stripComments(css: String): String {
			if (!css.contains("/*")) return css
			val out = StringBuilder(css.length)
			var inQuote = '\u0000'
			var i = 0
			while (i < css.length) {
				val c = css[i]
				if (inQuote != '\u0000') {
					out.append(c)
					if (c == '\\' && i + 1 < css.length) {
						out.append(css[++i])
					} else if (c == inQuote) {
						inQuote = '\u0000'
					}
					i++
				} else if (c == '"' || c == '\'') {
					inQuote = c
					out.append(c)
					i++
				} else if (c == '/' && i + 1 < css.length && css[i + 1] == '*') {
					val end = css.indexOf("*/", i + 2)
					if (end < 0) break
					i = end + 2
				} else {
					out.append(c)
					i++
				}
			}
			return out.toString()
		}

		private fun parseBlock(css: String, out: MutableList<Rule>, nextOrder: () -> Int) {
			var i = 0
			val n = css.length
			while (i < n) {
				while (i < n && css[i].isWhitespace()) i++
				if (i >= n) break
				if (css[i] == '@') {
					i = skipAtRule(css, i)
					continue
				}
				val braceOpen = css.indexOf('{', i)
				if (braceOpen < 0) break
				val selectorText = css.substring(i, braceOpen).trim()
				val braceClose = findMatchingBrace(css, braceOpen)
				if (braceClose < 0) break
				val body = css.substring(braceOpen + 1, braceClose)
				i = braceClose + 1
				if (selectorText.isEmpty() || body.isBlank()) continue
				val props = parseDeclarations(body)
				if (props.isEmpty) continue
				for (part in selectorText.split(',')) {
					val parsed = parseRuleSelector(part.trim()) ?: continue
					out.add(Rule(parsed.first, parsed.second, parsed.third, props, nextOrder()))
				}
			}
		}

		private fun skipAtRule(css: String, start: Int): Int {
			var i = start
			val n = css.length
			while (i < n) {
				when (css[i]) {
					';' -> return i + 1
					'{' -> {
						val close = findMatchingBrace(css, i)
						return if (close < 0) n else close + 1
					}
					else -> i++
				}
			}
			return n
		}

		private fun findMatchingBrace(css: String, openIndex: Int): Int {
			var depth = 0
			var inQuote = '\u0000'
			var i = openIndex
			while (i < css.length) {
				val c = css[i]
				if (inQuote != '\u0000') {
					if (c == '\\') {
						i += 2
						continue
					}
					if (c == inQuote) inQuote = '\u0000'
				} else {
					when (c) {
						'"', '\'' -> inQuote = c
						'{' -> depth++
						'}' -> {
							depth--
							if (depth == 0) return i
						}
					}
				}
				i++
			}
			return -1
		}

		private fun parseRuleSelector(raw: String): Triple<SimpleSelector?, Boolean, SimpleSelector>? {
			if (raw.isEmpty() || raw.contains("::") || raw.contains('[')) return null
			// Skip interactive / structural pseudo-classes we can't evaluate safely
			if (raw.contains(':')) return null
			val direct = raw.contains('>')
			val tokens = if (direct) {
				raw.split('>').map { it.trim() }.filter { it.isNotEmpty() }
			} else {
				raw.split(WHITESPACE).filter { it.isNotEmpty() }
			}
			return when (tokens.size) {
				1 -> parseSimpleSelector(tokens[0])?.let { Triple(null, false, it) }
				2 -> {
					val parent = parseSimpleSelector(tokens[0]) ?: return null
					val target = parseSimpleSelector(tokens[1]) ?: return null
					Triple(parent, direct, target)
				}
				else -> null
			}
		}

		private fun parseSimpleSelector(token: String): SimpleSelector? {
			if (token.isEmpty() || token == "*" || token.any { it.isWhitespace() || it in "+~" }) return null
			var tag: String? = null
			var id: String? = null
			val classes = ArrayList<String>(2)
			var i = 0
			val n = token.length
			while (i < n) {
				when (token[i]) {
					'.' -> {
						val end = nextSelectorStop(token, i + 1)
						val name = token.substring(i + 1, end)
						if (name.isEmpty()) return null
						classes.add(name)
						i = end
					}
					'#' -> {
						val end = nextSelectorStop(token, i + 1)
						val name = token.substring(i + 1, end)
						if (name.isEmpty()) return null
						id = name
						i = end
					}
					else -> {
						if (i != 0) return null
						val end = nextSelectorStop(token, i)
						val name = token.substring(i, end)
						if (name.isEmpty()) return null
						tag = name.lowercase()
						i = end
					}
				}
			}
			if (tag == null && id == null && classes.isEmpty()) return null
			return SimpleSelector(tag, id, classes)
		}

		private fun nextSelectorStop(s: String, start: Int): Int {
			var i = start
			while (i < s.length && s[i] != '.' && s[i] != '#') i++
			return i
		}

		internal fun parseDeclarations(body: String): CssProps {
			var displayNone: Boolean? = null
			var bold: Boolean? = null
			var italic: Boolean? = null
			var underline: Boolean? = null
			var strike: Boolean? = null
			var monospace: Boolean? = null
			var align: String? = null
			var indentEm: Float? = null
			var fontSizeScale: Float? = null
			var fullBorder: Boolean? = null
			var topBorder: Boolean? = null
			var bottomBorder: Boolean? = null
			var leftBorder: Boolean? = null
			var bgFill: Boolean? = null
			var longhandBorderStyle: Boolean? = null
			var longhandBorderWidth: Boolean? = null

			for (entry in body.split(';')) {
				val colon = entry.indexOf(':')
				if (colon <= 0) continue
				val name = entry.substring(0, colon).trim().lowercase()
				val rawValue = entry.substring(colon + 1)
					.replace("!important", "", ignoreCase = true)
					.trim()
				if (rawValue.isEmpty()) continue
				val value = rawValue.lowercase()

				when (name) {
					"display" -> displayNone = (value == "none")
					"visibility" -> when (value) {
						"hidden", "collapse" -> displayNone = true
						"visible" -> displayNone = false
					}
					"font-weight" -> when {
						value == "bold" || value == "bolder" -> bold = true
						value == "normal" || value == "lighter" -> bold = false
						else -> value.toIntOrNull()?.let { bold = it >= 600 }
					}
					"font-style" -> when (value) {
						"italic", "oblique" -> italic = true
						"normal" -> italic = false
					}
					"text-decoration", "text-decoration-line" -> {
						if (value == "none") {
							underline = false
							strike = false
						} else {
							if ("underline" in value) underline = true
							if ("line-through" in value) strike = true
						}
					}
					"font-family" -> {
						if (MONOSPACE_HINT.containsMatchIn(value)) monospace = true
					}
					"text-align" -> when (value) {
						"center", "right", "end", "left", "start", "justify" -> align = value
					}
					"text-indent" -> parseEmLength(value)?.let { indentEm = it }
					"font-size" -> parseFontSizeScale(value)?.let { fontSizeScale = it }
					"border" -> when {
						isVisibleBorder(value) -> {
							fullBorder = true
							longhandBorderStyle = null
							longhandBorderWidth = null
						}
						isClearedBorder(value) -> {
							fullBorder = false
							topBorder = false
							bottomBorder = false
							leftBorder = false
							longhandBorderStyle = null
							longhandBorderWidth = null
						}
					}
					"outline" -> when {
						isVisibleBorder(value) -> fullBorder = true
						isClearedBorder(value) -> if (fullBorder == true) fullBorder = false
					}
					"border-style" -> {
						val tokens = value.split(WHITESPACE)
						if (tokens.any { isVisibleBorderStyle(it) }) {
							longhandBorderStyle = true
						} else if (tokens.all { it == "none" || it == "hidden" }) {
							longhandBorderStyle = false
							fullBorder = false
						}
					}
					"border-width" -> {
						val tokens = value.split(WHITESPACE)
						if (tokens.any { isPositiveLength(it) }) {
							longhandBorderWidth = true
						} else if (tokens.all { isZeroLength(it) }) {
							longhandBorderWidth = false
							fullBorder = false
						}
					}
					"border-top" -> when {
						isVisibleBorder(value) -> topBorder = true
						isClearedBorder(value) -> topBorder = false
					}
					"border-bottom" -> when {
						isVisibleBorder(value) -> bottomBorder = true
						isClearedBorder(value) -> bottomBorder = false
					}
					"border-left", "border-inline-start" -> when {
						isVisibleBorder(value) -> leftBorder = true
						isClearedBorder(value) -> leftBorder = false
					}
					"background", "background-color" -> when {
						isVisibleBackground(value) -> bgFill = true
						isClearedBackground(value) -> bgFill = false
					}
				}
			}

			val effectiveFullBorder = when {
				longhandBorderStyle == true && longhandBorderWidth != false -> true
				longhandBorderStyle == false || longhandBorderWidth == false -> false
				else -> fullBorder
			}
			val boxStyle = when {
				effectiveFullBorder == true || (topBorder == true && bottomBorder == true) || bgFill == true -> BoxStyle.CARD
				leftBorder == true -> BoxStyle.CALLOUT
				effectiveFullBorder == false || leftBorder == false || bgFill == false -> BoxStyle.NONE
				else -> null
			}

			return CssProps(
				displayNone = displayNone,
				fontWeightBold = bold,
				fontStyleItalic = italic,
				underline = underline,
				strikeThrough = strike,
				monospace = monospace,
				textAlign = align,
				textIndentEm = indentEm,
				fontSizeScale = fontSizeScale,
				boxStyle = boxStyle,
			)
		}

		private fun parseEmLength(value: String): Float? {
			val match = LENGTH_PATTERN.matchEntire(value) ?: return null
			val amount = match.groupValues[1].toFloatOrNull() ?: return null
			return when (match.groupValues[2]) {
				"em", "rem" -> amount
				"px" -> amount / 16f
				"pt" -> amount / 12f
				"ch" -> amount * 0.5f
				"" -> if (amount == 0f) 0f else null
				else -> null
			}
		}

		private fun parseFontSizeScale(value: String): Float? = when (value) {
			"xx-small" -> 0.72f
			"x-small" -> 0.78f
			"small", "smaller" -> 0.88f
			"medium" -> 1.0f
			"large", "larger" -> 1.15f
			"x-large" -> 1.35f
			"xx-large" -> 1.55f
			else -> when {
				value.endsWith("%") -> value.dropLast(1).trim().toFloatOrNull()?.div(100f)
				value.endsWith("rem") -> value.dropLast(3).trim().toFloatOrNull()
				value.endsWith("em") -> value.dropLast(2).trim().toFloatOrNull()
				else -> null
			}?.takeIf { it.isFinite() && it > 0f }?.coerceIn(0.7f, 1.8f)
		}

		private fun isVisibleBorder(value: String): Boolean {
			if (value == "none" || value == "hidden" || value == "0" || value == "initial" || value == "unset") {
				return false
			}
			val tokens = PAREN_ARGS.replace(value, " ").split(WHITESPACE).filter { it.isNotEmpty() }
			if (tokens.any { it == "none" || it == "hidden" || it == "transparent" || isZeroLength(it) }) return false
			return tokens.any { isVisibleBorderStyle(it) }
		}

		private fun isClearedBorder(value: String): Boolean {
			if (value == "none" || value == "hidden" || value == "0" || value == "initial" || value == "unset") {
				return true
			}
			val tokens = PAREN_ARGS.replace(value, " ").split(WHITESPACE).filter { it.isNotEmpty() }
			return tokens.any { it == "none" || it == "hidden" || it == "transparent" || isZeroLength(it) }
		}

		private fun isVisibleBorderStyle(token: String): Boolean = token in BORDER_STYLES

		private fun isZeroLength(token: String): Boolean {
			val match = LENGTH_PATTERN.matchEntire(token) ?: return false
			val amount = match.groupValues[1].toFloatOrNull() ?: return false
			return amount <= 0f
		}

		private fun isPositiveLength(token: String): Boolean {
			if (token == "thin" || token == "medium" || token == "thick") return true
			val match = LENGTH_PATTERN.matchEntire(token) ?: return false
			val amount = match.groupValues[1].toFloatOrNull() ?: return false
			return amount > 0f
		}

		private fun isClearedBackground(value: String): Boolean =
			value == "none" || value == "transparent" || value == "initial" || value == "unset"

		private fun isVisibleBackground(value: String): Boolean {
			if (value in IGNORED_BACKGROUNDS) return false
			val withoutUrl = URL_FUNC.replace(value, " ").trim()
			if (withoutUrl.isEmpty()) return false
			// Extract color function calls (rgb/rgba/hsl/hsla/gradient) or plain color tokens.
			val colorFuncs = COLOR_FUNC.findAll(withoutUrl).map { it.value }.toList()
			for (fn in colorFuncs) {
				if (fn.startsWith("linear-gradient(") || fn.startsWith("radial-gradient(")) return true
				if (!isTransparentOrWhiteColorFunc(fn)) return true
			}
			val remainder = COLOR_FUNC.replace(withoutUrl, " ")
			for (token in remainder.split(WHITESPACE)) {
				if (token.isEmpty() || token == "/" || token in BG_NON_COLOR_KEYWORDS) continue
				if (LENGTH_OR_PERCENT.matches(token)) continue
				if (token in IGNORED_BACKGROUNDS) continue
				if (isTransparentOrWhiteHex(token)) continue
				return true
			}
			return false
		}

		private fun isTransparentOrWhiteColorFunc(fn: String): Boolean {
			val inner = fn.substringAfter('(').substringBeforeLast(')').trim()
			// Check slash alpha (`rgb(0 0 0 / 0)` or `rgb(255 255 255 / 0%)`)
			if ('/' in inner) {
				val alphaStr = inner.substringAfter('/').trim()
				val alpha = parseAlpha(alphaStr)
				if (alpha != null && alpha <= 0.01f) return true
			}
			val parts = inner.substringBefore('/').split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }
			if ((fn.startsWith("rgba(") || fn.startsWith("hsla(")) && parts.size >= 4) {
				val alpha = parseAlpha(parts[3])
				if (alpha != null && alpha <= 0.01f) return true
			}
			if ((fn.startsWith("rgb(") || fn.startsWith("rgba(")) && parts.size >= 3) {
				val r = parts[0].toIntOrNull()
				val g = parts[1].toIntOrNull()
				val b = parts[2].toIntOrNull()
				if (r == 255 && g == 255 && b == 255) return true
			}
			return false
		}

		private fun parseAlpha(raw: String): Float? = if (raw.endsWith("%")) {
			raw.dropLast(1).toFloatOrNull()?.div(100f)
		} else {
			raw.toFloatOrNull()
		}

		private fun isTransparentOrWhiteHex(token: String): Boolean {
			if (!token.startsWith('#')) return false
			val hex = token.substring(1)
			return when (hex.length) {
				3 -> hex == "fff"
				4 -> hex == "ffff" || hex[3] == '0'
				6 -> hex == "ffffff"
				8 -> hex == "ffffffff" || hex.endsWith("00")
				else -> false
			}
		}

		private val WHITESPACE = Regex("\\s+")
		private val PAREN_ARGS = Regex("""\([^)]*\)""")
		private val URL_FUNC = Regex("""url\([^)]*\)""")
		private val COLOR_FUNC = Regex("""(?:rgba?|hsla?|linear-gradient|radial-gradient)\([^)]*\)""")
		private val LENGTH_PATTERN = Regex("""(-?\d*\.?\d+)(em|rem|px|pt|ch)?""")
		private val LENGTH_OR_PERCENT = Regex("""^-?\d*\.?\d+(?:px|em|rem|pt|%|vh|vw|cm|mm|in)?$""")
		private val MONOSPACE_HINT = Regex("""\b(monospace|courier|consolas|menlo|monaco|fira\s*code|jetbrains)\b""")
		private val BORDER_STYLES = setOf("solid", "dashed", "dotted", "double", "groove", "ridge", "inset", "outset")
		private val IGNORED_BACKGROUNDS = setOf(
			"none", "transparent", "inherit", "initial", "unset", "currentcolor", "white",
		)
		private val BG_NON_COLOR_KEYWORDS = setOf(
			"no-repeat", "repeat", "repeat-x", "repeat-y", "space", "round",
			"scroll", "fixed", "local", "center", "top", "bottom", "left", "right",
			"cover", "contain", "auto", "border-box", "padding-box", "content-box",
		)
	}
}
