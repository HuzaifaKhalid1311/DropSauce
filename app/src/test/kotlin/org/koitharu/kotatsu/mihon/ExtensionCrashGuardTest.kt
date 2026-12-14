package org.koitharu.kotatsu.mihon

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtensionCrashGuardTest {

	private val appMapId = "r8-map-id-app123456"
	private val extMapId = "r8-map-id-ext999999"

	@Test
	fun `suppresses R8-minified extension background coroutine exception`() {
		val error = Exception("URL do script não encontrada no HTML").apply {
			stackTrace = arrayOf(
				StackTraceElement("x", "invoke", extMapId, 208),
				StackTraceElement("kotlin.SynchronizedLazyImpl", "getValue", appMapId, 21),
				StackTraceElement("b0", "invokeSuspend", extMapId, 20),
				StackTraceElement("kotlin.coroutines.jvm.internal.BaseContinuationImpl", "resumeWith", appMapId, 11),
				StackTraceElement("kotlinx.coroutines.DispatchedTask", "run", appMapId, 127),
			)
		}

		assertTrue(
			ExtensionCrashGuard.isExtensionBackgroundException(
				isMainThread = false,
				throwable = error,
				appR8MapId = appMapId,
				hasActiveExtensions = true,
				isLoadedByExtension = { false },
			),
		)
	}

	@Test
	fun `suppresses extension coroutine throwing inside app interceptor`() {
		val error = Exception("Protected by CloudFlare").apply {
			stackTrace = arrayOf(
				StackTraceElement("org.koitharu.kotatsu.core.network.CloudFlareInterceptor", "intercept", appMapId, 25),
				StackTraceElement("okhttp3.internal.http.RealInterceptorChain", "proceed", appMapId, 109),
				StackTraceElement("eu.kanade.tachiyomi.extension.pt.wolftoon.Wolftoon", "getGenreList", "Wolftoon.kt", 210),
				StackTraceElement("kotlinx.coroutines.DispatchedTask", "run", appMapId, 127),
			)
		}

		assertTrue(
			ExtensionCrashGuard.isExtensionBackgroundException(
				isMainThread = false,
				throwable = error,
				appR8MapId = appMapId,
				hasActiveExtensions = true,
				isLoadedByExtension = { false },
			),
		)
	}

	@Test
	fun `does not suppress when host code sits below extension on stack`() {
		val error = Exception("boom").apply {
			stackTrace = arrayOf(
				StackTraceElement("x", "invoke", extMapId, 10),
				StackTraceElement("org.koitharu.kotatsu.mihon.MihonMangaRepository", "getList", appMapId, 150),
				StackTraceElement("kotlinx.coroutines.DispatchedTask", "run", appMapId, 127),
			)
		}

		assertFalse(
			ExtensionCrashGuard.isExtensionBackgroundException(
				isMainThread = false,
				throwable = error,
				appR8MapId = appMapId,
				hasActiveExtensions = true,
				isLoadedByExtension = { false },
			),
		)
	}

	@Test
	fun `does not suppress real app crash or external system APK r8 frames`() {
		val appError = IllegalStateException("bug").apply {
			stackTrace = arrayOf(
				StackTraceElement("org.koitharu.kotatsu.search.ui.multi.SearchViewModel", "searchSource", appMapId, 490),
				StackTraceElement("kotlinx.coroutines.DispatchedTask", "run", appMapId, 127),
			)
		}
		assertFalse(
			ExtensionCrashGuard.isExtensionBackgroundException(
				isMainThread = false,
				throwable = appError,
				appR8MapId = appMapId,
				hasActiveExtensions = true,
				isLoadedByExtension = { false },
			),
		)

		val gmsError = IllegalStateException("gms").apply {
			stackTrace = arrayOf(
				StackTraceElement("com.google.android.gms.common.api.internal.BasePendingResult", "run", extMapId, 42),
				StackTraceElement("java.lang.Thread", "run", "Thread.java", 1012),
			)
		}
		assertFalse(
			ExtensionCrashGuard.isExtensionBackgroundException(
				isMainThread = false,
				throwable = gmsError,
				appR8MapId = appMapId,
				hasActiveExtensions = true,
				isLoadedByExtension = { false },
			),
		)

		val webViewError = RuntimeException("webview").apply {
			stackTrace = arrayOf(
				StackTraceElement("org.chromium.android_webview.AwContents", "run", extMapId, 10),
			)
		}
		assertFalse(
			ExtensionCrashGuard.isExtensionBackgroundException(
				isMainThread = false,
				throwable = webViewError,
				appR8MapId = appMapId,
				hasActiveExtensions = true,
				isLoadedByExtension = { false },
			),
		)

		// Debug build (appR8MapId == null) must not suppress unknown pre-shrunk AAR frames when
		// the class isn't owned by an extension classloader.
		val debugAarError = RuntimeException("aar").apply {
			stackTrace = arrayOf(
				StackTraceElement("com.thirdparty.sdk.Worker", "run", extMapId, 10),
			)
		}
		assertFalse(
			ExtensionCrashGuard.isExtensionBackgroundException(
				isMainThread = false,
				throwable = debugAarError,
				appR8MapId = null,
				hasActiveExtensions = true,
				isLoadedByExtension = { false },
			),
		)
	}

	@Test
	fun `does not suppress main thread or Error`() {
		val extException = Exception("boom").apply {
			stackTrace = arrayOf(
				StackTraceElement("eu.kanade.tachiyomi.extension.en.foo.Foo", "run", "Foo.kt", 12),
			)
		}
		assertFalse(
			ExtensionCrashGuard.isExtensionBackgroundException(
				isMainThread = true,
				throwable = extException,
				appR8MapId = appMapId,
				hasActiveExtensions = true,
				isLoadedByExtension = { false },
			),
		)

		val extError = StackOverflowError("stack").apply {
			stackTrace = arrayOf(
				StackTraceElement("eu.kanade.tachiyomi.extension.en.foo.Foo", "run", "Foo.kt", 12),
			)
		}
		assertFalse(
			ExtensionCrashGuard.isExtensionBackgroundException(
				isMainThread = false,
				throwable = extError,
				appR8MapId = appMapId,
				hasActiveExtensions = true,
				isLoadedByExtension = { false },
			),
		)
	}

	@Test
	fun `suppresses extension exception detected via classloader or wrapped cause`() {
		val cause = Exception("inner").apply {
			stackTrace = arrayOf(
				StackTraceElement("custom.ext.Worker", "run", "Worker.kt", 5),
			)
		}
		val wrapped = RuntimeException("wrapper", cause).apply {
			stackTrace = arrayOf(
				StackTraceElement("rx.exceptions.OnErrorNotImplementedException", "<init>", appMapId, 1),
			)
		}

		assertTrue(
			ExtensionCrashGuard.isExtensionBackgroundException(
				isMainThread = false,
				throwable = wrapped,
				appR8MapId = null,
				hasActiveExtensions = true,
				isLoadedByExtension = { it == "custom.ext.Worker" },
			),
		)
	}
}
