package org.koitharu.kotatsu.history.data

import androidx.room.withTransaction
import dagger.Reusable
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.db.entity.toEntity
import org.koitharu.kotatsu.core.db.entity.toManga
import org.koitharu.kotatsu.core.db.entity.hasAllTags
import org.koitharu.kotatsu.core.db.entity.toMangaList
import org.koitharu.kotatsu.core.db.entity.toMangaTags
import org.koitharu.kotatsu.core.db.entity.toMangaTagsList
import org.koitharu.kotatsu.core.model.MangaHistory
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.model.isNsfw
import org.koitharu.kotatsu.core.model.toMangaSources
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ProgressIndicatorMode
import org.koitharu.kotatsu.core.ui.util.ReversibleHandle
import org.koitharu.kotatsu.core.util.ext.processLifecycleScope
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.list.domain.ReadingProgress
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.parsers.util.findById
import org.koitharu.kotatsu.parsers.util.levenshteinDistance
import org.koitharu.kotatsu.scrobbling.common.domain.Scrobbler
import org.koitharu.kotatsu.scrobbling.common.domain.tryScrobble
import org.koitharu.kotatsu.search.domain.SearchKind
import org.koitharu.kotatsu.search.domain.splitTagQuery
import org.koitharu.kotatsu.tracker.domain.CheckNewChaptersUseCase
import kotlin.math.ceil
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Provider

/** Process-wide: the repository is @Reusable, so instances aren't shared. */
private val writeMutex = Mutex()
private val scrobbleMutex = Mutex()

