package org.koitharu.kotatsu.backup.local.data

import android.content.Context
import androidx.core.content.edit
import androidx.room.withTransaction
import dagger.Reusable
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.collectIndexed
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.decodeToSequence
import kotlinx.serialization.json.encodeToStream
import kotlinx.serialization.serializer
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.backup.local.data.model.BackupIndex
import org.koitharu.kotatsu.backup.local.data.model.BackupPrimitive
import org.koitharu.kotatsu.backup.local.data.model.BookmarkBackup
import org.koitharu.kotatsu.backup.local.data.model.CategoryBackup
import org.koitharu.kotatsu.backup.local.data.model.ChapterBackup
import org.koitharu.kotatsu.backup.local.data.model.FavouriteBackup
import org.koitharu.kotatsu.backup.local.data.model.FeedBackup
import org.koitharu.kotatsu.backup.local.data.model.FeedLogBackup
import org.koitharu.kotatsu.backup.local.data.model.HistoryBackup
import org.koitharu.kotatsu.backup.local.data.model.MangaBackup
import org.koitharu.kotatsu.backup.local.data.model.MangaPrefsBackup
import org.koitharu.kotatsu.backup.local.data.model.MangaPrefsDataBackup
import org.koitharu.kotatsu.backup.local.data.model.MangaWithChaptersBackup
import org.koitharu.kotatsu.backup.local.data.model.ScrobblingBackup
import org.koitharu.kotatsu.backup.local.data.model.SourceSettingsBackup
import org.koitharu.kotatsu.backup.local.data.model.StatsBackup
import org.koitharu.kotatsu.backup.local.data.model.TrackBackup
import org.koitharu.kotatsu.backup.local.domain.BackupSection
import org.koitharu.kotatsu.backup.local.domain.BackupUtils
import org.koitharu.kotatsu.backup.local.domain.CustomCoverCodec
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.SourceSettings
import org.koitharu.kotatsu.core.util.CompositeResult
import org.koitharu.kotatsu.core.util.progress.Progress
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.reader.data.TapGridSettings
import org.koitharu.kotatsu.sync.data.db.SyncTriggers
import org.koitharu.kotatsu.sync.data.model.FeedKeys
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject

