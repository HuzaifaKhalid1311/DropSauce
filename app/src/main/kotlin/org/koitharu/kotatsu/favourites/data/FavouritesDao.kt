package org.koitharu.kotatsu.favourites.data

import android.database.DatabaseUtils.sqlEscapeString
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Junction
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import org.intellij.lang.annotations.Language
import org.koitharu.kotatsu.core.db.MangaQueryBuilder
import org.koitharu.kotatsu.core.db.TABLE_FAVOURITES
import org.koitharu.kotatsu.core.db.entity.MangaEntity
import org.koitharu.kotatsu.core.db.entity.MangaTagsEntity
import org.koitharu.kotatsu.core.db.entity.MangaWithTags
import org.koitharu.kotatsu.core.db.entity.TagEntity
import org.koitharu.kotatsu.favourites.domain.model.Cover
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.list.domain.ReadingProgress.Companion.PROGRESS_COMPLETED
import org.koitharu.kotatsu.list.domain.toOrderBy

@Dao
abstract class FavouritesDao : MangaQueryBuilder.ConditionCallback {

	/** SELECT **/

	@Transaction
	@Query(
		"SELECT * FROM favourites WHERE deleted_at = 0 AND " +
			"(SELECT show_in_lib FROM favourite_categories WHERE favourite_categories.category_id = favourites.category_id AND favourite_categories.deleted_at = 0) = 1 " +
			"GROUP BY manga_id ORDER BY created_at DESC",
	)
	abstract suspend fun findAllForLibrary(): List<FavouriteManga>

	@Transaction
	@Query("SELECT * FROM favourites WHERE deleted_at = 0 GROUP BY manga_id ORDER BY created_at DESC")
	abstract suspend fun findAll(): List<FavouriteManga>

	@Transaction
	@Query("SELECT * FROM favourites WHERE deleted_at = 0 GROUP BY manga_id ORDER BY created_at DESC LIMIT :limit")
	abstract suspend fun findLast(limit: Int): List<FavouriteManga>

	@Transaction
	@Query("SELECT DISTINCT manga.* FROM favourites LEFT JOIN manga ON manga.manga_id = favourites.manga_id WHERE favourites.deleted_at = 0 AND (manga.title LIKE :query OR manga.alt_title LIKE :query) LIMIT :limit")
	abstract suspend fun searchByTitle(query: String, limit: Int): List<MangaWithTags>

	/**
	 * Coarse net for duplicate detection: favourites whose title contains [query] or is contained by it,
	 * in either direction (mihon only matches one way), plus a forward match against the joined alt titles.
	 * Deliberately loose — [org.koitharu.kotatsu.favourites.domain.DuplicatesUseCase] re-checks every hit
	 * against normalized titles, so the SQL only has to avoid missing anything.
	 * The length guards keep `instr` from matching a one-or-two-character title against half the library.
	 */
	@Transaction
	@Query(
		"SELECT * FROM favourites WHERE deleted_at = 0 AND manga_id != :mangaId AND manga_id IN (" +
			"SELECT manga_id FROM manga WHERE " +
			"(length(title) >= 3 AND (instr(lower(title), :query) > 0 OR instr(:query, lower(title)) > 0)) " +
			"OR (alt_title IS NOT NULL AND length(alt_title) >= 3 AND instr(lower(alt_title), :query) > 0)" +
			")",
	)
	abstract suspend fun findSimilar(mangaId: Long, query: String): List<FavouriteMangaWithCategories>

	@Transaction
	@Query("SELECT * FROM favourites WHERE deleted_at = 0 AND manga_id IN (:ids)")
	abstract suspend fun findByIds(ids: Collection<Long>): List<FavouriteMangaWithCategories>

	@Transaction
	@Query("SELECT DISTINCT manga.* FROM favourites LEFT JOIN manga ON manga.manga_id = favourites.manga_id WHERE favourites.deleted_at = 0 AND (manga.author LIKE :query) LIMIT :limit")
	abstract suspend fun searchByAuthor(query: String, limit: Int): List<MangaWithTags>

