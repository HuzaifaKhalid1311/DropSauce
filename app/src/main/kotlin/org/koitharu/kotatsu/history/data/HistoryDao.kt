package org.koitharu.kotatsu.history.data

import android.database.DatabaseUtils.sqlEscapeString
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.isActive
import org.koitharu.kotatsu.core.db.MangaQueryBuilder
import org.koitharu.kotatsu.core.db.TABLE_HISTORY
import org.koitharu.kotatsu.core.db.toSqlCondition
import org.koitharu.kotatsu.core.db.entity.MangaEntity
import org.koitharu.kotatsu.core.db.entity.MangaTagsEntity
import org.koitharu.kotatsu.core.db.entity.MangaWithTags
import org.koitharu.kotatsu.core.db.entity.TagEntity
import org.koitharu.kotatsu.favourites.data.FavouriteCategoryEntity
import org.koitharu.kotatsu.favourites.data.FavouriteEntity
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.list.domain.ReadingProgress.Companion.PROGRESS_COMPLETED
import org.koitharu.kotatsu.list.domain.toOrderBy
import org.koitharu.kotatsu.local.data.index.LocalMangaIndexEntity

@Dao
abstract class HistoryDao : MangaQueryBuilder.ConditionCallback {

	@Transaction
	@Query("SELECT * FROM history WHERE deleted_at = 0 ORDER BY updated_at DESC LIMIT :limit OFFSET :offset")
	abstract suspend fun findAll(offset: Int, limit: Int): List<HistoryWithManga>

	@Transaction
	@Query("SELECT manga.* FROM history LEFT JOIN manga ON manga.manga_id = history.manga_id WHERE history.deleted_at = 0 AND (manga.title LIKE :query OR manga.alt_title LIKE :query) LIMIT :limit")
	abstract suspend fun searchByTitle(query: String, limit: Int): List<MangaWithTags>

	@Transaction
	@Query("SELECT manga.* FROM history LEFT JOIN manga ON manga.manga_id = history.manga_id WHERE history.deleted_at = 0 AND (manga.author LIKE :query) LIMIT :limit")
	abstract suspend fun searchByAuthor(query: String, limit: Int): List<MangaWithTags>

	@Transaction
	@Query("SELECT manga.* FROM history LEFT JOIN manga ON manga.manga_id = history.manga_id WHERE history.deleted_at = 0 AND EXISTS(SELECT 1 FROM tags LEFT JOIN manga_tags ON manga_tags.tag_id = tags.tag_id WHERE manga_tags.manga_id = manga.manga_id AND tags.title LIKE :query) LIMIT :limit")
	abstract suspend fun searchByTag(query: String, limit: Int): List<MangaWithTags>

	@Transaction
	@Query("SELECT * FROM history WHERE deleted_at = 0 ORDER BY updated_at DESC LIMIT :limit")
	abstract fun observeAll(limit: Int): Flow<List<HistoryWithManga>>

	fun observeIndex(order: ListSortOrder, filterOptions: Set<ListFilterOption>): Flow<List<HistoryIndexRow>> = observeIndexImpl(
		MangaQueryBuilder(TABLE_HISTORY, this)
			.select("history.manga_id, history.updated_at")
			.join("LEFT JOIN manga ON history.manga_id = manga.manga_id")
			.where("history.deleted_at = 0")
			.filters(filterOptions)
			.orderBy(
				orderBy = order.toOrderBy(
					dateAdded = "history.created_at",
					lastRead = "history.updated_at",
					progress = "history.percent",
				),
			)
			.build(),
	)

	@Query("SELECT manga_id FROM history WHERE deleted_at = 0")
	abstract suspend fun findAllIds(): LongArray

	/** Manga actually started, i.e. with reading progress above zero. */
	@Query("SELECT manga_id FROM history WHERE deleted_at = 0 AND percent > 0")
	abstract suspend fun findStartedIds(): LongArray

	@Query(
		"""SELECT tags.* FROM tags
		LEFT JOIN manga_tags ON tags.tag_id = manga_tags.tag_id
		INNER JOIN history ON history.manga_id = manga_tags.manga_id
		WHERE history.deleted_at = 0
		GROUP BY manga_tags.tag_id 
		ORDER BY COUNT(manga_tags.manga_id) DESC 
		LIMIT :limit""",
	)
	abstract suspend fun findPopularTags(limit: Int): List<TagEntity>

