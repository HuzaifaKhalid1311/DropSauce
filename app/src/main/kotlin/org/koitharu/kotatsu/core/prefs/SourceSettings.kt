package org.koitharu.kotatsu.core.prefs

import android.content.Context
import androidx.core.content.edit
import org.koitharu.kotatsu.core.util.ext.getEnumValue
import org.koitharu.kotatsu.core.util.ext.putEnumValue
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.model.SortOrder
import java.io.File

class SourceSettings(context: Context, source: MangaSource) {

	private val prefs = context.getSharedPreferences(getStorageName(source.name), Context.MODE_PRIVATE)

	init {
		migrateLegacyStorageIfNeeded(context, source.name)
	}

	var defaultSortOrder: SortOrder?
		get() = prefs.getEnumValue(KEY_SORT_ORDER, SortOrder::class.java)
		set(value) = prefs.edit { putEnumValue(KEY_SORT_ORDER, value) }

	// Remembers a Mihon source's last-selected sort (a "srt@…" filter tag) so it survives app restarts.
	// The native [defaultSortOrder] above only covers built-in SortOrders, not the dynamic FilterList sort.
	var lastSortTagKey: String?
		get() = prefs.getString(KEY_LAST_SORT_KEY, null)
		set(value) = prefs.edit { putString(KEY_LAST_SORT_KEY, value) }

	var lastSortTagTitle: String?
		get() = prefs.getString(KEY_LAST_SORT_TITLE, null)
		set(value) = prefs.edit { putString(KEY_LAST_SORT_TITLE, value) }


	val isSlowdownEnabled: Boolean
		get() = prefs.getBoolean(KEY_SLOWDOWN, false)

	val isCaptchaNotificationsDisabled: Boolean
		get() = prefs.getBoolean(KEY_NO_CAPTCHA, false)

	var isInterceptCloudflareEnabled: Boolean
		get() = prefs.getBoolean(KEY_INTERCEPT_CLOUDFLARE, false)
		set(value) = prefs.edit { putBoolean(KEY_INTERCEPT_CLOUDFLARE, value) }

	companion object {

		private val SOURCE_FILE = Regex("source_\\d+")
		private val LN_PLUGIN_FILE = Regex("ln_.+_db")

		/**
		 * SharedPreferences files with source-level state: per-source settings, saved filters, pinned and
		 * recently used sources, novel plugin settings (its local/session storage is a per-device cache).
		 */
		fun isSourcePrefsFile(name: String): Boolean = name == "source_state" ||
			name == "source_usage" ||
			SOURCE_FILE.matches(name) ||
			name.startsWith("MIHON_") || // legacy source settings and saved filters
			name.startsWith("LN_") || // novel source saved filters
			LN_PLUGIN_FILE.matches(name)

		fun getStorageName(sourceName: String): String {
			val sourceId = sourceName
				.takeIf { it.startsWith("MIHON_") }
				?.removePrefix("MIHON_")
				?.substringBefore(':')
				?.toLongOrNull()
			return if (sourceId != null && sourceId > 0) {
				"source_$sourceId"
			} else {
				sourceName.replace(File.separatorChar, '$')
			}
		}

		private fun migrateLegacyStorageIfNeeded(context: Context, sourceName: String) {
			val canonicalName = getStorageName(sourceName)
			val legacyName = sourceName.replace(File.separatorChar, '$')
			if (canonicalName == legacyName) return
			val canonicalPrefs = context.getSharedPreferences(canonicalName, Context.MODE_PRIVATE)
			if (canonicalPrefs.all.isNotEmpty()) return
			val legacyPrefs = context.getSharedPreferences(legacyName, Context.MODE_PRIVATE)
			if (legacyPrefs.all.isEmpty()) return
			canonicalPrefs.edit {
				legacyPrefs.all.forEach { (key, value) ->
					when (value) {
						is String -> putString(key, value)
						is Int -> putInt(key, value)
						is Long -> putLong(key, value)
						is Float -> putFloat(key, value)
						is Boolean -> putBoolean(key, value)
						is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
					}
				}
			}
		}

		const val KEY_NO_CAPTCHA = "no_captcha"
		const val KEY_SLOWDOWN = "slowdown"
		const val KEY_INTERCEPT_CLOUDFLARE = "intercept_cloudflare"
		const val KEY_SORT_ORDER = "sort_order"
		// Versioned key: bumping it drops every remembered server-side sort once, so all extensions
		// start on the in-app "Popular" listing after the update.
		const val KEY_LAST_SORT_KEY = "last_sort_key_v2"
		const val KEY_LAST_SORT_TITLE = "last_sort_title_v2"
	}
}
