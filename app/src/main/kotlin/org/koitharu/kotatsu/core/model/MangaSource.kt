package org.koitharu.kotatsu.core.model

import android.content.Context
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.style.ImageSpan
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.text.inSpans
import eu.kanade.tachiyomi.source.online.HttpSource
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.isHttpUrl
import org.koitharu.kotatsu.extensions.runtime.getExternalExtensionLanguageDisplayName
import org.koitharu.kotatsu.lnreader.LnPluginManager
import org.koitharu.kotatsu.lnreader.model.LnMangaSource
import org.koitharu.kotatsu.mihon.MihonExtensionLoader
import org.koitharu.kotatsu.mihon.MihonExtensionManager
import org.koitharu.kotatsu.mihon.model.MihonMangaSource
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.MangaSource
import java.util.Locale

data object LocalMangaSource : MangaSource {
	override val name = "LOCAL"
}

data object UnknownMangaSource : MangaSource {
	override val name = "UNKNOWN"
}

class MissingMangaSource(
	override val name: String,
	/**
	 * Human-readable extension name cached from the `source_title` DB column. Lets a favourite
	 * show which extension it came from even when that extension is not installed (e.g. after
	 * restoring a backup on a fresh device) instead of falling back to "unknown".
	 */
	val cachedTitle: String? = null,
) : MangaSource {

	// Equality intentionally ignores cachedTitle so a source matches regardless of whether the
	// display name happened to be cached — matching has always been by name only.
	override fun equals(other: Any?): Boolean = other is MissingMangaSource && other.name == name

	override fun hashCode(): Int = name.hashCode()

	override fun toString(): String = "MissingMangaSource(name=$name, cachedTitle=$cachedTitle)"
}

fun MangaSource(name: String?): MangaSource {
	when (name ?: return UnknownMangaSource) {
		UnknownMangaSource.name -> return UnknownMangaSource
		LocalMangaSource.name -> return LocalMangaSource
	}
	if (name.startsWith("MIHON_")) {
		val sourceId = name.removePrefix("MIHON_").substringBefore(':').toLongOrNull()
		if (sourceId != null) {
			return MihonExtensionManager.getById(sourceId) ?: MissingMangaSource(name)
		}
		return MihonExtensionManager.getByName(name) ?: MissingMangaSource(name)
	}
	if (name.startsWith("LN_")) {
		return LnPluginManager.getByName(name) ?: MissingMangaSource(name)
	}
	return MissingMangaSource(name)
}

/**
 * Resolves a source from its stored name, but when the extension is not installed it returns a
 * [MissingMangaSource] carrying [sourceTitle] (the cached `source_title` column) so the original
 * extension name is still displayed. Used when mapping DB entities back to [Manga].
 */
fun MangaSource(name: String?, sourceTitle: String?): MangaSource {
	val source = MangaSource(name)
	return if (source is MissingMangaSource && !sourceTitle.isNullOrBlank()) {
		MissingMangaSource(source.name, sourceTitle)
	} else {
		source
	}
}

fun Collection<String>.toMangaSources() = map(::MangaSource)

/** Only 18+ extensions count as a whole; in a [ContentWarning.MIXED] one each manga's own rating decides. */
fun MangaSource.isNsfw(): Boolean = when (this) {
	is MangaSourceInfo -> mangaSource.isNsfw()
	is MihonMangaSource -> contentWarning == ContentWarning.NSFW
	else -> false
}

/**
 * "Don't suggest NSFW" keeps suggestions to extensions rated safe (novel plugins have no rating, so they're
 * out too). With none installed the option is unavailable, so every source stays.
 */
fun List<MangaSource>.forSuggestions(excludeNsfw: Boolean): List<MangaSource> =
	if (excludeNsfw) filter { it.isSafe() }.ifEmpty { this } else this

fun MangaSource.isSafe(): Boolean = (unwrap() as? MihonMangaSource)?.contentWarning == ContentWarning.SAFE

/** The site a source browses, to open it in the in-app browser; null when it has no web home. */
val MangaSource.homeUrl: String?
	get() = when (val source = unwrap()) {
		is MihonMangaSource -> (source.catalogueSource as? HttpSource)?.baseUrl
		is LnMangaSource -> source.plugin.site
		else -> null
	}?.takeIf { it.isHttpUrl() }

val MangaSource.isBroken: Boolean
	get() = when (unwrap()) {
		is MissingMangaSource -> true
		UnknownMangaSource -> true
		else -> false
	}

val MangaSource.isLocal: Boolean
	get() = unwrap() == LocalMangaSource

/**
 * True for text sources, whichever kind: an LNReader JS plugin or a Tsundoku novel extension APK.
 * Single chokepoint for everything that has to behave differently for prose — the text reader, epub
 * downloads/export, the Explore novels tab — so the two kinds never drift apart.
 */
val MangaSource.isNovelSource: Boolean
	get() = when (val source = unwrap()) {
		is LnMangaSource -> true
		is MihonMangaSource -> source.isNovel
		// Extension not loaded yet (or uninstalled): an LNReader plugin is a novel by its name,
		// a Mihon one by the remembered novel source ids.
		is MissingMangaSource -> source.name.startsWith("LN_") || source.name.startsWith("MIHON_") &&
			source.name.removePrefix("MIHON_").substringBefore(':').toLongOrNull()
				?.let { MihonExtensionManager.isNovelSourceId(it) } == true

		else -> false
	}

