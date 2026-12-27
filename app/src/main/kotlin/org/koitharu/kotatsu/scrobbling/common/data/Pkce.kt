package org.koitharu.kotatsu.scrobbling.common.data

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

internal val base64Url: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()

/** A sign-in's one-time secret, such as the PKCE code verifier. */
internal fun randomBase64Url(size: Int): String {
	val bytes = ByteArray(size)
	SecureRandom().nextBytes(bytes)
	return base64Url.encodeToString(bytes)
}

/** The PKCE code challenge of a verifier. */
internal fun String.toS256Challenge(): String =
	base64Url.encodeToString(MessageDigest.getInstance("SHA-256").digest(toByteArray(Charsets.US_ASCII)))
