package org.koitharu.kotatsu.parsers.model

import org.koitharu.kotatsu.parsers.InternalParsersApi
import java.util.*

public data class MangaListFilterOptions @InternalParsersApi constructor(

	/**
	 * Available tags (genres)
	 */
	public val availableTags: Set<MangaTag> = emptySet(),

	/**
	 * Supported [ContentRating] variants for filtering. May be empty.
	 *
	 * For better performance use [EnumSet] for more than one item.
	 */
	public val availableContentRating: Set<ContentRating> = emptySet(),

	/**
	 * Supported content locales for multilingual sources
	 */
	public val availableLocales: Set<Locale> = emptySet(),
)