@Reusable
class LocalBackupRepository @Inject constructor(
	@ApplicationContext private val context: Context,
	private val database: MangaDatabase,
	private val settings: AppSettings,
	private val tapGridSettings: TapGridSettings,
	private val coverCodec: CustomCoverCodec,
) {

	private val json = Json {
		allowSpecialFloatingPointValues = true
		coerceInputValues = true
		encodeDefaults = true
		ignoreUnknownKeys = true
		useAlternativeNames = false
		classDiscriminator = "_t"
	}

	suspend fun createBackup(
		output: ZipOutputStream,
		progress: FlowCollector<Progress>?,
	) {
		val sections = BackupSection.entries
		progress?.emit(Progress.INDETERMINATE)
		var commonProgress = Progress(0, sections.size)
		for (section in sections) {
			when (section) {
				BackupSection.INDEX -> output.writeJsonArray(
					section = BackupSection.INDEX,
					data = flowOf(BackupIndex()),
					serializer = serializer(),
				)

				BackupSection.HISTORY -> output.writeJsonArray(
					section = BackupSection.HISTORY,
					data = database.getHistoryDao().dump().map(::HistoryBackup),
					serializer = serializer(),
				)

				BackupSection.CATEGORIES -> {
					val uids = database.getSyncDao().findRows(SyncTriggers.CATEGORIES).associate { it.pk to it.syncKey }
					output.writeJsonArray(
						section = BackupSection.CATEGORIES,
						data = database.getFavouriteCategoriesDao().findAll().asFlow().map {
							CategoryBackup(it, uids[it.categoryId.toString()])
						},
						serializer = serializer(),
					)
				}

				BackupSection.FAVOURITES -> output.writeJsonArray(
					section = BackupSection.FAVOURITES,
					data = database.getFavouritesDao().dump().map(::FavouriteBackup),
					serializer = serializer(),
				)

				BackupSection.BOOKMARKS -> output.writeJsonArray(
					section = BackupSection.BOOKMARKS,
					data = database.getBookmarksDao().dump().map { (manga, bookmarks) ->
						BookmarkBackup(manga, bookmarks)
					},
					serializer = serializer(),
				)

				BackupSection.SETTINGS -> output.writeJsonObject(
					section = BackupSection.SETTINGS,
					data = dumpAppSettings(),
					serializer = serializer(),
				)

				BackupSection.SETTINGS_READER_GRID -> output.writeJsonObject(
					section = BackupSection.SETTINGS_READER_GRID,
					data = dumpReaderGridSettings(),
					serializer = serializer(),
				)

				BackupSection.SOURCE_SETTINGS -> output.writeJsonArray(
					section = BackupSection.SOURCE_SETTINGS,
					data = dumpSourceSettings().asFlow(),
					serializer = serializer(),
				)

				BackupSection.SCROBBLING -> output.writeJsonArray(
					section = BackupSection.SCROBBLING,
					data = database.getScrobblingDao().dumpEnabled().map(::ScrobblingBackup),
					serializer = serializer(),
				)

				BackupSection.STATS -> output.writeJsonArray(
					section = BackupSection.STATS,
					data = database.getStatsDao().dumpEnabled().map(::StatsBackup),
					serializer = serializer(),
				)

				BackupSection.CHAPTERS -> output.writeJsonArray(
					section = BackupSection.CHAPTERS,
					data = dumpMangaChapters(),
					serializer = serializer(),
				)

				BackupSection.FEED -> output.writeJsonObject(
					section = BackupSection.FEED,
					data = dumpFeed(),
					serializer = serializer(),
				)

				BackupSection.MANGA_PREFS -> output.writeJsonArray(
					section = BackupSection.MANGA_PREFS,
					data = dumpMangaPrefs(),
					serializer = serializer(),
				)
			}
			progress?.emit(commonProgress)
			commonProgress++
		}
		progress?.emit(commonProgress)
	}

	suspend fun restoreBackup(
		input: ZipInputStream,
		sections: Set<BackupSection>,
		progress: FlowCollector<Progress>?,
	): CompositeResult {
		progress?.emit(Progress.INDETERMINATE)
		var commonProgress = Progress(0, sections.size)
		var entry = input.nextEntry
		var result = CompositeResult.EMPTY
		var backupCreatedAt = 0L
		while (entry != null) {
			val section = BackupSection.of(entry)
			if (section == BackupSection.INDEX) {
				backupCreatedAt = runCatchingCancellable {
					input.readJsonArray<BackupIndex>(serializer()).firstOrNull()?.createdAt ?: 0L
				}.getOrDefault(0L)
			}
			if (section in sections) {
				// A broken section (unreadable record, bad JSON) costs only itself, never the sections after it
				result += runCatchingCancellable {
					when (section) {
						BackupSection.INDEX -> CompositeResult.EMPTY

						BackupSection.HISTORY -> input.readJsonArray<HistoryBackup>(serializer()).restoreToDb {
							upsertMangaBackup(it.manga)
							getHistoryDao().upsert(it.toEntity())
							// Preserve the item's real last-read time so restoring an older backup
							// never makes old progress beat newer progress during Google Drive sync.
							getSyncDao().setVersion(
								SyncTriggers.HISTORY,
								it.mangaId.toString(),
								maxOf(it.updatedAt, it.createdAt),
								isDeleted = false,
							)
						}

						BackupSection.CATEGORIES -> input.readJsonArray<CategoryBackup>(serializer()).restoreToDb {
							getFavouriteCategoriesDao().upsert(it.toEntity())
							val pk = it.categoryId.toString()
							it.uid?.let { uid -> getSyncDao().setKey(SyncTriggers.CATEGORIES, pk, uid) }
							getSyncDao().setVersion(SyncTriggers.CATEGORIES, pk, it.createdAt, isDeleted = false)
						}

						BackupSection.FAVOURITES -> input.readJsonArray<FavouriteBackup>(serializer()).restoreToDb {
							upsertMangaBackup(it.manga)
							getFavouritesDao().upsert(it.toEntity())
							getSyncDao().setVersion(
								SyncTriggers.FAVOURITES,
								"${it.mangaId}:${it.categoryId}",
								it.createdAt,
								isDeleted = false,
							)
						}

						BackupSection.BOOKMARKS -> input.readJsonArray<BookmarkBackup>(serializer()).restoreToDb {
							upsertMangaBackup(it.manga)
							if (it.bookmarks.isNotEmpty()) {
								getBookmarksDao().upsert(it.bookmarks.map { b -> b.toEntity() })
								val syncDao = getSyncDao()
								for (b in it.bookmarks) {
									syncDao.setVersion(
										SyncTriggers.BOOKMARKS,
										"${b.mangaId}:${b.pageId}",
										b.createdAt,
										isDeleted = false,
									)
								}
							}
						}

						BackupSection.SETTINGS -> restoreAppSettings(input)
						BackupSection.SETTINGS_READER_GRID -> restoreReaderGridSettings(input)

						BackupSection.SOURCE_SETTINGS -> restoreSourceSettings(input)

						BackupSection.SCROBBLING -> input.readJsonArray<ScrobblingBackup>(serializer()).restoreToDb {
							getScrobblingDao().upsert(it.toEntity())
							getSyncDao().setVersion(
								SyncTriggers.SCROBBLINGS,
								"${it.scrobbler}:${it.id}:${it.mangaId}",
								backupCreatedAt,
								isDeleted = false,
							)
						}

						BackupSection.STATS -> input.readJsonArray<StatsBackup>(serializer()).restoreToDb {
							getStatsDao().upsert(it.toEntity())
							getSyncDao().setVersion(
								SyncTriggers.STATS,
								"${it.mangaId}:${it.startedAt}",
								it.startedAt + it.duration,
								isDeleted = false,
							)
						}

						BackupSection.CHAPTERS -> input.readJsonArray<MangaWithChaptersBackup>(serializer())
							.restoreEach { item ->
								database.withTransaction {
									database.upsertMangaBackup(item.manga)
									database.getChaptersDao().replaceAll(item.manga.id, item.chapters.map { it.toEntity() })
								}
							}

						BackupSection.FEED -> restoreFeed(input)

						BackupSection.MANGA_PREFS -> restoreMangaPrefs(input, backupCreatedAt)

						null -> CompositeResult.EMPTY
					}
				}.getOrElse { CompositeResult.EMPTY + Result.failure<Unit>(it) }
				progress?.emit(commonProgress)
				commonProgress++
			}
			input.closeEntry()
			entry = input.nextEntry
		}
		// Run after the whole archive is applied so favourites are already restored and the
		// emptiness check is accurate.
		if (BackupSection.CATEGORIES in sections) {
			removeEmptyReadLaterCategory()
		}
		progress?.emit(commonProgress)
		return result
	}

	private suspend fun <T> ZipOutputStream.writeJsonArray(
		section: BackupSection,
		data: Flow<T>,
		serializer: SerializationStrategy<T>,
	) {
		data.onStart {
			putNextEntry(ZipEntry(section.entryName))
			write("[")
		}.onCompletion { error ->
			if (error == null) {
				write("]")
			}
			closeEntry()
			flush()
		}.collectIndexed { index, value ->
			if (index > 0) {
				write(",")
			}
			json.encodeToStream(serializer, value, this)
		}
	}

	private fun <T> ZipOutputStream.writeJsonObject(
		section: BackupSection,
		data: T,
		serializer: SerializationStrategy<T>,
	) {
		putNextEntry(ZipEntry(section.entryName))
		try {
			json.encodeToStream(serializer, data, this)
		} finally {
			closeEntry()
			flush()
		}
	}

	private fun <T> InputStream.readJsonArray(
		serializer: DeserializationStrategy<T>,
	): Sequence<T> = json.decodeToSequence(this, serializer, DecodeSequenceMode.ARRAY_WRAPPED)

	private fun OutputStream.write(str: String) = write(str.toByteArray())

	private fun dumpAppSettings(): Map<String, BackupPrimitive> {
		return BackupUtils.portableSettings(settings.getAllValues()).mapNotNullToBackupValues()
	}

	private fun dumpReaderGridSettings(): Map<String, BackupPrimitive> {
		return tapGridSettings.getAllValues().mapNotNullToBackupValues()
	}

	private fun dumpSourceSettings(): List<SourceSettingsBackup> {
		val files = File(context.applicationInfo.dataDir, "shared_prefs").list().orEmpty()
			.map { it.removeSuffix(".xml") }
			.filter { SourceSettings.isSourcePrefsFile(it) }
			.sorted()
		return files.mapNotNull { file ->
			val map = context.getSharedPreferences(file, Context.MODE_PRIVATE).all.mapNotNullToBackupValues()
			if (map.isEmpty()) null else SourceSettingsBackup(source = file, values = map, file = file)
		}
	}

	private fun dumpMangaChapters(): Flow<MangaWithChaptersBackup> = flow {
		val mangaDao = database.getMangaDao()
		val chaptersDao = database.getChaptersDao()
		for (ids in chaptersDao.findLibraryMangaIds().asSequence().chunked(RESTORE_BATCH_SIZE)) {
			val mangaById = mangaDao.findByIds(ids)
			for (id in ids) {
				val manga = mangaById[id] ?: continue
				emit(MangaWithChaptersBackup(MangaBackup(manga), chaptersDao.findAll(id).map(::ChapterBackup)))
			}
		}
	}

	private suspend fun dumpFeed(): FeedBackup {
		val tracks = database.getTracksDao().findAllForSync()
		val logEntities = database.getTrackLogsDao().findAllForSync()
		val ids = HashSet<Long>(tracks.size + logEntities.size)
		for (t in tracks) ids.add(t.mangaId)
		for (l in logEntities) ids.add(l.mangaId)
		val mangaById = database.getMangaDao().findByIds(ids).mapValues { (_, entity) -> MangaBackup(entity) }
		return FeedBackup(
			tracks = tracks.mapNotNull { entity -> mangaById[entity.mangaId]?.let { TrackBackup(entity, it) } },
			logs = logEntities.mapNotNull { entity -> mangaById[entity.mangaId]?.let { FeedLogBackup(entity, it) } },
		)
	}

	private fun dumpMangaPrefs(): Flow<MangaPrefsBackup> = flow {
		val prefs = database.getPreferencesDao().findAll()
		if (prefs.isEmpty()) return@flow
		val mangaById = database.getMangaDao().findByIds(prefs.mapTo(HashSet(prefs.size)) { it.mangaId })
		for (entity in prefs) {
			val manga = mangaById[entity.mangaId] ?: continue
			val cover = coverCodec.read(entity.coverUrlOverride)
			emit(
				MangaPrefsBackup(
					manga = MangaBackup(manga),
					prefs = MangaPrefsDataBackup(
						entity = entity,
						coverData = cover?.data,
						coverFileExtension = cover?.extension,
					),
				),
			)
		}
	}

	private suspend fun restoreFeed(input: InputStream): CompositeResult {
		return runCatchingCancellable {
			val backup = json.decodeFromStream<FeedBackup>(input)
			val logsDao = database.getTrackLogsDao()
			// Local log ids are per-device autoincrement, so match by the stable cross-device
			// identity (manga id + chapters) to keep repeated restores from duplicating the feed.
			val existing = logsDao.findAllForSync()
				.mapTo(HashSet()) { FeedKeys.of(it.mangaId, it.chapterIds, it.chapters) }
			database.withTransaction {
				for (track in backup.tracks) {
					database.upsertMangaBackup(track.manga)
					database.getTracksDao().upsert(track.toEntity())
				}
				for (log in backup.logs) {
					if (!existing.add(FeedKeys.of(log.mangaId, log.chapterIds, log.chapters))) {
						continue
					}
					database.upsertMangaBackup(log.manga)
					val id = logsDao.insert(log.toEntity())
					database.getSyncDao().setVersion(SyncTriggers.FEED, id.toString(), log.createdAt, isDeleted = false)
				}
			}
		}.let { CompositeResult.EMPTY + it }
	}

	private suspend fun restoreMangaPrefs(input: InputStream, backupCreatedAt: Long): CompositeResult =
		input.readJsonArray<MangaPrefsBackup>(serializer()).restoreEach { item ->
			val prefs = item.prefs
			val currentCover = database.getPreferencesDao().find(prefs.mangaId)?.coverUrlOverride
			val resolvedCover = when {
				prefs.coverData != null -> coverCodec.materialize(
					mangaId = prefs.mangaId,
					coverData = prefs.coverData,
					coverFileExtension = prefs.coverFileExtension,
					previousUrl = currentCover,
				) ?: currentCover

				// A local file path from another device is unusable here — keep what we have.
				coverCodec.isPortableCoverUrl(prefs.coverUrlOverride) -> prefs.coverUrlOverride
				else -> currentCover
			}
			database.withTransaction {
				database.upsertMangaBackup(item.manga)
				database.getPreferencesDao().upsert(prefs.toEntity(resolvedCover))
				database.getSyncDao().setVersion(
					SyncTriggers.MANGA_PREFS,
					prefs.mangaId.toString(),
					backupCreatedAt,
					isDeleted = false,
				)
			}
		}

	// The built-in "Read later" category is pre-populated on DB creation and dumped into every
	// backup (even when empty), so a restore always brings it back. An empty read-later carries no
	// data worth keeping, so drop it after restore; a populated one is left untouched.
	private suspend fun removeEmptyReadLaterCategory() {
		runCatchingCancellable {
			val readLaterTitle = context.getString(R.string.read_later)
			val dao = database.getFavouriteCategoriesDao()
			val readLater = dao.findAll().firstOrNull { it.title == readLaterTitle } ?: return
			if (database.getFavouritesDao().findAll(readLater.categoryId.toLong()).isEmpty()) {
				dao.delete(readLater.categoryId.toLong())
				// Keep the category's backup timestamp so restoring an old backup with an empty
				// "Read later" never deletes a newer populated one on Google Drive.
				database.getSyncDao().setVersion(
					SyncTriggers.CATEGORIES,
					readLater.categoryId.toString(),
					readLater.createdAt,
					isDeleted = false,
				)
			}
		}
	}

	private suspend fun MangaDatabase.upsertMangaBackup(manga: MangaBackup) {
		val tags = manga.tags.map { it.toEntity() }
		if (tags.isNotEmpty()) {
			getTagsDao().upsert(tags)
		}
		getMangaDao().upsert(manga.toEntity(), tags)
	}

	private suspend inline fun <T> Sequence<T>.restoreToDb(
		crossinline block: suspend MangaDatabase.(T) -> Unit,
	): CompositeResult {
		var acc = CompositeResult.EMPTY
		val chunk = ArrayList<T>(RESTORE_BATCH_SIZE)
		// Records are decoded one by one: a record that can't be read ends this section, keeping what came before it
		val decoded = runCatchingCancellable {
			for (item in this) {
				chunk.add(item)
				if (chunk.size >= RESTORE_BATCH_SIZE) {
					acc += chunk.restoreBatchToDb(block)
					chunk.clear()
				}
			}
		}
		if (chunk.isNotEmpty()) {
			acc += chunk.restoreBatchToDb(block)
			chunk.clear()
		}
		return acc + decoded
	}

	private suspend inline fun <T> List<T>.restoreBatchToDb(
		crossinline block: suspend MangaDatabase.(T) -> Unit,
	): CompositeResult {
		val batchResult = runCatchingCancellable {
			database.withTransaction {
				for (item in this@restoreBatchToDb) {
					database.block(item)
				}
			}
		}
		if (batchResult.isSuccess) {
			var acc = CompositeResult.EMPTY
			repeat(size) { acc += Result.success(Unit) }
			return acc
		}
		var acc = CompositeResult.EMPTY
		for (item in this) {
			acc += runCatchingCancellable { database.withTransaction { database.block(item) } }
		}
		return acc
	}

	private suspend inline fun <T> Sequence<T>.restoreEach(
		crossinline block: suspend (T) -> Unit,
	): CompositeResult {
		var acc = CompositeResult.EMPTY
		// Records are decoded one by one: a record that can't be read ends this section, keeping what came before it
		val decoded = runCatchingCancellable {
			for (item in this) {
				acc += runCatchingCancellable { block(item) }
			}
		}
		return acc + decoded
	}

	private fun restoreAppSettings(input: InputStream): CompositeResult {
		return runCatchingCancellable {
			val map = json.decodeFromString<Map<String, BackupPrimitive>>(input.readBytes().decodeToString())
			settings.upsertAll(BackupUtils.portableSettings(map.toRawMap()))
		}.let { CompositeResult.EMPTY + it }
	}

	private fun restoreReaderGridSettings(input: InputStream): CompositeResult {
		return runCatchingCancellable {
			val map = json.decodeFromString<Map<String, BackupPrimitive>>(input.readBytes().decodeToString())
			tapGridSettings.upsertAll(map.toRawMap())
		}.let { CompositeResult.EMPTY + it }
	}

	private suspend fun restoreSourceSettings(input: InputStream): CompositeResult =
		input.readJsonArray<SourceSettingsBackup>(serializer()).restoreEach { entry ->
			val prefsName = entry.file?.takeIf { SourceSettings.isSourcePrefsFile(it) }
				?: SourceSettings.getStorageName(entry.source)
			val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
			prefs.edit {
				entry.values.forEach { (key, primitive) ->
					when (primitive) {
						is BackupPrimitive.StringValue -> putString(key, primitive.value)
						is BackupPrimitive.BoolValue -> putBoolean(key, primitive.value)
						is BackupPrimitive.IntValue -> putInt(key, primitive.value)
						is BackupPrimitive.LongValue -> putLong(key, primitive.value)
						is BackupPrimitive.FloatValue -> putFloat(key, primitive.value)
						is BackupPrimitive.StringSetValue -> putStringSet(key, primitive.value)
					}
				}
			}
		}

	private fun Map<String, *>.mapNotNullToBackupValues(): Map<String, BackupPrimitive> {
		val out = LinkedHashMap<String, BackupPrimitive>(size)
		for ((key, value) in this) {
			BackupPrimitive.of(value)?.let { out[key] = it }
		}
		return out
	}

	private fun Map<String, BackupPrimitive>.toRawMap(): Map<String, Any?> {
		val out = LinkedHashMap<String, Any?>(size)
		for ((key, value) in this) {
			out[key] = value.rawValue()
		}
		return out
	}

	private companion object {
		const val RESTORE_BATCH_SIZE = 100
	}
}
