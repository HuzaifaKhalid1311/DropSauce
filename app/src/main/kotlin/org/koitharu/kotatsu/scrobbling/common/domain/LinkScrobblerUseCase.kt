package org.koitharu.kotatsu.scrobbling.common.domain

import dagger.Reusable
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.history.data.HistoryRepository
import org.koitharu.kotatsu.list.domain.ReadingProgress
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus
import javax.inject.Inject

/** Links one title to one tracker entry, the same way for the tracking sheet and for bulk linking. */
@Reusable
class LinkScrobblerUseCase @Inject constructor(
	private val historyRepository: HistoryRepository,
) {

	/**
	 * @param isBulk pushes progress only from chapters already cached with [manga] and never fails on it,
	 * so hundreds of links never wake the extensions up.
	 * @return `true` when a new entry was created on the tracker, `false` when an existing one was adopted.
	 */
	suspend operator fun invoke(
		scrobbler: Scrobbler,
		manga: Manga,
		targetId: Long,
		call: TrackerCall = DirectCall,
		isBulk: Boolean = false,
	): Boolean {
		val history = historyRepository.getOne(manga)
		val wasAlreadyTracked = scrobbler.linkManga(
			mangaId = manga.id,
			targetId = targetId,
			fallbackStatus = when {
				history == null -> ScrobblingStatus.PLANNED
				ReadingProgress.isCompleted(history.percent) -> ScrobblingStatus.COMPLETED
				else -> ScrobblingStatus.READING
			},
			call = call,
		)
		// A tracker that is already ahead of local history keeps its count; progress sync pulls it
		// back into the app instead of the app pushing it backwards. A brand-new entry has no
		// pre-existing remote progress worth preserving even if the server initializes chapter to 1.
		if (history != null && (!wasAlreadyTracked || !scrobbler.hasRemoteProgress(manga.id))) {
			if (!isBulk) {
				call { scrobbler.scrobble(manga, history.chapterId) }
			} else if (!manga.chapters.isNullOrEmpty()) {
				runCatchingCancellable {
					call { scrobbler.scrobble(manga, history.chapterId) }
				}.onFailure { it.printStackTraceDebug() }
			}
		}
		return !wasAlreadyTracked
	}
}
