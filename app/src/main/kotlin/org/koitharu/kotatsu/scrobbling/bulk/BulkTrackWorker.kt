package org.koitharu.kotatsu.scrobbling.bulk

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.PendingIntentCompat
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.model.isNovelSource
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.util.ext.checkNotificationPermission
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.trySetForeground
import org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.scrobbling.bulk.BulkTrackItem.LinkState
import org.koitharu.kotatsu.scrobbling.bulk.BulkTrackItem.Match
import org.koitharu.kotatsu.scrobbling.bulk.BulkTrackState.Phase
import org.koitharu.kotatsu.scrobbling.common.data.TrackerRateLimitRegistry
import org.koitharu.kotatsu.scrobbling.common.domain.LinkScrobblerUseCase
import org.koitharu.kotatsu.scrobbling.common.domain.Scrobbler
import org.koitharu.kotatsu.scrobbling.common.domain.TrackerCall
import org.koitharu.kotatsu.scrobbling.common.domain.isTitleMatch
import org.koitharu.kotatsu.scrobbling.common.domain.isTitleRelated
import org.koitharu.kotatsu.scrobbling.common.domain.isTrackerStopError
import org.koitharu.kotatsu.scrobbling.common.domain.withoutBracketNotes
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerManga
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerMangaType
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import androidx.appcompat.R as appcompatR

/**
 * Runs whichever step [BulkTrackStore] is on. Scanning only searches and writes nothing to the tracker;
 * linking writes only the titles the user ticked. Both skip what they already handled, so a run that was
 * stopped (or the app being killed) simply carries on next time.
 */
