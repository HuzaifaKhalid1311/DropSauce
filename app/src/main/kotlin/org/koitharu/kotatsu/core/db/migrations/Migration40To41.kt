package org.koitharu.kotatsu.core.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

class Migration40To41 : Migration(40, 41) {

	override fun migrate(db: SupportSQLiteDatabase) {
		db.execSQL("CREATE INDEX IF NOT EXISTS `index_history_deleted_at_updated_at` ON `history` (`deleted_at`, `updated_at`)")
		db.execSQL("CREATE INDEX IF NOT EXISTS `index_chapters_manga_id_index` ON `chapters` (`manga_id`, `index`)")
		db.execSQL("CREATE INDEX IF NOT EXISTS `index_chapters_manga_id_upload_date` ON `chapters` (`manga_id`, `upload_date`)")
		db.execSQL("CREATE INDEX IF NOT EXISTS `index_stats_started_at` ON `stats` (`started_at`)")
		db.execSQL("CREATE INDEX IF NOT EXISTS `index_scrobblings_manga_id_scrobbler` ON `scrobblings` (`manga_id`, `scrobbler`)")
		db.execSQL("CREATE INDEX IF NOT EXISTS `index_scrobblings_scrobbler_target_id` ON `scrobblings` (`scrobbler`, `target_id`)")
		db.execSQL("CREATE INDEX IF NOT EXISTS `index_manga_source` ON `manga` (`source`)")
		db.execSQL("CREATE INDEX IF NOT EXISTS `index_tracks_last_check_time` ON `tracks` (`last_check_time`)")
		db.execSQL("CREATE INDEX IF NOT EXISTS `index_tracks_chapters_new_last_chapter_date` ON `tracks` (`chapters_new`, `last_chapter_date`)")
		db.execSQL("CREATE INDEX IF NOT EXISTS `index_tags_source` ON `tags` (`source`)")

		db.execSQL("DROP INDEX IF EXISTS `index_manga_tags_manga_id`")
		db.execSQL("DROP INDEX IF EXISTS `index_favourites_manga_id`")
		db.execSQL("DROP INDEX IF EXISTS `index_bookmarks_manga_id`")
		db.execSQL("DROP INDEX IF EXISTS `index_suggestions_manga_id`")
	}
}