	@Transaction
	@Query("SELECT DISTINCT manga.* FROM favourites LEFT JOIN manga ON manga.manga_id = favourites.manga_id WHERE favourites.deleted_at = 0 AND EXISTS(SELECT 1 FROM tags LEFT JOIN manga_tags ON manga_tags.tag_id = tags.tag_id WHERE manga_tags.manga_id = manga.manga_id AND tags.title LIKE :query) LIMIT :limit")
	abstract suspend fun searchByTag(query: String, limit: Int): List<MangaWithTags>

	fun observeAll(
		order: ListSortOrder,
		filterOptions: Set<ListFilterOption>,
		limit: Int,
		pinned: List<Long> = emptyList(),
	): Flow<List<FavouriteManga>> = observeAll(0L, order, filterOptions, limit, pinned)

	@Query("SELECT DISTINCT manga_id FROM favourites WHERE deleted_at = 0 AND category_id IN (SELECT category_id FROM favourite_categories WHERE (`track` = 1 OR download_new_chapters = 1) AND deleted_at = 0)")
	abstract suspend fun findIdsWithTrackOrNewChaptersDownload(): LongArray

	@Query("SELECT EXISTS(SELECT 1 FROM favourites LEFT JOIN favourite_categories ON favourite_categories.category_id = favourites.category_id WHERE favourites.manga_id = :mangaId AND favourites.deleted_at = 0 AND favourite_categories.deleted_at = 0 AND favourite_categories.download_new_chapters = 1)")
	abstract suspend fun isNewChaptersDownloadEnabled(mangaId: Long): Boolean

	@Transaction
	@Query(
		"SELECT * FROM favourites WHERE category_id = :categoryId AND deleted_at = 0 " +
			"ORDER BY created_at DESC",
	)
	abstract suspend fun findAll(categoryId: Long): List<FavouriteManga>

	fun observeAll(
		categoryId: Long,
		order: ListSortOrder,
		filterOptions: Set<ListFilterOption>,
		limit: Int,
		pinned: List<Long> = emptyList(),
	): Flow<List<FavouriteManga>> = observeAllImpl(
		MangaQueryBuilder(TABLE_FAVOURITES, this)
			.select("favourites.*")
			.join("LEFT JOIN manga ON favourites.manga_id = manga.manga_id")
			.where("deleted_at = 0")
			.where(
				if (categoryId != 0L) {
					"category_id = $categoryId"
				} else {
					"(SELECT show_in_lib FROM favourite_categories WHERE favourite_categories.category_id = favourites.category_id AND favourite_categories.deleted_at = 0) = 1"
				},
			)
			.filters(filterOptions)
			.apply {
				if (categoryId == 0L) {
					groupBy("favourites.manga_id")
				}
			}
			.orderBy(getOrderBy(order, pinned))
			.limit(limit)
			.build(),
	)

	suspend fun findCovers(categoryId: Long, order: ListSortOrder, limit: Int): List<Cover> {
		val orderBy = getOrderBy(order)

		@Language("RoomSql")
		val query = SimpleSQLiteQuery(
			"SELECT manga.cover_url AS url, manga.source AS source FROM favourites " +
				"LEFT JOIN manga ON favourites.manga_id = manga.manga_id " +
				"WHERE favourites.category_id = ? AND deleted_at = 0 ORDER BY $orderBy LIMIT ?",
			arrayOf<Any>(categoryId, limit),
		)
		return findCoversImpl(query)
	}

	@Query("SELECT category_id AS categoryId, COUNT(*) AS count FROM favourites WHERE deleted_at = 0 GROUP BY category_id")
	abstract suspend fun findCategoryCounts(): List<CategoryMangaCount>

	suspend fun findCovers(order: ListSortOrder, limit: Int): List<Cover> {
		val orderBy = getOrderBy(order)

		@Language("RoomSql")
		val query = SimpleSQLiteQuery(
			"SELECT manga.cover_url AS url, manga.source AS source FROM favourites " +
				"LEFT JOIN manga ON favourites.manga_id = manga.manga_id " +
				"WHERE deleted_at = 0 AND " +
				"(SELECT show_in_lib FROM favourite_categories WHERE favourite_categories.category_id = favourites.category_id) = 1 " +
				"GROUP BY manga.manga_id ORDER BY $orderBy LIMIT ?",
			arrayOf<Any>(limit),
		)
		return findCoversImpl(query)
	}