	@Query("SELECT manga.source AS count FROM history LEFT JOIN manga ON manga.manga_id = history.manga_id WHERE history.deleted_at = 0 GROUP BY manga.source ORDER BY COUNT(manga.source) DESC LIMIT :limit")
	abstract suspend fun findPopularSources(limit: Int): List<String>

	@Query("SELECT * FROM history WHERE manga_id = :id AND deleted_at = 0")
	abstract suspend fun find(id: Long): HistoryEntity?

	@Query("SELECT * FROM history WHERE manga_id = :id")
	abstract suspend fun findIncludingDeleted(id: Long): HistoryEntity?

	@Query("SELECT * FROM history WHERE manga_id = :id AND deleted_at = 0")
	abstract fun observe(id: Long): Flow<HistoryEntity?>

	data class HistoryProgress(
		@ColumnInfo(name = "manga_id") val mangaId: Long,
		@ColumnInfo(name = "percent") val percent: Float,
		@ColumnInfo(name = "chapters") val chaptersCount: Int,
	)

	data class HistoryChapterId(
		@ColumnInfo(name = "manga_id") val mangaId: Long,
		@ColumnInfo(name = "chapter_id") val chapterId: Long,
	)

	data class HistoryLastRead(
		@ColumnInfo(name = "manga_id") val mangaId: Long,
		@ColumnInfo(name = "updated_at") val updatedAt: Long,
		@ColumnInfo(name = "number") val chapterNumber: Float?,
		@ColumnInfo(name = "name") val chapterName: String?,
		@ColumnInfo(name = "chapters") val chaptersCount: Int,
		@ColumnInfo(name = "percent") val percent: Float,
	)

	@Query(
		"SELECT h.manga_id, h.updated_at, c.number, c.name, h.chapters, h.percent " +
			"FROM history h LEFT JOIN chapters c ON c.manga_id = h.manga_id AND c.chapter_id = h.chapter_id " +
			"WHERE h.manga_id IN (:mangaIds) AND h.deleted_at = 0",
	)
	protected abstract suspend fun findLastReadRaw(mangaIds: Collection<Long>): List<HistoryLastRead>

	suspend fun findLastReadMap(mangaIds: Collection<Long>): Map<Long, HistoryLastRead> {
		if (mangaIds.isEmpty()) return emptyMap()
		val result = HashMap<Long, HistoryLastRead>(mangaIds.size)
		for (chunk in mangaIds.chunked(SQL_IN_CHUNK_SIZE)) {
			for (row in findLastReadRaw(chunk)) {
				result[row.mangaId] = row
			}
		}
		return result
	}

	@Query(
		"SELECT h.manga_id, h.updated_at, c.number, c.name, h.chapters, h.percent " +
			"FROM history h LEFT JOIN chapters c ON c.manga_id = h.manga_id AND c.chapter_id = h.chapter_id " +
			"WHERE h.manga_id = :mangaId AND h.deleted_at = 0",
	)
	abstract suspend fun findLastRead(mangaId: Long): HistoryLastRead?

	@Query("SELECT manga_id, percent, chapters FROM history WHERE manga_id IN (:mangaIds) AND deleted_at = 0")
	protected abstract suspend fun findProgressRaw(mangaIds: Collection<Long>): List<HistoryProgress>

	suspend fun findProgressMap(mangaIds: Collection<Long>): Map<Long, HistoryProgress> {
		if (mangaIds.isEmpty()) return emptyMap()
		val result = HashMap<Long, HistoryProgress>(mangaIds.size)
		for (chunk in mangaIds.chunked(SQL_IN_CHUNK_SIZE)) {
			for (row in findProgressRaw(chunk)) {
				result[row.mangaId] = row
			}
		}
		return result
	}

	@Query("SELECT manga_id, chapter_id FROM history WHERE manga_id IN (:mangaIds) AND deleted_at = 0")
	protected abstract suspend fun findChapterIdsRaw(mangaIds: Collection<Long>): List<HistoryChapterId>

