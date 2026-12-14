package org.koitharu.kotatsu.mihon

import android.os.Looper
import android.util.Log
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Prevents buggy Mihon extensions from crashing the entire app when they launch fire-and-forget
 * background coroutines or threads (e.g. `CoroutineScope(Dispatchers.IO).launch { ... }` inside
 * `getFilterList()`) that throw an uncaught [Exception].
 *
 * Only suppresses [Exception]s (never [Error]s, never main-thread crashes, and never exceptions
 * where DropSauce code sits below the extension on the call stack).
 */
object ExtensionCrashGuard {

	private const val TAG = "ExtensionCrashGuard"
	private const val R8_MAP_PREFIX = "r8-map-id-"
	private const val APP_PACKAGE_PREFIX = "org.koitharu.kotatsu."

	private val EXTENSION_PACKAGE_PREFIXES = arrayOf(
		"eu.kanade.tachiyomi.extension.",
		"eu.kanade.tachiyomi.multisrc.",
		"eu.kanade.tachiyomi.lib.",
		"keiyoushi.",
		"app.tsundoku.extension.",
	)

	private val NON_EXTENSION_PREFIXES = arrayOf(
		APP_PACKAGE_PREFIX,
		"java.",
		"javax.",
		"kotlin.",
		"kotlinx.",
		"android.",
		"androidx.",
		"dalvik.",
		"com.android.",
		"sun.",
		"org.chromium.",
		"com.google.android.gms.",
		"com.google.firebase.",
		"okhttp3.",
		"okio.",
		"coil3.",
	)

	private val installed = AtomicBoolean(false)

	private val appR8MapId: String? by lazy {
		Throwable().stackTrace.firstOrNull()?.fileName?.takeIf { it.startsWith(R8_MAP_PREFIX) }
	}

	fun install() {
		if (!installed.compareAndSet(false, true)) return
		val previous = Thread.getDefaultUncaughtExceptionHandler()
		Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
			if (isExtensionBackgroundException(thread, throwable)) {
				Log.w(TAG, "Suppressed uncaught background exception from extension on thread ${thread.name}", throwable)
				return@setDefaultUncaughtExceptionHandler
			}
			previous?.uncaughtException(thread, throwable)
		}
	}

	fun isExtensionBackgroundException(thread: Thread, throwable: Throwable): Boolean = runCatching {
		val isMainThread = Looper.getMainLooper()?.thread === thread
		isExtensionBackgroundException(
			isMainThread = isMainThread,
			throwable = throwable,
			appR8MapId = appR8MapId,
			hasActiveExtensions = MihonExtensionLoader.hasActiveClassLoaders(),
			isLoadedByExtension = MihonExtensionLoader::hasLoadedClass,
		)
	}.getOrDefault(false)

	internal fun isExtensionBackgroundException(
		isMainThread: Boolean,
		throwable: Throwable,
		appR8MapId: String?,
		hasActiveExtensions: Boolean,
		isLoadedByExtension: (String) -> Boolean,
	): Boolean {
		if (isMainThread || throwable !is Exception) return false

		val visited = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
		val chain = ArrayList<Throwable>()
		var cur: Throwable? = throwable
		while (cur != null && visited.add(cur)) {
			if (cur is Error) return false
			chain.add(cur)
			cur = cur.cause
		}

		for (entry in chain) {
			val frames = entry.stackTrace
			if (frames.isNullOrEmpty()) continue
			var lowestExtensionIndex = -1
			var lowestAppIndex = -1
			for (i in frames.indices) {
				val frame = frames[i]
				if (frame.className.startsWith(APP_PACKAGE_PREFIX)) {
					lowestAppIndex = i
				} else if (isExtensionFrame(frame, appR8MapId, hasActiveExtensions, isLoadedByExtension)) {
					lowestExtensionIndex = i
				}
			}
			if (lowestExtensionIndex != -1) {
				// Host code below the extension means DropSauce invoked it synchronously without catching.
				return lowestAppIndex <= lowestExtensionIndex
			}
			if (lowestAppIndex != -1) {
				return false
			}
		}
		return false
	}

	private fun isExtensionFrame(
		frame: StackTraceElement,
		appR8MapId: String?,
		hasActiveExtensions: Boolean,
		isLoadedByExtension: (String) -> Boolean,
	): Boolean {
		val className = frame.className
		if (NON_EXTENSION_PREFIXES.any { className.startsWith(it) }) {
			return false
		}
		if (EXTENSION_PACKAGE_PREFIXES.any { className.startsWith(it) }) {
			return true
		}
		if (isLoadedByExtension(className)) {
			return true
		}
		// Fallback for R8-minified extension classes when a classloader has already been evicted.
		// Gated on appR8MapId != null and active extensions so debug pre-shrunk AARs or WebView/GMS
		// APKs never match.
		val fileName = frame.fileName
		return hasActiveExtensions &&
			appR8MapId != null &&
			fileName != null &&
			fileName.startsWith(R8_MAP_PREFIX) &&
			fileName != appR8MapId
	}
}
