package org.koitharu.kotatsu.backup.local.ui.restore

import androidx.annotation.StringRes
import org.koitharu.kotatsu.backup.local.domain.BackupSection

data class BackupSectionModel(
	val section: BackupSection,
	val isChecked: Boolean,
	val isEnabled: Boolean,
	val itemCount: Int? = null,
) {

	@get:StringRes
	val titleResId: Int
		get() = section.titleResId
}
