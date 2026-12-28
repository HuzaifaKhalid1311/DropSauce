// From Mihon (Apache License 2.0, see assets/licenses/mihon.txt), changed for DropSauce.
package eu.kanade.tachiyomi.network.interceptor

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

class UncaughtExceptionInterceptor : Interceptor {

	override fun intercept(chain: Interceptor.Chain): Response {
		return try {
			chain.proceed(chain.request())
		} catch (e: Exception) {
			if (e is IOException) {
				throw e
			}
			throw IOException(e)
		}
	}
}
