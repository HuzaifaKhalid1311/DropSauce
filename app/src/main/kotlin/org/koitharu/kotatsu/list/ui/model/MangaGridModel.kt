package org.koitharu.kotatsu.list.ui.model

import org.koitharu.kotatsu.core.ui.model.MangaOverride
import org.koitharu.kotatsu.list.domain.ReadingProgress
import org.koitharu.kotatsu.parsers.model.Manga

data class MangaGridModel(
	override val manga: Manga,
	override val override: MangaOverride?,
	override val counter: Int,
	val progress: ReadingProgress?,
	val isFavorite: Boolean,
	val isSaved: Boolean,
	val isTitleHidden: Boolean = false,
	val isTitleOverCover: Boolean = true,
	val isGridSpacingIncreased: Boolean = false,
	val isPinned: Boolean = false,
) : MangaListModel()
