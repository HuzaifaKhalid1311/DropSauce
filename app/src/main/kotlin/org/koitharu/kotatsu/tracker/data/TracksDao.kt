package org.koitharu.kotatsu.tracker.data

import android.database.DatabaseUtils
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow
import org.koitharu.kotatsu.core.db.MangaQueryBuilder
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.local.data.index.LocalMangaIndexEntity

@Dao
abstract class TracksDao : MangaQueryBuilder.ConditionCallback {

	@Transaction
	@Query("SELECT * FROM tracks ORDER BY last_check_time ASC LIMIT :limit OFFSET :offset")
	abstract suspend fun findAll(offset: Int, limit: Int): List<TrackWithManga>

	/**
	 * Rows eligible for a new-chapters check. Deliberately narrower than [findAll]: track rows are
	 * also kept alive for feed display/sync (see the track_logs pin in TrackingRepository), and those
	 * pinned rows must NOT be checked — otherwise manga from untracked categories keep updating.
	 *
	 * The smart-update rules (`skip*`) are part of this query on purpose: filtering in Kotlin after
	 * LIMIT would let skipped rows sit at the head of the `last_check_time ASC` queue forever and
	 * starve everything else out of the batch.
	 */
	@Transaction
	@Query(
		"SELECT * FROM tracks WHERE " +
			"((:trackHistory AND manga_id IN (SELECT manga_id FROM history WHERE deleted_at = 0)) " +
			"OR (:trackFavourites AND manga_id IN (SELECT DISTINCT manga_id FROM favourites WHERE deleted_at = 0 " +
			"AND category_id IN (SELECT category_id FROM favourite_categories WHERE (`track` = 1 OR download_new_chapters = 1) AND deleted_at = 0)))) " +
			"AND (NOT :skipCompleted OR manga_id NOT IN (SELECT manga_id FROM manga WHERE state = 'FINISHED')) " +
			"AND (NOT :skipUnstarted OR manga_id IN (SELECT manga_id FROM history WHERE deleted_at = 0 AND percent > 0)) " +
			"AND (NOT :skipUnread OR IFNULL(chapters_new, 0) = 0) " +
			"ORDER BY last_check_time ASC LIMIT :limit OFFSET :offset",
	)
	abstract suspend fun findAllForChecking(
		trackHistory: Boolean,
		trackFavourites: Boolean,
		skipCompleted: Boolean,
		skipUnstarted: Boolean,
		skipUnread: Boolean,
		offset: Int,
		limit: Int,
	): List<TrackWithManga>

	@Transaction
	@Query("SELECT * FROM tracks ORDER BY last_check_time DESC")
	abstract fun observeAll(): Flow<List<TrackWithManga>>

	@Query("SELECT manga_id FROM tracks")
	abstract suspend fun findAllIds(): LongArray

	/** All track rows — used by cloud sync (the "feed"). */
	@Query("SELECT * FROM tracks")
	abstract suspend fun findAllForSync(): List<TrackEntity>

	@Query("SELECT * FROM tracks WHERE manga_id = :mangaId")
	abstract suspend fun find(mangaId: Long): TrackEntity?

	@Query(
		"SELECT (" +
			"(:trackHistory AND EXISTS(SELECT 1 FROM history WHERE manga_id = :mangaId AND deleted_at = 0)) " +
			"OR (:trackFavourites AND EXISTS(SELECT 1 FROM favourites WHERE manga_id = :mangaId AND deleted_at = 0 " +
			"AND category_id IN (SELECT category_id FROM favourite_categories WHERE (`track` = 1 OR download_new_chapters = 1) AND deleted_at = 0)))" +
			")",
	)
	abstract suspend fun isTrackEligible(
		mangaId: Long,
		trackHistory: Boolean,
		trackFavourites: Boolean,
	): Boolean

	@Query("SELECT EXISTS(SELECT 1 FROM track_logs WHERE manga_id = :mangaId)")
	abstract suspend fun hasTrackLogs(mangaId: Long): Boolean

	@Query("SELECT * FROM tracks WHERE manga_id IN (:mangaIds)")
	protected abstract suspend fun findByIdsRaw(mangaIds: Collection<Long>): List<TrackEntity>

	suspend fun findByIds(mangaIds: Collection<Long>): Map<Long, TrackEntity> {
		if (mangaIds.isEmpty()) return emptyMap()
		val result = HashMap<Long, TrackEntity>(mangaIds.size)
		for (chunk in mangaIds.chunked(SQL_IN_CHUNK_SIZE)) {
			for (entity in findByIdsRaw(chunk)) {
				result[entity.mangaId] = entity
			}
		}
		return result
	}

	@Query("SELECT IFNULL(chapters_new,0) FROM tracks WHERE manga_id = :mangaId")
	abstract suspend fun findNewChapters(mangaId: Long): Int

	@Query("SELECT manga_id, IFNULL(chapters_new, 0) AS chapters_new FROM tracks WHERE manga_id IN (:mangaIds)")
	protected abstract suspend fun findNewChaptersRaw(mangaIds: Collection<Long>): List<MangaNewChapters>