@Reusable
class HistoryRepository @Inject constructor(
	private val db: MangaDatabase,
	private val settings: AppSettings,
	private val scrobblers: Set<@JvmSuppressWildcards Scrobbler>,
	private val mangaRepository: MangaDataRepository,
	private val newChaptersUseCaseProvider: Provider<CheckNewChaptersUseCase>,
) {

	// Last chapter sent to the trackers per manga by the "when finished" path, this session only
	private val lastScrobbled = ConcurrentHashMap<Long, Long>()

	suspend fun getList(offset: Int, limit: Int): List<Manga> {
		val entities = db.getHistoryDao().findAll(offset, limit)
		return entities.map { it.toManga() }
	}

	suspend fun search(query: String, kind: SearchKind, limit: Int): List<Manga> {
		val dao = db.getHistoryDao()
		val q = "%$query%"
		val entities = when (kind) {
			SearchKind.SIMPLE,
			SearchKind.TITLE -> dao.searchByTitle(q, limit).sortedBy { it.manga.title.levenshteinDistance(query) }

			SearchKind.AUTHOR -> dao.searchByAuthor(q, limit)
			SearchKind.TAG -> {
				// shortcut: the limit applies before the other genres are checked; fine for a results row
				val genres = splitTagQuery(query)
				dao.searchByTag("%${genres.firstOrNull().orEmpty()}%", limit).filter { it.hasAllTags(genres) }
			}
		}
		return entities.toMangaList()
	}

	suspend fun getLastOrNull(): Manga? {
		val entity = db.getHistoryDao().findAll(0, 1).firstOrNull() ?: return null
		return entity.toManga()
	}

	fun observeLast(): Flow<Manga?> {
		return db.getHistoryDao().observeAll(1).map {
			val first = it.firstOrNull()
			first?.toManga()
		}
	}

	fun observeIndex(order: ListSortOrder, filters: Set<ListFilterOption>) =
		db.getHistoryDao().observeIndex(order, filters)

	fun observeOne(id: Long): Flow<MangaHistory?> {
		return db.getHistoryDao().observe(id).map {
			it?.toMangaHistory()
		}
	}

	fun observeChapterIds(mangaIds: Collection<Long>): Flow<List<HistoryDao.HistoryChapterId>> {
		return db.getHistoryDao().observeChapterIds(mangaIds)
	}

	/**
	 * @param notify run the new-chapters check and the scrobblers afterwards. Both only look at the
	 * chapter, so the reader's in-chapter autosaves skip them instead of hitting trackers every few seconds.
	 */
	suspend fun addOrUpdate(
		manga: Manga,
		chapterId: Long,
		page: Int,
		scroll: Int,
		percent: Float,
		force: Boolean,
		notify: Boolean = true,
		/** Keeps an existing entry's place and date in History, for edits that aren't reading. */
		keepDate: Boolean = false,
	) {
		val isChapterChanged = addOrUpdateDbOnly(
			manga = manga,
			chapterId = chapterId,
			page = page,
			scroll = scroll,
			percent = percent,
			force = force,
			keepDate = keepDate,
		) ?: return
		if (notify) {
			// trackers only store the chapter, so re-sending an unchanged one is a wasted network round trip
			onHistoryChanged(manga, chapterId, updateScrobblers = isChapterChanged)
		}
	}

	/**
	 * Persists history to SQLite only, returning whether the chapter changed or `null` when skipped.
	 * Call [notifyHistoryChangedAsync] afterwards when trackers/scrobblers should be notified without
	 * blocking subsequent DB writes.
	 */
	suspend fun addOrUpdateDbOnly(
		manga: Manga,
		chapterId: Long,
		page: Int,
		scroll: Int,
		percent: Float,
		force: Boolean,
		keepDate: Boolean = false,
	): Boolean? {
		if (!force && shouldSkip(manga)) {
			return null
		}
		assert(manga.chapters != null)
		// One write at a time, in the order they were asked for: a reader autosave landing after the
		// pause save that replaced it would roll the position back. Trackers run outside the lock.
		return writeMutex.withLock {
			// cancelled while waiting = superseded by a newer save of the same position
			currentCoroutineContext().ensureActive()
			withContext(NonCancellable) {
				db.withTransaction {
					val previous = db.getHistoryDao().find(manga.id)
					val updatedAt = previous?.takeIf { keepDate }?.updatedAt ?: System.currentTimeMillis()
					addOrUpdateLocked(manga, chapterId, page, scroll, percent, updatedAt)
					previous?.chapterId != chapterId
				}
			}
		}
	}

	fun notifyHistoryChangedAsync(manga: Manga, chapterId: Long, updateScrobblers: Boolean) {
		processLifecycleScope.launch(Dispatchers.Default) {
			onHistoryChanged(manga, chapterId, updateScrobblers)
		}
	}

	/**
	 * Saves only the position inside the chapter that is already stored. Rewriting the manga, its
	 * tags and the feed on every reader autosave made the library, history and feed reload while
	 * reading. Falls back to [addOrUpdate] when there is no entry for this chapter yet.
	 */
	suspend fun updatePosition(
		manga: Manga,
		chapterId: Long,
		page: Int,
		scroll: Int,
		percent: Float,
	) {
		if (shouldSkip(manga)) {
			return
		}
		val updated = writeMutex.withLock {
			currentCoroutineContext().ensureActive()
			withContext(NonCancellable) {
				db.getHistoryDao().updatePosition(
					mangaId = manga.id,
					chapterId = chapterId,
					page = page,
					scroll = scroll.toFloat(),
					percent = percent,
					updatedAt = System.currentTimeMillis(),
				)
			}
		}
		if (updated == 0) {
			addOrUpdate(manga, chapterId, page, scroll, percent, force = false, notify = false)
		}
	}

	suspend fun advanceFromTracking(
		manga: Manga,
		chapters: List<MangaChapter>,
		targetIndex: Int,
	): Boolean {
		if (shouldSkip(manga) || targetIndex !in chapters.indices) {
			return false
		}
		val advanced = db.withTransaction {
			val history = db.getHistoryDao().findIncludingDeleted(manga.id)
			if (!canAdvanceFromTracking(history, chapters, targetIndex, manga.chapters.orEmpty())) {
				return@withTransaction false
			}
			addOrUpdateLocked(
				manga = manga,
				chapterId = chapters[targetIndex].id,
				page = 0,
				scroll = 0,
				percent = (targetIndex + 1) / chapters.size.toFloat(),
			)
			true
		}
		if (advanced) {
			onHistoryChanged(manga, chapters[targetIndex].id, updateScrobblers = false)
		}
		return advanced
	}

	private suspend fun addOrUpdateLocked(
		manga: Manga,
		chapterId: Long,
		page: Int,
		scroll: Int,
		percent: Float,
		updatedAt: Long = System.currentTimeMillis(),
	) {
		// The reader passes a branch-filtered manga: persisting its chapter list would replace
		// the cached chapters table with only the selected scanlator's chapters (or an empty
		// list on a branch mismatch), permanently erasing the other branches. History never has
		// fresher chapters than the details pipeline, so store metadata only.
		mangaRepository.storeManga(manga.copy(chapters = null), replaceExisting = true)
		val branch = manga.chapters?.findById(chapterId)?.branch
		db.getHistoryDao().upsert(
			HistoryEntity(
				mangaId = manga.id,
				createdAt = updatedAt,
				updatedAt = updatedAt,
				chapterId = chapterId,
				page = page,
				scroll = scroll.toFloat(), // we migrate to int, but decide to not update database
				percent = percent,
				chaptersCount = manga.chapters?.count { it.branch == branch } ?: 0,
				deletedAt = 0L,
			),
		)
		db.markFeedReadUpTo(manga.id, chapterId)
	}

	/**
	 * Runs after the history transaction commits. Inside it, the new-chapters check waited for its
	 * per-manga lock while holding the database - the background checker takes that lock first and
	 * then needs the database, so the two could deadlock every write in the app. Scrobblers make
	 * network calls, which must neither hold the database nor make the caller wait.
	 */
	private suspend fun onHistoryChanged(manga: Manga, chapterId: Long, updateScrobblers: Boolean) {
		newChaptersUseCaseProvider.get()(manga, chapterId)
		// With "update tracking when finished" on, opening chapter N means chapters before it are read, so the
		// trackers hear about N-1. Chapter N itself is reported once the reader gets to its last page.
		if (updateScrobblers && settings.isScrobblingOnFinishEnabled) {
			previousChapterId(manga, chapterId)?.let { scrobbleFinishedChapter(manga, it) }
		} else if (updateScrobblers) {
			// Fire and forget: opening the reader used to wait on every tracker's network write.
			// UNDISPATCHED queues on the mutex in call order, so an older chapter never lands last.
			processLifecycleScope.launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) {
				scrobbleMutex.withLock {
					scrobblers.forEach { it.tryScrobble(manga, chapterId) }
				}
			}
		}
	}

	/** The chapter right before [chapterId] in the same branch, or null for the first one. */
	private fun previousChapterId(manga: Manga, chapterId: Long): Long? {
		val chapters = manga.chapters ?: return null
		val branch = chapters.firstOrNull { it.id == chapterId }?.let { it.branch } ?: return null
		val sameBranch = chapters.filter { it.branch == branch }
		val index = sameBranch.indexOfFirst { it.id == chapterId }
		return sameBranch.getOrNull(index - 1)?.id
	}

	/** Tells the trackers that [chapterId] was read to the end. Fire and forget, queued in call order. */
	fun scrobbleFinishedChapter(manga: Manga, chapterId: Long) {
		// the same chapter twice in a row is a wasted network round trip
		if (lastScrobbled.put(manga.id, chapterId) == chapterId) {
			return
		}
		processLifecycleScope.launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) {
			scrobbleMutex.withLock {
				scrobblers.forEach { it.tryScrobble(manga, chapterId) }
			}
		}
	}

	suspend fun getOne(manga: Manga): MangaHistory? {
		return db.getHistoryDao().find(manga.id)?.recoverIfNeeded(manga)?.toMangaHistory()
	}

	suspend fun getProgress(mangaId: Long, mode: ProgressIndicatorMode): ReadingProgress? {
		val entity = db.getHistoryDao().find(mangaId) ?: return null
		val fixedPercent = if (ReadingProgress.isCompleted(entity.percent)) 1f else entity.percent
		return ReadingProgress(
			percent = fixedPercent,
			totalChapters = entity.chaptersCount,
			mode = mode,
		).takeIf { it.isValid() }
	}

	suspend fun clear() {
		db.getHistoryDao().clear()
	}

	suspend fun delete(manga: Manga) = db.withTransaction {
		db.getHistoryDao().delete(manga.id)
		mangaRepository.gcChaptersCache()
	}

	suspend fun deleteAfter(minDate: Long) = db.withTransaction {
		db.getHistoryDao().deleteAfter(minDate)
		mangaRepository.gcChaptersCache()
	}

	suspend fun deleteNotFavorite() = db.withTransaction {
		db.getHistoryDao().deleteNotFavorite()
		mangaRepository.gcChaptersCache()
	}

	suspend fun delete(ids: Collection<Long>): ReversibleHandle {
		db.withTransaction {
			for (id in ids) {
				db.getHistoryDao().delete(id)
			}
			mangaRepository.gcChaptersCache()
		}
		return ReversibleHandle {
			recover(ids)
		}
	}

	/**
	 * Try to replace one manga with another one
	 * Useful for replacing saved manga on deleting it with remote source
	 */
	suspend fun deleteOrSwap(manga: Manga, alternative: Manga?) {
		if (alternative == null || db.getMangaDao().update(alternative.toEntity()) <= 0) {
			delete(manga)
		}
	}

	suspend fun getPopularTags(limit: Int): List<MangaTag> {
		return db.getHistoryDao().findPopularTags(limit).toMangaTagsList()
	}

	suspend fun getPopularSources(limit: Int): List<MangaSource> {
		return db.getHistoryDao().findPopularSources(limit).toMangaSources()
	}

	fun shouldSkip(manga: Manga): Boolean = settings.isIncognitoModeEnabled(manga.isNsfw())

	fun observeShouldSkip(manga: Manga): Flow<Boolean> {
		return settings.observe(AppSettings.KEY_INCOGNITO_MODE, AppSettings.KEY_INCOGNITO_NSFW)
			.map { shouldSkip(manga) }
			.distinctUntilChanged()
	}

	private suspend fun recover(ids: Collection<Long>) {
		db.withTransaction {
			for (id in ids) {
				db.getHistoryDao().recover(id)
			}
		}
	}

	private suspend fun HistoryEntity.recoverIfNeeded(manga: Manga): HistoryEntity {
		val chapters = manga.chapters
		if (manga.isLocal || chapters.isNullOrEmpty() || chapters.findById(chapterId) != null) {
			return this
		}
		val index = ceil(chapters.size * percent.toDouble()).toInt() - 1
		val newChapterId = chapters.getOrNull(index.coerceIn(chapters.indices))?.id ?: return this
		val newEntity = copy(chapterId = newChapterId)
		db.getHistoryDao().update(newEntity)
		return newEntity
	}

	private fun HistoryWithManga.toManga() = manga.toManga(tags.toMangaTags(), null)
}

