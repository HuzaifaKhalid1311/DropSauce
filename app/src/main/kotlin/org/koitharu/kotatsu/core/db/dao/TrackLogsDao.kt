package org.koitharu.kotatsu.core.db.dao

import android.database.DatabaseUtils
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow
import org.koitharu.kotatsu.core.db.MangaQueryBuilder
import org.koitharu.kotatsu.core.db.entity.MangaEntity
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.local.data.index.LocalMangaIndexEntity
import org.koitharu.kotatsu.tracker.data.TrackLogEntity
import org.koitharu.kotatsu.tracker.data.TrackLogWithManga

data class FeedIndexRow(
	val id: Long,
	val mangaId: Long,
	val createdAt: Long,
	val source: String,
	val unread: Boolean,
	val chapterIds: String?,
	val names: String?,
)

@Dao
abstract class TrackLogsDao : MangaQueryBuilder.ConditionCallback {

	fun observeIndex(filterOptions: Set<ListFilterOption>): Flow<List<FeedIndexRow>> {
		// Only the unread filter needs chapter data before a row comes into view.
		val chapters = if (ListFilterOption.Unread in filterOptions) {
			"chapter_ids AS chapterIds, chapters AS names"
		} else {
			"NULL AS chapterIds, NULL AS names"
		}
		return observeIndexImpl(
			MangaQueryBuilder("track_logs", this)
				.select("id, manga_id AS mangaId, created_at AS createdAt, unread, $chapters, " +
					"(SELECT source FROM manga WHERE manga.manga_id = track_logs.manga_id) AS source")
				.filters(filterOptions)
				.orderBy("created_at DESC, id DESC")
				.build(),
		)
	}

	@Transaction
	@Query("SELECT * FROM track_logs WHERE id IN (:ids)")
	abstract suspend fun findRows(ids: List<Long>): List<TrackLogWithManga>

	@Query("DELETE FROM track_logs")
	abstract suspend fun clear()

	/** All visible feed rows, used by cloud sync. */
	@Query("SELECT * FROM track_logs")
	abstract suspend fun findAllForSync(): List<TrackLogEntity>

	@Query("SELECT DISTINCT manga_id FROM track_logs")
	abstract suspend fun findMangaIds(): LongArray

	@Query("SELECT DISTINCT manga_id FROM track_logs WHERE unread = 1")
	abstract suspend fun findUnreadMangaIds(): LongArray

	@Query("SELECT DISTINCT manga_id FROM track_logs WHERE id IN (:ids)")
	abstract suspend fun findMangaIdsByLogIds(ids: Collection<Long>): LongArray

	@Insert(onConflict = OnConflictStrategy.REPLACE)
	abstract suspend fun insert(entity: TrackLogEntity): Long

	@Insert(onConflict = OnConflictStrategy.REPLACE)
	abstract suspend fun insertAll(entities: List<TrackLogEntity>)

	@Query("DELETE FROM track_logs WHERE id = :id")
	abstract suspend fun delete(id: Long)

	@Query("SELECT * FROM track_logs WHERE unread = 0")
	abstract suspend fun findReadLogs(): List<TrackLogEntity>

	@Query("DELETE FROM track_logs WHERE unread = 0")
	abstract suspend fun clearRead()

	@Query("SELECT * FROM track_logs WHERE id = :id")
	abstract suspend fun findById(id: Long): TrackLogEntity?

	@Query("UPDATE track_logs SET unread = 0 WHERE manga_id = :mangaId AND unread = 1")
	abstract suspend fun markAsRead(mangaId: Long)

	@Query("SELECT id FROM track_logs WHERE manga_id = :mangaId AND unread = 1")
	abstract suspend fun findUnreadIds(mangaId: Long): LongArray

	@Query("SELECT * FROM track_logs WHERE manga_id = :mangaId AND unread = 1")
	abstract suspend fun findUnreadByManga(mangaId: Long): List<TrackLogEntity>

	@Query("UPDATE track_logs SET unread = 0 WHERE id = :id")
	abstract suspend fun markLogAsRead(id: Long)

	@Query("UPDATE track_logs SET unread = 1 WHERE id IN (:ids)")
	abstract suspend fun markUnread(ids: Collection<Long>)

	@Query("DELETE FROM track_logs WHERE manga_id NOT IN (SELECT manga_id FROM tracks)")
	abstract suspend fun gc()

	@Query("DELETE FROM track_logs WHERE id IN (SELECT id FROM track_logs ORDER BY created_at DESC LIMIT -1 OFFSET :size)")
	abstract suspend fun trim(size: Int)

	@Query("SELECT COUNT(*) FROM track_logs")
	abstract suspend fun count(): Int

	@Query("SELECT COUNT(*) FROM track_logs")
	abstract fun observeCount(): Flow<Int>

	@Query("SELECT COUNT(*) FROM track_logs WHERE unread = 1")
	abstract fun observeUnreadCount(): Flow<Int>

	@RawQuery(observedEntities = [TrackLogEntity::class, LocalMangaIndexEntity::class, MangaEntity::class])
	protected abstract fun observeIndexImpl(query: SupportSQLiteQuery): Flow<List<FeedIndexRow>>

	override fun getCondition(option: ListFilterOption): String? = when (option) {
		ListFilterOption.Downloaded -> "EXISTS(SELECT * FROM local_index WHERE local_index.manga_id = track_logs.manga_id)"
		ListFilterOption.Unread -> "track_logs.unread = 1"
		ListFilterOption.Macro.FAVORITE -> "EXISTS(SELECT * FROM favourites WHERE favourites.manga_id = track_logs.manga_id AND favourites.deleted_at = 0 AND EXISTS(SELECT 1 FROM favourite_categories WHERE favourite_categories.category_id = favourites.category_id AND favourite_categories.deleted_at = 0))"
		is ListFilterOption.Favorite -> "EXISTS(SELECT * FROM favourites WHERE favourites.manga_id = track_logs.manga_id AND favourites.category_id = ${option.category.id} AND favourites.deleted_at = 0)"
		is ListFilterOption.Tag -> "EXISTS(SELECT * FROM manga_tags WHERE manga_tags.manga_id = track_logs.manga_id AND tag_id = ${option.tagId})"
		ListFilterOption.Macro.NSFW -> "(SELECT nsfw FROM manga WHERE manga.manga_id = track_logs.manga_id) = 1"
		is ListFilterOption.State -> option.state?.let {
			"(SELECT state FROM manga WHERE manga.manga_id = track_logs.manga_id) = ${DatabaseUtils.sqlEscapeString(it.name)}"
		}

		is ListFilterOption.Source -> {
			"(SELECT source FROM manga WHERE manga.manga_id = track_logs.manga_id) = ${DatabaseUtils.sqlEscapeString(option.mangaSource.name)}"
		}

		is ListFilterOption.ExcludeSources -> if (option.sourceNames.isEmpty()) {
			"1"
		} else {
			"(SELECT source FROM manga WHERE manga.manga_id = track_logs.manga_id) NOT IN (${option.sourceNames.joinToString(",") { DatabaseUtils.sqlEscapeString(it) }})"
		}

		else -> null
	}
}
