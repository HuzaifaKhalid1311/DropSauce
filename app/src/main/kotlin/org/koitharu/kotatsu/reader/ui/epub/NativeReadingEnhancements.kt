package org.koitharu.kotatsu.reader.ui.epub

import java.text.Normalizer
import java.util.Locale

/** Pure detection shared by native scroll and paged layouts. Offsets refer to the unmodified text. */
internal object NativeReadingEnhancements {
	private val scene = Regex("""(?m)^[\t \u00a0\u200b\ufeff]*\*(?:[\t \u00a0\u200b\ufeff]*\*){1,2}[\t \u00a0\u200b\ufeff]*(?=\r?$)""")
	private val frontMatter = Regex("""^(?:cover|title page|copyright|table of contents|contents|toc|navigation)(?:\s*\(\d+\))?$""", RegexOption.IGNORE_CASE)
	private val chapterNumber = Regex("""^(?:chapter|ch)\s+(\d+)(?:\s|$)""")
	private val nonWord = Regex("""[^\p{L}\p{N}]+""")

	fun sceneBreaks(text: CharSequence): List<IntRange> = scene.findAll(text).map { it.range }.toList()

	fun missingTitle(title: String, text: CharSequence, isTableOfContents: Boolean): String? {
		val label = title.trim()
		if (isTableOfContents || label.isEmpty() || frontMatter.matches(label)) return null
		val wanted = normalize(label)
		if (wanted.isEmpty()) return null
		val beginning = text.lineSequence().map(String::trim).filter(String::isNotEmpty).take(4).toList()
		if (beginning.none { line -> line.any { it.isLetterOrDigit() } }) return null
		val number = chapterNumber.find(wanted)?.groupValues?.get(1)
		if (beginning.any {
				val actual = normalize(it)
				actual == wanted || (number != null && actual.length < 180 &&
					actual.split(' ').size <= 16 && chapterNumber.find(actual)?.groupValues?.get(1) == number)
			}) return null
		return label
	}

	private fun normalize(value: String): String =
		nonWord.replace(Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT), " ").trim()
}
