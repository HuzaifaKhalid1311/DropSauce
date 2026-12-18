package org.koitharu.kotatsu.list.ui.model

import org.koitharu.kotatsu.list.domain.ListFilterOption

data class CategoryFilter(
	val options: List<ListFilterOption.Favorite>,
	val selectedOptions: Set<ListFilterOption.Favorite>,
)
