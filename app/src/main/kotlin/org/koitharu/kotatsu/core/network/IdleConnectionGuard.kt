package org.koitharu.kotatsu.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
import okhttp3.ConnectionPool
import okhttp3.Interceptor
import okhttp3.Response
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import java.util.concurrent.TimeUnit

/**
 * Mobile networks silently drop connections that sit idle for a couple of minutes, and a request sent on a dead one
 * hangs for its whole read timeout. So idle connections are kept for a minute instead of OkHttp's five, and never
 * across a network change or deep sleep (which OkHttp's idle clock doesn't count). Running requests aren't touched.
 */
class IdleConnectionGuard(context: Context) : ConnectivityManager.NetworkCallback(), Interceptor {

	val pool = ConnectionPool(5, 1, TimeUnit.MINUTES)

	private var lastSleepTime = sleepTime()

	init {
		runCatching {
			context.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(this)
		}.onFailure { it.printStackTraceDebug() }
	}

	override fun onAvailable(network: Network) = dropIdle()

	override fun intercept(chain: Interceptor.Chain): Response {
		dropIdleAfterSleep()
		return chain.proceed(chain.request())
	}

	@Synchronized
	private fun dropIdleAfterSleep() {
		val sleepTime = sleepTime()
		if (sleepTime - lastSleepTime > MAX_SLEEP_MS) {
			dropIdle()
		}
		lastSleepTime = sleepTime
	}

	private fun dropIdle() {
		runCatching { pool.evictAll() }.onFailure { it.printStackTraceDebug() }
	}

	/** Total time spent in deep sleep since boot. */
	private fun sleepTime() = SystemClock.elapsedRealtime() - SystemClock.uptimeMillis()

	private companion object {
		const val MAX_SLEEP_MS = 30_000L
	}
}