	suspend fun findChapterIds(mangaIds: Collection<Long>): Map<Long, Long> {
		if (mangaIds.isEmpty()) return emptyMap()
		val result = HashMap<Long, Long>(mangaIds.size)
		for (chunk in mangaIds.chunked(SQL_IN_CHUNK_SIZE)) {
			for (row in findChapterIdsRaw(chunk)) {
				result[row.mangaId] = row.chapterId
			}
		}
		return result
	}

	@Query("SELECT manga_id, chapter_id FROM history WHERE manga_id IN (:mangaIds) AND deleted_at = 0 ORDER BY manga_id ASC")
	protected abstract fun observeChapterIdsRaw(mangaIds: Collection<Long>): Flow<List<HistoryChapterId>>

	fun observeChapterIds(mangaIds: Collection<Long>): Flow<List<HistoryChapterId>> {
		if (mangaIds.isEmpty()) return flowOf(emptyList())
		if (mangaIds.size <= SQL_IN_CHUNK_SIZE) return observeChapterIdsRaw(mangaIds)
		val flows = mangaIds.chunked(SQL_IN_CHUNK_SIZE).map { observeChapterIdsRaw(it) }
		return combine(flows) { arrays -> arrays.flatMap { it } }
	}

	@Transaction
	@Query("SELECT * FROM history WHERE deleted_at = 0 ORDER BY manga_id ASC LIMIT :limit")
	protected abstract suspend fun findDumpFirst(limit: Int): List<HistoryWithManga>

	@Transaction
	@Query("SELECT * FROM history WHERE deleted_at = 0 AND manga_id > :lastMangaId ORDER BY manga_id ASC LIMIT :limit")
	protected abstract suspend fun findDumpAfter(lastMangaId: Long, limit: Int): List<HistoryWithManga>

	fun dump(): Flow<HistoryWithManga> = flow {
		val window = DUMP_PAGE_SIZE
		var list = findDumpFirst(window)
		while (currentCoroutineContext().isActive && list.isNotEmpty()) {
			list.forEach { emit(it) }
			if (list.size < window) {
				break
			}
			list = findDumpAfter(list.last().history.mangaId, window)
		}
	}

	@Insert(onConflict = OnConflictStrategy.IGNORE)
	abstract suspend fun insert(entity: HistoryEntity): Long

	/** All rows INCLUDING soft-deleted tombstones — used by cloud sync to propagate deletions. */
	@Query("SELECT * FROM history")
	abstract suspend fun findAllForSync(): List<HistoryEntity>

	/**
	 * Writes the entity verbatim, preserving [HistoryEntity.deletedAt]. Unlike [upsert], which
	 * routes through [update] and resets `deleted_at = 0`, this is used by cloud sync so an
	 * incoming tombstone stays a tombstone.
	 */
	@Upsert
	abstract suspend fun upsertForSync(entity: HistoryEntity)

	@Query(
		"UPDATE history SET page = :page, chapter_id = :chapterId, scroll = :scroll, percent = :percent, updated_at = :updatedAt, chapters = :chapters, deleted_at = 0 WHERE manga_id = :mangaId",
	)
	abstract suspend fun update(
		mangaId: Long,
		page: Int,
		chapterId: Long,
		scroll: Float,
		percent: Float,
		chapters: Int,
		updatedAt: Long,
	): Int

	/** Moves the position within the chapter already saved; 0 rows = that chapter isn't the saved one. */
	@Query(
		"UPDATE history SET page = :page, scroll = :scroll, percent = :percent, updated_at = :updatedAt WHERE manga_id = :mangaId AND chapter_id = :chapterId AND deleted_at = 0",
	)
	abstract suspend fun updatePosition(
		mangaId: Long,
		chapterId: Long,
		page: Int,
		scroll: Float,
		percent: Float,
		updatedAt: Long,
	): Int

	suspend fun delete(mangaId: Long) = setDeletedAt(mangaId, System.currentTimeMillis())

	suspend fun recover(mangaId: Long) = setDeletedAt(mangaId, 0L)

	@Query("DELETE FROM history WHERE deleted_at != 0 AND deleted_at < :maxDeletionTime")
	abstract suspend fun gc(maxDeletionTime: Long)

	suspend fun deleteAfter(minDate: Long) = setDeletedAtAfter(minDate, System.currentTimeMillis())

