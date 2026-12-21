package org.koitharu.kotatsu.scrobbling.discord.ui

import android.content.Context
import android.os.SystemClock
import androidx.annotation.AnyThread
import dagger.hilt.android.ViewModelLifecycle
import dagger.hilt.android.lifecycle.RetainedLifecycle
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.utf8Size
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.LocalizedAppContext
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.model.isNsfw
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.lifecycleScope
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.processLifecycleScope
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.reader.ui.pager.ReaderUiState
import org.koitharu.kotatsu.scrobbling.discord.data.DiscordRepository
import javax.inject.Inject

private const val ACTIVITY_TYPE_WATCHING = 3
private const val BUTTON_TEXT_LIMIT = 32
private const val TEXT_MIN_LENGTH = 2
private const val TEXT_LIMIT = 128
private const val URL_LIMIT = 512 // Discord turns the whole status down over these, so longer links are left out
private const val IMAGE_URL_LIMIT = 256
private const val DEBOUNCE_TIMEOUT = 16_000L // 16 sec
private const val KEEP_ALIVE_INTERVAL = 15 * 60_000L // Discord drops the status 20 min after the last update

@ViewModelScoped
class DiscordRpc @Inject constructor(
	@LocalizedAppContext private val context: Context,
	private val settings: AppSettings,
	private val repository: DiscordRepository,
	lifecycle: ViewModelLifecycle,
) : RetainedLifecycle.OnClearedListener {

	private val coroutineScope = lifecycle.lifecycleScope + Dispatchers.Default
	private val appId = context.getString(R.string.discord_app_id)
	private val appName = context.getString(R.string.app_name)
	private val appIcon = context.getString(R.string.app_icon_url)
	private val placeholderImage = context.getString(R.string.discord_placeholder_url)
	private val githubUrl = context.getString(R.string.url_github)

	@Volatile
	private var lastUpdate = 0L

	@Volatile
	private var startTime = 0L

	private var rpcUpdateJob: Job? = null
	private val requestMutex = Mutex()

	@Volatile
	private var sessionToken: String? = null

	init {
		lifecycle.addOnClearedListener(this)
	}

	override fun onCleared() {
		clearRpc()
	}

	fun clearRpc(): Unit = synchronized(this) {
		val prevJob = rpcUpdateJob
		if (prevJob?.isActive != true && sessionToken == null) {
			return@synchronized
		}
		prevJob?.cancel()
		rpcUpdateJob = processLifecycleScope.launch(Dispatchers.Default) {
			// waits for a status still being created, so its session token isn't lost and left showing
			requestMutex.withLock {
				withContext(NonCancellable) {
					val token = sessionToken ?: return@withContext
					sessionToken = null
					runCatchingCancellable { repository.deletePresence(token) }.onFailure { it.printStackTraceDebug() }
					lastUpdate = 0L
				}
			}
		}
	}

	@AnyThread
	fun updateRpc(manga: Manga, state: ReaderUiState, coverUrl: String?) {
		if (!settings.isDiscordRpcEnabled || settings.discordAccessToken == null ||
			(settings.isDiscordRpcSkipNsfw && manga.isNsfw())
		) {
			// also tears down a status left from before the setting was turned off mid-session
			clearRpc()
			return
		}
		val sessionStart = synchronized(this) {
			if (startTime == 0L) {
				startTime = System.currentTimeMillis()
			}
			startTime
		}
		val largeText = context.getString(R.string.reading_s, manga.title).truncateDiscordText()
		val details = discordDetailsText(manga.title, largeText)
		val button = context.getString(R.string.read_on_s, manga.source.getTitle(context))
		val activity = JSONObject()
			.put("application_id", appId)
			.put("platform", "android")
			.put("type", ACTIVITY_TYPE_WATCHING)
			.put("name", appName)
			.put("details", details)
			.put("state", context.getString(R.string.chapter_d_of_d, state.chapterNumber, state.chaptersTotal).truncateDiscordText())
			.put("timestamps", JSONObject().put("start", sessionStart))
			.put(
				"assets",
				JSONObject()
					// Discord fetches covers server-side, so a local file:// cover falls back to the placeholder
					.put("large_image", coverUrl?.takeIf { it.isValidDiscordUrl(IMAGE_URL_LIMIT) } ?: placeholderImage)
					.put("large_text", largeText)
					.put("small_image", appIcon)
					.put("small_text", context.getString(R.string.discord_rpc_description).truncateDiscordText())
					.put("small_url", githubUrl), // clicking the app icon opens the app's GitHub page
			)
		if (button.isNotEmpty() && button.utf8Size() <= BUTTON_TEXT_LIMIT && manga.publicUrl.isValidDiscordUrl(URL_LIMIT)) {
			activity.put("buttons", JSONArray().put(JSONObject().put("label", button).put("url", manga.publicUrl)))
		}
		synchronized(this) {
			rpcUpdateJob?.cancel()
			rpcUpdateJob = coroutineScope.launch {
				while (settings.isDiscordRpcEnabled && settings.discordAccessToken != null) {
					// one request at a time, and a newer page can't cut one off: two creating at once
					// would each make a status, and the one whose token is lost stays showing
					requestMutex.withLock {
						val debounceTime = lastUpdate + DEBOUNCE_TIMEOUT - SystemClock.elapsedRealtime()
						if (debounceTime > 0) {
							delay(debounceTime)
						}
						withContext(NonCancellable) {
							runCatchingCancellable {
								sessionToken = repository.updatePresence(activity, sessionToken)
							}.onFailure {
								it.printStackTraceDebug()
							}
							lastUpdate = SystemClock.elapsedRealtime()
						}
					}
					delay(KEEP_ALIVE_INTERVAL)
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
