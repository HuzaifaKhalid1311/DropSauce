package org.koitharu.kotatsu.backup.local

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.content.Context
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.SourceSettings
import org.koitharu.kotatsu.core.util.ext.putAll
import java.io.File

/**
 * Decides what Android copies to the user's Google account: the library and settings, like the app's own backups.
 * Tracker logins, cookies, the app lock and downloads stay out. Moving straight to a new phone still takes everything
 * (Android 8 can't tell the two apart, so there it takes the same as the cloud).
 */
class CloudBackupAgent : BackupAgent() {

	override fun onBackup(oldState: ParcelFileDescriptor?, data: BackupDataOutput?, newState: ParcelFileDescriptor?) = Unit

	override fun onRestore(data: BackupDataInput?, appVersionCode: Int, newState: ParcelFileDescriptor?) = Unit

	override fun onFullBackup(data: FullBackupDataOutput) {
		deleteSharedPreferences(SETTINGS_COPY) // in case an earlier backup was cut short
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && data.transportFlags and FLAG_DEVICE_TO_DEVICE_TRANSFER != 0) {
			super.onFullBackup(data)
			return
		}
		// The settings file has the app lock and the proxy login in it, so a copy without them goes instead
		getSharedPreferences(SETTINGS_COPY, Context.MODE_PRIVATE).edit(commit = true) {
			putAll(
				PreferenceManager.getDefaultSharedPreferences(this@CloudBackupAgent).all -
					AppSettings.SENSITIVE_BACKUP_KEYS - AppSettings.BACKUP_LOCAL_KEYS,
			)
		}
		val settings = File(applicationInfo.dataDir, "shared_prefs").listFiles { file ->
			val name = file.name.removeSuffix(".xml")
			name == SETTINGS_COPY || name == "tap_grid" || SourceSettings.isSourcePrefsFile(name)
		}
		val database = getDatabasePath("kotatsu-db").let { db -> db.parentFile?.listFiles { it.name.startsWith(db.name) } }
		val novelPlugins = File(filesDir, "lnplugins").walk()
		val customCovers = getExternalFilesDir("covers")?.walk()
		for (file in settings.orEmpty().asSequence() + database.orEmpty() + novelPlugins + customCovers.orEmpty()) {
			if (file.isFile) fullBackupFile(file, data)
		}
		deleteSharedPreferences(SETTINGS_COPY)
	}

	override fun onRestoreFinished() {
		val settings = getSharedPreferences(SETTINGS_COPY, Context.MODE_PRIVATE).all
		if (settings.isNotEmpty()) {
			PreferenceManager.getDefaultSharedPreferences(this).edit(commit = true) { putAll(settings) }
		}
		deleteSharedPreferences(SETTINGS_COPY)
	}

	private companion object {
		const val SETTINGS_COPY = "cloud_backup_settings"
	}
}
