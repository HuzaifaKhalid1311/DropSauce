package org.koitharu.kotatsu.core.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.core.content.contentValuesOf
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Updates a library saved by an older version. 39 is the oldest version whose schema file was kept. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {

	@get:Rule
	val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), MangaDatabase::class.java)

	private val context = InstrumentationRegistry.getInstrumentation().targetContext

	private val library = listOf(
		"manga" to contentValuesOf(
			"manga_id" to 1L, "title" to "Title", "url" to "/title", "public_url" to "https://example.org/title",
			"rating" to 0.5f, "nsfw" to 0, "cover_url" to "", "source" to "MIHON_1", "details_updated_at" to 5L,
		),
		"tags" to contentValuesOf("tag_id" to 2L, "title" to "Action", "key" to "action", "source" to "MIHON_1", "pinned" to 0),
		"manga_tags" to contentValuesOf("manga_id" to 1L, "tag_id" to 2L),
		"chapters" to contentValuesOf(
			"chapter_id" to 3L, "manga_id" to 1L, "name" to "Chapter", "number" to 1f, "volume" to 0, "url" to "/1",
			"upload_date" to 6L, "source" to "MIHON_1", "`index`" to 0,
		),
		"favourite_categories" to contentValuesOf(
			"category_id" to 4, "created_at" to 7L, "sort_key" to 1, "title" to "Reading", "`order`" to "NEWEST",
			"track" to 1, "download_new_chapters" to 0, "show_in_lib" to 1, "deleted_at" to 0L,
		),
		"favourites" to contentValuesOf(
			"manga_id" to 1L, "category_id" to 4L, "sort_key" to 1, "pinned" to 1, "created_at" to 8L, "deleted_at" to 0L,
		),
		"history" to contentValuesOf(
			"manga_id" to 1L, "created_at" to 9L, "updated_at" to 10L, "chapter_id" to 3L, "page" to 11, "scroll" to 0.25f,
			"percent" to 0.5f, "deleted_at" to 0L, "chapters" to 1,
		),
		"bookmarks" to contentValuesOf(
			"manga_id" to 1L, "page_id" to 12L, "chapter_id" to 3L, "page" to 4, "scroll" to 0, "image" to "",
			"created_at" to 13L, "percent" to 0.5f,
		),
		"scrobblings" to contentValuesOf(
			"scrobbler" to 2, "id" to 14, "manga_id" to 1L, "target_id" to 15L, "status" to "READING", "chapter" to 1,
			"rating" to 0.8f,
		),
		"stats" to contentValuesOf("manga_id" to 1L, "started_at" to 16L, "duration" to 17L, "pages" to 18, "chapters" to 1),
		"preferences" to contentValuesOf(
			"manga_id" to 1L, "mode" to 1, "cf_brightness" to 0f, "cf_contrast" to 0f, "cf_invert" to 0,
			"cf_grayscale" to 0, "cf_book" to 0, "title_override" to "My title", "merge_scanlators" to 0,
		),
		"tracks" to contentValuesOf(
			"manga_id" to 1L, "last_chapter_id" to 3L, "chapters_new" to 1, "last_check_time" to 19L,
			"last_chapter_date" to 6L, "last_result" to 1,
		),
		"track_logs" to contentValuesOf(
			"id" to 20L, "manga_id" to 1L, "chapters" to "Chapter", "chapter_ids" to "3", "created_at" to 21L, "unread" to 1,
		),
	)

	@Test
	fun libraryFromVersion39Survives() {
		val old = helper.createDatabase(DB_NAME, 39)
		// Left behind by an old version: must be replaced by today's trigger
		old.execSQL("CREATE TRIGGER sync_history_ins AFTER INSERT ON history BEGIN DELETE FROM sync_prefs; END")
		for ((table, row) in library) {
			old.insert(table, SQLiteDatabase.CONFLICT_ABORT, row)
		}
		val rowsBefore = old.dumpLibrary()
		old.close()

		helper.runMigrationsAndValidate(DB_NAME, DATABASE_VERSION, true, *getDatabaseMigrations(context)).close()

		val updated = open(DB_NAME)
		val fresh = open(null)
		try {
			val db = updated.openHelper.writableDatabase
			assertEquals(rowsBefore, db.dumpLibrary())
			assertEquals(fresh.openHelper.writableDatabase.syncTriggers(), db.syncTriggers())
		} finally {
			updated.close()
			fresh.close()
		}
	}

	private fun open(name: String?) = (
		name?.let { Room.databaseBuilder(context, MangaDatabase::class.java, it) }
			?: Room.inMemoryDatabaseBuilder(context, MangaDatabase::class.java)
		).addMigrations(*getDatabaseMigrations(context))
		.addCallback(DatabasePrePopulateCallback(context.resources))
		.build()

	private fun SupportSQLiteDatabase.dumpLibrary() = library.associate { (table, row) ->
		table to dump("SELECT * FROM $table", row)
	}

	private fun SupportSQLiteDatabase.dump(sql: String, expected: ContentValues) = query(sql).use { c ->
		assertEquals(1, c.count)
		c.moveToFirst()
		c.columnNames.sorted().associateWith { c.getString(c.getColumnIndexOrThrow(it)) }.also { row ->
			for (column in expected.keySet()) {
				checkNotNull(row[column.trim('`')]) { "$column is empty" }
			}
		}
	}

	private fun SupportSQLiteDatabase.syncTriggers() =
		query("SELECT name, sql FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'sync%' ORDER BY name").use { c ->
			buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1)) }
		}

	private companion object {
		const val DB_NAME = "migration-test"
	}
}