	suspend fun deleteNotFavorite() = setDeletedAtNotFavorite(System.currentTimeMillis())

	suspend fun clear() = setDeletedAtAfter(0L, System.currentTimeMillis())

	suspend fun update(entity: HistoryEntity) = update(
		mangaId = entity.mangaId,
		page = entity.page,
		chapterId = entity.chapterId,
		scroll = entity.scroll,
		percent = entity.percent,
		chapters = entity.chaptersCount,
		updatedAt = entity.updatedAt,
	)

	@Transaction
	open suspend fun upsert(entity: HistoryEntity): Boolean {
		return if (update(entity) == 0) {
			insert(entity)
			true
		} else false
	}

	@Transaction
	open suspend fun upsert(entities: Iterable<HistoryEntity>) {
		for (e in entities) {
			if (update(e) == 0) {
				insert(e)
			}
		}
	}

	@Query("UPDATE history SET deleted_at = :deletedAt WHERE manga_id = :mangaId")
	protected abstract suspend fun setDeletedAt(mangaId: Long, deletedAt: Long)

	@Query("UPDATE history SET deleted_at = :deletedAt WHERE created_at >= :minDate AND deleted_at = 0")
	protected abstract suspend fun setDeletedAtAfter(minDate: Long, deletedAt: Long)

	@Query("UPDATE history SET deleted_at = :deletedAt WHERE deleted_at = 0 AND NOT EXISTS(SELECT * FROM favourites WHERE history.manga_id = favourites.manga_id AND favourites.deleted_at = 0 AND EXISTS(SELECT 1 FROM favourite_categories WHERE favourite_categories.category_id = favourites.category_id AND favourite_categories.deleted_at = 0))")
	protected abstract suspend fun setDeletedAtNotFavorite(deletedAt: Long)

	@RawQuery(observedEntities = [HistoryEntity::class, MangaEntity::class, MangaTagsEntity::class, TagEntity::class, FavouriteEntity::class, FavouriteCategoryEntity::class, LocalMangaIndexEntity::class])
	protected abstract fun observeIndexImpl(query: SupportSQLiteQuery): Flow<List<HistoryIndexRow>>

	override fun getCondition(option: ListFilterOption): String? = when (option) {
		is ListFilterOption.Favorite -> "EXISTS(SELECT * FROM favourites WHERE history.manga_id = favourites.manga_id AND category_id = ${option.category.id} AND favourites.deleted_at = 0)"
		ListFilterOption.Macro.COMPLETED -> "percent >= $PROGRESS_COMPLETED"
		ListFilterOption.Macro.NEW_CHAPTERS -> "(SELECT chapters_new FROM tracks WHERE tracks.manga_id = history.manga_id) > 0"
		ListFilterOption.Macro.FAVORITE -> "EXISTS(SELECT * FROM favourites WHERE history.manga_id = favourites.manga_id AND favourites.deleted_at = 0 AND EXISTS(SELECT 1 FROM favourite_categories WHERE favourite_categories.category_id = favourites.category_id AND favourite_categories.deleted_at = 0))"
		ListFilterOption.Macro.NSFW -> "manga.nsfw = 1"
		is ListFilterOption.Tag -> "EXISTS(SELECT * FROM manga_tags WHERE history.manga_id = manga_tags.manga_id AND tag_id = ${option.tagId})"
		ListFilterOption.Downloaded -> "EXISTS(SELECT * FROM local_index WHERE local_index.manga_id = history.manga_id)"
		is ListFilterOption.Source -> "manga.source = ${sqlEscapeString(option.mangaSource.name)}"
		is ListFilterOption.ExcludeSources -> if (option.sourceNames.isEmpty()) {
			"1"
		} else {
			"manga.source NOT IN (${option.sourceNames.joinToString(",") { sqlEscapeString(it) }})"
		}
		is ListFilterOption.State -> option.state?.let { "manga.state = ${sqlEscapeString(it.name)}" }
		is ListFilterOption.ContentKind -> option.toSqlCondition()
		else -> null
	}

	private companion object {
		const val SQL_IN_CHUNK_SIZE = 500
		const val DUMP_PAGE_SIZE = 200
	}
}
