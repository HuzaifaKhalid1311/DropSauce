package org.koitharu.kotatsu.scrobbling.common.domain

import java.text.Normalizer

/** Accents on Latin letters only: Japanese voicing marks change the word (か vs が). */
private val LATIN_ACCENTS = Regex("(?<=\\p{IsLatin})\\p{Mn}+")
private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")

/**
 * The same work is spelled differently across sites in case, accents, punctuation and spacing, but
 * rarely in its words — so those differences are dropped before comparing.
 */
internal fun String.normalizedTitle(): String = Normalizer.normalize(this, Normalizer.Form.NFKD)
	.replace(LATIN_ACCENTS, "")
	.let { Normalizer.normalize(it, Normalizer.Form.NFC) }
	.lowercase()
	.replace(NON_WORD, " ")
	.trim()

/** Whether [query] names the same work as any of a tracker entry's [titles]. Drives each tracker's best-match flag. */
fun isTitleMatch(query: String, titles: Iterable<String?>): Boolean {
	val normalized = query.normalizedTitle()
	if (normalized.isEmpty()) return false
	return titles.any { it != null && it.normalizedTitle() == normalized }
}

/** "(Omnibus Edition)", "[Official]", "（作者）": notes sites add to titles, which tracker searches find nothing for. */
private val BRACKET_NOTE = Regex("\\s*[(\\[（【][^)\\]）】]*[)\\]）】]")

/** The title without its bracketed notes, or as it is when that would leave nothing. */
fun String.withoutBracketNotes(): String = replace(BRACKET_NOTE, "").trim().ifEmpty { this }

/** Words too common to tie two titles together. */
private val COMMON_WORDS = setOf("the", "and", "for", "with", "from", "you", "your", "are", "not", "his", "her", "its")

/**
 * Whether [titles] share at least one real word with [names]. A loose check: it only rules out results with
 * nothing in common, like a tracker answering a search it can't match with its popular titles. Words in
 * scripts written without spaces (Japanese, Chinese) are compared by character pairs instead.
 */
fun isTitleRelated(names: Iterable<String>, titles: Iterable<String>): Boolean {
	val words = names.flatMapTo(HashSet()) { it.titleWords() }
	return titles.any { title -> title.titleWords().any { it in words } }
}

private fun String.titleWords(): List<String> = withoutBracketNotes().normalizedTitle().split(' ').flatMap { word ->
	when {
		// Below U+2E80 is every script that puts spaces between words (Latin, Cyrillic, Greek…)
		word.all { it.code < 0x2E80 } -> if (word.length < 3 || word in COMMON_WORDS) emptyList() else listOf(word)
		word.length < 2 -> emptyList()
		else -> word.windowed(2)
	}
}
