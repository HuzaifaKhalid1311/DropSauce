package org.koitharu.kotatsu.reader.ui.epub

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.Base64
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.size.Scale
import coil3.svg.SvgDecoder
import coil3.svg.css
import kotlinx.coroutines.runBlocking
import org.koitharu.kotatsu.core.util.ext.getDrawableOrThrow
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.parsers.model.MangaSource
import kotlin.math.roundToInt

/**
 * Decodes one illustration of a chapter, scaled down to fit [maxWidth] x [maxHeight]. [readImage] gets the bytes
 * or the url behind a `src`. Blocking; null when the image can't be shown.
 */
internal fun loadEpubImage(
	ctx: Context,
	imageLoader: ImageLoader,
	mangaSource: MangaSource?,
	source: String?,
	inlineSvgXml: String?,
	widthHintPx: Int?,
	maxWidth: Int,
	maxHeight: Int,
	readImage: (String) -> Any?,
): LoadedEpubImage? = runCatching {
	val targetW = widthHintPx?.coerceIn(1, maxWidth) ?: maxWidth

	val isSvg: Boolean
	val data: Any = when {
		inlineSvgXml != null -> {
			isSvg = true
			inlineSvgXml.toByteArray(Charsets.UTF_8)
		}
		source != null && source.startsWith("data:image/svg+xml", ignoreCase = true) -> {
			isSvg = true
			decodeSvgDataUri(source) ?: return null
		}
		source != null -> {
			val raw = readImage(source) ?: return null
			isSvg = source.substringBefore('?').substringBefore('#').endsWith(".svg", ignoreCase = true) ||
				(raw is ByteArray && looksLikeSvg(raw))
			raw
		}
		else -> return null
	}
	val normalizedData = if (isSvg && data is ByteArray) trimSvgPrefix(data) else data

	val drawable = (normalizedData as? ByteArray)?.takeUnless { isSvg }
		?.let { decodeSampledBitmap(it, targetW, maxHeight) }
		?.let { BitmapDrawable(ctx.resources, it) }
		?: decodeWithCoil(ctx, imageLoader, mangaSource, normalizedData, isSvg, targetW, maxHeight)

	val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: return null
	val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: return null
	val scale = minOf(1f, targetW / width.toFloat(), maxHeight / height.toFloat())
	drawable.setBounds(
		0,
		0,
		(width * scale).roundToInt().coerceAtLeast(1),
		(height * scale).roundToInt().coerceAtLeast(1),
	)
	val tint = isSvg && (drawable as? BitmapDrawable)?.bitmap?.let(::isMonochromeDark) == true
	LoadedEpubImage(drawable, tintWithTextColor = tint)
}.getOrNull()

private fun decodeSampledBitmap(bytes: ByteArray, reqWidth: Int, reqHeight: Int): Bitmap? {
	val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
	BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
	val srcW = bounds.outWidth
	val srcH = bounds.outHeight
	if (srcW <= 0 || srcH <= 0) return null
	var sampleSize = 1
	while ((srcW / (sampleSize * 2)) >= reqWidth && (srcH / (sampleSize * 2)) >= reqHeight) {
		sampleSize *= 2
	}
	val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
	return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
}

private fun trimSvgPrefix(bytes: ByteArray): ByteArray {
	var start = 0
	if (bytes.size >= 3 &&
		bytes[0] == 0xEF.toByte() &&
		bytes[1] == 0xBB.toByte() &&
		bytes[2] == 0xBF.toByte()
	) {
		start = 3
	}
	while (start < bytes.size) {
		val b = bytes[start].toInt()
		if (b == ' '.code || b == '\t'.code || b == '\r'.code || b == '\n'.code) start++ else break
	}
	return if (start == 0) bytes else bytes.copyOfRange(start, bytes.size)
}

private fun decodeWithCoil(
	ctx: Context,
	imageLoader: ImageLoader,
	mangaSource: MangaSource?,
	data: Any,
	isSvg: Boolean,
	targetW: Int,
	maxHeight: Int,
): Drawable = runBlocking {
	// Tag the request with the source so it goes out with that source's headers/client:
	// illustrations on Referer-checking hosts 403 on a bare request.
	imageLoader.execute(
		ImageRequest.Builder(ctx)
			.data(data)
			.mangaSourceExtra(mangaSource)
			.allowHardware(false)
			.apply {
				if (isSvg) {
					decoderFactory(SvgDecoder.Factory())
					size(targetW, maxHeight)
					scale(Scale.FIT)
					precision(Precision.INEXACT)
					css("svg { color: #000000; }")
				}
			}
			.build(),
	).getDrawableOrThrow()
}

private fun decodeSvgDataUri(uri: String): ByteArray? {
	val comma = uri.indexOf(',')
	if (comma < 0) return null
	val meta = uri.substring(0, comma)
	val payload = uri.substring(comma + 1)
	return if (";base64" in meta.lowercase()) {
		runCatching { Base64.decode(payload, Base64.DEFAULT) }.getOrNull()
	} else {
		EpubHtmlCompiler.decodeUriPart(payload).toByteArray(Charsets.UTF_8)
	}
}

private fun looksLikeSvg(bytes: ByteArray): Boolean {
	val head = String(bytes, 0, minOf(bytes.size, 512), Charsets.UTF_8)
		.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
		.lowercase()
	return head.startsWith("<svg") || (head.startsWith("<?xml") && "<svg" in head)
}

private fun isMonochromeDark(bitmap: Bitmap): Boolean {
	val w = bitmap.width
	val h = bitmap.height
	if (w <= 0 || h <= 0) return false
	val stepX = (w / 20).coerceAtLeast(1)
	val stepY = (h / 20).coerceAtLeast(1)
	var opaque = 0
	var nonDarkOrColorful = 0
	var y = 0
	while (y < h) {
		var x = 0
		while (x < w) {
			val px = bitmap.getPixel(x, y)
			if (Color.alpha(px) >= 48) {
				opaque++
				val r = Color.red(px)
				val g = Color.green(px)
				val b = Color.blue(px)
				val sat = maxOf(r, g, b) - minOf(r, g, b)
				val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
				if (sat >= 36 || lum > 0.45f) nonDarkOrColorful++
			}
			x += stepX
		}
		y += stepY
	}
	return opaque > 0 && nonDarkOrColorful * 20 <= opaque
}
