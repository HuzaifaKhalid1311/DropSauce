package org.koitharu.kotatsu.scrobbling.common.domain

import androidx.annotation.FloatRange
import androidx.core.text.parseAsHtml
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.exceptions.CloudFlareBlockedException
import org.koitharu.kotatsu.core.exceptions.CloudFlareProtectedException
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.util.ext.findKeyByValue
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.sanitize
import org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.findById
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblerRepository
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblingEntity
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerManga
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerMangaInfo
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerMangaType
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerUser
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingInfo
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus
import java.util.EnumMap
import java.util.concurrent.ConcurrentHashMap

abstract class Scrobbler(
	protected val db: MangaDatabase,
	val scrobblerService: ScrobblerService,
	private val repository: ScrobblerRepository,
	private val mangaRepositoryFactory: MangaRepository.Factory,
	/** Scale applied to the 0..1 rating before it reaches services that expect a wider range. */
	private val ratingMax: Float = 1f,
) {

	private val infoCache = ConcurrentHashMap<Long, ScrobblerMangaInfo>()
	protected val statuses = EnumMap<ScrobblingStatus, String>(ScrobblingStatus::class.java)

	val user: Flow<ScrobblerUser> = flow {
		repository.cachedUser?.let {
			emit(it)
		}
		runCatchingCancellable {
			repository.loadUser()
		}.onSuccess {
			emit(it)
		}.onFailure {
			it.printStackTraceDebug()
		}
	}

	val isEnabled: Boolean
		get() = repository.isAuthorized

	suspend fun authorize(authCode: String): ScrobblerUser {
		repository.authorize(authCode)
		return repository.loadUser()
	}

	fun logout() {
		repository.logout()
	}

	suspend fun findManga(query: String, offset: Int, type: ScrobblerMangaType): List<ScrobblerManga> {
		return repository.findManga(query, offset, type)
	}

	/**
	 * Links [targetId] to [mangaId] without discarding what the tracker already knows: a rating, a
	 * reading status or a chapter count set on the website always wins over anything the app can infer
	 * from local history. [fallbackStatus] is only written when the entry is brand new.
	 *
	 * @param call runs each network step on its own, so a retried step never repeats one that worked.
	 * @return `true` if the tracker already had this entry, `false` if it was just created.
	 */
	suspend fun linkManga(
		mangaId: Long,
		targetId: Long,
		fallbackStatus: ScrobblingStatus,
		call: TrackerCall = DirectCall,
	): Boolean {
		// Every service invents a status when it creates an entry ("reading" on most of them), so the
		// stored status cannot tell an adopted entry from a fresh one — only createRate knows.
		var wasAlreadyTracked = false
		call { wasAlreadyTracked = repository.createRate(mangaId, targetId) }
		if (!wasAlreadyTracked) {
			// Brand new entry, so it has no start date of its own worth keeping
			call { updateScrobblingInfo(mangaId, rating = 0f, fallbackStatus, comment = null, forceStartDate = true) }
		}
		return wasAlreadyTracked
	}

	/** Whether the linked entry already counts read chapters, which local progress must not push backwards. */
	suspend fun hasRemoteProgress(mangaId: Long): Boolean =
		db.getScrobblingDao().find(scrobblerService.id, mangaId)?.chapter?.let { it > 0 } == true

	suspend fun scrobble(manga: Manga, chapterId: Long) {
		var chapters = manga.chapters
		if (chapters.isNullOrEmpty()) {
			chapters = mangaRepositoryFactory.create(manga.source).getDetails(manga).chapters
		}
		requireNotNull(chapters)
		val chapter = checkNotNull(chapters.findById(chapterId)) {
			"Chapter $chapterId not found in this manga"
		}
		val number = if (chapter.number > 0f) {
			chapter.number.toInt()
		} else {
			chapters = chapters.filter { x -> x.branch == chapter.branch }
			chapters.indexOf(chapter) + 1
		}
		val entity = db.getScrobblingDao().find(scrobblerService.id, manga.id) ?: return
		repository.updateRate(entity.id, entity.mangaId, number)
		// Reading a chapter means it is no longer merely "planned", and no tracker flips that for us.
		// Only PLANNED is touched, so a manually set "on hold"/"dropped"/"completed" survives.
		if (isNotStarted(entity.status)) {
			updateScrobblingInfo(manga.id, entity.rating, ScrobblingStatus.READING, entity.comment)
		}
	}

	suspend fun getScrobblingInfoOrNull(mangaId: Long): ScrobblingInfo? {
		val entity = db.getScrobblingDao().find(scrobblerService.id, mangaId) ?: return null
		return entity.toScrobblingInfo()
	}

	suspend fun refreshScrobblingOrNull(mangaId: Long): ScrobblingEntity? {
		val entity = db.getScrobblingDao().find(scrobblerService.id, mangaId) ?: return null
		return repository.refreshRate(entity)
	}

	fun isNotStarted(status: String?): Boolean = status == statuses[ScrobblingStatus.PLANNED]

	/** This tracker's own name for [status], or `null` when it has no such status. */
	fun remoteStatus(status: ScrobblingStatus): String? = statuses[status]

	/**
	 * @param forceStartDate stamps today as the start date even when the status is not changing. Used
	 * for an entry the app just created, which has no date of its own to preserve.
	 */
	suspend fun updateScrobblingInfo(
		mangaId: Long,
		@FloatRange(from = 0.0, to = 1.0) rating: Float,
		status: ScrobblingStatus?,
		comment: String?,
		forceStartDate: Boolean = false,
	) {
		val entity = requireNotNull(db.getScrobblingDao().find(scrobblerService.id, mangaId)) {
			"Scrobbling info for manga $mangaId not found"
		}
		val statusString = statuses[status]
		// The start date marks the day reading began, so it is only rewritten on the way into READING
		val isStartingToRead = status == ScrobblingStatus.READING && entity.status != statusString
		// Marking Completed tops up chapter progress to the tracker's known total when it is still lower
		val completedChapter = if (status == ScrobblingStatus.COMPLETED && entity.status != statusString) {
			val total = (infoCache[entity.targetId] ?: runCatchingCancellable {
				getMangaInfo(entity.targetId).also { infoCache[entity.targetId] = it }
			}.getOrNull())?.totalChapters ?: 0
			total.takeIf { it > entity.chapter }
		} else {
			null
		}
		repository.updateRate(
			rateId = entity.id,
			mangaId = entity.mangaId,
			rating = rating * ratingMax,
			status = statusString,
			comment = comment,
			setStartDate = forceStartDate || isStartingToRead,
			chapter = completedChapter,
		)
	}

	fun observeScrobblingInfo(mangaId: Long): Flow<ScrobblingInfo?> {
		return db.getScrobblingDao().observe(scrobblerService.id, mangaId)
			// A signed-out service still has its old rows in the database, but nothing can be done
			// with them — every action routes through a scrobbler that is filtered out by
			// `isEnabled` and fails as "not available". Hide them instead of offering dead entries.
			.map { if (isEnabled) it?.toScrobblingInfo() else null }
	}

	fun observeAllScrobblingInfo(): Flow<List<ScrobblingInfo>> {
		return db.getScrobblingDao().observe(scrobblerService.id)
			.map { entities ->
				coroutineScope {
					entities.map {
						async {
							it.toScrobblingInfo() ?: it.toLibraryInfo()
						}
					}.awaitAll()
				}.filterNotNull()
			}
	}

	/**
	 * Forgets the link. With [removeFromList] the entry is deleted from the user's list on the website
	 * first, so a failed delete leaves the link in place for another try.
	 */
	suspend fun unregisterScrobbling(mangaId: Long, removeFromList: Boolean = false) {
		if (removeFromList) {
			db.getScrobblingDao().find(scrobblerService.id, mangaId)?.let { removeFromList(it) }
		}
		repository.unregister(mangaId)
	}

	/** Deletes [entity]'s entry from the user's list on the website, unless another library title still uses it. */
	suspend fun removeFromList(entity: ScrobblingEntity) {
		if (db.getScrobblingDao().countOtherLinks(scrobblerService.id, entity.targetId, entity.mangaId) == 0) {
			repository.deleteRate(entity)
		}
	}

	protected suspend fun getMangaInfo(id: Long): ScrobblerMangaInfo {
		return repository.getMangaInfo(id)
	}

	private suspend fun ScrobblingEntity.toScrobblingInfo(): ScrobblingInfo? {
		val mangaInfo = infoCache[targetId] ?: runCatchingCancellable {
			getMangaInfo(targetId)
		}.onFailure {
			it.printStackTraceDebug()
		}.onSuccess {
			infoCache[targetId] = it
		}.getOrNull() ?: return null
		return ScrobblingInfo(
			scrobbler = scrobblerService,
			mangaId = mangaId,
			targetId = targetId,
			status = statuses.findKeyByValue(status),
			supportedStatuses = statuses.keys,
			chapter = chapter,
			totalChapters = mangaInfo.totalChapters,
			comment = comment,
			rating = rating,
			title = mangaInfo.name,
			coverUrl = mangaInfo.cover,
			description = mangaInfo.descriptionHtml.parseAsHtml().sanitize(),
			externalUrl = mangaInfo.url,
		)
	}

	/** For when the tracker doesn't answer (offline, too many requests): what the library knows about the title. */
	private suspend fun ScrobblingEntity.toLibraryInfo(): ScrobblingInfo? {
		val manga = db.getMangaDao().find(mangaId)?.manga ?: return null
		return ScrobblingInfo(
			scrobbler = scrobblerService,
			mangaId = mangaId,
			targetId = targetId,
			status = statuses.findKeyByValue(status),
			supportedStatuses = statuses.keys,
			chapter = chapter,
			totalChapters = 0,
			comment = comment,
			rating = rating,
			title = manga.title,
			coverUrl = manga.coverUrl,
			description = null,
			externalUrl = "",
		)
	}
}

/** Wraps one tracker network call; bulk linking retries rate-limit lockouts through it. */
typealias TrackerCall = suspend (suspend () -> Unit) -> Unit

val DirectCall: TrackerCall = { it() }

/**
 * Errors that affect the whole tracker session (exhausted rate limits, expired auth, Cloudflare
 * blocks) rather than a single title: bulk runs must pause immediately instead of poking more titles.
 */
fun Throwable.isTrackerStopError(): Boolean = generateSequence(this) { it.cause }.any {
	it is TooManyRequestExceptions ||
		it is ScrobblerAuthRequiredException ||
		it is CloudFlareBlockedException ||
		it is CloudFlareProtectedException
}

suspend fun Scrobbler.tryScrobble(manga: Manga, chapterId: Long): Boolean {
	return runCatchingCancellable {
		scrobble(manga, chapterId)
	}.onFailure {
		it.printStackTraceDebug()
	}.isSuccess
}