	@Query("SELECT COUNT(DISTINCT manga_id) FROM favourites WHERE deleted_at = 0")
	abstract fun observeMangaCount(): Flow<Int>

	@Query(
		"SELECT favourites.category_id AS categoryId, COUNT(DISTINCT favourites.manga_id) AS count " +
			"FROM favourites " +
			"INNER JOIN favourite_categories ON favourite_categories.category_id = favourites.category_id " +
			"LEFT JOIN manga ON manga.manga_id = favourites.manga_id " +
			"WHERE favourites.deleted_at = 0 AND favourite_categories.deleted_at = 0 " +
			"AND favourite_categories.show_in_lib = 1 " +
			"AND (:skipNsfw = 0 OR IFNULL(manga.nsfw, 0) = 0) " +
			"AND (:skipMixed = 0 OR IFNULL(manga.source, '') NOT IN (:excludedSources)) " +
			"GROUP BY favourites.category_id",
	)
	abstract fun observeLibraryCategoryCounts(
		skipNsfw: Boolean,
		skipMixed: Boolean,
		excludedSources: Collection<String>,
	): Flow<List<CategoryMangaCount>>

	@Query(
		"SELECT COUNT(DISTINCT favourites.manga_id) " +
			"FROM favourites " +
			"INNER JOIN favourite_categories ON favourite_categories.category_id = favourites.category_id " +
			"LEFT JOIN manga ON manga.manga_id = favourites.manga_id " +
			"WHERE favourites.deleted_at = 0 AND favourite_categories.deleted_at = 0 " +
			"AND favourite_categories.show_in_lib = 1 " +
			"AND (:skipNsfw = 0 OR IFNULL(manga.nsfw, 0) = 0) " +
			"AND (:skipMixed = 0 OR IFNULL(manga.source, '') NOT IN (:excludedSources))",
	)
	abstract fun observeLibraryMangaCount(
		skipNsfw: Boolean,
		skipMixed: Boolean,
		excludedSources: Collection<String>,
	): Flow<Int>

	data class CategoryMangaCount(
		val categoryId: Long,
		val count: Int,
	)

	/** Library titles in live [categoryIds], oldest first so a bulk run walks the library in the order it was built. */
	@Query(
		"SELECT favourites.manga_id FROM favourites INNER JOIN favourite_categories " +
			"ON favourite_categories.category_id = favourites.category_id " +
			"WHERE favourites.deleted_at = 0 AND favourite_categories.deleted_at = 0 AND favourites.category_id IN (:categoryIds) " +
			"GROUP BY favourites.manga_id ORDER BY MIN(favourites.created_at)",
	)
	abstract suspend fun findMangaIdsInCategories(categoryIds: Collection<Long>): List<Long>

	@Query("SELECT * FROM favourites WHERE manga_id = :mangaId AND deleted_at = 0")
	abstract suspend fun findAllRaw(mangaId: Long): List<FavouriteEntity>

	/** All rows INCLUDING soft-deleted tombstones — used by cloud sync to propagate deletions. */
	@Query("SELECT * FROM favourites")
	abstract suspend fun findAllForSync(): List<FavouriteEntity>

	@Query("SELECT favourite_categories.* FROM favourites INNER JOIN favourite_categories ON favourite_categories.category_id = favourites.category_id WHERE favourites.manga_id = :mangaId AND favourites.deleted_at = 0 AND favourite_categories.deleted_at = 0")
	abstract fun observeCategories(mangaId: Long): Flow<List<FavouriteCategoryEntity>>

	@Query("SELECT DISTINCT category_id FROM favourites WHERE manga_id = :mangaId AND deleted_at = 0 ORDER BY favourites.created_at ASC")
	abstract suspend fun findCategoriesIds(mangaId: Long): List<Long>

