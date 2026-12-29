package org.koitharu.kotatsu.backup.local.data

import android.content.Context
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koitharu.kotatsu.backup.local.domain.BackupSection
import org.koitharu.kotatsu.backup.local.domain.CustomCoverCodec
import org.koitharu.kotatsu.bookmarks.data.BookmarkEntity
import org.koitharu.kotatsu.core.db.DatabasePrePopulateCallback
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.db.entity.ChapterEntity
import org.koitharu.kotatsu.core.db.entity.MangaEntity
import org.koitharu.kotatsu.core.db.entity.MangaPrefsEntity
import org.koitharu.kotatsu.core.db.entity.TagEntity
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.CompositeResult
import org.koitharu.kotatsu.favourites.data.FavouriteCategoryEntity
import org.koitharu.kotatsu.favourites.data.FavouriteEntity
import org.koitharu.kotatsu.history.data.HistoryEntity
import org.koitharu.kotatsu.reader.data.TapGridSettings
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblingEntity
import org.koitharu.kotatsu.stats.data.StatsEntity
import org.koitharu.kotatsu.tracker.data.TrackEntity
import org.koitharu.kotatsu.tracker.data.TrackLogEntity
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Clears the settings of the app it runs in: only for an emulator without anything to lose. */
@RunWith(AndroidJUnit4::class)
class LocalBackupRepositoryTest {

	private val instrumentation = InstrumentationRegistry.getInstrumentation()
	private val context = instrumentation.targetContext
	private val prefs = PreferenceManager.getDefaultSharedPreferences(context)
	private val sourcePrefs = context.getSharedPreferences("source_123", Context.MODE_PRIVATE)
	private val databases = ArrayList<MangaDatabase>()

	@Before
	fun clearSettings() {
		prefs.edit(commit = true) { clear() }
		sourcePrefs.edit(commit = true) { clear() }
	}

	@After
	fun closeDatabases() {
		databases.forEach { it.close() }
		clearSettings()
	}

	@Test
	fun roundTripKeepsTheLibrary() = runTest {
		// Backups read 200 rows at a time
		for (count in listOf(0, 1, 200, 201)) {
			val original = newDatabase().fill(count)
			val restored = newDatabase()
			val result = restored.restore(original.backup())
			assertTrue(result.failures.toString(), result.isAllSuccess)
			// A "Read later" category without titles is dropped on purpose
			if (count > 0) assertSameLibrary(original, restored)
		}
	}

	@Test
	fun roundTripKeepsTheSettings() = runTest {
		prefs.edit(commit = true) {
			putString("text", "value")
			putBoolean("flag", true)
			putInt("int", 1)
			putLong("long", Long.MAX_VALUE)
			putFloat("float", 0.5f)
			putStringSet("set", setOf("a", "b"))
		}
		sourcePrefs.edit(commit = true) { putString("quality", "high") }
		val expected = prefs.all.toMap()
		val file = newDatabase().backup()
		clearSettings()

		newDatabase().restore(file)

		assertEquals(expected, prefs.all.filterKeys { it in expected })
		assertEquals(mapOf("quality" to "high"), sourcePrefs.all)
	}

