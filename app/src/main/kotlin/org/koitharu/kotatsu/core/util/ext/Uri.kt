package org.koitharu.kotatsu.core.util.ext

import android.net.Uri
import androidx.core.net.toUri
import java.io.File

const val URI_SCHEME_ZIP = "file+zip"
private const val URI_SCHEME_PDF = "file+pdf"
private const val URI_SCHEME_FILE = "file"
private const val URI_SCHEME_HTTP = "http"
private const val URI_SCHEME_HTTPS = "https"
private const val URI_SCHEME_LEGACY_CBZ = "cbz"
private const val URI_SCHEME_LEGACY_ZIP = "zip"

fun Uri.isZipUri() = scheme.let {
	it == URI_SCHEME_ZIP || it == URI_SCHEME_LEGACY_CBZ || it == URI_SCHEME_LEGACY_ZIP
}

fun Uri.isFileUri() = scheme == URI_SCHEME_FILE

/** A page of a PDF kept as-is: `file+pdf:///path/book.pdf#<page index>`. */
fun Uri.isPdfUri() = scheme == URI_SCHEME_PDF

fun File.toPdfUri(pageIndex: Int): Uri = "$URI_SCHEME_PDF://$absolutePath#$pageIndex".toUri()

fun Uri.isNetworkUri() = scheme.let {
	it == URI_SCHEME_HTTP || it == URI_SCHEME_HTTPS
}

/** Only `%` and `#` are encoded: chapter ids are hashes of this uri, so it must not change for other names. */
fun File.toZipUri(entryPath: String): Uri =
	"$URI_SCHEME_ZIP://${absolutePath.replace("%", "%25").replace("#", "%23")}#$entryPath".toUri()

fun String.toUriOrNull() = if (isEmpty()) null else this.toUri()
