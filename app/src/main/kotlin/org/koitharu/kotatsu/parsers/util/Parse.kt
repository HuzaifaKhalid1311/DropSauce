@file:JvmName("ParseUtils")

package org.koitharu.kotatsu.parsers.util

import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

private val REGEX_SCHEME_PREFIX = Regex("^\\w{2,6}://", RegexOption.IGNORE_CASE)
internal const val SCHEME_HTTPS = "https"

/**
 * Parse [Response] body as html document using Jsoup
 * @see [parseJson]
 * @see [parseJsonArray]
 */
// TODO suspend
public fun Response.parseHtml(): Document = use { response ->
    val body = response.body
    val charset = body.contentType()?.charset()?.name()
    Jsoup.parse(body.byteStream(), charset, response.request.url.toString())
}

/**
 * Parse [Response] body as [JSONObject]
 * @see [parseJsonArray]
 * @see [parseHtml]
 */
public fun Response.parseJson(): JSONObject = use { response ->
    JSONObject(response.body.string())
}

/**
 * Parse [Response] body as [JSONArray]
 * @see [parseJson]
 * @see [parseHtml]
 */
public fun Response.parseJsonArray(): JSONArray = use { response ->
    JSONArray(response.body.string())
}

public fun Response.parseRaw(): String = use { response ->
    response.body.string()
}

/**
 * Convert url to absolute with specified domain
 * @return an absolute url with [domain] if this is relative
 */
public fun String.toAbsoluteUrl(domain: String): String = when {
    startsWith("//") -> "$SCHEME_HTTPS:$this"
    startsWith('/') -> "$SCHEME_HTTPS://$domain$this"
    REGEX_SCHEME_PREFIX.containsMatchIn(this) -> this
    else -> "$SCHEME_HTTPS://$domain/$this"
}
