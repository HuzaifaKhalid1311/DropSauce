package org.koitharu.kotatsu.scrobbling.discord.ui

import android.content.Context
import android.os.SystemClock
import androidx.annotation.AnyThread
import androidx.collection.ArrayMap
import com.my.kizzyrpc.KizzyRPC
import com.my.kizzyrpc.entities.presence.Activity
import com.my.kizzyrpc.entities.presence.Assets
import com.my.kizzyrpc.entities.presence.Metadata
import com.my.kizzyrpc.entities.presence.Timestamps
import dagger.hilt.android.ViewModelLifecycle
import dagger.hilt.android.lifecycle.RetainedLifecycle
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okio.utf8Size
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.LocalizedAppContext
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.model.isNsfw
import org.koitharu.kotatsu.core.logs.breadcrumb
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.isHttpUrl
import org.koitharu.kotatsu.core.util.ext.lifecycleScope
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.reader.ui.pager.ReaderUiState
import org.koitharu.kotatsu.scrobbling.discord.data.DiscordAppClient
import org.koitharu.kotatsu.scrobbling.discord.data.DiscordRepository
import java.util.Collections
import javax.inject.Inject

private const val STATUS_ONLINE = "online"
private const val STATUS_IDLE = "idle"
private const val BUTTON_TEXT_LIMIT = 32
private const val NAME_LIMIT = 128
private const val DEBOUNCE_TIMEOUT = 16_000L // 16 sec
private const val TAG = "Discord"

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
	private val mpCache = Collections.synchronizedMap(ArrayMap<String, String>())
	private var lastUpdate = 0L

	@Volatile
	private var backend: Backend? = null

	private var rpcUpdateJob: Job? = null

	@Volatile
	private var lastActivity: Activity? = null

	init {
		lifecycle.addOnClearedListener(this)
	}

	override fun onCleared() {
		clearRpc()
	}

	fun clearRpc() = synchronized(this) {
		// A debounced update must not land after the presence was cleared
		rpcUpdateJob?.cancel()
		rpcUpdateJob = null
		backend?.close()
		backend = null
		lastUpdate = 0L
	}

	fun setIdle() {
		lastActivity?.let { activity ->
			// RPC through the Discord app can't change the online status, so only the gateway goes idle
			(getBackend() as? Backend.Gateway)?.updateRpcAsync(activity, idle = true)
		}
	}

	@AnyThread
	fun updateRpc(manga: Manga, state: ReaderUiState, coverUrl: String?) {
		getBackend()?.run {
			if (settings.isDiscordRpcSkipNsfw && manga.isNsfw()) {
				clearRpc()
				return
			}
			updateRpcAsync(
				activity = Activity(
					applicationId = appId,
					name = settings.discordRpcName?.let { formatActivityName(it, manga) } ?: appName,
					details = manga.title,
					state = context.getString(R.string.chapter_d_of_d, state.chapterNumber, state.chaptersTotal),
					type = settings.discordRpcActivityType,
					timestamps = Timestamps(
						start = lastActivity?.timestamps?.start ?: System.currentTimeMillis(),
					),
					assets = Assets(
						// Discord fetches cover URLs server-side, so a local file:// cover is unreachable;
						// without one Discord would show its own default image instead.
						largeImage = coverUrl?.takeIf { it.isHttpUrl() } ?: placeholderImage,
						largeText = context.getString(R.string.reading_s, manga.title),
						smallText = context.getString(R.string.discord_rpc_description),
						smallImage = appIcon,
					),
					buttons = listOf(
						context.getString(R.string.read_on_s, manga.source.getTitle(context)),
					),
					metadata = Metadata(listOf(manga.publicUrl)),
				),
				idle = false,
			)
		}
	}

	private fun Backend.updateRpcAsync(activity: Activity, idle: Boolean) {
		val prevJob = rpcUpdateJob
		rpcUpdateJob = coroutineScope.launch {
			prevJob?.cancelAndJoin()
			val debounceTime = lastUpdate + DEBOUNCE_TIMEOUT - SystemClock.elapsedRealtime()
			if (debounceTime > 0) {
				delay(debounceTime)
			}
			val hideButtons = activity.buttons?.any { it != null && it.utf8Size() > BUTTON_TEXT_LIMIT } ?: false
			when (val target = this@updateRpcAsync) {
				is Backend.Gateway -> {
					val mappedActivity = activity.copy(
						assets = activity.assets?.let {
							it.copy(
								// a dead cover link falls back to the placeholder too
								largeImage = it.largeImage?.toMediaProxyUrl() ?: placeholderImage.toMediaProxyUrl(),
								smallImage = it.smallImage?.toMediaProxyUrl(),
							)
						},
						buttons = activity.buttons.takeUnless { hideButtons },
						metadata = activity.metadata.takeUnless { hideButtons },
					)
					lastActivity = mappedActivity
					target.rpc.updateRPC(
						activity = mappedActivity,
						status = if (idle) STATUS_IDLE else STATUS_ONLINE,
						since = activity.timestamps?.start ?: System.currentTimeMillis(),
					)
				}

				is Backend.App -> {
					// The Discord app proxies external image URLs itself, no media proxy (and no token) needed
					lastActivity = activity
					target.client.setActivity(
						activity.toLocalRpcActivity(
							includeButtons = !hideButtons,
							statusDisplayType = settings.discordRpcStatusDisplay,
						),
					)
				}
			}
			lastUpdate = SystemClock.elapsedRealtime()
		}
	}

	suspend fun String.toMediaProxyUrl(): String? {
		if (repository.isMediaProxyUrl(this)) {
			return this
		}
		mpCache[this]?.let {
			return it
		}
		return runCatchingCancellable {
			repository.getMediaProxyUrl(this)
		}.onSuccess { url ->
			mpCache[this] = url
		}.onFailure {
			it.printStackTraceDebug()
		}.getOrNull()
	}

	private fun getBackend(): Backend? {
		if (!settings.isDiscordRpcEnabled) {
			// Setting may have been turned off mid-session (e.g. while a reader/RPC session is
			// still alive) — tear down any RPC we already created instead of keeping it running
			// until the reader closes.
			clearRpc()
			return null
		}
		backend?.let {
			return it
		}
		return synchronized(this) {
			backend?.let {
				return@synchronized it
			}
			createBackend().also {
				backend = it
			}
		}
	}

	/**
	 * A token the user entered keeps using the gateway, as before. Without one the presence goes
	 * through the Discord app on this device, which needs no login at all.
	 */
	private fun createBackend(): Backend? {
		settings.discordToken?.let { token ->
			breadcrumb(TAG) { "presence through the Discord gateway (token set)" }
			return Backend.Gateway(KizzyRPC(token))
		}
		val applicationId = appId.toLongOrNull() ?: return null
		val client = DiscordAppClient(context, applicationId, settings.discordRpcAppPackage).takeIf { it.isAvailable }
		breadcrumb(TAG) {
			if (client != null) {
				"presence through the Discord app (no token)"
			} else {
				"no token and no usable Discord app, presence off"
			}
		}
		return client?.let { Backend.App(it) }
	}

	/** The user's activity name with its placeholders filled in, or null to fall back to the app name */
	private fun formatActivityName(template: String, manga: Manga): String? {
		val name = template
			.replace("{title}", manga.title)
			.replace("{source}", manga.source.getTitle(context))
			.trim()
		if (name.isEmpty()) return null
		if (name.length <= NAME_LIMIT) return name
		// Cut on a character boundary so a surrogate pair isn't split
		val end = if (name[NAME_LIMIT - 1].isHighSurrogate()) NAME_LIMIT - 1 else NAME_LIMIT
		return name.substring(0, end).trimEnd()
	}

	/**
	 * Activity in the form the local RPC takes: the application comes from the connection,
	 * and buttons carry their own URLs instead of the gateway's metadata.
	 */
	private fun Activity.toLocalRpcActivity(includeButtons: Boolean, statusDisplayType: Int): JsonObject = buildJsonObject {
		name?.let { put("name", it) }
		type?.let { put("type", it) }
		// KizzyRPC's Activity has no field for this, so only the Discord app route can set it
		if (statusDisplayType != 0) put("status_display_type", statusDisplayType)
		details?.let { put("details", it) }
		state?.let { put("state", it) }
		timestamps?.let { ts ->
			putJsonObject("timestamps") {
				ts.start?.let { put("start", it) }
				ts.end?.let { put("end", it) }
			}
		}
		assets?.let { a ->
			putJsonObject("assets") {
				a.largeImage?.let { put("large_image", it) }
				a.largeText?.let { put("large_text", it) }
				a.smallImage?.let { put("small_image", it) }
				a.smallText?.let { put("small_text", it) }
			}
		}
		val buttonPairs = if (includeButtons) {
			buttons.orEmpty().zip(metadata?.buttonUrls.orEmpty())
				.mapNotNull { (label, url) -> if (label != null && url != null) label to url else null }
		} else {
			emptyList()
		}
		if (buttonPairs.isNotEmpty()) {
			putJsonArray("buttons") {
				buttonPairs.forEach { (label, url) ->
					addJsonObject {
						put("label", label)
						put("url", url)
					}
				}
			}
		}
	}

	private sealed interface Backend {

		fun close()

		/** Discord gateway with the user's token, through KizzyRPC */
		class Gateway(val rpc: KizzyRPC) : Backend {
			override fun close() {
				rpc.closeRPC()
			}
		}

		/** The Discord app on this device, no token */
		class App(val client: DiscordAppClient) : Backend {
			override fun close() {
				client.close()
			}
		}
	}
}