	suspend fun findNewChaptersMap(mangaIds: Collection<Long>): Map<Long, Int> {
		if (mangaIds.isEmpty()) return emptyMap()
		val result = HashMap<Long, Int>(mangaIds.size)
		for (chunk in mangaIds.chunked(SQL_IN_CHUNK_SIZE)) {
			for (row in findNewChaptersRaw(chunk)) {
				result[row.mangaId] = row.newChapters
			}
		}
		return result
	}

	data class MangaNewChapters(
		@ColumnInfo(name = "manga_id") val mangaId: Long,
		@ColumnInfo(name = "chapters_new") val newChapters: Int,
	)

	@Query("SELECT IFNULL(MAX(last_check_time), 0) FROM tracks")
	abstract fun observeLastCheckTime(): Flow<Long>

	@Query("SELECT IFNULL(chapters_new, 0) FROM tracks WHERE manga_id = :mangaId")
	abstract fun observeNewChapters(mangaId: Long): Flow<Int>

	@Query("SELECT IFNULL(SUM(chapters_new), 0) FROM tracks")
	abstract fun observeNewChaptersSum(): Flow<Int>

	@Transaction
	@Query("SELECT * FROM tracks WHERE chapters_new > 0 ORDER BY last_chapter_date DESC")
	abstract fun observeUpdatedManga(): Flow<List<MangaWithTrack>>

	fun observeUpdatedManga(
		limit: Int,
		filterOptions: Set<ListFilterOption>,
	): Flow<List<MangaWithTrack>> = observeMangaImpl(
		MangaQueryBuilder("tracks", this)
			.where("chapters_new > 0")
			.filters(filterOptions)
			.limit(limit)
			.orderBy("last_chapter_date DESC")
			.build(),
	)

	fun observeAllTracks(
		limit: Int,
		filterOptions: Set<ListFilterOption>,
	): Flow<List<MangaWithTrack>> = observeMangaImpl(
		MangaQueryBuilder("tracks", this)
			.filters(filterOptions)
			.limit(limit)
			.orderBy("last_chapter_date DESC")
			.build(),
	)

	@Query("DELETE FROM tracks")
	abstract suspend fun clear()

	@Query("UPDATE tracks SET chapters_new = 0")
	abstract suspend fun clearCounters()

	@Query("UPDATE tracks SET chapters_new = 0 WHERE manga_id = :mangaId")
	abstract suspend fun clearCounter(mangaId: Long)

	@Query("UPDATE tracks SET chapters_new = :count WHERE manga_id = :mangaId")
	abstract suspend fun setCounter(mangaId: Long, count: Int)

	@Query("DELETE FROM tracks WHERE manga_id = :mangaId")
	abstract suspend fun delete(mangaId: Long)

	@Query("DELETE FROM tracks WHERE manga_id NOT IN (SELECT manga_id FROM history WHERE history.deleted_at = 0 UNION SELECT manga_id FROM favourites WHERE favourites.deleted_at = 0 AND category_id IN (SELECT category_id FROM favourite_categories WHERE favourite_categories.deleted_at = 0 AND (`track` = 1 OR download_new_chapters = 1)) UNION SELECT manga_id FROM track_logs)")
	abstract suspend fun gc()

	@Upsert
	abstract suspend fun upsert(entity: TrackEntity)

	@Transaction
	@RawQuery(observedEntities = [TrackEntity::class, LocalMangaIndexEntity::class])
	protected abstract fun observeMangaImpl(query: SupportSQLiteQuery): Flow<List<MangaWithTrack>>

	override fun getCondition(option: ListFilterOption): String? = when (option) {
		ListFilterOption.Downloaded -> "EXISTS(SELECT * FROM local_index WHERE local_index.manga_id = tracks.manga_id)"
		ListFilterOption.Macro.FAVORITE -> "EXISTS(SELECT * FROM favourites WHERE favourites.manga_id = tracks.manga_id AND favourites.deleted_at = 0 AND EXISTS(SELECT 1 FROM favourite_categories WHERE favourite_categories.category_id = favourites.category_id AND favourite_categories.deleted_at = 0))"
		is ListFilterOption.Favorite -> "EXISTS(SELECT * FROM favourites WHERE favourites.manga_id = tracks.manga_id AND favourites.category_id = ${option.category.id} AND favourites.deleted_at = 0)"
		is ListFilterOption.Tag -> "EXISTS(SELECT * FROM manga_tags WHERE manga_tags.manga_id = tracks.manga_id AND tag_id = ${option.tagId})"
		ListFilterOption.Macro.NSFW -> "(SELECT nsfw FROM manga WHERE manga.manga_id = tracks.manga_id) = 1"
		is ListFilterOption.State -> option.state?.let {
			"(SELECT state FROM manga WHERE manga.manga_id = tracks.manga_id) = ${DatabaseUtils.sqlEscapeString(it.name)}"
		}

		is ListFilterOption.Source -> {
			"(SELECT source FROM manga WHERE manga.manga_id = tracks.manga_id) = ${DatabaseUtils.sqlEscapeString(option.mangaSource.name)}"
		}

		is ListFilterOption.ExcludeSources -> if (option.sourceNames.isEmpty()) {
			"1"
		} else {
			"(SELECT source FROM manga WHERE manga.manga_id = tracks.manga_id) NOT IN (${option.sourceNames.joinToString(",") { DatabaseUtils.sqlEscapeString(it) }})"
		}

		else -> null
	}

	private companion object {
		const val SQL_IN_CHUNK_SIZE = 500
	}
}
