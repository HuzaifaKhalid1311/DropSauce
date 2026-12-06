package org.koitharu.kotatsu.scrobbling.bulk

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The one Link your library session: what was scanned, what the user ticked and what got linked. A JSON
 * file shared by the screen and the worker, kept out of the database because every synced table needs
 * Google Drive triggers.
 */
@Singleton
class BulkTrackStore @Inject constructor(
	@ApplicationContext context: Context,
) {

	private val file = File(context.filesDir, "bulk_track.json")
	private val mutex = Mutex()
	private val json = Json { ignoreUnknownKeys = true }
	private var isLoaded = false
	private val _state = MutableStateFlow(BulkTrackState())
	val state: StateFlow<BulkTrackState> = _state.asStateFlow()

	suspend fun load() = mutex.withLock { ensureLoaded() }

	suspend fun update(transform: (BulkTrackState) -> BulkTrackState) = mutex.withLock {
		ensureLoaded()
		val updated = transform(_state.value)
		if (updated != _state.value) {
			_state.value = updated
			write(updated)
		}
	}

	suspend fun updateItem(mangaId: Long, transform: (BulkTrackItem) -> BulkTrackItem) = update { state ->
		state.copy(items = state.items.map { if (it.mangaId == mangaId) transform(it) else it })
	}

	private suspend fun ensureLoaded() {
		if (isLoaded) return
		_state.value = withContext(Dispatchers.IO) {
			runCatching {
				if (file.exists()) json.decodeFromString<BulkTrackState>(file.readText()) else BulkTrackState()
			}.onFailure { it.printStackTraceDebug() }.getOrDefault(BulkTrackState())
		}
		isLoaded = true
	}

	private suspend fun write(state: BulkTrackState) = withContext(Dispatchers.IO) {
		runCatching {
			val tmp = File(file.path + ".tmp")
			tmp.writeText(json.encodeToString(state))
			tmp.renameTo(file)
		}.onFailure { it.printStackTraceDebug() }
	}
}

@Serializable
data class BulkTrackState(
	val phase: Phase = Phase.SETUP,
	/** The tracker this session links to, by [org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService.id]. */
	val service: Int = 0,
	val categoryIds: Set<Long> = emptySet(),
	/** Titles the scan set out to check, for its progress bar. */
	val scanTotal: Int = 0,
	val items: List<BulkTrackItem> = emptyList(),
) {

	enum class Phase { SETUP, SCANNING, REVIEW, LINKING, DONE }
}

@Serializable
data class BulkTrackItem(
	val mangaId: Long,
	val title: String,
	val coverUrl: String?,
	val source: String,
	val match: Match,
	/** Search results; the first one is what gets linked. */
	val candidates: List<BulkTrackCandidate> = emptyList(),
	val isChecked: Boolean = false,
	val link: LinkState = LinkState.NONE,
	/** The tracker had no entry before this session added one, so removing it from the list is the safe default. */
	val isNew: Boolean = false,
	/** For [Match.DUPLICATE]: the library title already using the same entry. */
	val duplicateOf: String? = null,
) {

	/** What gets linked. Results of a search that found nothing related are kept for the sheet, never suggested. */
	val choice: BulkTrackCandidate?
		get() = if (match == Match.NOT_FOUND) null else candidates.firstOrNull()

	/** The second tab holds sure matches and everything already linked; the first tab, the rest. */
	val isDone: Boolean
		get() = match == Match.EXACT || link == LinkState.LINKED

	enum class Match {
		/** Exactly one result had the same title. Ticked from the start. */
		EXACT,

		/** Results came back, but none or several had the same title. */
		UNSURE,

		/** The exact match is already linked to another library title. */
		DUPLICATE,

		/** Nothing came back that shares a word with the title. */
		NOT_FOUND,

		/** The search itself kept failing. */
		ERROR,
	}

	enum class LinkState { NONE, LINKED, FAILED }
}

@Serializable
data class BulkTrackCandidate(
	val id: Long,
	val name: String,
	val cover: String?,
	val url: String,
	val kind: String? = null,
	val year: Int? = null,
	val chapters: Int? = null,
	val isBestMatch: Boolean = false,
)
