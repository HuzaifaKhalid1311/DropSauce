package org.koitharu.kotatsu.backup.local.domain

import android.content.Context
import androidx.annotation.CheckResult
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.AppSettings
import java.io.File
import java.io.InputStream
import java.net.Proxy
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object BackupUtils {

	private const val DIR_BACKUPS = "backups"
	const val MIME_TYPE = "application/zip"
	const val FILE_EXTENSION = ".bk.zip"
	private val ZIP_END_SIGNATURE = byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 5, 6)
	private const val ZIP_END_MIN_SIZE = 22
	private const val ZIP_END_MAX_SIZE = ZIP_END_MIN_SIZE + 0xFFFF // with the longest comment

	private val dateTimeFormat
		get() = SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT)

	/** A proxy which needs the omitted login would block requests after restore. */
	fun portableSettings(values: Map<String, *>): Map<String, *> = values.toMutableMap().apply {
		if (!(get(AppSettings.KEY_PROXY_LOGIN) as? String).isNullOrEmpty() ||
			!(get(AppSettings.KEY_PROXY_PASSWORD) as? String).isNullOrEmpty()
		) {
			put(AppSettings.KEY_PROXY_TYPE, Proxy.Type.DIRECT.name)
		}
		keys.removeAll(AppSettings.SENSITIVE_BACKUP_KEYS)
		keys.removeAll(AppSettings.BACKUP_LOCAL_KEYS)
	}

	@CheckResult
	fun createTempFile(context: Context): File {
		val dir = getAppBackupDir(context)
		dir.mkdirs()
		return File(dir, generateFileName(context))
	}

	fun getAppBackupDir(context: Context): File = context.run {
		getExternalFilesDir(DIR_BACKUPS) ?: File(filesDir, DIR_BACKUPS)
	}

	fun parseBackupDateTime(fileName: String): Date? = try {
		val token = fileName.substringAfterLast('_').substringBefore('.')
		dateTimeFormat.parse(token)
	} catch (_: ParseException) {
		null
	}

	/**
	 * A zip that was cut short still opens and simply has fewer files in it, so a restore would look fine and miss half
	 * of the library. Only a complete one ends with its table of contents.
	 */
	fun isCompleteZip(input: InputStream): Boolean {
		var tail = ByteArray(0)
		val buffer = ByteArray(ZIP_END_MAX_SIZE)
		while (true) {
			val count = input.read(buffer)
			if (count < 0) break
			tail = (tail + buffer.copyOf(count)).let { it.copyOfRange(maxOf(0, it.size - ZIP_END_MAX_SIZE), it.size) }
		}
		return (tail.size - ZIP_END_MIN_SIZE downTo 0).any { i ->
			ZIP_END_SIGNATURE.indices.all { tail[i + it] == ZIP_END_SIGNATURE[it] }
		}
	}

	fun generateFileName(context: Context): String = buildString {
		append(context.getString(R.string.app_name).replace(' ', '_').lowercase(Locale.ROOT))
		append('_')
		append(dateTimeFormat.format(Date()))
		append(FILE_EXTENSION)
	}
}
