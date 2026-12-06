package org.koitharu.kotatsu.reader.ui.epub

import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.net.URI
import java.util.zip.ZipFile

/** Identify dedicated reading-order contents documents from EPUB package metadata. */
internal object PublisherTocPages {
	private const val MAX_METADATA_BYTES = 4L * 1024 * 1024

	private val navToken = Regex("""(?:^|\s)nav(?:\s|\z)""")

	fun entries(zip: ZipFile): Set<String> = runCatching {
		val container = readXml(zip, "META-INF/container.xml") ?: return emptySet()
		val opfPath = container.getElementsByTag("rootfile").firstOrNull()
			?.attr("full-path")?.takeIf { it.isNotBlank() } ?: return emptySet()
		val opf = readXml(zip, opfPath) ?: return emptySet()
		val hrefs = opf.getElementsByTag("reference")
			.filter { it.attr("type").equals("toc", ignoreCase = true) }
			.map { it.attr("href") } +
			opf.getElementsByTag("item")
				.filter { item ->
					val properties = item.attr("properties")
					properties.isNotEmpty() && navToken.containsMatchIn(properties)
				}
				.map { it.attr("href") }
		hrefs.mapNotNull { resolve(opfPath, it) }.toSet()
	}.getOrDefault(emptySet())

	private fun readXml(zip: ZipFile, name: String): org.jsoup.nodes.Document? {
		val entry = zip.getEntry(name) ?: return null
		if (entry.size !in 1L..MAX_METADATA_BYTES) return null
		return zip.getInputStream(entry).use { Jsoup.parse(it, null, "", Parser.xmlParser()) }
	}

	// A fragment may refer to a TOC embedded in a real chapter. Never skip that entire file.
	internal fun resolve(opfPath: String, href: String): String? = runCatching {
		if (href.isBlank()) return null
		val relative = URI(href.replace(" ", "%20"))
		if (relative.isAbsolute || relative.rawAuthority != null || relative.rawFragment != null ||
			relative.rawQuery != null || relative.path.isNullOrBlank()) return null
		val base = URI("https", "epub.invalid", "/" + opfPath.trimStart('/'), null)
		val resolved = base.resolve(relative).normalize()
		if (resolved.host != "epub.invalid") return null
		PublisherHtmlResources.safeEntry(resolved.path)
	}.getOrNull()

	/** Preserve original chapter indices so bookmarks and history keep their meaning. */
	internal fun visibleIndices(count: Int, hidden: Set<Int>): List<Int> =
		(0 until count).filterNot { it in hidden }.ifEmpty { (0 until count).toList() }

	internal fun targetIndex(visible: List<Int>, requested: Int, current: Int): Int {
		val exact = visible.indexOf(requested)
		if (exact >= 0) return exact
		if (current >= 0 && requested < current) {
			return visible.indexOfLast { it < requested }.takeIf { it >= 0 } ?: 0
		}
		return visible.indexOfFirst { it > requested }.takeIf { it >= 0 } ?: visible.lastIndex
	}
}