@HiltWorker
class BulkTrackWorker @AssistedInject constructor(
	@Assisted context: Context,
	@Assisted params: WorkerParameters,
	private val store: BulkTrackStore,
	private val scrobblers: Set<@JvmSuppressWildcards Scrobbler>,
	private val db: MangaDatabase,
	private val mangaDataRepository: MangaDataRepository,
	private val linkScrobblerUseCase: LinkScrobblerUseCase,
	private val rateLimits: TrackerRateLimitRegistry,
	private val workManager: WorkManager,
) : CoroutineWorker(context, params) {

	private val notificationManager by lazy { NotificationManagerCompat.from(applicationContext) }

	override suspend fun doWork(): Result {
		store.load()
		val state = store.state.value
		// Signed out since: the screen shows the step as paused until the user signs back in
		val scrobbler = scrobblers.find { it.scrobblerService.id == state.service && it.isEnabled }
			?: return Result.success()
		trySetForeground()
		try {
			rateLimits.withBulkMode(scrobbler.scrobblerService) {
				when (state.phase) {
					Phase.SCANNING -> scan(scrobbler)
					Phase.LINKING -> link(scrobbler)
					else -> Unit
				}
			}
		} finally {
			notificationManager.cancel(FOREGROUND_ID)
		}
		return Result.success()
	}

	private suspend fun scan(scrobbler: Scrobbler) {
		val call = retryOnRateLimit()
		var errorsInRow = 0
		var totalErrorsInRow = 0
		// Titles that failed before may fail every time (a query the tracker rejects): they never count
		// toward stopping, or a scan with a few of them could never finish
		val failedBefore = store.state.value.items.filter { it.match == Match.ERROR }.mapTo(HashSet()) { it.mangaId }
		for (mangaId in db.scanQueue(store.state.value)) {
			if (!scrobbler.isEnabled) return
			val manga = mangaDataRepository.findMangaById(mangaId, withChapters = false) ?: continue
			val result = runCatchingCancellable {
				scanOne(scrobbler, manga, call)
			}.onFailure {
				it.printStackTraceDebug()
			}
			val failure = result.exceptionOrNull()
			if (failure != null && failure.isTrackerStopError()) {
				// Rate limit exhausted, auth lost or Cloudflare block: pause immediately so we stop hitting the tracker
				return
			}
			val item = result.getOrElse {
				manga.toItem(Match.ERROR, emptyList())
			}
			// Several failures in a row means the connection or the server is gone, not these titles:
			// stop as paused, and Continue searches the failed ones again
			if (item.match != Match.ERROR) {
				errorsInRow = 0
				totalErrorsInRow = 0
			} else {
				totalErrorsInRow++
				if (mangaId !in failedBefore) errorsInRow++
			}
			store.update { state ->
				// Two library copies of one work would fight over progress on the same entry
				val clash = item.match == Match.EXACT && state.items.any {
					it.match == Match.EXACT && it.choice?.id == item.choice?.id
				}
				val saved = if (clash) {
					val other = state.items.first { it.match == Match.EXACT && it.choice?.id == item.choice?.id }
					item.copy(match = Match.DUPLICATE, isChecked = false, duplicateOf = other.title)
				} else {
					item
				}
				// Replaces a failed search of the same title, and guards against an overlapping old run
				state.copy(items = state.items.filterNot { it.mangaId == saved.mangaId } + saved)
			}
			if (errorsInRow >= MAX_ERRORS_IN_ROW || totalErrorsInRow >= MAX_TOTAL_ERRORS_IN_ROW) return
			if (failure != null) delay(ERROR_COOLDOWN_MS)
			updateProgressNotification(R.string.bulk_track_scanning)
		}
		store.update { it.copy(phase = Phase.REVIEW) }
		val items = store.state.value.items
		val ticked = items.count { it.isChecked }
		notifyDone(
			title = R.string.bulk_track_scan_done,
			text = applicationContext.resources.getQuantityString(R.plurals.bulk_track_matched, ticked, ticked) +
				" · " + applicationContext.resources.getQuantityString(
				R.plurals.bulk_track_needs_you,
				items.count { !it.isDone },
				items.count { !it.isDone },
			),
		)
	}

	private suspend fun scanOne(scrobbler: Scrobbler, manga: Manga, call: TrackerCall): BulkTrackItem {
		val type = if (manga.source.isNovelSource) ScrobblerMangaType.NOVEL else ScrobblerMangaType.MANGA
		// Trackers find nothing for "Title (Author)" or "Title [Omnibus]", so the notes never go in a search
		val names = (listOf(manga.title) + manga.altTitles).map { it.withoutBracketNotes() }.filter { it.isNotBlank() }.distinct()
		var results = emptyList<ScrobblerManga>()
		// An alternative title only costs a search when the main one found nothing
		for (query in names.take(2)) {
			call { results = scrobbler.findManga(query, 0, type) }
			if (results.isNotEmpty()) break
		}
		// Official/primary titles always outrank loose synonyms (e.g. anthologies that list a
		// short-story name in synonyms must never take spot #1 ahead of the actual manga).
		val primaryMatches = results.filter { r ->
			r.isBestMatch || names.any { isTitleMatch(it, r.primaryTitles) }
		}.distinctBy { it.id }
		val primaryIds = primaryMatches.mapTo(HashSet()) { it.id }
		val synonymMatches = results.filter { r ->
			r.id !in primaryIds && names.any { isTitleMatch(it, r.titles) }
		}.distinctBy { it.id }
		val matchIds = primaryIds + synonymMatches.map { it.id }
		// Some trackers answer a search they can't match with popular titles: only results sharing a word
		// with the title are suggested. The rest stay saved, so tapping the row still shows them.
		val related = results.filter { it.id in matchIds || isTitleRelated(names, it.titles + it.name) }
		val candidates = (primaryMatches + synonymMatches + related + results)
			.distinctBy { it.id }
			.map { r -> if (r.id in primaryIds && !r.isBestMatch) r.copy(isBestMatch = true) else r }
		// Shikimori's search only returns comics, so a novel's "exact" match is its manga: never pre-tick that.
		// Synonym-only hits also stay in Needs you so an unrelated anthology is never auto-linked.
		val exact = primaryMatches.singleOrNull()?.takeUnless { type.isNovel && scrobbler.scrobblerService == ScrobblerService.SHIKIMORI }
		return when {
			related.isEmpty() -> manga.toItem(Match.NOT_FOUND, candidates)
			exact == null -> manga.toItem(Match.UNSURE, candidates)
			else -> {
				val otherId = db.getScrobblingDao().findMangaIdByTarget(scrobbler.scrobblerService.id, exact.id)
				if (otherId == null) {
					manga.toItem(Match.EXACT, candidates, isChecked = true)
				} else {
					manga.toItem(Match.DUPLICATE, candidates, duplicateOf = db.getMangaDao().find(otherId)?.manga?.title)
				}
			}
		}
	}

	private suspend fun link(scrobbler: Scrobbler) {
		val call = retryOnRateLimit()
		var errorsInRow = 0
		var totalErrorsInRow = 0
		val failedBefore = store.state.value.items.filter { it.link == LinkState.FAILED }.mapTo(HashSet()) { it.mangaId }
		val queue = store.state.value.items.filter { it.isChecked && it.link != LinkState.LINKED }
		for (queued in queue) {
			if (!scrobbler.isEnabled) return
			// The user may have unticked or relinked it while the run was going
			val item = store.state.value.items.find { it.mangaId == queued.mangaId }
			if (item == null || !item.isChecked || item.link == LinkState.LINKED) continue
			val target = item.choice ?: continue
			val result = runCatchingCancellable {
				val manga = checkNotNull(mangaDataRepository.findMangaById(item.mangaId, withChapters = true))
				linkScrobblerUseCase(scrobbler, manga, target.id, call, isBulk = true)
			}.onFailure {
				it.printStackTraceDebug()
			}
			val failure = result.exceptionOrNull()
			if (failure != null && failure.isTrackerStopError()) {
				// Leave the item queued and pause immediately instead of hammering the remaining titles
				return
			}
			if (failure == null) {
				errorsInRow = 0
				totalErrorsInRow = 0
			} else {
				totalErrorsInRow++
				if (item.mangaId !in failedBefore) errorsInRow++
			}
			store.updateItem(item.mangaId) {
				it.copy(
					// The row shows what was really linked, even if another result was picked meanwhile
					candidates = if (result.isSuccess) listOf(target) + it.candidates.filterNot { c -> c.id == target.id } else it.candidates,
					link = if (result.isSuccess) LinkState.LINKED else LinkState.FAILED,
					isNew = result.getOrDefault(false),
				)
			}
			if (errorsInRow >= MAX_ERRORS_IN_ROW || totalErrorsInRow >= MAX_TOTAL_ERRORS_IN_ROW) return
			if (failure != null) delay(ERROR_COOLDOWN_MS)
			updateProgressNotification(R.string.bulk_track_linking)
		}
		store.update { it.copy(phase = Phase.DONE) }
		val linked = store.state.value.items.count { it.link == LinkState.LINKED }
		notifyDone(
			title = R.string.bulk_track_link_done,
			text = applicationContext.resources.getQuantityString(R.plurals.bulk_track_linked, linked, linked),
		)
	}

	private fun Manga.toItem(
		match: Match,
		candidates: List<ScrobblerManga>,
		isChecked: Boolean = false,
		duplicateOf: String? = null,
	) = BulkTrackItem(
		mangaId = id,
		title = title,
		coverUrl = coverUrl,
		source = source.name,
		match = match,
		candidates = candidates.take(MAX_CANDIDATES).map { it.toCandidate() },
		isChecked = isChecked,
		duplicateOf = duplicateOf,
	)

	override suspend fun getForegroundInfo(): ForegroundInfo {
		val channel = NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
			.setName(applicationContext.getString(R.string.bulk_track))
			.setShowBadge(false)
			.setVibrationEnabled(false)
			.setSound(null, null)
			.setLightsEnabled(false)
			.build()
		notificationManager.createNotificationChannel(channel)
		val isLinking = store.state.value.phase == Phase.LINKING
		val notification = buildProgressNotification(if (isLinking) R.string.bulk_track_linking else R.string.bulk_track_scanning)
		return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
			ForegroundInfo(FOREGROUND_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
		} else {
			ForegroundInfo(FOREGROUND_ID, notification)
		}
	}

	private fun buildProgressNotification(title: Int) = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
		.setContentTitle(applicationContext.getString(title))
		.setPriority(NotificationCompat.PRIORITY_MIN)
		.setCategory(NotificationCompat.CATEGORY_PROGRESS)
		.setSilent(true)
		.setOngoing(true)
		.setOnlyAlertOnce(true)
		.setSmallIcon(R.drawable.general_notification)
		.setContentIntent(screenIntent())
		.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
		.addAction(
			appcompatR.drawable.abc_ic_clear_material,
			applicationContext.getString(android.R.string.cancel),
			workManager.createCancelPendingIntent(id),
		).apply {
			val progress = store.state.value.progress()
			setProgress(progress.total, progress.done, progress.total == 0)
		}.build()

	private fun updateProgressNotification(title: Int) {
		if (applicationContext.checkNotificationPermission(CHANNEL_ID)) {
			notificationManager.notify(FOREGROUND_ID, buildProgressNotification(title))
		}
	}

	private fun notifyDone(title: Int, text: String) {
		if (!applicationContext.checkNotificationPermission(CHANNEL_ID)) return
		val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
			.setContentTitle(applicationContext.getString(title))
			.setContentText(text)
			.setSmallIcon(R.drawable.general_notification)
			.setAutoCancel(true)
			.setContentIntent(screenIntent())
			.build()
		notificationManager.notify(DONE_ID, notification)
	}

	private fun screenIntent() = PendingIntentCompat.getActivity(
		applicationContext,
		0,
		AppRouter.bulkTrackIntent(applicationContext),
		0,
		false,
	)

	companion object {

		private const val NAME = "bulk_track"
		private const val CHANNEL_ID = "bulk_track"
		// 41 and 42 belong to backups, TTS and Kotatsu migration
		private const val FOREGROUND_ID = 51
		private const val DONE_ID = 52
		private const val MAX_CANDIDATES = 8
		private const val MAX_ERRORS_IN_ROW = 3
		private const val MAX_TOTAL_ERRORS_IN_ROW = 15
		private const val ERROR_COOLDOWN_MS = 2_000L

		fun start(workManager: WorkManager) {
			val request = OneTimeWorkRequestBuilder<BulkTrackWorker>()
				.setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
				.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
				.build()
			// The step to run lives in the store, so a new run always takes over from an old one
			workManager.enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request)
		}

		fun cancel(workManager: WorkManager) {
			workManager.cancelUniqueWork(NAME)
		}

		/** Whether a run is going or waiting (for a network connection, say). */
		fun observeIsActive(workManager: WorkManager): Flow<Boolean> =
			workManager.getWorkInfosForUniqueWorkFlow(NAME).map { infos -> infos.any { !it.state.isFinished } }
	}
}

