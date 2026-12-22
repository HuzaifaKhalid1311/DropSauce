package org.koitharu.kotatsu.download.ui.list.chapters

data class DownloadChapter(
	val id: Long,
	val number: String?,
	val name: String,
	val isDownloaded: Boolean,
)
