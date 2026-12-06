package org.koitharu.kotatsu.scrobbling.common.domain.model

import androidx.annotation.StringRes
import org.koitharu.kotatsu.R

enum class TrackerTitleLanguage(@StringRes val titleResId: Int) {
	ENGLISH(R.string.tracker_title_language_english),
	ROMAJI(R.string.tracker_title_language_romaji),
	NATIVE(R.string.tracker_title_language_native),
	DEFAULT(R.string.tracker_title_language_default),
	;

	fun select(
		english: String? = null,
		romaji: String? = null,
		native: String? = null,
		default: String? = null,
		fallback: String,
	): String {
		fun String?.valid() = this?.takeIf { it.isNotBlank() }
		val en = english.valid()
		val ro = romaji.valid()
		val na = native.valid()
		val df = default.valid()
		return when (this) {
			ENGLISH -> en ?: ro ?: df ?: na
			ROMAJI -> ro ?: en ?: df ?: na
			NATIVE -> na ?: df ?: ro ?: en
			DEFAULT -> df ?: en ?: ro ?: na
		} ?: fallback
	}
}
