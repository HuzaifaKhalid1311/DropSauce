package org.koitharu.kotatsu.history.domain

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.processLifecycleScope
import org.koitharu.kotatsu.history.data.HistoryRepository
import org.koitharu.kotatsu.core.logs.breadcrumb
import org.koitharu.kotatsu.local.data.isEpub
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.reader.ui.ReaderState
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HistoryUpdateUseCase @Inject constructor(
	private val historyRepository: HistoryRepository,
) {

	private val pendingLock = Any()
	private data class PendingSave(val state: ReaderState, val percent: Float, val committed: CompletableDeferred<Unit>, val job: Job)
	private val pending = HashMap<Long, PendingSave>()

	/** Latest already-queued native history state, before its database transaction completes. */
	fun pendingState(mangaId: Long): ReaderState? = synchronized(pendingLock) {
		pending[mangaId]?.takeUnless { it.committed.isCompleted }?.state
	}

	/** Read history only after the previous reader's database commit. */
	suspend fun awaitPendingSave(mangaId: Long) {
		while (true) {
			val save = synchronized(pendingLock) { pending[mangaId] } ?: return
			save.committed.await()
			synchronized(pendingLock) {
				if (pending[mangaId] === save) pending.remove(mangaId)
			}
		}
	}

	suspend operator fun invoke(manga: Manga, readerState: ReaderState, percent: Float) {
		historyRepository.addOrUpdate(
			manga = manga,
			chapterId = readerState.chapterId,
			page = readerState.page,
			scroll = readerState.scroll,
			percent = percent,
			force = false,
		)
	}

	fun invokeAsync(
		manga: Manga,
		readerState: ReaderState,
		percent: Float,
	): Job {
		val job = synchronized(pendingLock) {
			val previous = pending[manga.id]
			if (previous != null && !previous.committed.isCompleted && previous.state == readerState && previous.percent == percent) {
				return previous.job
			}
			val committed = CompletableDeferred<Unit>()
			val next = processLifecycleScope.launch(Dispatchers.Default, CoroutineStart.LAZY) {
				previous?.committed?.await()
				runCatchingCancellable {
					withContext(NonCancellable) {
						historyRepository.addOrUpdate(
							manga = manga,
							chapterId = readerState.chapterId,
							page = readerState.page,
							scroll = readerState.scroll,
							percent = percent,
							force = false,
							onCommitted = {
									committed.complete(Unit)
									if (manga.isEpub) breadcrumb("HtmlReader") {
										"history transaction committed chapterId=${readerState.chapterId} page=${readerState.page} scroll=${readerState.scroll}"
									}
								},
						)
					}
				}.onFailure { it.printStackTraceDebug() }
			}
			val save = PendingSave(readerState, percent, committed, next)
			pending[manga.id] = save
			next.invokeOnCompletion {
				committed.complete(Unit)
				synchronized(pendingLock) {
					if (pending[manga.id] === save) pending.remove(manga.id)
				}
			}
			next
		}
		job.start()
		return job
	}
}
