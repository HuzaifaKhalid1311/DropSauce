package org.koitharu.kotatsu.bookmarks.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import org.koitharu.kotatsu.bookmarks.domain.PDF_HIGHLIGHT_PREFIX
import org.koitharu.kotatsu.core.db.entity.MangaWithTags

@Dao
abstract class BookmarksDao {

	@Query("SELECT * FROM bookmarks WHERE page_id = :pageId")
	abstract suspend fun find(pageId: Long): BookmarkEntity?

	// PDF highlights keep their page index in `page` too; these two are about page bookmarks only
	@Query("SELECT * FROM bookmarks WHERE manga_id = :mangaId AND chapter_id = :chapterId AND page = :page AND image NOT LIKE '$PDF_HIGHLIGHT_PREFIX%' ORDER BY percent")
	abstract fun observe(mangaId: Long, chapterId: Long, page: Int): Flow<BookmarkEntity?>

	@Query("SELECT * FROM bookmarks WHERE manga_id = :mangaId")
	abstract suspend fun findAll(mangaId: Long): List<BookmarkEntity>

	@Query("SELECT * FROM bookmarks WHERE manga_id = :mangaId ORDER BY percent")
	abstract fun observe(mangaId: Long): Flow<List<BookmarkEntity>>

	@Transaction
	@Query(
		"SELECT * FROM manga JOIN bookmarks ON bookmarks.manga_id = manga.manga_id ORDER BY percent",
	)
	abstract fun observe(): Flow<Map<MangaWithTags, List<BookmarkEntity>>>

	@Insert
	abstract suspend fun insert(entity: BookmarkEntity)

	@Delete
	abstract suspend fun delete(entity: BookmarkEntity)

	@Query("DELETE FROM bookmarks WHERE page_id = :pageId")
	abstract suspend fun delete(pageId: Long): Int

	@Query("DELETE FROM bookmarks WHERE manga_id = :mangaId")
	abstract suspend fun deleteAll(mangaId: Long): Int

	@Query("DELETE FROM bookmarks WHERE manga_id = :mangaId AND chapter_id = :chapterId AND page = :page AND image NOT LIKE '$PDF_HIGHLIGHT_PREFIX%'")
	abstract suspend fun delete(mangaId: Long, chapterId: Long, page: Int): Int

	@Upsert
	abstract suspend fun upsert(bookmarks: Collection<BookmarkEntity>)

	@Query("SELECT DISTINCT manga_id FROM bookmarks ORDER BY manga_id ASC LIMIT :limit")
	protected abstract suspend fun findDumpMangaIdsFirst(limit: Int): LongArray

	@Query("SELECT DISTINCT manga_id FROM bookmarks WHERE manga_id > :lastMangaId ORDER BY manga_id ASC LIMIT :limit")
	protected abstract suspend fun findDumpMangaIdsAfter(lastMangaId: Long, limit: Int): LongArray

	@Transaction
	@Query("SELECT * FROM manga JOIN bookmarks ON bookmarks.manga_id = manga.manga_id WHERE bookmarks.manga_id IN (:mangaIds) ORDER BY bookmarks.percent")
	protected abstract suspend fun findDumpByMangaIds(mangaIds: Collection<Long>): Map<MangaWithTags, List<BookmarkEntity>>

	fun dump(): Flow<Pair<MangaWithTags, List<BookmarkEntity>>> = flow {
		val window = DUMP_PAGE_SIZE
		var ids = findDumpMangaIdsFirst(window)
		while (currentCoroutineContext().isActive && ids.isNotEmpty()) {
			val map = findDumpByMangaIds(ids.toList())
			map.forEach { emit(it.key to it.value) }
			if (ids.size < window) {
				break
			}
			ids = findDumpMangaIdsAfter(ids.last(), window)
		}
	}

	private companion object {
		const val DUMP_PAGE_SIZE = 200
	}
}
