package org.koitharu.kotatsu.local.data.index

import android.content.Context
import androidx.core.content.edit
import androidx.room.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.local.data.LocalMangaRepository
import org.koitharu.kotatsu.local.data.input.LocalMangaParser
import org.koitharu.kotatsu.local.domain.model.LocalManga
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import java.io.File
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

@Singleton
class LocalMangaIndex @Inject constructor(
	private val mangaDataRepository: MangaDataRepository,
	private val db: MangaDatabase,
	@ApplicationContext context: Context,
	private val localMangaRepositoryProvider: Provider<LocalMangaRepository>,
) : FlowCollector<LocalManga?> {

	private val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
	private val mutex = Mutex()

	private var currentVersion: Int
		get() = prefs.getInt(KEY_VERSION, 0)
		set(value) = prefs.edit { putInt(KEY_VERSION, value) }

	override suspend fun emit(value: LocalManga?) {
		if (value != null) {
			put(value)
		}
	}

	suspend fun update() = mutex.withLock {
		val items = localMangaRepositoryProvider.get()
			.getRawListAsFlow()
			.toList()
		db.withTransaction {
			val dao = db.getLocalMangaIndexDao()
			dao.clear()
			for (item in items) {
				if (item.file.exists() && LocalMangaParser(item.file).hasChapters()) {
					upsert(item)
				}
			}
		}
		currentVersion = VERSION
	}

	suspend fun updateIfRequired() {
		if (isUpdateRequired()) {
			update()
		}
	}

	suspend fun get(mangaId: Long, withDetails: Boolean): LocalManga? {
		updateIfRequired()
		var path = db.getLocalMangaIndexDao().findPath(mangaId)
		if (path == null && mutex.isLocked) { // wait for updating complete
			path = mutex.withLock { db.getLocalMangaIndexDao().findPath(mangaId) }
		}
		if (path == null) {
			return null
		}
		val file = File(path)
		if (!file.exists() || !isValidSavedEntry(file)) { // deleted or emptied outside the app
			db.getLocalMangaIndexDao().deletePath(mangaId, path)
			return null
		}
		return runCatchingCancellable {
			LocalMangaParser(file).getManga(withDetails)
		}.onFailure {
			it.printStackTraceDebug()
		}.getOrNull()
	}

	suspend operator fun contains(mangaId: Long): Boolean {
		updateIfRequired()
		val path = db.getLocalMangaIndexDao().findPath(mangaId) ?: return false
		val file = File(path)
		if (!file.exists() || !isValidSavedEntry(file)) {
			db.getLocalMangaIndexDao().deletePath(mangaId, path)
			return false
		}
		return true
	}

	suspend fun findSavedIds(mangaIds: Collection<Long>): Set<Long> {
		if (mangaIds.isEmpty()) return emptySet()
		updateIfRequired()
		val dao = db.getLocalMangaIndexDao()
		val result = HashSet<Long>()
		for (chunk in mangaIds.chunked(SQL_IN_CHUNK_SIZE)) {
			for (row in dao.findPaths(chunk)) {
				val file = File(row.path)
				if (file.exists() && isValidSavedEntry(file)) {
					result.add(row.mangaId)
				} else {
					dao.deletePath(row.mangaId, row.path)
				}
			}
		}
		return result
	}

	suspend fun put(manga: LocalManga) = mutex.withLock {
		if (!manga.file.exists() || !LocalMangaParser(manga.file).hasChapters()) {
			db.getLocalMangaIndexDao().delete(manga.manga.id)
			return@withLock
		}
		db.withTransaction {
			upsert(manga)
		}
	}

	suspend fun delete(mangaId: Long) = mutex.withLock {
		db.getLocalMangaIndexDao().delete(mangaId)
	}

	suspend fun getAvailableTags(skipNsfw: Boolean): List<String> {
		val dao = db.getLocalMangaIndexDao()
		return if (skipNsfw) {
			dao.findTags(isNsfw = false)
		} else {
			dao.findTags()
		}
	}

	private suspend fun upsert(manga: LocalManga) {
		mangaDataRepository.storeManga(manga.manga, replaceExisting = true)
		db.getLocalMangaIndexDao().upsert(manga.toEntity())
	}

	private fun LocalManga.toEntity() = LocalMangaIndexEntity(
		mangaId = manga.id,
		path = file.path,
	)

	private suspend fun isValidSavedEntry(file: File): Boolean =
		if (file.isDirectory) LocalMangaParser(file).hasChapters() else true

	private fun isUpdateRequired() = currentVersion < VERSION

	companion object {

		private const val PREF_NAME = "_local_index"
		private const val KEY_VERSION = "ver"
		private const val VERSION = 2
		private const val SQL_IN_CHUNK_SIZE = 500
	}
}
