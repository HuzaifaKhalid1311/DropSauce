package org.koitharu.kotatsu.scrobbling.discord.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.Process
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.koitharu.kotatsu.core.logs.breadcrumb
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import java.util.UUID

private const val TAG = "Discord"

/**
 * The Discord app may have to cold-start before it answers, which takes a while on slow devices.
 */
private const val READY_TIMEOUT_MS = 20_000L

/**
 * Publishes Rich Presence through a Discord app installed on this device: the official one, or a
 * client mod (Revenge, Kettu, Rain, ...) that repackages it under another package name. All of them
 * carry the same RPC service, so they're found by its intent action rather than by package.
 *
 * No login and no token: the Discord app shows the activity on whatever account it is signed in to.
 * Frames are the SET_ACTIVITY command of the Discord RPC (https://docs.discord.com/developers/topics/rpc).
 *
 * The connection is opened lazily by [setActivity] and re-opened after the Discord app drops it.
 * Connecting runs in the client's own scope: the reader asks for an update on every page turn and
 * cancels the previous one, and the Discord app can take seconds to start and answer, so a connection
 * owned by the update would be torn down before it is ever ready. Callers share one attempt instead.
 * Once the Discord app refuses the application (signed out, unknown application ID, …) the client
 * stays refused, see [isRefused].
 *
 * Every step is logged under the "Discord" tag while log recording is on.
 */
