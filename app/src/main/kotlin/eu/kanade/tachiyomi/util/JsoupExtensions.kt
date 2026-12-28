// From Mihon (Apache License 2.0, see assets/licenses/mihon.txt), changed for DropSauce.
package eu.kanade.tachiyomi.util

import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

fun Element.selectText(css: String, defaultValue: String? = null): String? {
	return select(css).first()?.text() ?: defaultValue
}

fun Element.selectInt(css: String, defaultValue: Int = 0): Int {
	return select(css).first()?.text()?.toInt() ?: defaultValue
}

fun Element.attrOrText(css: String): String {
	return if (css != "text") attr(css) else text()
}

fun Response.asJsoup(html: String? = null): Document {
	return Jsoup.parse(html ?: body.string(), request.url.toString())
}
