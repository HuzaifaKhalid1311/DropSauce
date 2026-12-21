package org.koitharu.kotatsu.core.network

import okhttp3.Connection
import okhttp3.HttpUrl

/**
 * What [StaleConnectionInterceptor] needs to know about the shared connection pool. [ConnectionHealth] is the
 * app's implementation; the interface keeps the interceptor free of Android so it can be tested on the JVM.
 */
interface ConnectionWatch {

	/**
	 * Changes whenever pooled connections were thrown away wholesale (network change, device sleep, a dead
	 * connection). An attempt that failed while this changed probably failed for that reason.
	 */
	val generation: Int

	/** Called before every request, so stale idle connections are dropped before one is picked. */
	fun beforeRequest()

	/** True if a request to [url] will probably ride a pooled connection rather than open a new one. */
	fun isLikelyReused(url: HttpUrl): Boolean

	/** A call finished with [connection], which now sits idle in the pool. */
	fun onConnectionReleased(connection: Connection)

	/** A reused connection stopped answering: the others idle as long are suspect too. */
	fun onDeadConnection(reason: String)
}