private const val MAX_RATE_LIMIT_RETRIES = 6
private const val BASE_RETRY_BACKOFF_MS = 30_000L
private const val MAX_RETRY_BACKOFF_MS = 300_000L
private const val MAX_RETRY_WAIT_MS = 310_000L
private const val RETRY_MARGIN_MS = 250L

/**
 * Retries a tracker step when the server (or shared rate limiter) enforces a 429 lockout, using
 * coroutine [wait] so the worker stays cleanly cancellable without holding network threads.
 * Per-HTTP-request pacing and header tracking live in [org.koitharu.kotatsu.scrobbling.common.data.TrackerRateLimitInterceptor].
 */
internal fun retryOnRateLimit(
	wait: suspend (Long) -> Unit = ::delay,
): TrackerCall = { block ->
	var attempt = 0
	while (true) {
		try {
			block()
			break
		} catch (e: TooManyRequestExceptions) {
			if (++attempt > MAX_RATE_LIMIT_RETRIES) throw e
			val serverDelay = e.getRetryDelay().takeIf { it > 0L }
			if (serverDelay != null && serverDelay > MAX_RETRY_WAIT_MS) {
				// Multi-hour lockout or ban: pause the run instead of waiting indefinitely
				throw e
			}
			val waitMs = if (serverDelay != null) {
				val escalatingFloor = if (attempt <= 1) {
					0L
				} else {
					(BASE_RETRY_BACKOFF_MS * (1L shl (attempt - 2).coerceAtMost(4))).coerceAtMost(MAX_RETRY_BACKOFF_MS)
				}
				maxOf(serverDelay + RETRY_MARGIN_MS, escalatingFloor).coerceAtMost(MAX_RETRY_WAIT_MS)
			} else {
				(BASE_RETRY_BACKOFF_MS * (1L shl (attempt - 1).coerceAtMost(4))).coerceAtMost(MAX_RETRY_BACKOFF_MS)
			}
			wait(waitMs)
		}
	}
}

