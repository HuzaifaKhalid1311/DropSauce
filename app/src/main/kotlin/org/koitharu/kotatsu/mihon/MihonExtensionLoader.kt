package org.koitharu.kotatsu.mihon

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.util.Log
import android.os.Bundle
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import dagger.Lazy
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceFactory
import eu.kanade.tachiyomi.util.system.ChildFirstPathClassLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.core.logs.AppLogger
import org.koitharu.kotatsu.core.logs.breadcrumb
import org.koitharu.kotatsu.mihon.compat.KotoInjektBridge
import org.koitharu.kotatsu.mihon.model.MihonExtensionInfo
import org.koitharu.kotatsu.mihon.model.MihonLoadResult
import eu.kanade.tachiyomi.util.lang.Hash
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import org.koitharu.kotatsu.core.model.ContentWarning

@Singleton
class MihonExtensionLoader @Inject constructor(
	private val injektBridge: Lazy<KotoInjektBridge>,
) {

	/**
	 * Like Mihon, an extension whose APK hasn't changed is reused rather than re-created on every
	 * reload (any app install/update on the device, private-mode toggles, pull-to-refresh...). A
	 * fresh instance threw away each source's client, rate limiter and in-memory session state,
	 * repeated all class loading while details/covers waited, and left the old copy alive in
	 * cached repositories next to the new one.
	 */
	private val loadedExtensions = ConcurrentHashMap<String, LoadedExtension>()

	private class LoadedExtension(
		val apkPath: String?,
		val result: MihonLoadResult.Success,
	)

	// Installed extension packages, reused until the system reports a package change (see getInstalledExtensionPackages).
	private var cachedExtensionPackages: List<PackageInfo>? = null
	private var cachedSystemExtensionInfos: List<MihonExtensionInfo>? = null
	private var packagesSequence = 0
	private val privateApkCache = ConcurrentHashMap<String, CachedPrivateApk>()

	private data class PrivateApkCacheKey(
		val path: String,
		val lastModified: Long,
		val length: Long,
	)

	private class CachedPrivateApk(
		val key: PrivateApkCacheKey,
		val pkgInfo: PackageInfo?,
		val info: MihonExtensionInfo?,
	)

	companion object {
		private const val TAG = "MihonExtensionLoader"

		private val activeClassLoaders = ConcurrentHashMap<String, ChildFirstPathClassLoader>()

		fun hasLoadedClass(className: String): Boolean =
			activeClassLoaders.values.any { it.isClassLoaded(className) }

		fun hasActiveClassLoaders(): Boolean = activeClassLoaders.isNotEmpty()

		// Opening class loaders and creating sources is CPU-heavy. One coroutine per extension on the
		// plain IO pool ran dozens at once at launch, starving the UI thread while the first screens drew.
		private val loadDispatcher = Dispatchers.IO.limitedParallelism(
			(Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1),
		)

		private const val EXTENSION_FEATURE = "tachiyomi.extension"

		/**
		 * Tsundoku's novel extensions are ordinary Tachiyomi extension APKs that declare a different
		 * feature and put their manifest metadata under a matching namespace. Everything after
		 * discovery is identical — the source itself declares `isNovelSource`.
		 */
		private const val EXTENSION_FEATURE_NOVEL = "tachiyomi.novelextension"
		private val EXTENSION_FEATURES = setOf(EXTENSION_FEATURE, EXTENSION_FEATURE_NOVEL)

		/** `<namespace>.class` / `.factory` / `.nsfw`, in the order they're tried. */
		private val METADATA_NAMESPACES = listOf(EXTENSION_FEATURE, EXTENSION_FEATURE_NOVEL)
		private val METADATA_SOURCE_CLASS_KEYS = METADATA_NAMESPACES.map { "$it.class" }
		private val METADATA_SOURCE_FACTORY_KEYS = METADATA_NAMESPACES.map { "$it.factory" }
		private val METADATA_NSFW_KEYS = METADATA_NAMESPACES.map { "$it.nsfw" }
		private const val METADATA_EXTENSION_LIB = "tachiyomix.extensionLib"
		private const val METADATA_CONTENT_WARNING = "tachiyomix.contentWarning"
		/** Languages hidden from the whole app: their source variants are never loaded. */
		val HIDDEN_LANGUAGES = setOf("he", "iw")

		@Suppress("DEPRECATION")
		fun getSignatures(pkgInfo: PackageInfo): List<String> {
			val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
				val signingInfo = pkgInfo.signingInfo ?: return emptyList()
				if (signingInfo.hasMultipleSigners()) {
					signingInfo.apkContentsSigners
				} else {
					signingInfo.signingCertificateHistory
				}
			} else {
				pkgInfo.signatures
			}
			return signatures.orEmpty().map { Hash.sha256(it.toByteArray()) }
		}

		/** SHA-256 signatures of one installed package — for repo attribution by fingerprint. */
		@Suppress("DEPRECATION")
		fun getPackageSignatures(context: Context, pkgName: String): List<String> = runCatching {
			val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
				PackageManager.GET_SIGNING_CERTIFICATES
			} else {
				PackageManager.GET_SIGNATURES
			}
			getSignatures(context.packageManager.getPackageInfo(pkgName, flags))
		}.getOrDefault(emptyList())
		// Keep the accepted ABI window bounded by Mihon's source-api. Loading a hypothetical newer
		// APK and hoping its missing host symbols are unused turns a clear incompatibility into a
		// delayed NoSuchMethodError.
		const val LIB_VERSION_MIN = 1.4
		const val LIB_VERSION_MAX = 1.6

		private const val PRIVATE_EXTENSION_DIR = "exts"
		private const val PRIVATE_EXTENSION_EXT = "ext"

		fun getPrivateExtensionDir(context: Context): File =
			File(context.filesDir, PRIVATE_EXTENSION_DIR)

		fun isPrivateExtensionInstalled(context: Context, pkgName: String): Boolean =
			File(getPrivateExtensionDir(context), "$pkgName.$PRIVATE_EXTENSION_EXT").isFile

		fun hasPrivateExtensions(context: Context): Boolean {
			val dir = getPrivateExtensionDir(context)
			return dir.listFiles()?.any { it.isFile && it.extension == PRIVATE_EXTENSION_EXT } == true
		}

		fun installPrivateExtensionFile(
			context: Context,
			file: File,
			replaceExistingProvider: Boolean = false,
			expectedPackageName: String? = null,
		): Boolean {
			val pkgManager = context.packageManager
			val flags = packageFlags
			val pkgInfo = pkgManager.getPackageArchiveInfo(file.absolutePath, flags) ?: return false
			if (expectedPackageName != null && pkgInfo.packageName != expectedPackageName) return false
			if (!isPackageAnExtensionStatic(pkgInfo)) return false

			val targetDir = getPrivateExtensionDir(context)
			val target = File(targetDir, "${pkgInfo.packageName}.$PRIVATE_EXTENSION_EXT")
			val staged = File(targetDir, "${pkgInfo.packageName}.new")
			val backup = File(targetDir, "${pkgInfo.packageName}.bak")
			if (!target.exists() && backup.exists() && !backup.renameTo(target)) {
				Log.e(TAG, "Failed to restore the previous private extension.")
				return false
			}
			val currentPkgInfo = if (target.exists()) {
				pkgManager.getPackageArchiveInfo(target.absolutePath, flags)
			} else null

			val newSignatures = getSignatures(pkgInfo)
			if (newSignatures.isEmpty()) {
				Log.e(TAG, "Extension to be installed is not signed.")
				return false
			}
			if (currentPkgInfo != null && !replaceExistingProvider) {
				if (PackageInfoCompat.getLongVersionCode(pkgInfo) < PackageInfoCompat.getLongVersionCode(currentPkgInfo)) {
					Log.e(TAG, "Installed private extension version is higher. Downgrading is not allowed.")
					return false
				}
				val currentSignatures = getSignatures(currentPkgInfo)
				if (!newSignatures.containsAll(currentSignatures)) {
					Log.e(TAG, "Installed private extension signature does not match.")
					return false
				}
			}

			var currentPreserved = false
			return try {
				targetDir.mkdirs()
				staged.delete()
				backup.delete()
				copyAndSetReadOnly(file, staged)
				val stagedInfo = pkgManager.getPackageArchiveInfo(staged.absolutePath, flags)
				if (
					stagedInfo == null ||
					stagedInfo.packageName != pkgInfo.packageName ||
					!isPackageAnExtensionStatic(stagedInfo) ||
					getSignatures(stagedInfo).isEmpty()
				) {
					throw IllegalArgumentException("Staged extension validation failed")
				}
				if (target.exists() && !target.renameTo(backup)) {
					throw IllegalStateException("Failed to preserve installed extension")
				}
				currentPreserved = backup.exists()
				if (!staged.renameTo(target)) {
					throw IllegalStateException("Failed to activate staged extension")
				}
				target.setReadOnly()
				backup.delete()
				Log.i(TAG, "Private extension installed: ${pkgInfo.packageName}")
				true
			} catch (e: Exception) {
				Log.e(TAG, "Failed to copy private extension file.", e)
				if (currentPreserved) {
					target.delete()
					backup.renameTo(target)
					target.setReadOnly()
				}
				false
			} finally {
				staged.delete()
			}
		}

		fun uninstallPrivateExtension(context: Context, pkgName: String) {
			File(getPrivateExtensionDir(context), "$pkgName.$PRIVATE_EXTENSION_EXT").delete()
		}

		private fun copyAndSetReadOnly(source: File, target: File) {
			target.parentFile?.mkdirs()
			source.inputStream().use { input ->
				target.outputStream().use { output ->
					input.copyTo(output)
				}
			}
			target.setReadOnly()
		}

		// Both flags, as in Mihon: on Android 9-10 an APK file's signatures are only read with GET_SIGNATURES
		@Suppress("DEPRECATION")
		private val packageFlags: Int
			get() = PackageManager.GET_META_DATA or
				PackageManager.GET_CONFIGURATIONS or
				PackageManager.GET_SIGNATURES or
				if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else 0

		fun isExtensionPackage(context: Context, pkgName: String): Boolean = try {
			@Suppress("DEPRECATION")
			val pkgInfo = context.packageManager.getPackageInfo(
				pkgName,
				PackageManager.GET_META_DATA or PackageManager.GET_CONFIGURATIONS,
			)
			isPackageAnExtensionStatic(pkgInfo)
		} catch (_: PackageManager.NameNotFoundException) {
			false
		}

		internal fun isPackageAnExtensionStatic(pkgInfo: PackageInfo): Boolean {
			val appInfo = pkgInfo.applicationInfo ?: return false
			val hasFeature = pkgInfo.reqFeatures?.any { it.name in EXTENSION_FEATURES } == true
			return hasFeature || readSourceClassNames(appInfo.metaData) != null
		}

		/** The `;`-separated source class list, from whichever namespace the APK declares it under. */
		internal fun readSourceClassNames(metaData: Bundle?): String? {
			metaData ?: return null
			return METADATA_SOURCE_CLASS_KEYS.firstNotNullOfOrNull { metaData.getString(it) }
				?: METADATA_SOURCE_FACTORY_KEYS.firstNotNullOfOrNull { metaData.getString(it) }
		}

		internal fun normalizeSourceClassNames(pkgName: String, sourceClassNames: String): List<String> {
			return sourceClassNames
				.split(';', ':', ',')
				.map { it.trim() }
				.filter { it.isNotEmpty() }
				.map { className ->
					if (className.startsWith('.')) {
						pkgName + className
					} else {
						className
					}
				}
		}

		/**
		 * Names to try for one declared source class, in order. Some novel-extension repos declare
		 * their classes under the fork's own package while the compiled class kept the upstream
		 * name, so the upstream spelling is tried as a fallback — same shim Tsundoku's loader has.
		 */
		internal fun sourceClassCandidates(className: String): List<String> {
			val upstream = className.replace(TSUNDOKU_CLASS_PREFIX, MIHON_CLASS_PREFIX)
			return if (upstream == className) listOf(className) else listOf(className, upstream)
		}

		private const val TSUNDOKU_CLASS_PREFIX = "app.tsundoku.extension."
		private const val MIHON_CLASS_PREFIX = "eu.kanade.tachiyomi.extension."

		/** Newer extensions declare a [ContentWarning] (1 = mixed, 2 = 18+); older ones only an nsfw flag. */
		internal fun readContentWarning(metaData: Bundle): ContentWarning {
			if (metaData.containsKey(METADATA_CONTENT_WARNING)) {
				return when (metaData.getInt(METADATA_CONTENT_WARNING, 0)) {
					1 -> ContentWarning.MIXED
					2 -> ContentWarning.NSFW
					else -> ContentWarning.SAFE
				}
			}
			return if (readNsfwFlag(metaData)) ContentWarning.NSFW else ContentWarning.SAFE
		}

		private fun readNsfwFlag(metaData: Bundle): Boolean {
			val key = METADATA_NSFW_KEYS.firstOrNull { metaData.containsKey(it) } ?: return false
			return runCatching {
				parseNsfwFlag(metaData.getInt(key))
			}.getOrElse {
				runCatching {
					parseNsfwFlag(metaData.getBoolean(key))
				}.getOrElse {
					parseNsfwFlag(metaData.getString(key))
				}
			}
		}

		internal fun parseNsfwFlag(value: Any?): Boolean {
			return when (value) {
				is Boolean -> value
				is Int -> value != 0
				is String -> value == "1" || value.equals("true", ignoreCase = true)
				else -> false
			}
		}

		/**
		 * Only a real Double from the manifest is used; anything else (manifest decimals are always
		 * Float) falls back to the version name, which is what getDouble's 0.0 default did before.
		 * Never widen the Float: 1.4f.toDouble() is 1.39999…, outside the supported range.
		 */
		internal fun parseLibVersion(metaValue: Any?, versionName: String): Double? =
			(metaValue as? Double)?.takeUnless { it == 0.0 }
				?: versionName.substringBeforeLast('.').toDoubleOrNull()
				?: versionName.split('.').take(2).joinToString(".").toDoubleOrNull()

		internal fun isSupportedLibVersion(libVersion: Double): Boolean {
			return libVersion in LIB_VERSION_MIN..LIB_VERSION_MAX
		}
	}

	suspend fun loadExtensions(context: Context, privateMode: Boolean = false): List<MihonLoadResult> = withContext(Dispatchers.IO) {
		injektBridge.get().initialize()
		val previous = if (AppLogger.isRecording) loadedExtensions.mapValues { it.value.result } else emptyMap()
		val results = if (privateMode) {
			loadPrivateExtensions(context)
		} else {
			getInstalledExtensionPackages(context.packageManager)
				.map { pkgInfo -> async(loadDispatcher) { loadExtension(context, pkgInfo, isShared = true) } }
				.awaitAll()
		}
		// Forget uninstalled (or now failing) extensions so their class loaders can be collected.
		val loaded = results.mapNotNullTo(HashSet()) { (it as? MihonLoadResult.Success)?.pkgName }
		loadedExtensions.keys.retainAll(loaded)
		activeClassLoaders.keys.retainAll(loaded)
		breadcrumb(TAG) {
			val reused = results.count { it is MihonLoadResult.Success && previous[it.pkgName] === it }
			"Extensions loaded (${if (privateMode) "private" else "installed"}): ${loaded.size} ok " +
				"($reused reused, ${loaded.size - reused} new), ${results.size - loaded.size} failed"
		}
		results
	}

	private fun listPrivateExtensionFiles(context: Context): List<File> =
		getPrivateExtensionDir(context)
			.listFiles()
			?.filter { it.isFile && it.extension == PRIVATE_EXTENSION_EXT }
			.orEmpty()

	private fun getPrivateApkEntry(file: File, pkgManager: PackageManager): CachedPrivateApk {
		if (file.canWrite()) file.setReadOnly()
		val key = PrivateApkCacheKey(file.absolutePath, file.lastModified(), file.length())
		privateApkCache[file.absolutePath]?.takeIf { it.key == key }?.let { return it }
		val pkgInfo = pkgManager.getPackageArchiveInfo(file.absolutePath, packageFlags)
			?.takeIf {
				it.applicationInfo?.fixBasePaths(file.absolutePath)
				isPackageAnExtension(it)
			}
		val info = pkgInfo?.let { extractExtensionInfo(it, pkgManager, isShared = false) }
		val entry = CachedPrivateApk(key, pkgInfo, info)
		if (info != null) {
			privateApkCache[file.absolutePath] = entry
		}
		return entry
	}

	private suspend fun loadPrivateExtensions(context: Context): List<MihonLoadResult> = coroutineScope {
		val pkgManager = context.packageManager
		val privateFiles = listPrivateExtensionFiles(context)
		if (privateFiles.isEmpty()) {
			privateApkCache.clear()
			return@coroutineScope emptyList()
		}
		val activePaths = privateFiles.mapTo(HashSet(privateFiles.size)) { it.absolutePath }
		privateApkCache.keys.retainAll(activePaths)
		privateFiles.map { file ->
			async(loadDispatcher) {
				val pkgInfo = getPrivateApkEntry(file, pkgManager).pkgInfo
					?: return@async buildLoggedError(file.nameWithoutExtension, "Failed to read private extension APK")
				loadExtension(context, pkgInfo, isShared = false)
			}
		}.awaitAll()
	}

	/**
	 * Load a single Mihon extension by package name.
	 */
	suspend fun loadExtension(context: Context, packageName: String): MihonLoadResult? = withContext(Dispatchers.IO) {
		injektBridge.get().initialize()
		val pkgManager = context.packageManager
		val pkgInfo = try {
			getPackageInfoCompat(pkgManager, packageName, packageFlags)
		} catch (e: PackageManager.NameNotFoundException) {
			null
		} ?: return@withContext null

		if (!isPackageAnExtension(pkgInfo)) {
			return@withContext null
		}
		loadExtension(context, pkgInfo)
	}

	/**
	 * Get list of installed Mihon extensions (metadata only, without loading).
	 */
	fun getInstalledExtensions(context: Context, privateMode: Boolean = false): List<MihonExtensionInfo> {
		val pkgManager = context.packageManager
		return if (privateMode) {
			val files = listPrivateExtensionFiles(context)
			if (files.isEmpty()) {
				privateApkCache.clear()
				return emptyList()
			}
			val activePaths = files.mapTo(HashSet(files.size)) { it.absolutePath }
			privateApkCache.keys.retainAll(activePaths)
			files.mapNotNull { file -> getPrivateApkEntry(file, pkgManager).info }
		} else {
			getSystemExtensionInfos(pkgManager)
		}
	}

	fun getInstalledPackageNames(context: Context, privateMode: Boolean = false): Set<String> {
		return if (privateMode) {
			getInstalledExtensions(context, privateMode = true).mapTo(HashSet()) { it.pkgName }
		} else {
			getInstalledExtensionPackages(context.packageManager).mapTo(HashSet()) { it.packageName }
		}
	}

	@Synchronized
	private fun getSystemExtensionInfos(packageManager: PackageManager): List<MihonExtensionInfo> {
		val pkgs = getInstalledExtensionPackages(packageManager)
		cachedSystemExtensionInfos?.let { return it }
		return pkgs.mapNotNull { pkgInfo -> extractExtensionInfo(pkgInfo, packageManager, isShared = true) }
			.also { cachedSystemExtensionInfos = it }
	}

	private fun extractExtensionInfo(pkgInfo: PackageInfo, pkgManager: PackageManager, isShared: Boolean = true): MihonExtensionInfo? {
		val appInfo = pkgInfo.applicationInfo ?: return null
		val metaData = appInfo.metaData ?: return null
		val versionName = pkgInfo.versionName ?: return null
		val libVersion = readLibVersion(metaData, versionName) ?: return null
		val sourceClassName = readSourceClassNames(metaData) ?: return null
		val lang = extractLanguage(pkgInfo.packageName)
		val appName = try {
			appInfo.loadLabel(pkgManager).toString()
		} catch (e: Exception) {
			pkgInfo.packageName.substringAfterLast('.')
		}
		val signatures = getSignatures(pkgInfo)
		return MihonExtensionInfo(
			pkgName = pkgInfo.packageName,
			appName = appName,
			versionCode = PackageInfoCompat.getLongVersionCode(pkgInfo),
			versionName = versionName,
			libVersion = libVersion,
			lang = lang,
			contentWarning = readContentWarning(metaData),
			sourceClassName = sourceClassName,
			apkPath = appInfo.sourceDir ?: return null,
			signatures = signatures,
			isShared = isShared,
		)
	}

	private fun loadExtension(context: Context, pkgInfo: PackageInfo, isShared: Boolean = true): MihonLoadResult {
		val appInfo = pkgInfo.applicationInfo
			?: return buildLoggedError(pkgInfo.packageName, "No ApplicationInfo")
		val versionCode = PackageInfoCompat.getLongVersionCode(pkgInfo)
		loadedExtensions[pkgInfo.packageName]?.let { loaded ->
			// sourceDir changes on every (re)install, which also catches a same-version reinstall.
			if (loaded.apkPath == appInfo.sourceDir && loaded.result.versionCode == versionCode &&
				loaded.result.isShared == isShared
			) {
				return loaded.result
			}
		}
		val metaData = appInfo.metaData
			?: return buildLoggedError(pkgInfo.packageName, "No manifest metadata")
		val versionName = pkgInfo.versionName
			?: return buildLoggedError(pkgInfo.packageName, "No version name")
		val libVersion = readLibVersion(metaData, versionName)
			?: return buildLoggedError(pkgInfo.packageName, "Invalid lib version: $versionName")
		if (!isSupportedLibVersion(libVersion)) {
			return buildLoggedError(
				pkgName = pkgInfo.packageName,
				message = "Incompatible lib version: $libVersion",
			)
		}
		val sourceClassNames = readSourceClassNames(metaData)
			?: return buildLoggedError(pkgInfo.packageName, "No source class metadata")
		val appName = runCatching {
			appInfo.loadLabel(context.packageManager).toString()
		}.getOrDefault(pkgInfo.packageName)
		// Trust any signed, OS-installed extension regardless of which repo signed it. These are real
		// Android packages: the package installer already took the user's consent at install time and
		// Android enforces same-signer on every update, so pinning one repo's key here only blocks
		// every other repo without adding protection the OS doesn't already give. We still reject
		// unsigned APKs — that's the actual trust boundary.
		// ponytail: signed == trusted. Reintroduce a signing-key allowlist only if private
		// (non-OS-installed, loaded-from-file) extensions are ever supported, since those bypass the
		// installer consent this relies on.
		val signatures = getSignatures(pkgInfo)
		if (signatures.isEmpty()) {
			return buildLoggedError(pkgInfo.packageName, "Extension APK is unsigned")
		}
		val classLoader = runCatching {
			ChildFirstPathClassLoader(
				appInfo.sourceDir,
				appInfo.nativeLibraryDir,
				context.classLoader,
			)
		}.getOrElse {
			Log.e(TAG, "Failed to create class loader for ${pkgInfo.packageName}", it)
			return buildLoggedError(pkgInfo.packageName, "Failed to create class loader", it)
		}
		activeClassLoaders[pkgInfo.packageName] = classLoader
		val sources = runCatching {
			loadSources(pkgInfo.packageName, sourceClassNames, classLoader)
		}.getOrElse {
			activeClassLoaders.remove(pkgInfo.packageName, classLoader)
			Log.e(TAG, "Failed to load sources for ${pkgInfo.packageName}", it)
			return buildLoggedError(pkgInfo.packageName, "Failed to load sources", it)
		}
		if (sources.isEmpty()) {
			activeClassLoaders.remove(pkgInfo.packageName, classLoader)
			return buildLoggedError(pkgInfo.packageName, "No sources loaded")
		}
		logLoadedSources(pkgInfo.packageName, versionName, sources)
		return MihonLoadResult.Success(
			pkgName = pkgInfo.packageName,
			appName = appName,
			versionCode = versionCode,
			versionName = versionName,
			libVersion = libVersion,
			// Mihon derives an installed extension's language from the sources it actually
			// created. SourceFactory APKs may expose several languages even though their package
			// path contains only one segment, so package-name inference loses that information.
			lang = sources.mapNotNull { (it as? CatalogueSource)?.lang }.toSet().let { langs ->
				when (langs.size) {
					0 -> ""
					1 -> langs.first()
					else -> "all"
				}
			},
			contentWarning = readContentWarning(metaData),
			sources = sources,
			isShared = isShared,
		).also {
			loadedExtensions[pkgInfo.packageName] = LoadedExtension(appInfo.sourceDir, it)
		}
	}

	private fun instantiateSource(className: String, classLoader: ClassLoader): Any {
		val candidates = sourceClassCandidates(className)
		candidates.forEachIndexed { index, candidate ->
			try {
				return classLoader.loadClass(candidate).getDeclaredConstructor().newInstance()
			} catch (e: ClassNotFoundException) {
				// Only a missing class is worth retrying under the other name; anything else is a
				// real failure of this class and must not be masked by trying the alternative.
				if (index == candidates.lastIndex) throw e
			}
		}
		error("No source class candidates for $className")
	}

	private fun loadSources(pkgName: String, sourceClassNames: String, classLoader: ClassLoader): List<Source> {
		return normalizeSourceClassNames(pkgName, sourceClassNames)
			.flatMap { className ->
				val instance = instantiateSource(className, classLoader)
				when (instance) {
					is Source -> listOf(instance)
					is SourceFactory -> {
						// Cast through Any? to handle Java SourceFactory implementations whose
						// createSources() may return a list with null elements at runtime despite
						// the non-null Kotlin type, which would otherwise crash every source in
						// the extension.
						@Suppress("UNCHECKED_CAST")
						(instance.createSources() as List<Any?>).filterNotNull().filterIsInstance<Source>()
					}
					// Match Mihon: malformed metadata is a load failure, not a successful
					// extension with a silently missing source.
					else -> error("Unknown source class type: ${instance.javaClass.name}")
				}
			}
			.filterNot { (it as? CatalogueSource)?.lang in HIDDEN_LANGUAGES }
	}

	private fun buildLoggedError(
		pkgName: String,
		message: String,
		exception: Throwable? = null,
	): MihonLoadResult.Error {
		if (exception == null) {
			Log.w(TAG, "$pkgName: $message")
		} else {
			Log.e(TAG, "$pkgName: $message", exception)
		}
		return MihonLoadResult.Error(pkgName, message, exception)
	}

	// Only while recording: one line per newly instantiated extension (source ids help with mix-ups).
	private fun logLoadedSources(pkgName: String, versionName: String, sources: List<Source>) = breadcrumb(TAG) {
		val summary = sources.joinToString(separator = " | ") { source ->
			when (source) {
				is CatalogueSource -> "id=${source.id},name=${source.name},lang=${source.lang},class=${source.javaClass.name}"
				else -> "id=${source.id},class=${source.javaClass.name}"
			}
		}
		"Loaded extension $pkgName v$versionName with ${sources.size} source(s): $summary"
	}

	private fun isPackageAnExtension(pkgInfo: PackageInfo): Boolean = isPackageAnExtensionStatic(pkgInfo)

	// Untyped read: getDouble on the Float that manifests always produce logs a warning plus a stack trace
	// per call, which flooded logcat (once per extension per scan).
	@Suppress("DEPRECATION")
	private fun readLibVersion(metaData: Bundle, versionName: String): Double? =
		parseLibVersion(metaData.get(METADATA_EXTENSION_LIB), versionName)

	private fun extractLanguage(packageName: String): String {
		val parts = packageName.split('.')
		// Novel extensions live under `…tachiyomi.novelextension.<lang>.<site>`.
		val extIndex = parts.indexOfLast { it == "extension" || it == "novelextension" }
		return parts.getOrNull(extIndex + 1)
			?.takeIf { it.isNotBlank() }
			?: parts.lastOrNull()
			?: "all"
	}


	/**
	 * Every catalog rebuild (each search keystroke, store refresh...) used to re-query all installed
	 * apps with signatures and metadata; several at once overflowed the binder buffer and crashed.
	 * The full query now only runs again once the system reports an installed/removed/updated package.
	 */
	@Synchronized
	private fun getInstalledExtensionPackages(packageManager: PackageManager): List<PackageInfo> {
		val changes = packageManager.getChangedPackages(packagesSequence)
		cachedExtensionPackages?.let { if (changes == null) return it }
		val filtered = getInstalledPackagesMetadataOnly(packageManager).filter(::isPackageAnExtension)
		val withSignatures = filtered.mapNotNull { pkg ->
			try {
				getPackageInfoCompat(packageManager, pkg.packageName, packageFlags)
			} catch (_: PackageManager.NameNotFoundException) {
				null
			}
		}
		cachedExtensionPackages = withSignatures
		cachedSystemExtensionInfos = null
		if (changes != null) packagesSequence = changes.sequenceNumber
		return withSignatures
	}

	private fun getInstalledPackagesMetadataOnly(packageManager: PackageManager): List<PackageInfo> {
		val flags = PackageManager.GET_META_DATA or PackageManager.GET_CONFIGURATIONS
		return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			packageManager.getInstalledPackages(
				PackageManager.PackageInfoFlags.of(flags.toLong()),
			)
		} else {
			@Suppress("DEPRECATION")
			packageManager.getInstalledPackages(flags)
		}
	}

	private fun getPackageInfoCompat(packageManager: PackageManager, pkgName: String, flags: Int): PackageInfo =
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			packageManager.getPackageInfo(pkgName, PackageManager.PackageInfoFlags.of(flags.toLong()))
		} else {
			@Suppress("DEPRECATION")
			packageManager.getPackageInfo(pkgName, flags)
		}

	private fun ApplicationInfo.fixBasePaths(apkPath: String) {
		if (sourceDir == null) sourceDir = apkPath
		if (publicSourceDir == null) publicSourceDir = apkPath
	}
}