@get:StringRes
val ContentType.titleResId
	get() = when (this) {
		ContentType.MANGA -> R.string.content_type_manga
		ContentType.HENTAI -> R.string.content_type_hentai
		ContentType.COMICS -> R.string.content_type_comics
		ContentType.OTHER -> R.string.content_type_other
		ContentType.MANHWA -> R.string.content_type_manhwa
		ContentType.MANHUA -> R.string.content_type_manhua
		ContentType.NOVEL -> R.string.content_type_novel
		ContentType.ONE_SHOT -> R.string.content_type_one_shot
		ContentType.DOUJINSHI -> R.string.content_type_doujinshi
		ContentType.IMAGE_SET -> R.string.content_type_image_set
		ContentType.ARTIST_CG -> R.string.content_type_artist_cg
		ContentType.GAME_CG -> R.string.content_type_game_cg
	}

tailrec fun MangaSource.unwrap(): MangaSource = if (this is MangaSourceInfo) {
	mangaSource.unwrap()
} else {
	this
}

fun MangaSource.getLocale(): Locale? = null

fun MangaSource.getSummary(context: Context): String? = when (val source = unwrap()) {
	// Same info the extension manager shows under each extension: language • version • repo.
	is MihonMangaSource -> buildString {
		append(getExternalExtensionLanguageDisplayName(source.language))
		val versionName = runCatching {
			context.packageManager.getPackageInfo(source.pkgName, 0).versionName
		}.getOrNull()
		versionName?.let { append(" • ").append(it) }
		val settings = AppSettings(context.applicationContext)
		val repoLabel = settings.getExtensionStoreLabel(source.pkgName) {
			MihonExtensionLoader.getPackageSignatures(context, source.pkgName)
		}
		repoLabel?.let { append(" • ").append(it) }
	}
	// language • version, mirroring the Mihon line above. Novel plugins have no repo signature.
	is LnMangaSource -> buildString {
		append(getExternalExtensionLanguageDisplayName(source.plugin.lang))
		source.plugin.version.takeIf { it.isNotEmpty() }?.let { append(" • ").append(it) }
	}

	is MissingMangaSource -> {
		if (source.name.startsWith("MIHON_") || source.name.startsWith("LN_")) {
			context.getString(R.string.external_source)
		} else {
			null
		}
	}

	else -> null
}

fun MangaSource.getTitle(context: Context): String = when (val source = unwrap()) {
	LocalMangaSource -> context.getString(R.string.local_storage)
	is MihonMangaSource -> source.displayName
	is LnMangaSource -> source.displayName
	is MissingMangaSource -> source.resolveDisplayName(context)
	else -> context.getString(R.string.unknown)
}

fun MangaSource.isExternalSource(): Boolean = when (val source = unwrap()) {
	is MihonMangaSource, is LnMangaSource -> true
	is MissingMangaSource -> source.name.startsWith("MIHON_") || source.name.startsWith("LN_")
	else -> false
}

fun MangaSource.getStoredTitleOrNull(): String? = when (val source = unwrap()) {
	is MihonMangaSource -> source.displayName
	is LnMangaSource -> source.displayName
	is MissingMangaSource -> source.cachedDisplayNameOrNull() ?: source.liveDisplayNameOrNull()
	LocalMangaSource -> null
	else -> null
}

/**
 * When a Mihon source was loaded from DB before its extension finished loading, the source
 * object is a [MissingMangaSource].  Look it up by numeric ID in the running manager so the
 * display name is shown correctly as soon as extensions are ready — without waiting for the
 * DB entry to be re-saved in the new "MIHON_<id>:<name>" format.
 */
private fun MissingMangaSource.liveDisplayNameOrNull(): String? {
	if (!name.startsWith("MIHON_")) return null
	val id = name.removePrefix("MIHON_").substringBefore(':').toLongOrNull() ?: return null
	return MihonExtensionManager.getById(id)?.displayName
}

private fun MissingMangaSource.resolveDisplayName(context: Context): String {
	if (name.startsWith("MIHON_")) {
		val cachedName = cachedDisplayNameOrNull()
		return if (cachedName != null) {
			context.getString(R.string.missing_extension_source_pattern, cachedName)
		} else {
			context.getString(R.string.missing_extension_source_pattern, context.getString(R.string.unknown))
		}
	}
	if (name.startsWith("LN_")) {
		return context.getString(R.string.missing_extension_source_pattern, name.removePrefix("LN_"))
	}
	return name
}

private fun MissingMangaSource.cachedDisplayNameOrNull(): String? {
	cachedTitle?.ifBlank { null }?.let { return it }
	if (!name.startsWith("MIHON_")) return null
	val parts = name.removePrefix("MIHON_").split(':', limit = 2)
	return parts.getOrNull(1)?.ifBlank { null }
}

fun SpannableStringBuilder.appendIcon(textView: TextView, @DrawableRes resId: Int): SpannableStringBuilder {
	val icon = ContextCompat.getDrawable(textView.context, resId) ?: return this
	icon.setTintList(textView.textColors)
	val size = textView.lineHeight
	icon.setBounds(0, 0, size, size)
	val alignment = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
		ImageSpan.ALIGN_CENTER
	} else {
		ImageSpan.ALIGN_BOTTOM
	}
	return inSpans(ImageSpan(icon, alignment)) { append(' ') }
}