	@Query("SELECT COUNT(category_id) FROM favourites WHERE manga_id = :mangaId AND deleted_at = 0 AND category_id IN (SELECT category_id FROM favourite_categories WHERE deleted_at = 0)")
	abstract suspend fun findCategoriesCount(mangaId: Long): Int

	@Query(
		"SELECT DISTINCT favourites.manga_id FROM favourites " +
			"INNER JOIN favourite_categories ON favourite_categories.category_id = favourites.category_id " +
			"WHERE favourites.manga_id IN (:mangaIds) AND favourites.deleted_at = 0 AND favourite_categories.deleted_at = 0",
	)
	protected abstract suspend fun findFavouriteIdsRaw(mangaIds: Collection<Long>): LongArray

	suspend fun findFavouriteIds(mangaIds: Collection<Long>): Set<Long> {
		if (mangaIds.isEmpty()) return emptySet()
		val result = HashSet<Long>(mangaIds.size)
		for (chunk in mangaIds.chunked(SQL_IN_CHUNK_SIZE)) {
			for (id in findFavouriteIdsRaw(chunk)) {
				result.add(id)
			}
		}
		return result
	}

	@Query(
		"SELECT manga.source AS count FROM favourites LEFT JOIN manga ON manga.manga_id = favourites.manga_id " +
			"WHERE favourites.deleted_at = 0 AND " +
			"(SELECT show_in_lib FROM favourite_categories WHERE favourite_categories.category_id = favourites.category_id) = 1 " +
			"GROUP BY manga.source ORDER BY COUNT(manga.source) DESC LIMIT :limit",
	)
	abstract suspend fun findPopularSources(limit: Int): List<String>

	@Query(
		"SELECT manga.source AS count FROM favourites LEFT JOIN manga ON manga.manga_id = favourites.manga_id " +
			"WHERE favourites.category_id = :categoryId AND favourites.deleted_at = 0 " +
			"GROUP BY manga.source ORDER BY COUNT(manga.source) DESC LIMIT :limit",
	)
	abstract suspend fun findPopularSources(categoryId: Long, limit: Int): List<String>

	protected class FavouriteDumpRow(
		@ColumnInfo(name = "rowid") val rowId: Long,
		@Embedded val favourite: FavouriteEntity,
		@Relation(
			parentColumn = "manga_id",
			entityColumn = "manga_id",
		)
		val manga: MangaEntity,
		@Relation(
			parentColumn = "manga_id",
			entityColumn = "tag_id",
			associateBy = Junction(MangaTagsEntity::class),
		)
		val tags: List<TagEntity>,
	)

	@Transaction
	@Query("SELECT rowid, favourites.* FROM favourites WHERE deleted_at = 0 AND rowid > :lastRowId ORDER BY rowid ASC LIMIT :limit")
	protected abstract suspend fun findDumpAfter(lastRowId: Long, limit: Int): List<FavouriteDumpRow>

	fun dump(): Flow<FavouriteManga> = flow {
		val window = DUMP_PAGE_SIZE
		var lastRowId = 0L
		while (currentCoroutineContext().isActive) {
			val list = findDumpAfter(lastRowId, window)
			if (list.isEmpty()) {
				break
			}
			for (row in list) {
				emit(FavouriteManga(row.favourite, row.manga, row.tags))
			}
			if (list.size < window) {
				break
			}
			lastRowId = list.last().rowId
		}
	}

	/** INSERT **/

	@Insert(onConflict = OnConflictStrategy.REPLACE)
	abstract suspend fun insert(favourite: FavouriteEntity)

	/** DELETE **/

	suspend fun delete(mangaId: Long) = setDeletedAt(
		mangaId = mangaId,
		deletedAt = System.currentTimeMillis(),
	)

	suspend fun delete(mangaId: Long, categoryId: Long) = setDeletedAt(
		categoryId = categoryId,
		mangaId = mangaId,
		deletedAt = System.currentTimeMillis(),
	)

