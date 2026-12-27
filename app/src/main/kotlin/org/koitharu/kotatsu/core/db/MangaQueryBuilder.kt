package org.koitharu.kotatsu.core.db

import android.database.DatabaseUtils.sqlEscapeString
import androidx.sqlite.db.SimpleSQLiteQuery
import org.koitharu.kotatsu.core.model.LocalMangaSource
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.mihon.MihonExtensionManager
import java.util.LinkedList

class MangaQueryBuilder(
	private val table: String,
	private val conditionCallback: ConditionCallback
) {

	private var filterOptions: Collection<ListFilterOption> = emptyList()
	private var whereConditions = LinkedList<String>()
	private var orderBy: String? = null
	private var groupBy: String? = null
	private var extraJoins: String? = null
	private var limit: Int = 0
	private var columns: String = "*"

	fun filters(options: Collection<ListFilterOption>) = apply {
		filterOptions = options
	}

	fun where(condition: String) = apply {
		whereConditions.add(condition)
	}

	fun orderBy(orderBy: String?) = apply {
		this@MangaQueryBuilder.orderBy = orderBy
	}

	fun groupBy(groupBy: String?) = apply {
		this@MangaQueryBuilder.groupBy = groupBy
	}

	fun limit(limit: Int) = apply {
		this@MangaQueryBuilder.limit = limit
	}

	fun select(columns: String) = apply {
		this@MangaQueryBuilder.columns = columns
	}

	fun join(join: String?) = apply {
		extraJoins = join
	}

	fun build() = buildString {
		append("SELECT ")
		append(columns)
		append(" FROM ")
		append(table)
		extraJoins?.let {
			append(' ')
			append(it)
		}
		if (whereConditions.isNotEmpty()) {
			whereConditions.joinTo(
				buffer = this,
				prefix = " WHERE ",
				separator = " AND ",
			)
		}
		if (filterOptions.isNotEmpty()) {
			if (whereConditions.isEmpty()) {
				append(" WHERE")
			} else {
				append(" AND")
			}
			var isFirst = true
			val groupedOptions = filterOptions.groupBy { it.groupKey }
			for ((_, group) in groupedOptions) {
				if (group.isEmpty()) {
					continue
				}
				if (isFirst) {
					isFirst = false
					append(' ')
				} else {
					append(" AND ")
				}
				if (group.size > 1) {
					group.joinTo(
						buffer = this,
						separator = " OR ",
						prefix = "(",
						postfix = ")",
						transform = ::getConditionOrThrow,
					)
				} else {
					append(getConditionOrThrow(group.single()))
				}
			}
		}
		groupBy?.let {
			append(" GROUP BY ")
			append(it)
		}
		orderBy?.let {
			append(" ORDER BY ")
			append(it)
		}
		if (limit > 0) {
			append(" LIMIT ")
			append(limit)
		}
	}.let { SimpleSQLiteQuery(it) }

	private fun getConditionOrThrow(option: ListFilterOption): String = when (option) {
		is ListFilterOption.Inverted -> "NOT(${getConditionOrThrow(option.option)})"
		else -> requireNotNull(conditionCallback.getCondition(option)) {
			"Unsupported filter option $option"
		}
	}

	fun interface ConditionCallback {

		fun getCondition(option: ListFilterOption): String?
	}
}

/**
 * The filters about the title itself, the same for every list of titles; null for one that depends on the list.
 *
 * @param table the list's own table, with a `manga_id`
 * @param isMangaJoined whether the query already joins the `manga` table
 */
internal fun ListFilterOption.toTitleCondition(table: String, isMangaJoined: Boolean): String? {
	fun column(name: String) = if (isMangaJoined) {
		"manga.$name"
	} else {
		"(SELECT $name FROM manga WHERE manga.manga_id = $table.manga_id)"
	}
	return when (this) {
		ListFilterOption.Macro.NSFW -> "${column("nsfw")} = 1"
		is ListFilterOption.Tag -> "EXISTS(SELECT * FROM manga_tags WHERE manga_tags.manga_id = $table.manga_id AND tag_id = $tagId)"
		is ListFilterOption.Source -> "${column("source")} = ${sqlEscapeString(mangaSource.name)}"
		is ListFilterOption.ExcludeSources -> if (sourceNames.isEmpty()) {
			"1"
		} else {
			"${column("source")} NOT IN (${sourceNames.joinToString(",") { sqlEscapeString(it) }})"
		}

		is ListFilterOption.State -> state?.let { "${column("state")} = ${sqlEscapeString(it.name)}" }
		else -> null
	}
}

/** Matches LNReader plugins, Tsundoku novel APKs, and local EPUB books against the joined `manga` table. */
internal fun ListFilterOption.ContentKind.toSqlCondition(): String? {
	val kind = kind ?: return null
	val novelIds = MihonExtensionManager.getNovelSourceIds()
	val isNovel = buildString {
		append("(manga.source LIKE 'LN\\_%' ESCAPE '\\'")
		append(" OR (manga.source = ${sqlEscapeString(LocalMangaSource.name)} AND (lower(manga.url) LIKE '%.epub' OR lower(manga.url) LIKE '%.epub#%'))")
		if (novelIds.isNotEmpty()) {
			append(" OR manga.source IN (")
			novelIds.joinTo(this, ",") { sqlEscapeString("MIHON_$it") }
			append(')')
		}
		append(')')
	}
	return if (kind == ListFilterOption.ContentKind.Kind.NOVEL) isNovel else "NOT $isNovel"
}
