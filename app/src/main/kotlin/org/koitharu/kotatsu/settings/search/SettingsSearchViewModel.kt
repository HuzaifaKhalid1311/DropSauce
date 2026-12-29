package org.koitharu.kotatsu.settings.search

import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.core.util.ext.MutableEventFlow
import org.koitharu.kotatsu.core.util.ext.call
import java.text.Normalizer
import javax.inject.Inject

@HiltViewModel
class SettingsSearchViewModel @Inject constructor(
	private val searchHelper: SettingsSearchHelper,
) : BaseViewModel() {

	private val query = MutableStateFlow<String?>(null)
	private val allSettings by lazy {
		searchHelper.inflatePreferences()
	}

	/** Null before the first search. The last results stay after a search, for while they fade out. */
	val content = query.filterNotNull().map { q ->
		val normalizedQuery = q.normalizeSearchText()
		if (normalizedQuery.isBlank()) {
			allSettings.map { SettingsSearchResult(it, emptyList()) }
		} else {
			val tokens = normalizedQuery.split(' ').filter { it.isNotBlank() }
			allSettings.asSequence()
				.mapNotNull { item ->
					item.matchScore(normalizedQuery, tokens)?.let { score -> item to score }
				}
				.sortedWith(
					compareBy<Pair<SettingsItem, Int>> { it.second }
						.thenBy { it.first.breadcrumbs.joinToString(" > ") }
						.thenBy { it.first.title.toString() },
				)
				.map { (item, _) -> SettingsSearchResult(item, findSearchMatches(item.title.toString(), normalizedQuery)) }
				.toList()
		}
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Lazily, null)

	val isSearchActive = query.map {
		it != null
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Lazily, query.value != null)

	val onNavigateToPreference = MutableEventFlow<SettingsItem>()
	val currentQuery: String
		get() = query.value.orEmpty()

	fun onQueryChanged(value: String) {
		if (query.value != null) {
			query.value = value
		}
	}

	fun discardSearch() {
		query.value = null
	}

	fun startSearch() {
		query.value = query.value.orEmpty()
	}

	fun navigateToPreference(item: SettingsItem) {
		if (query.value == null) return // a second tap while the results fade out
		discardSearch()
		onNavigateToPreference.call(item)
	}

	private fun SettingsItem.matchScore(query: String, tokens: List<String>): Int? {
		val normalizedTitle = title.toString().normalizeSearchText()
		val normalizedText = searchText.normalizeSearchText()
		return when {
			normalizedTitle == query -> 0
			normalizedTitle.startsWith(query) -> 1
			normalizedText.startsWith(query) -> 2
			tokens.all { normalizedTitle.contains(it) } -> 3
			tokens.all { normalizedText.contains(it) } -> 4
			else -> null
		}
	}
}

/** A setting that was found, with the parts of its title to mark. */
class SettingsSearchResult(val item: SettingsItem, val titleMatches: List<IntRange>)

/** Where [title] has the whole [query] (already normalized), or else each of its words. */
internal fun findSearchMatches(title: String, query: String): List<IntRange> {
	val offsets = ArrayList<Int>(title.length)
	val text = title.normalizeSearchText(offsets)
	val parts = if (query in text) listOf(query) else query.split(' ')
	return parts.mapNotNull { part ->
		val start = text.indexOf(part)
		if (start < 0) return@mapNotNull null
		var end = offsets[start + part.length - 1]
		// Never between a letter and its accent or vowel sign
		while (end < title.lastIndex && title[end + 1].isCombining()) end++
		offsets[start]..end
	}
}

private fun Char.isCombining() =
	category == CharCategory.NON_SPACING_MARK || category == CharCategory.COMBINING_SPACING_MARK

/** Lowercase letters and digits without accents, single spaces for the rest. [offsets] gets where each one was. */
private fun String.normalizeSearchText(offsets: MutableList<Int>? = null): String {
	val source = this
	return buildString(source.length) {
		var lastWasSpace = true
		source.forEachIndexed { index, original ->
			val decomposed = original.toString().let {
				if (original.code < 0x80) it else Normalizer.normalize(it, Normalizer.Form.NFD)
			}
			decomposed.forEach { char ->
				when {
					char.category == CharCategory.NON_SPACING_MARK -> Unit
					char.isLetterOrDigit() -> {
						append(char.lowercaseChar())
						offsets?.add(index)
						lastWasSpace = false
					}
					!lastWasSpace -> {
						append(' ')
						offsets?.add(index)
						lastWasSpace = true
					}
				}
			}
		}
	}.trim()
}
