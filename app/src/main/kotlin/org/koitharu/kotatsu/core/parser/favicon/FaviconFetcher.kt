package org.koitharu.kotatsu.core.parser.favicon

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Build
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.request.Options
import coil3.toAndroidUri
import kotlinx.coroutines.runInterruptible
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.MangaSource
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.util.ext.fetch
import org.koitharu.kotatsu.lnreader.LnPluginManager
import org.koitharu.kotatsu.lnreader.model.LnMangaSource
import org.koitharu.kotatsu.local.data.LocalMangaRepository
import org.koitharu.kotatsu.mihon.MihonExtensionLoader
import org.koitharu.kotatsu.mihon.MihonExtensionManager
import org.koitharu.kotatsu.mihon.MihonMangaRepository
import org.koitharu.kotatsu.mihon.model.MihonMangaSource
import org.koitharu.kotatsu.parsers.model.MangaSource as ParsedMangaSource
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import java.io.File
import javax.inject.Inject
import javax.inject.Provider
import coil3.Uri as CoilUri

class FaviconFetcher(
	private val uri: Uri,
	private val options: Options,
	private val imageLoader: ImageLoader,
	private val mangaRepositoryFactoryProvider: Provider<MangaRepository.Factory>,
	private val mihonExtensionManagerProvider: Provider<MihonExtensionManager>,
	private val lnPluginManager: LnPluginManager,
) : Fetcher {

	override suspend fun fetch(): FetchResult? {
		val ssp = uri.schemeSpecificPart
		if (ssp.startsWith(FAVICON_PACKAGE_PREFIX)) {
			return fetchPackageIcon(ssp.removePrefix(FAVICON_PACKAGE_PREFIX))
		}
		val mangaSource = MangaSource(ssp)
		// A novel plugin ships its icon as a plain url, so coil fetches it like any other image.
		resolveLnSource(mangaSource, ssp)?.let { ln ->
			val icon = ln.plugin.iconUrl.takeIf { it.isNotEmpty() } ?: R.drawable.ic_manga_source
			return imageLoader.fetch(icon, options)
		}
		(mangaSource as? MihonMangaSource)?.let { return fetchMihonIcon(it) }
		if (ssp.startsWith("MIHON_")) {
			val resolved = resolveMihonSource(ssp)
			return if (resolved != null) {
				fetchMihonIcon(resolved)
			} else {
				imageLoader.fetch(R.drawable.ic_manga_source, options)
			}
		}

		return when (val repo = mangaRepositoryFactoryProvider.get().create(mangaSource)) {
			is MihonMangaRepository -> fetchMihonIcon(repo)
			is LocalMangaRepository -> imageLoader.fetch(R.drawable.ic_storage, options)
			else -> imageLoader.fetch(R.drawable.ic_manga_source, options)
		}
	}

	private suspend fun fetchMihonIcon(repository: MihonMangaRepository): FetchResult {
		return fetchMihonIcon(repository.source)
	}

	private suspend fun fetchMihonIcon(source: MihonMangaSource): FetchResult = fetchPackageIcon(source.pkgName)

	private suspend fun fetchPackageIcon(pkgName: String): FetchResult {
		val ctx = options.context
		val icon = runCatchingCancellable {
			runInterruptible {
				loadInstalledPackageIcon(ctx, pkgName) ?: loadPrivateApkIcon(ctx, pkgName)
			}
		}.getOrNull() ?: return requireNotNull(imageLoader.fetch(R.drawable.ic_manga_source, options))

		return ImageFetchResult(
			image = icon.nonAdaptive().asImage(),
			isSampled = false,
			dataSource = DataSource.DISK,
		)
	}

	private fun loadInstalledPackageIcon(ctx: Context, pkgName: String): Drawable? = runCatching {
		ctx.packageManager.getApplicationIcon(pkgName)
	}.getOrNull()

	private fun loadPrivateApkIcon(ctx: Context, pkgName: String): Drawable? {
		val extFile = File(MihonExtensionLoader.getPrivateExtensionDir(ctx), "$pkgName.ext")
		if (!extFile.isFile) return null
		val pm = ctx.packageManager
		@Suppress("DEPRECATION")
		val pkgInfo = pm.getPackageArchiveInfo(extFile.absolutePath, PackageManager.GET_META_DATA) ?: return null
		val appInfo = pkgInfo.applicationInfo ?: return null
		if (appInfo.sourceDir == null) appInfo.sourceDir = extFile.absolutePath
		if (appInfo.publicSourceDir == null) appInfo.publicSourceDir = extFile.absolutePath
		return appInfo.loadIcon(pm)
	}

	/**
	 * `MangaSource(name)` resolves `LN_*` through [LnPluginManager]'s static handle, which is null
	 * until something injects the singleton — so on a cold start every novel plugin resolved to a
	 * [org.koitharu.kotatsu.core.model.MissingMangaSource] and fell through to the generic icon.
	 * Injecting the manager here (cheap: it builds the JS host only on demand) sets that handle at
	 * startup, so the lookup works from the first icon and the first DB row onwards.
	 */
	private fun resolveLnSource(mangaSource: ParsedMangaSource, name: String): LnMangaSource? {
		(mangaSource as? LnMangaSource)?.let { return it }
		if (!name.startsWith("LN_")) return null
		return lnPluginManager.run {
			initialize()
			getById(name.removePrefix("LN_"))
		}
	}

	private suspend fun resolveMihonSource(name: String): MihonMangaSource? {
		if (!name.startsWith("MIHON_")) return null
		val manager = mihonExtensionManagerProvider.get()
		manager.ensureReady()
		val sourceId = name.removePrefix("MIHON_").substringBefore(':').toLongOrNull()
		return sourceId?.let { manager.getMihonMangaSourceById(it) }
			?: manager.getMihonMangaSourceByName(name)
	}

	class Factory @Inject constructor(
		private val mangaRepositoryFactoryProvider: Provider<MangaRepository.Factory>,
		private val mihonExtensionManagerProvider: Provider<MihonExtensionManager>,
		private val lnPluginManager: LnPluginManager,
	) : Fetcher.Factory<CoilUri> {

		override fun create(
			data: CoilUri,
			options: Options,
			imageLoader: ImageLoader
		): Fetcher? = if (data.scheme == URI_SCHEME_FAVICON) {
			FaviconFetcher(
				uri = data.toAndroidUri(),
				options = options,
				imageLoader = imageLoader,
				mangaRepositoryFactoryProvider = mangaRepositoryFactoryProvider,
				mihonExtensionManagerProvider = mihonExtensionManagerProvider,
				lnPluginManager = lnPluginManager,
			)
		} else {
			null
		}
	}

	private companion object {

		private fun Drawable.nonAdaptive() =
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && this is AdaptiveIconDrawable) {
				val layers = listOfNotNull(background, foreground)
				if (layers.isNotEmpty()) LayerDrawable(layers.toTypedArray()) else this
			} else {
				this
			}
	}
}