	suspend fun deleteAll(categoryId: Long) = setDeletedAtAll(
		categoryId = categoryId,
		deletedAt = System.currentTimeMillis(),
	)

	suspend fun recover(mangaId: Long) = setDeletedAt(
		mangaId = mangaId,
		deletedAt = 0L,
	)

	suspend fun recover(categoryId: Long, mangaId: Long) = setDeletedAt(
		categoryId = categoryId,
		mangaId = mangaId,
		deletedAt = 0L,
	)

	@Query("DELETE FROM favourites WHERE deleted_at != 0 AND deleted_at < :maxDeletionTime")
	abstract suspend fun gc(maxDeletionTime: Long)

	/** TOOLS **/

	@Upsert
	abstract suspend fun upsert(entity: FavouriteEntity)

	@Transaction
	@RawQuery(observedEntities = [FavouriteEntity::class])
	protected abstract fun observeAllImpl(query: SupportSQLiteQuery): Flow<List<FavouriteManga>>

	@RawQuery
	protected abstract suspend fun findCoversImpl(query: SupportSQLiteQuery): List<Cover>

	@Query("UPDATE favourites SET deleted_at = :deletedAt WHERE manga_id = :mangaId")
	protected abstract suspend fun setDeletedAt(mangaId: Long, deletedAt: Long)

	@Query("UPDATE favourites SET deleted_at = :deletedAt WHERE manga_id = :mangaId AND category_id = :categoryId")
	protected abstract suspend fun setDeletedAt(categoryId: Long, mangaId: Long, deletedAt: Long)

	@Query("UPDATE favourites SET deleted_at = :deletedAt WHERE category_id = :categoryId AND deleted_at = 0")
	protected abstract suspend fun setDeletedAtAll(categoryId: Long, deletedAt: Long)

	private fun getOrderBy(sortOrder: ListSortOrder, pinned: List<Long>): String {
		val orderBy = getOrderBy(sortOrder)
		if (pinned.isEmpty()) {
			return orderBy
		}
		// pinned items first, in pin order, regardless of the selected sort
		val case = buildString {
			append("CASE favourites.manga_id")
			pinned.forEachIndexed { i, id -> append(" WHEN $id THEN $i") }
			append(" ELSE ${pinned.size} END")
		}
		return "$case, $orderBy"
	}

	private fun getOrderBy(sortOrder: ListSortOrder) = sortOrder.toOrderBy(
		dateAdded = "favourites.created_at",
		lastRead = "IFNULL((SELECT updated_at FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0)",
		progress = "IFNULL((SELECT percent FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0)",
	)

	override fun getCondition(option: ListFilterOption): String? = when (option) {
		ListFilterOption.Macro.COMPLETED -> "EXISTS(SELECT * FROM history WHERE history.manga_id = favourites.manga_id AND history.percent >= $PROGRESS_COMPLETED AND history.deleted_at = 0)"
		ListFilterOption.Macro.NEW_CHAPTERS -> "(SELECT chapters_new FROM tracks WHERE tracks.manga_id = favourites.manga_id) > 0"
		ListFilterOption.Macro.NSFW -> "manga.nsfw = 1"
		is ListFilterOption.Tag -> "EXISTS(SELECT * FROM manga_tags WHERE favourites.manga_id = manga_tags.manga_id AND tag_id = ${option.tagId})"
		ListFilterOption.Downloaded -> "EXISTS(SELECT * FROM local_index WHERE local_index.manga_id = favourites.manga_id)"
		is ListFilterOption.Source -> "manga.source = ${sqlEscapeString(option.mangaSource.name)}"
		is ListFilterOption.ExcludeSources -> if (option.sourceNames.isEmpty()) {
			"1"
		} else {
			"manga.source NOT IN (${option.sourceNames.joinToString(",") { sqlEscapeString(it) }})"
		}
		is ListFilterOption.State -> option.state?.let { "manga.state = ${sqlEscapeString(it.name)}" }
		else -> null
	}

	private companion object {
		const val SQL_IN_CHUNK_SIZE = 500
		const val DUMP_PAGE_SIZE = 200
	}
}
