package org.koitharu.kotatsu.scrobbling.common.data

import androidx.room.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive

@Dao
abstract class ScrobblingDao {

	@Query("SELECT * FROM scrobblings WHERE scrobbler = :scrobbler AND manga_id = :mangaId")
	abstract suspend fun find(scrobbler: Int, mangaId: Long): ScrobblingEntity?

	@Query("SELECT * FROM scrobblings WHERE scrobbler = :scrobbler AND manga_id = :mangaId")
	abstract fun observe(scrobbler: Int, mangaId: Long): Flow<ScrobblingEntity?>

	@Query("SELECT * FROM scrobblings WHERE scrobbler = :scrobbler")
	abstract fun observe(scrobbler: Int): Flow<List<ScrobblingEntity>>

	@Query("SELECT * FROM scrobblings WHERE manga_id = :mangaId")
	abstract suspend fun findAll(mangaId: Long): List<ScrobblingEntity>

	/**
	 * Other manga linked to the very same remote entry on the same tracker — a definite duplicate,
	 * whatever the titles happen to look like. Mirrors mihon's `track_dupes` CTE.
	 */
	@Query(
		"SELECT DISTINCT s2.manga_id FROM scrobblings s1 " +
			"INNER JOIN scrobblings s2 ON s1.scrobbler = s2.scrobbler " +
			"AND s1.target_id = s2.target_id AND s1.manga_id != s2.manga_id " +
			"WHERE s1.manga_id = :mangaId",
	)
	abstract suspend fun findLinkedMangaIds(mangaId: Long): LongArray

	@Query("SELECT manga_id FROM scrobblings WHERE scrobbler = :scrobbler")
	abstract suspend fun findMangaIds(scrobbler: Int): LongArray

	@Query("SELECT * FROM scrobblings WHERE scrobbler = :scrobbler")
	abstract suspend fun findAllOf(scrobbler: Int): List<ScrobblingEntity>

	/** The library title already linked to [targetId], so bulk linking never ties two titles to one entry. */
	@Query("SELECT manga_id FROM scrobblings WHERE scrobbler = :scrobbler AND target_id = :targetId LIMIT 1")
	abstract suspend fun findMangaIdByTarget(scrobbler: Int, targetId: Long): Long?

	@Query("SELECT COUNT(*) FROM scrobblings WHERE scrobbler = :scrobbler AND target_id = :targetId AND manga_id != :mangaId")
	abstract suspend fun countOtherLinks(scrobbler: Int, targetId: Long, mangaId: Long): Int

	@Upsert
	abstract suspend fun upsert(entity: ScrobblingEntity)

	@Query("DELETE FROM scrobblings WHERE scrobbler = :scrobbler AND manga_id = :mangaId")
	abstract suspend fun delete(scrobbler: Int, mangaId: Long)

	protected class ScrobblingDumpRow(
		@ColumnInfo(name = "rowid") val rowId: Long,
		@Embedded val entity: ScrobblingEntity,
	)

	@Query("SELECT rowid, scrobblings.* FROM scrobblings WHERE rowid > :lastRowId ORDER BY rowid ASC LIMIT :limit")
	protected abstract suspend fun findDumpAfter(lastRowId: Long, limit: Int): List<ScrobblingDumpRow>

	fun dumpEnabled(): Flow<ScrobblingEntity> = flow {
		val window = DUMP_PAGE_SIZE
		var lastRowId = 0L
		while (currentCoroutineContext().isActive) {
			val list = findDumpAfter(lastRowId, window)
			if (list.isEmpty()) {
				break
			}
			for (row in list) {
				emit(row.entity)
			}
			if (list.size < window) {
				break
			}
			lastRowId = list.last().rowId
		}
	}

	private companion object {
		const val DUMP_PAGE_SIZE = 200
	}
}