/** Library titles in the session's categories that are neither linked to its tracker nor scanned yet. */
suspend fun MangaDatabase.scanQueue(state: BulkTrackState): List<Long> {
	val linked = getScrobblingDao().findMangaIds(state.service).toHashSet()
	// A search that failed counts as not scanned, so continuing tries it again
	val scanned = state.items.filter { it.match != Match.ERROR }.mapTo(HashSet()) { it.mangaId }
	return getFavouritesDao().findMangaIdsInCategories(state.categoryIds).filter { it !in linked && it !in scanned }
}

fun ScrobblerManga.toCandidate() = BulkTrackCandidate(
	id = id,
	name = name,
	cover = cover,
	url = url,
	kind = kind,
	year = year,
	chapters = chapters,
	isBestMatch = isBestMatch,
)

/** Done / total for the step the session is on. */
fun BulkTrackState.progress(): BulkTrackProgress = when (phase) {
	Phase.LINKING, Phase.DONE -> {
		val queued = items.filter { it.isChecked || it.link != LinkState.NONE }
		BulkTrackProgress(done = queued.count { it.link != LinkState.NONE }, total = queued.size)
	}

	else -> BulkTrackProgress(done = items.size, total = scanTotal.coerceAtLeast(items.size))
}

data class BulkTrackProgress(val done: Int, val total: Int)
