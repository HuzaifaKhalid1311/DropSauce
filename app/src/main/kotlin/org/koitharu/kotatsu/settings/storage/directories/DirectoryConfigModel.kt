package org.koitharu.kotatsu.settings.storage.directories

import java.io.File

data class DirectoryConfigModel(
	val title: String,
	val path: File,
	val isDefault: Boolean,
	val isAppPrivate: Boolean,
	val isAccessible: Boolean,
	val size: Long,
	val available: Long,
)
