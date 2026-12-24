package org.koitharu.kotatsu.scrobbling.discord.ui

import android.content.Context
import android.os.SystemClock
import androidx.annotation.AnyThread
import dagger.hilt.android.ViewModelLifecycle
import dagger.hilt.android.lifecycle.RetainedLifecycle
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.LocalizedAppContext
import org.koitharu.kotatsu.core.model.isNsfw
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.lifecycleScope
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.processLifecycleScope
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.reader.ui.pager.ReaderUiState
import org.koitharu.kotatsu.scrobbling.discord.data.DiscordAppClient
import javax.inject.Inject

private const val ACTIVITY_TYPE_WATCHING = 3
private const val TEXT_MIN_LENGTH = 2
private const val TEXT_LIMIT = 128
private const val URL_LIMIT = 256 // Discord turns the whole status down over these, so longer links are left out
private const val DEBOUNCE_TIMEOUT = 16_000L // 16 sec

@ViewModelScoped
class DiscordRpc @Inject constructor(
	@LocalizedAppContext private val context: Context,
	private val settings: AppSettings,
	private val appClient: DiscordAppClient,
	lifecycle: ViewModelLifecycle,
) : RetainedLifecycle.OnClearedListener {

	private val coroutineScope = lifecycle.lifecycleScope + Dispatchers.Default
	private val appName = context.getString(R.string.app_name)
	private val appIcon = context.getString(R.string.app_icon_url)
	private val placeholderImage = context.getString(R.string.discord_placeholder_url)
	private val githubUrl = context.getString(R.string.url_github)
	private val startTime by lazy { System.currentTimeMillis() }

	@Volatile
	private var lastUpdate = 0L
	private var updateJob: Job? = null
	private var shownActivity: String? = null

	init {
		lifecycle.addOnClearedListener(this)
	}

	override fun onCleared() {
		clearRpc()
	}

	fun clearRpc(): Unit = synchronized(this) {
		if (shownActivity == null) {
			return@synchronized
		}
		shownActivity = null
		lastUpdate = 0L
		updateJob?.cancel()
		updateJob = processLifecycleScope.launch(Dispatchers.Default) { appClient.clear(this@DiscordRpc) }
	}

	@AnyThread
	fun updateRpc(manga: Manga, state: ReaderUiState, coverUrl: String?) {
		if (!settings.isDiscordRpcEnabled || (settings.isDiscordRpcSkipNsfw && manga.isNsfw())) {
			// also tears down a status left from before the setting was turned off mid-session
			clearRpc()
			return
		}
		val largeText = context.getString(R.string.reading_s, manga.title).truncateDiscordText()
		val appLabel = context.getString(R.string.discord_rpc_description)
		val mangaUrl = manga.publicUrl.takeIf { it.isValidDiscordUrl(URL_LIMIT) }
		// a null value leaves the field out
		val activity = JSONObject()
			.put("type", ACTIVITY_TYPE_WATCHING)
			.put("name", appName)
			.put("details", discordDetailsText(manga.title, largeText))
			.put("details_url", mangaUrl)
			.put("state", context.getString(R.string.chapter_d_of_d, state.chapterNumber, state.chaptersTotal).truncateDiscordText())
			.put("timestamps", JSONObject().put("start", startTime))
			.put(
				"assets",
				JSONObject()
					// Discord fetches covers server-side, so a local file:// cover falls back to the placeholder
					.put("large_image", coverUrl?.takeIf { it.isValidDiscordUrl(URL_LIMIT) } ?: placeholderImage)
					.put("large_text", largeText)
					.put("large_url", mangaUrl)
					.put("small_image", appIcon)
					.put("small_text", appLabel)
					.put("small_url", githubUrl),
			)
			// only other people see it; Discord allows 32 characters
			.put("buttons", JSONArray().put(JSONObject().put("label", appLabel).put("url", githubUrl)))
		synchronized(this) {
			val newActivity = activity.toString()
			if (newActivity == shownActivity && updateJob?.isActive == true) {
				return // only another page of the same chapter
			}
			shownActivity = newActivity
			updateJob?.cancel()
			updateJob = coroutineScope.launch {
				while (true) {
					delay(lastUpdate + DEBOUNCE_TIMEOUT - SystemClock.elapsedRealtime())
					val connection = runCatchingCancellable { appClient.setActivity(this@DiscordRpc, activity) }
						.onFailure { it.printStackTraceDebug() }
						.getOrNull() ?: break
					lastUpdate = SystemClock.elapsedRealtime()
					connection.join() // then show it again, e.g. after Discord was updated
				}
			}
		}
	}
}

internal fun String.truncateDiscordText(limit: Int = TEXT_LIMIT): String {
	if (length <= limit) return this
	val end = if (this[limit - 1].isHighSurrogate()) limit - 1 else limit
	return substring(0, end)
}

internal fun discordDetailsText(title: String, fallback: String): String =
	title.trim().truncateDiscordText().takeIf { it.length >= TEXT_MIN_LENGTH } ?: fallback

internal fun String.isValidDiscordUrl(limit: Int): Boolean =
	length <= limit && !any(Char::isWhitespace) && toHttpUrlOrNull() != null
