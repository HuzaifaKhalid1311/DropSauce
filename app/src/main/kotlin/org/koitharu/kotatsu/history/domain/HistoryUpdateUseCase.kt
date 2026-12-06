package org.koitharu.kotatsu.history.domain

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.processLifecycleScope
import org.koitharu.kotatsu.history.data.HistoryRepository
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.reader.ui.ReaderState
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HistoryUpdateUseCase @Inject constructor(
	private val historyRepository: HistoryRepository,
) {
	private class PendingWrite(
		val manga: Manga,
		val readerState: ReaderState,
		val percent: Float,
	)

	private class Slot {
		var latest: PendingWrite? = null
		var running: Boolean = false
		var dbDone: CompletableDeferred<Unit> = CompletableDeferred(Unit)
	}

	private val slots = ConcurrentHashMap<Long, Slot>()

	suspend operator fun invoke(
		manga: Manga,
		readerState: ReaderState,
		percent: Float,
	) {
		historyRepository.addOrUpdate(
			manga = manga,
			chapterId = readerState.chapterId,
			page = readerState.page,
			scroll = readerState.scroll,
			percent = percent,
			force = false,
		)
	}

	/**
	 * Suspends only until any queued async DB write for [mangaId] commits to SQLite, so reopening a
	 * book right after closing it always reads the freshly saved position without waiting on network
	 * trackers or scrobblers.
	 */
	suspend fun awaitPending(mangaId: Long) {
		while (true) {
			val deferred = synchronized(slots) { slots[mangaId]?.dbDone } ?: return
			deferred.await()
			val current = synchronized(slots) { slots[mangaId]?.dbDone }
			if (current == null || current === deferred) return
		}
	}

	/**
	 * Coalesces rapid async saves per manga and persists them in order off the main thread.
	 * Network notifications (trackers/scrobblers) run decoupled from the DB queue so a slow tracker
	 * never stalls subsequent writes or [awaitPending].
	 */
	fun invokeAsync(
		manga: Manga,
		readerState: ReaderState,
		percent: Float,
	) {
		val mangaId = manga.id
		val (slot, shouldLaunch) = synchronized(slots) {
			val target = slots.getOrPut(mangaId) { Slot() }
			target.latest = PendingWrite(manga, readerState, percent)
			if (target.dbDone.isCompleted) {
				target.dbDone = CompletableDeferred()
			}
			val start = !target.running
			if (start) target.running = true
			target to start
		}
		if (!shouldLaunch) return

		processLifecycleScope.launch(Dispatchers.Default) {
			while (true) {
				val write = synchronized(slots) {
					val next = slot.latest
					slot.latest = null
					if (next == null) {
						slot.running = false
						slot.dbDone.complete(Unit)
						slots.remove(mangaId, slot)
						return@launch
					}
					next
				}
				val chapterChanged = runCatchingCancellable {
					withContext(NonCancellable) {
						historyRepository.addOrUpdateDbOnly(
							manga = write.manga,
							chapterId = write.readerState.chapterId,
							page = write.readerState.page,
							scroll = write.readerState.scroll,
							percent = write.percent,
							force = false,
						)
					}
				}.onFailure {
					it.printStackTraceDebug()
				}.getOrNull()
				synchronized(slots) {
					if (slot.latest == null) {
						slot.dbDone.complete(Unit)
					}
				}
				if (chapterChanged != null) {
					historyRepository.notifyHistoryChangedAsync(
						manga = write.manga,
						chapterId = write.readerState.chapterId,
						updateScrobblers = chapterChanged,
					)
				}
			}
		}
	}
}
