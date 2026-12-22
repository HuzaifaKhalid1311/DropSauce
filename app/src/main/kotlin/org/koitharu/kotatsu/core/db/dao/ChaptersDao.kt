package org.koitharu.kotatsu.core.db.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import org.koitharu.kotatsu.core.db.entity.ChapterEntity

@Dao
abstract class ChaptersDao {

	@Query("SELECT * FROM chapters WHERE manga_id = :mangaId ORDER BY `index` ASC")
	abstract suspend fun findAll(mangaId: Long): List<ChapterEntity>

	@Query("SELECT * FROM chapters WHERE manga_id IN (:mangaIds) ORDER BY manga_id, `index` ASC")
	protected abstract suspend fun findAllByMangaIdsRaw(mangaIds: Collection<Long>): List<ChapterEntity>

	suspend fun findAllByMangaIds(mangaIds: Collection<Long>): Map<Long, List<ChapterEntity>> {
		if (mangaIds.isEmpty()) return emptyMap()
		val result = HashMap<Long, MutableList<ChapterEntity>>(mangaIds.size)
		for (chunk in mangaIds.chunked(SQL_IN_CHUNK_SIZE)) {
			for (entity in findAllByMangaIdsRaw(chunk)) {
				result.getOrPut(entity.mangaId) { ArrayList() }.add(entity)
			}
		}
		return result
	}

	data class ChapterIndexRow(
		@ColumnInfo(name = "manga_id") val mangaId: Long,
		@ColumnInfo(name = "chapter_id") val chapterId: Long,
		@ColumnInfo(name = "index") val index: Int,
	)

	@Query("SELECT manga_id, chapter_id, `index` FROM chapters WHERE manga_id IN (:mangaIds) AND chapter_id IN (:chapterIds)")
	protected abstract suspend fun findIndicesRaw(
		mangaIds: Collection<Long>,
		chapterIds: Collection<Long>,
	): List<ChapterIndexRow>

	suspend fun findIndices(
		mangaIds: Collection<Long>,
		chapterIds: Collection<Long>,
	): Map<Long, Map<Long, Int>> {
		if (mangaIds.isEmpty() || chapterIds.isEmpty()) return emptyMap()
		val result = HashMap<Long, MutableMap<Long, Int>>(mangaIds.size)
		for (mangaChunk in mangaIds.chunked(SQL_PAIR_IN_CHUNK_SIZE)) {
			for (chapterChunk in chapterIds.chunked(SQL_PAIR_IN_CHUNK_SIZE)) {
				for (row in findIndicesRaw(mangaChunk, chapterChunk)) {
					result.getOrPut(row.mangaId) { HashMap() }[row.chapterId] = row.index
				}
			}
		}
		return result
	}

	// The table caches every opened manga; only history and favourites are worth a backup
	@Query("SELECT DISTINCT manga_id FROM chapters WHERE manga_id IN (SELECT manga_id FROM history WHERE deleted_at = 0 UNION SELECT manga_id FROM favourites WHERE deleted_at = 0)")
	abstract suspend fun findLibraryMangaIds(): List<Long>

	@Query("SELECT COUNT(*) FROM chapters WHERE manga_id = :mangaId")
	abstract suspend fun count(mangaId: Long): Int

	data class ChapterCount(
		@ColumnInfo(name = "manga_id") val mangaId: Long,
		@ColumnInfo(name = "total") val total: Int,
	)

	@Query("SELECT manga_id, MAX(total) AS total FROM (SELECT manga_id, COUNT(*) AS total FROM chapters WHERE manga_id IN (:mangaIds) GROUP BY manga_id, branch) GROUP BY manga_id")
	protected abstract suspend fun findCountsRaw(mangaIds: Collection<Long>): List<ChapterCount>

	/** Chapters of each manga's longest branch, so the same chapter from two scanlators isn't counted twice. */
	suspend fun findCounts(mangaIds: Collection<Long>): Map<Long, Int> = mangaIds
		.chunked(SQL_PAIR_IN_CHUNK_SIZE)
		.flatMap { findCountsRaw(it) }
		.associate { it.mangaId to it.total }

	@Query("DELETE FROM chapters WHERE manga_id = :mangaId")
	abstract suspend fun deleteAll(mangaId: Long)

	@Query("DELETE FROM chapters WHERE manga_id NOT IN (SELECT manga_id FROM history WHERE deleted_at = 0) AND manga_id NOT IN (SELECT manga_id FROM favourites WHERE deleted_at = 0)")
	abstract suspend fun gc()

	@Transaction
	open suspend fun replaceAll(mangaId: Long, entities: Collection<ChapterEntity>) {
		deleteAll(mangaId)
		insert(entities)
	}

	@Insert(onConflict = OnConflictStrategy.REPLACE)
	protected abstract suspend fun insert(entities: Collection<ChapterEntity>)

	private companion object {
		const val SQL_IN_CHUNK_SIZE = 500
		// Two IN clauses in one query: 450 + 450 <= 999 SQLite bind-parameter limit.
		const val SQL_PAIR_IN_CHUNK_SIZE = 450
	}
}