class DiscordAppClient(
	context: Context,
	private val applicationId: Long,
	/** The Discord app the user picked, or null to pick one automatically */
	private val preferredPackage: String?,
) {

	private val context = context.applicationContext
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
	private val sendMutex = Mutex()

	@Volatile
	private var session: Session? = null

	@Volatile
	private var connecting: Deferred<Session?>? = null

	@Volatile
	private var isClosed = false

	@Volatile
	var isRefused = false
		private set

	val isAvailable: Boolean
		get() = !isClosed && !isRefused && findDiscordApps(context).isNotEmpty()

	/**
	 * @param activity the activity in the local RPC format, or null to remove it from the profile
	 * @return true if the Discord app took the frame
	 */
	suspend fun setActivity(activity: JsonObject?): Boolean {
		val current = connectedSession() ?: return false
		return sendMutex.withLock {
			withContext(Dispatchers.IO) {
				runCatchingCancellable {
					current.send(setActivityFrame(activity))
				}.onSuccess {
					breadcrumb(TAG) { if (activity == null) "presence removed" else "presence sent to the Discord app" }
				}.onFailure {
					breadcrumb(TAG) { "sending the presence failed: $it" }
					it.printStackTraceDebug()
					current.close()
					if (session === current) {
						session = null
					}
				}.isSuccess
			}
		}
	}

	/**
	 * The open session, or else the outcome of connecting. The attempt is shared and outlives a
	 * cancelled caller, so the next update picks up a connection that became ready meanwhile.
	 */
	private suspend fun connectedSession(): Session? {
		session?.takeIf { it.isAlive }?.let { return it }
		val attempt = synchronized(this) {
			if (isClosed || isRefused) {
				return null
			}
			connecting?.takeIf { it.isActive } ?: scope.async { openSession() }.also { connecting = it }
		}
		return attempt.await()
	}

	/**
	 * Removes the activity and closes the connection. The client can't be used afterwards.
	 * Safe to call from any thread.
	 */
	fun close() {
		isClosed = true
		scope.cancel()
		val current = session ?: return
		session = null
		if (current.isAlive) {
			runCatching {
				current.send(setActivityFrame(null))
			}.onFailure {
				it.printStackTraceDebug()
			}
		}
		current.close()
	}

	private suspend fun openSession(): Session? {
		if (isClosed || isRefused) {
			return null
		}
		val apps = findDiscordApps(context)
		val app = pickDiscordApp(apps, preferredPackage)
		if (app == null) {
			breadcrumb(TAG) { "no Discord app with the RPC service found (none installed, too old, or hidden)" }
			return null
		}
		val service = app.service
		breadcrumb(TAG) {
			val choice = when {
				preferredPackage == null -> "picked automatically"
				preferredPackage == app.packageName -> "picked in settings"
				else -> "the one picked in settings ($preferredPackage) is gone"
			}
			"connecting to ${app.label} (${service.packageName}/${service.name}), $choice, ${apps.size} Discord app(s) installed"
		}
		val newSession = Session(service.applicationInfo.uid)
		var isOpen = false
		try {
			val result = runCatchingCancellable {
				withTimeoutOrNull(READY_TIMEOUT_MS) {
					newSession.open(ComponentName(service.packageName, service.name))
				} ?: Readiness.LOST.also { newSession.lostReason = "no READY within ${READY_TIMEOUT_MS / 1000}s" }
			}.onFailure {
				newSession.lostReason = it.toString()
				it.printStackTraceDebug()
			}.getOrDefault(Readiness.LOST)
			breadcrumb(TAG) {
				when (result) {
					Readiness.READY -> "Discord app RPC ready"
					Readiness.REFUSED -> "Discord app refused the presence: ${newSession.refusal}"
					Readiness.LOST -> "Discord app RPC not connected: ${newSession.lostReason}"
				}
			}
			when (result) {
				Readiness.READY -> isOpen = !isClosed
				Readiness.REFUSED -> isRefused = true
				Readiness.LOST -> Unit
			}
		} finally {
			if (!isOpen) {
				newSession.close()
			}
		}
		return if (isOpen) newSession.also { session = it } else null
	}

	private enum class Readiness {
		READY, REFUSED, LOST
	}

	/**
	 * One binding of the RPC service plus the connection opened on it. Service events arrive on
	 * the main thread, callback frames on a Binder thread.
	 */
	private inner class Session(discordUid: Int) : ServiceConnection {

		private val serviceBinder = CompletableDeferred<IBinder?>()
		private val readiness = CompletableDeferred<Readiness>()

		@Volatile
		private var connection: IBinder? = null

		@Volatile
		private var isBound = false

		@Volatile
		var isAlive = false
			private set

		/** Why the session never became ready or went away, for the log */
		@Volatile
		var lostReason: String = "unknown"

		/** The ERROR the Discord app answered with before READY, for the log */
		@Volatile
		var refusal: String? = null

		private val callback = object : DiscordAppIpc.Callback(discordUid) {

			override fun onMessage(frame: String?) {
				if (frame != null) {
					handleFrame(frame)
				}
			}

			override fun onClosed(code: Int, reason: String?) {
				breadcrumb(TAG) { "Discord app closed the RPC connection: $code $reason" }
				onLost("closed by the Discord app: $code $reason")
			}
		}

		suspend fun open(component: ComponentName): Readiness {
			// The service only hands out its binder for an intent with its action
			val intent = Intent(DiscordAppIpc.SERVICE_DESCRIPTOR).setComponent(component)
			isBound = try {
				context.bindService(intent, this, Context.BIND_AUTO_CREATE)
			} catch (e: SecurityException) {
				lostReason = "not allowed to bind: $e"
				e.printStackTraceDebug()
				false
			}
			if (!isBound) {
				if (lostReason == "unknown") {
					lostReason = "bindService returned false (the system or a battery/autostart manager blocked starting Discord)"
				}
				return Readiness.LOST
			}
			val binder = serviceBinder.await() ?: return Readiness.LOST
			connection = DiscordAppIpc.openConnection(binder, applicationId, callback)
			if (connection == null) {
				lostReason = "the Discord app opened no connection"
				return Readiness.LOST
			}
			return readiness.await().also {
				isAlive = it == Readiness.READY
			}
		}

		fun send(frame: String) {
			DiscordAppIpc.send(checkNotNull(connection) { "Not connected" }, frame)
		}

		fun close() {
			isAlive = false
			connection?.let {
				// the Discord app may already be gone
				runCatching { DiscordAppIpc.close(it) }
			}
			connection = null
			if (isBound) {
				isBound = false
				runCatching { context.unbindService(this) }
			}
			serviceBinder.complete(null)
			readiness.complete(Readiness.LOST)
		}

		private fun handleFrame(frame: String) {
			val message = runCatching {
				Json.parseToJsonElement(frame).jsonObject
			}.getOrNull() ?: return
			when (message["evt"]?.jsonPrimitive?.contentOrNull) {
				"READY" -> readiness.complete(Readiness.READY)
				"ERROR" -> {
					breadcrumb(TAG) { "Discord app RPC error: ${message["data"]}" }
					// Before READY this is the Discord app refusing us. After READY it's the answer
					// to a single bad SET_ACTIVITY, which doesn't make the connection unusable.
					refusal = message["data"].toString()
					readiness.complete(Readiness.REFUSED)
				}
			}
		}

		private fun onLost(reason: String) {
			if (!readiness.isCompleted) {
				lostReason = reason
			}
			isAlive = false
			readiness.complete(Readiness.LOST)
		}

		override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
			serviceBinder.complete(service)
		}

		override fun onServiceDisconnected(name: ComponentName?) {
			serviceBinder.complete(null)
			onLost("the Discord app's service disconnected")
		}

		override fun onBindingDied(name: ComponentName?) {
			serviceBinder.complete(null)
			onLost("binding to the Discord app died")
		}

		override fun onNullBinding(name: ComponentName?) {
			serviceBinder.complete(null)
			onLost("the Discord app's service returned no binder")
		}
	}

	/** A Discord app with the Social SDK RPC service: the official app or a client mod built on it */
	class DiscordApp(
		val packageName: String,
		val label: String,
		internal val service: ServiceInfo,
	) {

		val isOfficial: Boolean
			get() = packageName == DiscordAppIpc.DISCORD_PACKAGE
	}

	companion object {

		/**
		 * @return true if a Discord app with the Social SDK RPC service (Discord 2026+) is installed
		 */
		fun isDiscordAppInstalled(context: Context): Boolean = findDiscordApps(context).isNotEmpty()

		/**
		 * Every installed app that exposes the RPC service, official Discord first, then by name.
		 * Mods keep the service and its intent filter when they rename the package, so this finds them
		 * without knowing their package names. A mod built on a Discord version older than the
		 * service (such as Aliucord) has nothing to find.
		 */
		fun findDiscordApps(context: Context): List<DiscordApp> = runCatching {
			val pm = context.packageManager
			@Suppress("DEPRECATION")
			pm.queryIntentServices(Intent(DiscordAppIpc.SERVICE_DESCRIPTOR), 0)
				.mapNotNull { it.serviceInfo?.takeIf { info -> info.exported && info.isEnabled } }
				.distinctBy { it.packageName }
				.map { info ->
					val label = runCatching { info.applicationInfo.loadLabel(pm).toString() }
						.getOrNull()?.trim()?.takeUnless { it.isEmpty() } ?: info.packageName
					DiscordApp(info.packageName, label, info)
				}
				.sortedWith(compareBy<DiscordApp> { !it.isOfficial }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.label })
		}.onFailure {
			it.printStackTraceDebug()
		}.getOrDefault(emptyList())

		/** The app picked in settings while it's installed, otherwise the first: official Discord if present */
		fun pickDiscordApp(apps: List<DiscordApp>, preferredPackage: String?): DiscordApp? =
			apps.firstOrNull { it.packageName == preferredPackage } ?: apps.firstOrNull()

		private fun setActivityFrame(activity: JsonObject?): String = buildJsonObject {
			put("cmd", "SET_ACTIVITY")
			putJsonObject("args") {
				put("pid", Process.myPid())
				put("activity", activity ?: JsonNull)
			}
			put("nonce", UUID.randomUUID().toString())
		}.toString()
	}
}
