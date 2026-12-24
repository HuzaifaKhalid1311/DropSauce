package org.koitharu.kotatsu.list.domain

import android.annotation.SuppressLint
import android.content.Context
import androidx.annotation.ColorRes
import androidx.annotation.IntDef
import androidx.collection.MutableScatterSet
import androidx.collection.ScatterSet
import dagger.Reusable
import dagger.hilt.android.qualifiers.ApplicationContext
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.core.prefs.ProgressIndicatorMode
import org.koitharu.kotatsu.core.ui.model.MangaOverride
import org.koitharu.kotatsu.core.ui.widgets.ChipsView
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.history.data.HistoryDao
import org.koitharu.kotatsu.history.data.HistoryRepository
import kotlin.math.ceil
import org.koitharu.kotatsu.list.ui.model.MangaCompactListModel
import org.koitharu.kotatsu.list.ui.model.MangaDetailedListModel
import org.koitharu.kotatsu.list.ui.model.MangaGridModel
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.local.data.index.LocalMangaIndex
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.tracker.domain.TrackingRepository
import org.koitharu.kotatsu.core.db.dao.FeedIndexRow
import org.koitharu.kotatsu.tracker.data.parseLogChapters
import org.koitharu.kotatsu.tracker.domain.model.TrackingLogItem
import org.koitharu.kotatsu.tracker.ui.feed.model.FeedItem
import javax.inject.Inject

