package org.koitharu.kotatsu.tracker.data

import org.koitharu.kotatsu.core.db.entity.toManga
import org.koitharu.kotatsu.core.db.entity.toMangaTags
import org.koitharu.kotatsu.tracker.domain.model.TrackingLogItem
import java.time.Instant

fun parseLogChapters(names: String, chapterIds: String): List<TrackingLogItem.Chapter> {
	val ids = chapterIds.split('\n')
	return names.split('\n').mapIndexedNotNull { i, name ->
		if (name.isEmpty()) null else TrackingLogItem.Chapter(id = ids.getOrNull(i)?.toLongOrNull(), name = name)
	}
}

fun TrackLogWithManga.toTrackingLogItem(): TrackingLogItem {
	return TrackingLogItem(
		id = trackLog.id,
		chapters = parseLogChapters(trackLog.chapters, trackLog.chapterIds),
		manga = manga.toManga(tags.toMangaTags(), null),
		createdAt = Instant.ofEpochMilli(trackLog.createdAt),
		isNew = trackLog.isUnread,
	)
}
