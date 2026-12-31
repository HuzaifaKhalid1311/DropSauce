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
import org.koitharu.kotatsu.settings.SettingsSection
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
			val groups = allSettings
				.groupBy { it.section }
				.map { (section, items) ->
					SettingsSearchCategoryGroup(
						section = section,
						results = items.map { SettingsSearchResult(it, emptyList()) },
					)
				}
			SettingsSearchResults(primaryGroups = groups, otherMatches = emptyList())
		} else {
			val tokens = normalizedQuery.split(' ').filter { it.isNotBlank() }
			val primary = ArrayList<Pair<SettingsItem, Int>>()
			val secondary = ArrayList<Pair<SettingsItem, Int>>()
			for (item in allSettings) {
				val titleScore = item.titleMatchScore(normalizedQuery, tokens)
				if (titleScore != null) {
					primary += item to titleScore
				} else {
					val weakScore = item.secondaryMatchScore(normalizedQuery, tokens)
					if (weakScore != null) {
						secondary += item to weakScore
					}
				}
			}
			val primaryGroups = primary
				.groupBy { it.first.section }
				.entries
				.sortedWith(
					compareBy<Map.Entry<SettingsSection, List<Pair<SettingsItem, Int>>>> { entry ->
						entry.value.minOf { it.second }
					}.thenBy { it.key.ordinal },
				)
				.map { (section, list) ->
					SettingsSearchCategoryGroup(
						section = section,
						results = list
							.sortedWith(
								compareBy<Pair<SettingsItem, Int>> { it.second }
									.thenBy { it.first.title.toString() },
							)
							.map { (item, _) ->
								SettingsSearchResult(item, findSearchMatches(item.title.toString(), normalizedQuery))
							},
					)
				}
			val otherMatches = secondary
				.sortedWith(
					compareBy<Pair<SettingsItem, Int>> { it.second }
						.thenBy { it.first.section.ordinal }
						.thenBy { it.first.title.toString() },
				)
				.map { (item, _) ->
					SettingsSearchResult(item, findSearchMatches(item.title.toString(), normalizedQuery))
				}
			SettingsSearchResults(primaryGroups = primaryGroups, otherMatches = otherMatches)
		}
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Lazily, null)

	val isSearchActive = query.map {
		it != null
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Lazily, query.value != null)

	val onNavigateToPreference = MutableEventFlow<SettingsItem>()

	/** Null while there is no search. */
	val currentQuery: String?
		get() = query.value

	fun onQueryChanged(value: String?) {
		query.value = value
	}

	fun navigateToPreference(item: SettingsItem) {
		if (query.value == null) return // a second tap while the results fade out
		query.value = null
		onNavigateToPreference.call(item)
	}

	/** Strong match against the option's own name. */
	private fun SettingsItem.titleMatchScore(query: String, tokens: List<String>): Int? {
		val normalizedTitle = title.toString().normalizeSearchText()
		return when {
			normalizedTitle == query -> 0
			normalizedTitle.startsWith(query) -> 1
			normalizedTitle.contains(query) -> 2
			tokens.all { normalizedTitle.contains(it) } -> 3
			else -> null
		}
	}

	/** Weak match through description, option values, breadcrumbs or key. */
	private fun SettingsItem.secondaryMatchScore(query: String, tokens: List<String>): Int? {
		val combined = "${title.toString().normalizeSearchText()} ${secondaryText.normalizeSearchText()}".trim()
		return when {
			combined.contains(query) -> 0
			tokens.all { combined.contains(it) } -> 1
			else -> null
		}
	}
}

class SettingsSearchResults(
	val primaryGroups: List<SettingsSearchCategoryGroup>,
	val otherMatches: List<SettingsSearchResult>,
) {
	val isEmpty: Boolean
		get() = primaryGroups.isEmpty() && otherMatches.isEmpty()
}

class SettingsSearchCategoryGroup(
	val section: SettingsSection,
	val results: List<SettingsSearchResult>,
)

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