/** Marks feed entries whose chapters all lie at or before [chapterId] as read. DB-only. */
suspend fun MangaDatabase.markFeedReadUpTo(mangaId: Long, chapterId: Long) {
	val unreadLogs = getTrackLogsDao().findUnreadByManga(mangaId)
	if (unreadLogs.isEmpty()) {
		return
	}
	val neededChapterIds = HashSet<Long>()
	neededChapterIds.add(chapterId)
	val parsedLogs = unreadLogs.map { log ->
		val ids = log.chapterIds.split('\n').mapNotNull { it.toLongOrNull() }
		neededChapterIds.addAll(ids)
		log.id to ids
	}
	val chapterIndices = getChaptersDao().findIndices(listOf(mangaId), neededChapterIds)[mangaId] ?: return
	val lastReadChapterIndex = chapterIndices[chapterId] ?: return
	for ((logId, logChapterIds) in parsedLogs) {
		val allLogChaptersRead = logChapterIds.all { chId ->
			val chIndex = chapterIndices[chId]
			chIndex != null && chIndex <= lastReadChapterIndex
		}
		if (allLogChaptersRead) {
			getTrackLogsDao().markLogAsRead(logId)
		}
	}
}

internal fun canAdvanceFromTracking(
	history: HistoryEntity?,
	chapters: List<MangaChapter>,
	targetIndex: Int,
	allChapters: List<MangaChapter> = chapters,
): Boolean {
	if (targetIndex !in chapters.indices || history?.deletedAt?.let { it != 0L } == true) {
		return false
	}
	if (history == null) {
		return true
	}
	val currentIndex = chapters.indexOfFirst { it.id == history.chapterId }
	if (currentIndex >= 0) {
		return targetIndex > currentIndex
	}
	// The checkpoint is not in this branch: either the user is reading another scanlator, or the
	// chapter no longer exists in the source at all — the usual state of a library migrated from
	// another app. Compare chapter numbers instead, and when the checkpoint cannot be resolved
	// anywhere the tracker is the only progress left, so let it win.
	val currentNumber = allChapters.firstOrNull { it.id == history.chapterId }?.number ?: return true
	return currentNumber <= 0f || chapters[targetIndex].number > currentNumber
}
