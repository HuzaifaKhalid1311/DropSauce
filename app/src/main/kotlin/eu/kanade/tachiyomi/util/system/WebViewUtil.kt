// From Mihon (Apache License 2.0, see assets/licenses/mihon.txt), changed for DropSauce.
package eu.kanade.tachiyomi.util.system

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Headers
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import java.util.Locale
import kotlin.coroutines.resume

object WebViewUtil {
	private const val CHROME_PACKAGE = "com.android.chrome"
	private const val YOUTUBE_FOR_TV_PACKAGE = "com.google.android.youtube.tv"
	private const val SYSTEM_SETTINGS_PACKAGE = "com.android.settings"

	const val MINIMUM_WEBVIEW_VERSION = 118

	fun getInferredUserAgent(context: Context): String {
		return WebView(context)
			.getDefaultUserAgentString()
			.replace("; Android .*?\\)".toRegex(), "; Android 10; K)")
			.replace("Version/.* Chrome/".toRegex(), "Chrome/")
	}

	fun getVersion(context: Context): String {
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
			return ""
		}
		val webView = WebView.getCurrentWebViewPackage() ?: return ""
		val label = webView.applicationInfo?.loadLabel(context.packageManager)?.toString().orEmpty()
		return "$label ${webView.versionName}"
	}

	fun supportsWebView(context: Context): Boolean {
		return runCatching { CookieManager.getInstance() }.isSuccess &&
			context.packageManager.hasSystemFeature(PackageManager.FEATURE_WEBVIEW)
	}

	fun spoofedPackageName(context: Context): String {
		val pm = context.packageManager
		return runCatching { pm.getPackageInfo(CHROME_PACKAGE, 0).packageName }
			.recoverCatching { pm.getPackageInfo(SYSTEM_SETTINGS_PACKAGE, 0).packageName }
			.recoverCatching { pm.getPackageInfo(YOUTUBE_FOR_TV_PACKAGE, 0).packageName }
			.getOrElse { pm.getInstalledPackages(0).random().packageName }
	}
}

fun WebView.isOutdated(): Boolean = getWebViewMajorVersion() < WebViewUtil.MINIMUM_WEBVIEW_VERSION

suspend fun WebView.getHtml(): String = suspendCancellableCoroutine { continuation ->
	evaluateJavascript("document.documentElement.outerHTML") { html ->
		continuation.resume(html)
	}
}

@SuppressLint("SetJavaScriptEnabled")
fun WebView.setDefaultSettings() {
	with(settings) {
		javaScriptEnabled = true
		domStorageEnabled = true
		useWideViewPort = true
		loadWithOverviewMode = true
		cacheMode = WebSettings.LOAD_DEFAULT
		setSupportMultipleWindows(true)
		setSupportZoom(true)
		builtInZoomControls = true
		displayZoomControls = false
	}
	CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
}

/**
 * Mihon's setUserAgent: the client hints (`Sec-CH-UA`) have to match the user agent, or they keep advertising
 * the real WebView brand and version next to the spoofed one.
 */
fun WebView.setUserAgent(userAgent: String) {
	settings.userAgentString = userAgent

	if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return

	val versionMatch = CHROME_VERSION_REGEX.find(userAgent) ?: return
	val majorVersion = versionMatch.groupValues[1]
	val fullVersion = majorVersion + versionMatch.groupValues[2].ifEmpty { ".0.0.0" }

	runCatching {
		val metadata = WebSettingsCompat.getUserAgentMetadata(settings)
		// Chrome reduces the user agent to "<major>.0.0.0", but its client hints keep the exact version
		val hintFullVersion = metadata.fullVersion?.takeIf { it.substringBefore('.') == majorVersion } ?: fullVersion
		val brandVersionList = chromeBrandVersions(majorVersion.toInt(), hintFullVersion).map { (brand, major, full) ->
			UserAgentMetadata.BrandVersion.Builder()
				.setBrand(brand)
				.setMajorVersion(major)
				.setFullVersion(full)
				.build()
		}

		WebSettingsCompat.setUserAgentMetadata(
			settings,
			UserAgentMetadata.Builder(metadata)
				.setDevice(userAgent)
				.setFormFactor(userAgent)
				.setBrandVersionList(brandVersionList)
				.setFullVersion(hintFullVersion)
				.build(),
		)
	}.onFailure { it.printStackTraceDebug() }
}

