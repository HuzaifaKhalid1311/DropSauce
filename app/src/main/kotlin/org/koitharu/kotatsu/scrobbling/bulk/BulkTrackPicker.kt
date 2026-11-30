package org.koitharu.kotatsu.scrobbling.bulk

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.scrobbling.bulk.BulkTrackItem.LinkState
import org.koitharu.kotatsu.scrobbling.bulk.BulkTrackItem.Match
import org.koitharu.kotatsu.scrobbling.common.domain.LinkScrobblerUseCase
import org.koitharu.kotatsu.scrobbling.common.domain.Scrobbler
import javax.inject.Inject
import javax.inject.Singleton

/** Changes made to one Link your library row, from the results list or from the tracking sheet. */
@Singleton
class BulkTrackPicker @Inject constructor(
	private val store: BulkTrackStore,
	private val db: MangaDatabase,
	private val scrobblers: Set<@JvmSuppressWildcards Scrobbler>,
	private val mangaDataRepository: MangaDataRepository,
	private val linkScrobblerUseCase: LinkScrobblerUseCase,
) {

	/** One change at a time, so a reconcile never lands in the middle of a relink and undoes it. */
	private val mutex = Mutex()

	/**
	 * Makes [choice] the entry for [mangaId] and ticks it. A title that is already linked moves over right
	 * away: the new entry is linked first, and only then is the old one dropped from the user's list —
	 * and only if this session created it and it is still the one linked.
	 */
	suspend fun pick(mangaId: Long, choice: BulkTrackCandidate) = mutex.withLock {
		val item = store.state.value.items.find { it.mangaId == mangaId } ?: return@withLock
		val candidates = listOf(choice) + item.candidates.filterNot { it.id == choice.id }
		if (item.link != LinkState.LINKED || item.choice?.id == choice.id) {
			// A pick from a search that found nothing related makes the row a normal one
			val match = if (item.match == Match.NOT_FOUND) Match.UNSURE else item.match
			store.updateItem(mangaId) { it.copy(candidates = candidates, isChecked = true, match = match) }
			return@withLock
		}
		val scrobbler = scrobbler()
		val old = db.getScrobblingDao().find(scrobbler.scrobblerService.id, mangaId)
		val dropOld = item.isNew && old?.targetId == item.choice?.id
		// Local only: if the new link fails, the old entry is still on the website to link again
		scrobbler.unregisterScrobbling(mangaId)
		store.updateItem(mangaId) { it.copy(link = LinkState.NONE, isNew = false) }
		val manga = checkNotNull(mangaDataRepository.findMangaById(mangaId, withChapters = true))
		val isNew = linkScrobblerUseCase(scrobbler, manga, choice.id, isBulk = true)
		store.updateItem(mangaId) {
			it.copy(candidates = candidates, isChecked = true, link = LinkState.LINKED, isNew = isNew)
		}
		if (dropOld && old != null) {
			runCatchingCancellable { scrobbler.removeFromList(old) }.onFailure { it.printStackTraceDebug() }
		}
	}

	suspend fun unlink(mangaId: Long, removeFromList: Boolean) = mutex.withLock {
		scrobbler().unregisterScrobbling(mangaId, removeFromList)
		store.updateItem(mangaId) { it.copy(isChecked = false, link = LinkState.NONE, isNew = false) }
	}

	/**
	 * Rows saying "linked" whose link was since changed or removed elsewhere (a title's own page, sync)
	 * go back to unlinked, so nothing here acts on — or deletes — an entry the row no longer owns.
	 */
	suspend fun reconcile() = mutex.withLock {
		val service = store.state.value.service
		if (service == 0) return@withLock
		val links = db.getScrobblingDao().findAllOf(service).associate { it.mangaId to it.targetId }
		store.update { state ->
			state.copy(
				items = state.items.map {
					if (it.link == LinkState.LINKED && links[it.mangaId] != it.choice?.id) {
						it.copy(link = LinkState.NONE, isNew = false, isChecked = false)
					} else {
						it
					}
				},
			)
		}
	}

	private fun scrobbler(): Scrobbler {
		val service = store.state.value.service
		return checkNotNull(scrobblers.find { it.scrobblerService.id == service && it.isEnabled }) {
			"Tracker $service is not signed in"
		}
	}
}
