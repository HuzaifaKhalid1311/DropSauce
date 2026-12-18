package org.koitharu.kotatsu.settings.sources.catalog

import org.koitharu.kotatsu.list.domain.ListFilterOption

data class SourcesCatalogFilter(
	val locale: String?,
	val contentKind: ListFilterOption.ContentKind.Kind? = null,
)
