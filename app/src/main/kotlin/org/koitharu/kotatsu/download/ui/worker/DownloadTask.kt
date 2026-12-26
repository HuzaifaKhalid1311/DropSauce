package org.koitharu.kotatsu.download.ui.worker

import androidx.work.Data
import org.koitharu.kotatsu.core.prefs.DownloadFormat
import org.koitharu.kotatsu.parsers.util.find
import java.io.File

class DownloadTask(
	val mangaId: Long,
	val isPaused: Boolean,
	val isSilent: Boolean,
	val chaptersIds: LongArray?,
	val destination: File?,
	val format: DownloadFormat?,
	val allowMeteredNetwork: Boolean,
) {

	constructor(data: Data) : this(
		mangaId = data.getLong(MANGA_ID, 0L),
		isPaused = data.getBoolean(START_PAUSED, false),
		isSilent = data.getBoolean(IS_SILENT, false),
		chaptersIds = data.getString(CHAPTERS_FILE)?.let { readChapters(File(it)) }
			?: data.getLongArray(CHAPTERS)?.takeUnless(LongArray::isEmpty),
		destination = data.getString(DESTINATION)?.let { File(it) },
		format = data.getString(FORMAT)?.let { DownloadFormat.entries.find(it) },
		allowMeteredNetwork = data.getBoolean(ALLOW_METERED, true),
	)

	fun copy(
		isPaused: Boolean = this.isPaused,
		allowMeteredNetwork: Boolean = this.allowMeteredNetwork,
	) = DownloadTask(mangaId, isPaused, isSilent, chaptersIds, destination, format, allowMeteredNetwork)

	/** WorkManager takes at most 10 KB, so a long chapter list is saved to [chaptersFile] instead. */
	fun toData(chaptersFile: File): Data {
		val longList = chaptersIds?.takeIf { it.size > MAX_INLINE_CHAPTERS }
		if (longList != null) {
			chaptersFile.parentFile?.mkdirs()
			chaptersFile.writeText(longList.joinToString("\n"))
		}
		return Data.Builder()
			.putLong(MANGA_ID, mangaId)
			.putBoolean(START_PAUSED, isPaused)
			.putBoolean(IS_SILENT, isSilent)
			.putLongArray(CHAPTERS, chaptersIds?.takeIf { longList == null } ?: LongArray(0))
			.putString(CHAPTERS_FILE, chaptersFile.path.takeIf { longList != null })
			.putString(DESTINATION, destination?.path)
			.putString(FORMAT, format?.name)
			.putBoolean(ALLOW_METERED, allowMeteredNetwork)
			.build()
	}

	override fun equals(other: Any?): Boolean {
		if (this === other) return true
		if (javaClass != other?.javaClass) return false

		other as DownloadTask

		if (mangaId != other.mangaId) return false
		if (isPaused != other.isPaused) return false
		if (isSilent != other.isSilent) return false
		if (!(chaptersIds contentEquals other.chaptersIds)) return false
		if (destination != other.destination) return false
		if (format != other.format) return false
		if (allowMeteredNetwork != other.allowMeteredNetwork) return false

		return true
	}

	override fun hashCode(): Int {
		var result = mangaId.hashCode()
		result = 31 * result + isPaused.hashCode()
		result = 31 * result + isSilent.hashCode()
		result = 31 * result + (chaptersIds?.contentHashCode() ?: 0)
		result = 31 * result + (destination?.hashCode() ?: 0)
		result = 31 * result + (format?.hashCode() ?: 0)
		result = 31 * result + allowMeteredNetwork.hashCode()
		return result
	}

	private companion object {

		const val MANGA_ID = "manga_id"
		const val IS_SILENT = "silent"
		const val START_PAUSED = "paused"
		const val CHAPTERS = "chapters"
		const val CHAPTERS_FILE = "chapters_file"
		const val MAX_INLINE_CHAPTERS = 1000

		/** Empty rather than null if the file is gone: null would download the whole title. */
		fun readChapters(file: File): LongArray =
			if (file.exists()) file.readLines().map(String::toLong).toLongArray() else LongArray(0)

		const val DESTINATION = "dest"
		const val FORMAT = "format"
		const val ALLOW_METERED = "metered"
	}
}