	@Test
	fun secretsStayOutOfTheFile() = runTest {
		prefs.edit(commit = true) {
			AppSettings.SENSITIVE_BACKUP_KEYS.forEach { putString(it, "secret of $it") }
		}
		val sections = ZipInputStream(newDatabase().backup().inputStream()).use { zip ->
			generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes().decodeToString() }
		}
		assertEquals(BackupSection.entries.map { it.entryName }.toSet(), sections.keys)
		for ((name, text) in sections) {
			assertFalse("a secret is in $name", "secret of" in text)
			for (key in AppSettings.SENSITIVE_BACKUP_KEYS) {
				assertFalse("$key is in $name", "\"$key\"" in text)
			}
		}
	}

	@Test
	fun backupFrom130Restores() = runTest {
		val restored = newDatabase()
		// F-Droid only accepts a zip inside a folder named test
		val result = restored.restore(instrumentation.context.assets.open("test/dropsauce_1.3.0.bk.zip").use(InputStream::readBytes))
		assertTrue(result.failures.toString(), result.isAllSuccess)
		assertSameLibrary(newDatabase().fill(3), restored)
		assertEquals("value", prefs.getString("text", null))
		assertEquals("high", sourcePrefs.getString("quality", null))
	}

	@Test
	fun brokenFileLeavesTheLibraryAlone() = runTest {
		val library = newDatabase().fill(3)
		val before = library.dump()
		val file = library.backup()
		val cutOff = listOf(1, 2, 3).map { file.copyOf(file.size * it / 4) }
		for (broken in cutOff + listOf(ByteArray(0), "not a backup".encodeToByteArray())) {
			runCatching { library.restore(broken) }
			assertEquals(before, library.dump())
		}
		// In the middle of the first list
		assertTrue(runCatching { newDatabase().restore(file.copyOf(300)) }.getOrNull()?.isAllSuccess != true)
	}

	private fun newDatabase(): MangaDatabase = Room.inMemoryDatabaseBuilder(context, MangaDatabase::class.java)
		.addCallback(DatabasePrePopulateCallback(context.resources))
		.build()
		.also { databases += it }

	private fun repository(database: MangaDatabase) = LocalBackupRepository(
		context, database, AppSettings(context), TapGridSettings(context), CustomCoverCodec(context),
	)

	private suspend fun MangaDatabase.backup(): ByteArray = ByteArrayOutputStream().also { stream ->
		ZipOutputStream(stream).use { repository(this).createBackup(it, null) }
	}.toByteArray()

	private suspend fun MangaDatabase.restore(file: ByteArray): CompositeResult =
		ZipInputStream(file.inputStream()).use { repository(this).restoreBackup(it, BackupSection.entries.toSet(), null) }

	/** The same made-up library every time, so it can be compared with the one in the saved 1.3.0 backup. */
	private suspend fun MangaDatabase.fill(count: Int) = apply {
		val readLater = getFavouriteCategoriesDao().findAll().single()
		getFavouriteCategoriesDao().upsert(readLater.copy(createdAt = 1L))
		getFavouriteCategoriesDao().upsert(
			FavouriteCategoryEntity(2, 2L, 2, "Reading", "NEWEST", track = true, downloadNewChapters = true, isVisibleInLibrary = false, deletedAt = 0L),
		)
		val tag = TagEntity(1L, "Action", "action", "MIHON_123", false)
		getTagsDao().upsert(listOf(tag))
		for (i in 1..count) {
			val id = i.toLong()
			getMangaDao().upsert(
				MangaEntity(
					id, "Title $i", "Other $i", "/$i", "https://example.org/$i", 0.5f, false, "SAFE", "https://example.org/$i.jpg",
					null, "ONGOING", "Author", "About \"$i\"\n第${i}巻", "MIHON_123", "Source", 3L,
				),
				listOf(tag),
			)
			getChaptersDao().replaceAll(
				id,
				List(2) { ChapterEntity(id * 10 + it, id, "Chapter $it", it + 1f, 0, "/$i/$it", null, 4L, null, "MIHON_123", it) },
			)
			getFavouritesDao().upsert(FavouriteEntity(id, 2 - id % 2, i, i == 1, 5L, 0L))
			getHistoryDao().upsert(HistoryEntity(id, 6L, 7L, id * 10 + 1, 8, -120f, 0.75f, 0L, 2))
			getStatsDao().upsert(StatsEntity(id, 9L, 10L, 11, 1))
			getScrobblingDao().upsert(ScrobblingEntity(2, i, id, id + 1000L, "READING", 2, "Comment", 0.9f))
			getBookmarksDao().upsert(
				listOf(
					BookmarkEntity(id, id * 100, id * 10, 1, 0, "https://example.org/page.jpg", 12L, 0.5f),
					BookmarkEntity(id, id * 100 + 1, id * 10, 2, 40, "", 13L, 0.6f),
				),
			)
			getTracksDao().upsert(TrackEntity(id, id * 10 + 1, 1, 14L, 4L, TrackEntity.RESULT_HAS_UPDATE, null))
			getTrackLogsDao().insert(TrackLogEntity(id, id, "Chapter 1", "${id * 10 + 1}", 15L, true))
			getPreferencesDao().upsert(
				MangaPrefsEntity(id, 1, 0.1f, 0.2f, true, false, false, "My $i", "https://example.org/c.jpg", "My text", "SAFE", false, "[null]"),
			)
		}
	}

	private fun assertSameLibrary(expected: MangaDatabase, actual: MangaDatabase) {
		val actualTables = actual.dump()
		for ((table, rows) in expected.dump()) {
			assertEquals(table, rows, actualTables[table])
		}
	}

	private fun MangaDatabase.dump(): Map<String, List<String>> = TABLES.associateWith { table ->
		openHelper.readableDatabase.query("SELECT * FROM $table").use { c ->
			buildList {
				while (c.moveToNext()) {
					add((0 until c.columnCount).joinToString { "${c.getColumnName(it)}=${c.getString(it)}" })
				}
			}.sorted()
		}
	}

	private companion object {
		val TABLES = listOf(
			"manga", "tags", "manga_tags", "chapters", "favourite_categories", "favourites", "history", "bookmarks",
			"scrobblings", "stats", "tracks", "track_logs", "preferences",
		)
	}
}
