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
import org.koitharu.kotatsu.history.data.HistoryRepository
import org.koitharu.kotatsu.list.ui.model.MangaCompactListModel
import org.koitharu.kotatsu.list.ui.model.MangaDetailedListModel
import org.koitharu.kotatsu.list.ui.model.MangaGridModel
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.local.data.index.LocalMangaIndex
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.tracker.domain.TrackingRepository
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
		val progressMap = if (needExtras && options.isBadgeEnabled(PROGRESS)) {
			val progressMode = settings.progressIndicatorMode
			if (progressMode == ProgressIndicatorMode.NONE) {
				emptyMap()
			} else {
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
				}
			}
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
					subtitle = item.authors.joinToString(", "),
					counter = counters[id] ?: 0,
				)
				ListMode.DETAILED_LIST -> MangaDetailedListModel(
					subtitle = item.altTitles.firstOrNull(),
					manga = item,
					override = overrides[id],
					counter = counters[id] ?: 0,
					progress = progressMap[id],
					isFavorite = id in favouriteIds,
					isSaved = id in savedIds,
					tags = mapTags(item.tags),
				)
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

	suspend fun toFeedItems(logItems: Collection<TrackingLogItem>): List<FeedItem> {
		if (logItems.isEmpty()) return emptyList()
		val overrides = dataRepository.getOverrides()
		val mangaIds = logItems.mapTo(HashSet(logItems.size)) { it.manga.id }
		val historyChapterIds = db.getHistoryDao().findChapterIds(mangaIds)
		val neededChapterIds = if (historyChapterIds.isNotEmpty()) {
			HashSet<Long>().apply {
				for (logItem in logItems) {
					val lastReadId = historyChapterIds[logItem.manga.id] ?: continue
					add(lastReadId)
					for (chapter in logItem.chapters) {
						chapter.id?.let(::add)
					}
				}
			}
		} else {
			emptySet()
		}
		val chapterIndices = if (historyChapterIds.isNotEmpty() && neededChapterIds.isNotEmpty()) {
			db.getChaptersDao().findIndices(historyChapterIds.keys, neededChapterIds)
		} else {
			emptyMap()
		}
		return logItems.map { logItem ->
			val historyChapterId = historyChapterIds[logItem.manga.id]
			val chapters = if (historyChapterId != null) {
				val indexByChapter = chapterIndices[logItem.manga.id]
				val lastReadChapterIndex = indexByChapter?.get(historyChapterId)
				if (lastReadChapterIndex != null) {
					logItem.chapters.map { chapter ->
						val chapterIndex = chapter.id?.let { indexByChapter[it] }
						val isNew = chapterIndex == null || chapterIndex > lastReadChapterIndex
						chapter.copy(isNew = isNew)
					}
				} else {
					logItem.chapters
				}
			} else {
				logItem.chapters
			}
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
		subtitle = manga.authors.joinToString(", "),
		counter = getCounter(manga.id, options),
	)

	private suspend fun toDetailedListModel(
		manga: Manga,
		@Options options: Int,
		override: MangaOverride?,
	) = MangaDetailedListModel(
		subtitle = manga.altTitles.firstOrNull(),
		manga = manga,
		override = override,
		counter = getCounter(manga.id, options),
		progress = getProgress(manga.id, options),
		isFavorite = isFavorite(manga.id, options),
		isSaved = isSaved(manga.id, options),
		tags = mapTags(manga.tags),
	)

	private suspend fun toGridModel(
		manga: Manga,
		@Options options: Int,
		override: MangaOverride?,
		isTitleHidden: Boolean,
	) = MangaGridModel(
		manga = manga,
		override = override,
		counter = getCounter(manga.id, options),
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

	private suspend fun getCounter(mangaId: Long, @Options options: Int): Int {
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
		var options = settings.getMangaListBadges() or PROGRESS
		options = options and flags.inv()
		return options
	}

	@IntDef(DEFAULTS, NO_SAVED, NO_PROGRESS, NO_FAVORITE, flag = true)
	@Retention(AnnotationRetention.SOURCE)
	annotation class Flags

	@IntDef(NONE, SAVED, FAVORITE, PROGRESS)
	@Retention(AnnotationRetention.SOURCE)
	private annotation class Options

	companion object {

		private const val NONE = 0
		private const val SAVED = 1
		private const val PROGRESS = 2
		private const val FAVORITE = 4

		const val DEFAULTS = NONE
		const val NO_SAVED = SAVED
		const val NO_PROGRESS = PROGRESS
		const val NO_FAVORITE = FAVORITE
	}
}