@Reusable
class MangaListMapper @Inject constructor(
	@ApplicationContext context: Context,
	private val settings: AppSettings,
	private val trackingRepository: TrackingRepository,
	private val historyRepository: HistoryRepository,
	private val favouritesRepository: FavouritesRepository,
	private val localMangaIndex: LocalMangaIndex,
	private val dataRepository: MangaDataRepository,
	private val db: MangaDatabase,
) {

	private val dict by lazy { readTagsDict(context) }

	suspend fun toListModelList(
		manga: Collection<Manga>,
		mode: ListMode,
		@Flags flags: Int = DEFAULTS,
	): List<MangaListModel> = ArrayList<MangaListModel>(manga.size).apply {
		toListModelList(
			destination = this,
			manga = manga,
			mode = mode,
			flags = flags,
		)
	}

	suspend fun toListModelList(
		destination: MutableCollection<in MangaListModel>,
		manga: Collection<Manga>,
		mode: ListMode,
		@Flags flags: Int = DEFAULTS,
	) {
		if (manga.isEmpty()) return
		val options = getOptions(flags)
		val overrides = dataRepository.getOverrides()
		val ids = manga.mapTo(HashSet(manga.size)) { it.id }
		val counters = if (settings.isTrackerEnabled) {
			db.getTracksDao().findNewChaptersMap(ids)
		} else {
			emptyMap()
		}
		val needExtras = mode != ListMode.LIST
		val progressMode = settings.progressIndicatorMode
		val isProgressEnabled = options.isBadgeEnabled(PROGRESS) && progressMode != ProgressIndicatorMode.NONE
		val progressMap = if (isProgressEnabled) {
			val rawProgress = db.getHistoryDao().findProgressMap(ids)
			HashMap<Long, ReadingProgress>(rawProgress.size).apply {
				for ((mangaId, row) in rawProgress) {
					val fixedPercent = if (ReadingProgress.isCompleted(row.percent)) 1f else row.percent
					val progress = ReadingProgress(
						percent = fixedPercent,
						totalChapters = row.chaptersCount,
						mode = progressMode,
					)
					if (progress.isValid()) {
						put(mangaId, progress)
					}
				}
				if (mode == ListMode.LIST && options.isBadgeEnabled(UNREAD)) {
					// Compact rows also show titles that haven't been started, as "0 / N".
					val unread = ids - rawProgress.keys
					val counts = db.getChaptersDao().findCounts(unread)
					unread.associateWithTo(this) { ReadingProgress(0f, counts[it] ?: 0, progressMode) }
				}
			}
		} else {
			emptyMap()
		}
		val lastReadMap = if (mode == ListMode.DETAILED_LIST) {
			db.getHistoryDao().findLastReadMap(ids)
		} else {
			emptyMap()
		}
		val detailedChapterCounts = if (mode == ListMode.DETAILED_LIST) {
			val unread = ids - lastReadMap.keys
			if (unread.isNotEmpty()) db.getChaptersDao().findCounts(unread) else emptyMap()
		} else {
			emptyMap()
		}
		val favouriteIds = if (needExtras && options.isBadgeEnabled(FAVORITE)) {
			db.getFavouritesDao().findFavouriteIds(ids)
		} else {
			emptySet()
		}
		val savedIds = if (needExtras && options.isBadgeEnabled(SAVED)) {
			localMangaIndex.findSavedIds(ids)
		} else {
			emptySet()
		}
		val isTitleOverCover = if (mode == ListMode.GRID || mode == ListMode.COVER_ONLY) {
			settings.isTitleOverCover
		} else {
			false
		}
		val isGridSpacingIncreased = if (mode == ListMode.GRID || mode == ListMode.COVER_ONLY) {
			settings.isGridSpacingIncreased
		} else {
			false
		}
		manga.mapTo(destination) { item ->
			val id = item.id
			when (mode) {
				ListMode.LIST -> MangaCompactListModel(
					manga = item,
					override = overrides[id],
					counter = counters[id] ?: 0,
					progress = progressMap[id],
				)
				ListMode.DETAILED_LIST -> {
					val lastRead = lastReadMap[id]
					MangaDetailedListModel(
						manga = item,
						override = overrides[id],
						counter = counters[id] ?: 0,
						progress = progressMap[id],
						isFavorite = id in favouriteIds,
						isSaved = id in savedIds,
						tags = mapTags(item.tags),
						lastReadChapterNumber = lastRead?.resolvedChapterNumber(),
						lastReadChapterName = lastRead?.resolvedChapterName(),
						lastReadAt = lastRead?.updatedAt ?: 0L,
						totalChapters = detailedChapterCounts[id] ?: 0,
					)
				}
				ListMode.GRID -> MangaGridModel(
					manga = item,
					override = overrides[id],
					counter = counters[id] ?: 0,
					progress = progressMap[id],
					isFavorite = id in favouriteIds,
					isSaved = id in savedIds,
					isTitleHidden = false,
					isTitleOverCover = isTitleOverCover,
					isGridSpacingIncreased = isGridSpacingIncreased,
				)
				ListMode.COVER_ONLY -> MangaGridModel(
					manga = item,
					override = overrides[id],
					counter = counters[id] ?: 0,
					progress = progressMap[id],
					isFavorite = id in favouriteIds,
					isSaved = id in savedIds,
					isTitleHidden = true,
					isTitleOverCover = isTitleOverCover,
					isGridSpacingIncreased = isGridSpacingIncreased,
				)
			}
		}
	}

	suspend fun toListModel(
		manga: Manga,
		mode: ListMode,
		@Flags flags: Int = DEFAULTS,
	): MangaListModel = toListModelImpl(
		manga = manga,
		mode = mode,
		options = getOptions(flags),
		override = dataRepository.getOverride(manga.id),
	)

	private suspend fun <T> resolveChapters(
		rows: Collection<T>,
		mangaId: (T) -> Long,
		chapters: (T) -> List<TrackingLogItem.Chapter>,
	): Map<T, List<TrackingLogItem.Chapter>> {
		val history = db.getHistoryDao().findChapterIds(rows.mapTo(HashSet(), mangaId))
		val entries = rows.associateWith(chapters)
		if (history.isEmpty()) return entries
		val needed = history.values.toHashSet()
		for ((row, list) in entries) {
			if (mangaId(row) in history) list.mapNotNullTo(needed) { it.id }
		}
		val indices = db.getChaptersDao().findIndices(history.keys, needed)
		return entries.mapValues { (row, list) ->
			val id = mangaId(row)
			val byChapter = indices[id] ?: return@mapValues list
			val read = history[id]?.let(byChapter::get) ?: return@mapValues list
			list.map { chapter ->
				val index = chapter.id?.let(byChapter::get)
				chapter.copy(isNew = index == null || index > read)
			}
		}
	}

	suspend fun unreadRows(rows: List<FeedIndexRow>): List<FeedIndexRow> =
		resolveChapters(rows, { it.mangaId }) { parseLogChapters(it.names.orEmpty(), it.chapterIds.orEmpty()) }
			.filterValues { chapters -> chapters.any { it.isNew } }.keys.toList()

	suspend fun toFeedItems(logItems: Collection<TrackingLogItem>): List<FeedItem> {
		if (logItems.isEmpty()) return emptyList()
		val overrides = dataRepository.getOverrides()
		return resolveChapters(logItems, { it.manga.id }, { it.chapters }).map { (logItem, chapters) ->
			val isNew = logItem.isNew && chapters.any { it.isNew }
			FeedItem(
				id = logItem.id,
				override = overrides[logItem.manga.id],
				chapters = chapters,
				manga = logItem.manga,
				isNew = isNew,
			)
		}
	}

	fun mapTags(tags: Collection<MangaTag>) = tags.map {
		ChipsView.ChipModel(
			tint = getTagTint(it),
			title = it.title,
			data = it,
		)
	}

	private suspend fun toCompactListModel(
		manga: Manga,
		@Options options: Int,
		override: MangaOverride?,
	) = MangaCompactListModel(
		manga = manga,
		override = override,
		counter = getCounter(manga.id),
		progress = getProgress(manga.id, options),
	)

	private suspend fun toDetailedListModel(
		manga: Manga,
		@Options options: Int,
		override: MangaOverride?,
	): MangaDetailedListModel {
		val lastRead = db.getHistoryDao().findLastRead(manga.id)
		val totalChapters = if (lastRead == null) {
			db.getChaptersDao().findCounts(listOf(manga.id))[manga.id] ?: 0
		} else {
			0
		}
		return MangaDetailedListModel(
			manga = manga,
			override = override,
			counter = getCounter(manga.id),
			progress = getProgress(manga.id, options),
			isFavorite = isFavorite(manga.id, options),
			isSaved = isSaved(manga.id, options),
			tags = mapTags(manga.tags),
			lastReadChapterNumber = lastRead?.resolvedChapterNumber(),
			lastReadChapterName = lastRead?.resolvedChapterName(),
			lastReadAt = lastRead?.updatedAt ?: 0L,
			totalChapters = totalChapters,
		)
	}

	private fun HistoryDao.HistoryLastRead.resolvedChapterNumber(): Float? = when {
		chapterNumber != null && chapterNumber > 0f -> chapterNumber
		!chapterName.isNullOrBlank() -> null
		chaptersCount > 0 && percent > 0f -> ceil(percent * chaptersCount - 0.01f).coerceIn(1f, chaptersCount.toFloat())
		else -> null
	}

	private fun HistoryDao.HistoryLastRead.resolvedChapterName(): String? =
		if (chapterNumber != null && chapterNumber > 0f) null else chapterName?.trim()?.takeIf { it.isNotEmpty() }

	private suspend fun toGridModel(
		manga: Manga,
		@Options options: Int,
		override: MangaOverride?,
		isTitleHidden: Boolean,
	) = MangaGridModel(
		manga = manga,
		override = override,
		counter = getCounter(manga.id),
		progress = getProgress(manga.id, options),
		isFavorite = isFavorite(manga.id, options),
		isSaved = isSaved(manga.id, options),
		isTitleHidden = isTitleHidden,
		isTitleOverCover = settings.isTitleOverCover,
		isGridSpacingIncreased = settings.isGridSpacingIncreased,
	)

	private suspend fun toListModelImpl(
		manga: Manga,
		mode: ListMode,
		@Options options: Int,
		override: MangaOverride?,
	): MangaListModel = when (mode) {
		ListMode.LIST -> toCompactListModel(manga, options, override)
		ListMode.DETAILED_LIST -> toDetailedListModel(manga, options, override)
		ListMode.GRID -> toGridModel(manga, options, override, false)
		ListMode.COVER_ONLY -> toGridModel(manga, options, override, true)
	}

	private suspend fun getCounter(mangaId: Long): Int {
		return if (settings.isTrackerEnabled) {
			trackingRepository.getNewChaptersCount(mangaId)
		} else {
			0
		}
	}

	private suspend fun getProgress(mangaId: Long, @Options options: Int): ReadingProgress? {
		return if (options.isBadgeEnabled(PROGRESS)) {
			historyRepository.getProgress(mangaId, settings.progressIndicatorMode)
		} else {
			null
		}
	}

	private suspend fun isFavorite(mangaId: Long, @Options options: Int): Boolean {
		return options.isBadgeEnabled(FAVORITE) && favouritesRepository.isFavorite(mangaId)
	}

	private suspend fun isSaved(mangaId: Long, @Options options: Int): Boolean {
		return options.isBadgeEnabled(SAVED) && mangaId in localMangaIndex
	}

	@ColorRes
	private fun getTagTint(tag: MangaTag): Int {
		return if (tag.title.lowercase() in dict) {
			R.color.warning
		} else {
			0
		}
	}

	private fun readTagsDict(context: Context): ScatterSet<String> =
		context.resources.openRawResource(R.raw.tags_warnlist).use {
			val set = MutableScatterSet<String>()
			it.bufferedReader().forEachLine { x ->
				val line = x.trim().lowercase()
				if (line.isNotEmpty()) {
					set.add(line)
				}
			}
			set.trim()
			set
		}

	private fun Int.isBadgeEnabled(@Options badge: Int) = this and badge == badge

	@Options
	@SuppressLint("WrongConstant")
	private fun getOptions(@Flags flags: Int): Int {
		var options = settings.getMangaListBadges() or PROGRESS or UNREAD
		options = options and flags.inv()
		return options
	}

	@IntDef(DEFAULTS, NO_SAVED, NO_PROGRESS, NO_FAVORITE, NO_UNREAD, flag = true)
	@Retention(AnnotationRetention.SOURCE)
	annotation class Flags

	@IntDef(NONE, SAVED, FAVORITE, PROGRESS, UNREAD)
	@Retention(AnnotationRetention.SOURCE)
	private annotation class Options

	companion object {

		private const val NONE = 0
		private const val SAVED = 1
		private const val PROGRESS = 2
		private const val FAVORITE = 4
		private const val UNREAD = 8

		const val DEFAULTS = NONE
		const val NO_SAVED = SAVED
		const val NO_PROGRESS = PROGRESS
		const val NO_FAVORITE = FAVORITE

		/** For lists of titles to discover: "0 / ?" would be on nearly every compact row. */
		const val NO_UNREAD = UNREAD
	}
}
