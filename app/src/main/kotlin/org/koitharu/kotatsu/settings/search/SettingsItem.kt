package org.koitharu.kotatsu.settings.search

import androidx.fragment.app.Fragment
import org.koitharu.kotatsu.settings.SettingsSection

data class SettingsItem(
	val key: String,
	val title: CharSequence,
	val section: SettingsSection,
	val breadcrumbs: List<String>,
	val secondaryText: String,
	val fragmentClass: Class<out Fragment>,
)