private fun UserAgentMetadata.Builder.setDevice(userAgent: String): UserAgentMetadata.Builder {
	// A tablet's user agent has no "Mobile", and its hints aren't mobile either
	setMobile("Mobile" in userAgent)

	when {
		"Windows" in userAgent -> {
			setPlatform("Windows")
			setPlatformVersion(WINDOWS_PLATFORM_VERSION)
			setArchitecture("x86")
		}
		"Macintosh" in userAgent -> {
			setPlatform("macOS")
			setPlatformVersion(MACOS_PLATFORM_VERSION)
			setArchitecture("arm")
		}
		"X11; Linux" in userAgent -> {
			setPlatform("Linux")
			setPlatformVersion("")
			setArchitecture(if ("aarch64" in userAgent) "arm" else "x86")
		}
		else -> return this
	}
	return setModel("").setBitness(64)
}

private fun UserAgentMetadata.Builder.setFormFactor(userAgent: String): UserAgentMetadata.Builder {
	if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA_FORM_FACTORS)) return this

	// Chrome sends "Desktop" for tablets too
	val isMobile = "Mobile" in userAgent
	val formFactor = if (isMobile) UserAgentMetadata.FORM_FACTOR_MOBILE else UserAgentMetadata.FORM_FACTOR_DESKTOP
	return setFormFactors(listOf(formFactor))
}

fun Headers.toWebViewHeaders(): Map<String, String> = this
	// Keeping unsafe headers makes WebView throw [net::ERR_INVALID_ARGUMENT]
	.filter { (name, value) -> isRequestHeaderSafe(name, value) }
	.groupBy(keySelector = { (name, _) -> name }) { (_, value) -> value }
	.mapValues { it.value.getOrNull(0).orEmpty() }

private fun isRequestHeaderSafe(rawName: String, rawValue: String): Boolean {
	val name = rawName.lowercase(Locale.ENGLISH)
	val value = rawValue.lowercase(Locale.ENGLISH)
	if (name in unsafeHeaderNames || name.startsWith("proxy-")) return false
	if (name == "connection" && value == "upgrade") return false
	return true
}

private val unsafeHeaderNames = listOf(
	"content-length", "host", "trailer", "te", "upgrade", "cookie2", "keep-alive", "transfer-encoding", "set-cookie",
	// The renderer is killed if it doesn't match the request initiator
	"origin",
)

/**
 * The brands Chrome [major] sends, as (brand, major version, full version), in Chrome's order. Chromium derives
 * the GREASE brand, its version and the order from the major version, so they can't be the engine's.
 */
internal fun chromeBrandVersions(major: Int, fullVersion: String): List<Triple<String, String, String>> {
	val greaseVersion = GREASED_VERSIONS[major % GREASED_VERSIONS.size]
	val first = GREASEY_CHARS[major % GREASEY_CHARS.size]
	val second = GREASEY_CHARS[(major + 1) % GREASEY_CHARS.size]
	val order = BRAND_ORDERS[major % BRAND_ORDERS.size]
	val brands = arrayOfNulls<Triple<String, String, String>>(3)
	brands[order[0]] = Triple("Not${first}A${second}Brand", greaseVersion, "$greaseVersion.0.0.0")
	brands[order[1]] = Triple("Chromium", "$major", fullVersion)
	brands[order[2]] = Triple("Google Chrome", "$major", fullVersion)
	return brands.requireNoNulls().toList()
}

private val GREASEY_CHARS = listOf(" ", "(", ":", "-", ".", "/", ")", ";", "=", "?", "_")
private val GREASED_VERSIONS = listOf("8", "99", "24")
private val BRAND_ORDERS = listOf(
	intArrayOf(0, 1, 2),
	intArrayOf(0, 2, 1),
	intArrayOf(1, 0, 2),
	intArrayOf(1, 2, 0),
	intArrayOf(2, 0, 1),
	intArrayOf(2, 1, 0),
)

// Chrome's user agent says "Windows NT 10.0" and "Mac OS X 10_15_7" on every version, but its hints have the real one
private const val WINDOWS_PLATFORM_VERSION = "19.0.0"
private const val MACOS_PLATFORM_VERSION = "15.5.0"

private val CHROME_VERSION_REGEX = """Chrome/(\d+)(\.[\d.]+)?""".toRegex()

private fun WebView.getWebViewMajorVersion(): Int {
	val match = """.*Chrome/(\d+)\..*""".toRegex().matchEntire(getDefaultUserAgentString())
	return match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
}

private fun WebView.getDefaultUserAgentString(): String {
	val original = settings.userAgentString
	settings.userAgentString = null
	val default = settings.userAgentString
	settings.userAgentString = original
	return default
}
