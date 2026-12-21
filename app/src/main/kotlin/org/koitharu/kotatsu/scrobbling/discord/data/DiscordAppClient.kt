package org.koitharu.kotatsu.scrobbling.discord.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.Process
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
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
import org.koitharu.kotatsu.BuildConfig
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import java.util.UUID

private const val TAG = "DiscordAppClient"

/**
 * The Discord app may have to cold-start before it answers, which takes a while on slow devices.
 */
private const val READY_TIMEOUT_MS = 20_000L

/**
 * Publishes Rich Presence through the Discord app installed on this device.
 *
 * No login and no token: the Discord app shows the activity on whatever account it is signed in to.
 * Frames are the SET_ACTIVITY command of the Discord RPC (https://docs.discord.com/developers/topics/rpc).
 *
 * The connection is opened lazily by [setActivity] and re-opened after the Discord app drops it.
 * Once the Discord app refuses the application (signed out, unknown application ID, …) the client
 * stays refused, see [isRefused].
 */
class DiscordAppClient(
	context: Context,
	private val applicationId: Long,
) {

	private val context = context.applicationContext
	private val mutex = Mutex()

	@Volatile
	private var session: Session? = null

	@Volatile
	private var isClosed = false

	@Volatile
	var isRefused = false
		private set

	val isAvailable: Boolean
		get() = !isClosed && !isRefused && isDiscordAppInstalled(context)

	/**
	 * @param activity the activity in the local RPC format, or null to remove it from the profile
	 * @return true if the Discord app took the frame
	 */
	suspend fun setActivity(activity: JsonObject?): Boolean = mutex.withLock {
		withContext(Dispatchers.IO) {
			val current = session?.takeIf { it.isAlive } ?: openSession() ?: return@withContext false
			runCatchingCancellable {
				current.send(setActivityFrame(activity))
			}.onFailure {
				it.printStackTraceDebug()
				current.close()
				if (session === current) {
					session = null
				}
			}.isSuccess
		}
	}

	/**
	 * Removes the activity and closes the connection. The client can't be used afterwards.
	 * Safe to call from any thread.
	 */
	fun close() {
		isClosed = true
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
		val service = findRpcService(context) ?: return null
		val newSession = Session(service.applicationInfo.uid)
		var isOpen = false
		try {
			val result = runCatchingCancellable {
				withTimeoutOrNull(READY_TIMEOUT_MS) {
					newSession.open(ComponentName(service.packageName, service.name))
				} ?: Readiness.LOST
			}.onFailure {
				it.printStackTraceDebug()
			}.getOrDefault(Readiness.LOST)
			if (BuildConfig.DEBUG) {
				Log.d(TAG, "Discord app RPC session: $result")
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

		private val callback = object : DiscordAppIpc.Callback(discordUid) {

			override fun onMessage(frame: String?) {
				if (frame != null) {
					handleFrame(frame)
				}
			}

			override fun onClosed(code: Int, reason: String?) {
				if (BuildConfig.DEBUG) {
					Log.d(TAG, "Discord app closed the RPC connection: $code $reason")
				}
				onLost()
			}
		}

		suspend fun open(component: ComponentName): Readiness {
			// The service only hands out its binder for an intent with its action
			val intent = Intent(DiscordAppIpc.SERVICE_DESCRIPTOR).setComponent(component)
			isBound = try {
				context.bindService(intent, this, Context.BIND_AUTO_CREATE)
			} catch (e: SecurityException) {
				e.printStackTraceDebug()
				false
			}
			if (!isBound) {
				return Readiness.LOST
			}
			val binder = serviceBinder.await() ?: return Readiness.LOST
			connection = DiscordAppIpc.openConnection(binder, applicationId, callback)
				?: return Readiness.LOST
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
					if (BuildConfig.DEBUG) {
						Log.w(TAG, "Discord app RPC error: ${message["data"]}")
					}
					// Before READY this is the Discord app refusing us. After READY it's the answer
					// to a single bad SET_ACTIVITY, which doesn't make the connection unusable.
					readiness.complete(Readiness.REFUSED)
				}
			}
		}

		private fun onLost() {
			isAlive = false
			readiness.complete(Readiness.LOST)
		}

		override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
			serviceBinder.complete(service)
		}

		override fun onServiceDisconnected(name: ComponentName?) {
			serviceBinder.complete(null)
			onLost()
		}

		override fun onBindingDied(name: ComponentName?) {
			serviceBinder.complete(null)
			onLost()
		}

		override fun onNullBinding(name: ComponentName?) {
			serviceBinder.complete(null)
			onLost()
		}
	}

	companion object {

		/**
		 * @return true if a Discord app with the Social SDK RPC service (Discord 2026+) is installed
		 */
		fun isDiscordAppInstalled(context: Context): Boolean = findRpcService(context) != null

		private fun findRpcService(context: Context): ServiceInfo? = runCatching {
			val intent = Intent(DiscordAppIpc.SERVICE_DESCRIPTOR).setPackage(DiscordAppIpc.DISCORD_PACKAGE)
			context.packageManager.resolveService(intent, 0)?.serviceInfo?.takeIf { it.exported }
		}.onFailure {
			it.printStackTraceDebug()
		}.getOrNull()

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
