package org.koitharu.kotatsu.lnreader

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import org.koitharu.kotatsu.lnreader.js.JsHost
import org.koitharu.kotatsu.lnreader.model.LnMangaSource
import org.koitharu.kotatsu.lnreader.model.LnPlugin
import java.io.File
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * Tracks installed LNReader novel plugins on disk and loads them into [JsHost] on demand.
 *
 * Shaped like [org.koitharu.kotatsu.mihon.MihonExtensionManager], including the static
 * [activeInstance] handle, because the `MangaSource(name)` resolver is neither suspending nor
 * DI-aware and still has to map `"LN_<id>"` back to a live source.
 *
 * Deliberately not built on `ExternalExtensionManagerFacade`: that is organised around
 * PackageManager broadcasts, numeric Long ids and per-package language variants, none of which apply
 * here, and hashing string plugin ids into Longs to fit it would be a latent collision bug.
 */
@Singleton
class LnPluginManager @Inject constructor(
	@ApplicationContext private val context: Context,
	private val jsHost: Provider<JsHost>, // lazy: the manager is built at startup, the JS host only when needed
) {

	private val loadMutex = Mutex()

	@Volatile
	private var isInitialized = false

	private val state = MutableStateFlow<List<LnMangaSource>>(emptyList())

	/** For lists of plugins. Sources are equal by name, so after an update it still holds the old version. */
	val sources: StateFlow<List<LnMangaSource>> = state

	@Volatile
	private var installed: List<LnMangaSource> = emptyList()

	private val root: File
		get() = File(context.filesDir, DIR_PLUGINS)

	init {
		activeInstance = this
	}

	/**
	 * Scans the plugin directory and publishes what it finds.
	 *
	 * A directory scan ONLY — it must never boot the JS realm, because `MangaRepository.Factory`
	 * reaches this from a synchronous path where a WebView would land in cold start (and break unit
	 * tests).
	 */
	fun initialize() {
		if (isInitialized) return
		isInitialized = true
		scan()
	}

	private fun scan() {
		installed = root.listFiles { file: File -> file.isDirectory }
			?.mapNotNull { dir -> readPlugin(dir)?.let(::LnMangaSource) }
			?.sortedBy { it.displayName.lowercase() }
			.orEmpty()
		state.value = installed
	}

	fun getAll(): List<LnMangaSource> = installed

	fun getById(pluginId: String): LnMangaSource? = installed.find { it.pluginId == pluginId }

	/** Loads [pluginId]'s code into the JS realm if it is not there yet. Safe to call repeatedly. */
	suspend fun ensureLoaded(pluginId: String) {
		val host = jsHost.get()
		if (host.isLoaded(pluginId)) return
		loadMutex.withLock {
			if (host.isLoaded(pluginId)) return
			val code = codeFile(pluginId).takeIf { it.isFile }?.readText()
				?: error("Plugin $pluginId is not installed")
			val reported = LnPlugin.fromJson(host.install(pluginId, code))
			// An older version of the app may have read less from the plugin when it was installed
			val current = getById(pluginId)?.plugin ?: return
			val updated = reported.copy(iconUrl = current.iconUrl, lang = current.lang, storeId = current.storeId)
			if (updated != current) {
				File(File(root, pluginId), FILE_MANIFEST).writeText(updated.toJson().toString())
				scan()
			}
		}
	}

	/**
	 * Persists [rawCode] as [pluginId] and returns the metadata the plugin reported. Evaluating it
	 * first means a plugin that throws on load is never written to disk.
	 *
	 * A plugin's exported object carries no `iconUrl` — LNReader's build script writes that into the
	 * index, not the code — and some plugins omit `lang`, so the store row is the authority for both.
	 * [storeId] is kept so the catalog can name the provider.
	 */
	suspend fun install(
		pluginId: String,
		rawCode: String,
		iconUrl: String = "",
		lang: String = "",
		storeId: String? = null,
	): LnPlugin {
		val reported = LnPlugin.fromJson(jsHost.get().install(pluginId, rawCode))
		val metadata = reported.copy(
			iconUrl = reported.iconUrl.ifEmpty { iconUrl },
			lang = reported.lang.ifEmpty { lang },
			storeId = storeId,
		)
		loadMutex.withLock {
			val dir = File(root, pluginId)
			dir.mkdirs()
			// Stage then rename, like MihonExtensionLoader.installPrivateExtensionFile, so an
			// interrupted write cannot leave a half-truncated plugin behind.
			val staged = File(dir, "$FILE_CODE.new")
			staged.writeText(rawCode)
			if (!staged.renameTo(codeFile(pluginId))) {
				staged.delete()
				error("Could not write plugin $pluginId")
			}
			File(dir, FILE_MANIFEST).writeText(metadata.toJson().toString())
		}
		scan()
		return metadata
	}

	suspend fun uninstall(pluginId: String) {
		loadMutex.withLock {
			File(root, pluginId).deleteRecursively()
		}
		jsHost.get().uninstall(pluginId)
		scan()
	}

	fun isInstalled(pluginId: String): Boolean = codeFile(pluginId).isFile

	private fun codeFile(pluginId: String) = File(File(root, pluginId), FILE_CODE)

	private fun readPlugin(dir: File): LnPlugin? {
		val manifest = File(dir, FILE_MANIFEST)
		if (!manifest.isFile || !File(dir, FILE_CODE).isFile) return null
		return runCatching { LnPlugin.fromJson(JSONObject(manifest.readText())) }
			.onFailure { Log.w(TAG, "Bad manifest in ${dir.name}", it) }
			.getOrNull()
	}

	companion object {

		private const val TAG = "LnPluginManager"
		private const val DIR_PLUGINS = "lnplugins"
		private const val FILE_CODE = "index.js"
		private const val FILE_MANIFEST = "plugin.json"

		@Volatile
		private var activeInstance: LnPluginManager? = null

		/**
		 * The plugin that serves [host], for tagging its network requests with a source. Static
		 * because an OkHttp interceptor must not build the DI graph.
		 *
		 * By host because the plugin realm shares one global `fetch`, so a request carries no plugin id.
		 */
		fun findBySiteHost(host: String): LnMangaSource? = activeInstance?.run {
			initialize()
			val target = host.removePrefix("www.")
			getAll().firstOrNull { source ->
				val site = source.plugin.site.toHttpUrlOrNull()?.host?.removePrefix("www.") ?: return@firstOrNull false
				// Either direction: plugins list either the bare domain or a www/subdomain of it, while
				// requests go to both that and sibling hosts (cdn, api).
				target == site || target.endsWith(".$site") || site.endsWith(".$target")
			}
		}

		/** Exact source ownership for requests routed through a plugin-scoped fetch shim. */
		fun findByPluginId(pluginId: String): LnMangaSource? = activeInstance?.run {
			initialize()
			getById(pluginId)
		}

		/** Resolves a stored `"LN_<id>"` source name without DI. Null when nothing is installed yet. */
		fun getByName(name: String): LnMangaSource? = activeInstance?.run {
			// The resolver can run before anything called initialize() (e.g. a DB row mapped during
			// cold start), and the scan is a cheap directory listing guarded by isInitialized.
			initialize()
			getById(name.removePrefix("LN_"))
		}
	}
}
