package org.koitharu.kotatsu.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.SystemClock
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import okhttp3.Connection
import okhttp3.ConnectionPool
import okhttp3.HttpUrl
import org.koitharu.kotatsu.core.logs.breadcrumb
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Owns the connection pool every OkHttp client in the app shares, and keeps dead connections out of it.
 *
 * Connections die silently all the time on phones: mobile carriers drop idle TCP flows after a couple of
 * minutes (one log showed every page-list request after 2–5 minutes of reading hang for 2 minutes), Wi-Fi
 * hands over to cellular, a VPN comes up, the device sleeps. OkHttp can't see any of that and would happily
 * write the next request into a dead socket. So:
 * - idle connections are kept [KEEP_ALIVE_MS] instead of OkHttp's 5 minutes, below the cutoffs seen on
 *   mobile networks; a new connection costs a few hundred milliseconds, a dead one a minute;
 * - all idle connections are dropped when the default network changes, loses an IP address or goes away;
 * - and when the device has slept: OkHttp times idleness with a clock that stops in deep sleep, so a
 *   connection idle for an hour can look seconds old to it.
 * [StaleConnectionInterceptor] recovers the requests that still hit a dead one.
 */
@Singleton
class ConnectionHealth @Inject constructor(
	@ApplicationContext private val context: Context,
) : ConnectionWatch {

	val connectionPool = ConnectionPool(MAX_IDLE_CONNECTIONS, KEEP_ALIVE_MS, TimeUnit.MILLISECONDS)

	/** scheme://host:port → when a call last left a connection to it idle, on the elapsed-realtime clock. */
	private val lastReleasedAt = ConcurrentHashMap<String, Long>()

	private val generationCounter = AtomicInteger()

	override val generation: Int
		get() = generationCounter.get()

	private val clockLock = Any()
	private var lastElapsedRealtime = SystemClock.elapsedRealtime()
	private var lastUptime = SystemClock.uptimeMillis()

	init {
		watchDefaultNetwork()
	}

	override fun beforeRequest() {
		val sleptMs = synchronized(clockLock) {
			// elapsedRealtime counts deep sleep, uptimeMillis (like System.nanoTime) doesn't.
			val elapsed = SystemClock.elapsedRealtime()
			val uptime = SystemClock.uptimeMillis()
			val slept = (elapsed - lastElapsedRealtime) - (uptime - lastUptime)
			lastElapsedRealtime = elapsed
			lastUptime = uptime
			slept
		}
		if (sleptMs >= SLEEP_EVICTION_THRESHOLD_MS) {
			dropIdleConnections("the device slept for ${sleptMs / 1000}s")
		}
	}

	override fun isLikelyReused(url: HttpUrl): Boolean {
		val releasedAt = lastReleasedAt[url.originKey()] ?: return false
		return SystemClock.elapsedRealtime() - releasedAt < KEEP_ALIVE_MS
	}

	override fun onConnectionReleased(connection: Connection) {
		lastReleasedAt[connection.route().address.url.originKey()] = SystemClock.elapsedRealtime()
	}

	override fun onDeadConnection(reason: String) = dropIdleConnections(reason)

	/** Closes every idle pooled connection; calls in flight keep theirs. */
	fun dropIdleConnections(reason: String) {
		generationCounter.incrementAndGet()
		lastReleasedAt.clear()
		val idle = connectionPool.idleConnectionCount()
		connectionPool.evictAll()
		breadcrumb(TAG) { "dropped $idle idle connection(s): $reason" }
	}

	private fun watchDefaultNetwork() {
		runCatching {
			val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
			cm.registerDefaultNetworkCallback(DefaultNetworkCallback())
		}.onFailure { Log.e(TAG, "Failed to watch the default network", it) }
	}

	/** Callbacks arrive on one ConnectivityThread, so the state needs no locking. */
	private inner class DefaultNetworkCallback : ConnectivityManager.NetworkCallback() {

		private var network: Network? = null
		private var addresses: Set<String>? = null

		override fun onAvailable(network: Network) = onDefaultNetwork(network, null)

		override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) =
			onDefaultNetwork(network, linkProperties)

		override fun onLost(network: Network) {
			if (this.network == network) {
				this.network = null
				this.addresses = null
				dropIdleConnections("the network was lost")
			}
		}

		private fun onDefaultNetwork(network: Network, linkProperties: LinkProperties?) {
			val previous = this.network
			this.network = network
			val newAddresses = linkProperties?.linkAddresses?.mapTo(HashSet()) { it.address.hostAddress.orEmpty() }
			val oldAddresses = addresses
			if (newAddresses != null) {
				addresses = newAddresses
			}
			when {
				previous == null -> Unit // first callback, or back after a loss that already cleared the pool
				previous != network -> {
					addresses = newAddresses
					dropIdleConnections("the default network changed")
				}
				// Sockets bound to an address that went away are dead; new addresses don't affect them.
				newAddresses != null && oldAddresses != null && !newAddresses.containsAll(oldAddresses) ->
					dropIdleConnections("the network's IP address changed")
			}
		}
	}

	private companion object {

		const val TAG = "Network"

		/** Below the ~2 minute idle cutoff some mobile carriers enforce. */
		const val KEEP_ALIVE_MS = 60_000L

		/** Shared by every client, the DoH resolver's included, so a little above OkHttp's default of 5. */
		const val MAX_IDLE_CONNECTIONS = 8

		const val SLEEP_EVICTION_THRESHOLD_MS = 30_000L

		fun HttpUrl.originKey() = "$scheme://$host:$port"
	}
}
