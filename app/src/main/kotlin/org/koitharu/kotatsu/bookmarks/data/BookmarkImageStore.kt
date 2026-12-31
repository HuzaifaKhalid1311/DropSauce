package org.koitharu.kotatsu.bookmarks.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Rect
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import org.koitharu.kotatsu.bookmarks.domain.Bookmark
import org.koitharu.kotatsu.bookmarks.domain.highlightText
import org.koitharu.kotatsu.core.image.BitmapDecoderCompat
import org.koitharu.kotatsu.core.image.sniffBundledFormat
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

/**
 * Keeps a compact local WebP thumbnail (for the Bookmarks grid) and a full-resolution copy of
 * the bookmarked page (so opening a bookmark shows that page instantly while the chapter loads)
 * under [Context.getFilesDir].
 */
@Singleton
class BookmarkImageStore @Inject constructor(
	@ApplicationContext private val context: Context,
) {

	class TrashedFiles(
		val thumb: File?,
		val page: File?,
	)

	private val dir: File
		get() = File(context.filesDir, DIR_NAME).apply { mkdirs() }

	private val pagesDir: File
		get() = File(context.filesDir, PAGES_DIR_NAME).apply { mkdirs() }

	private val trashDir: File
		get() = File(context.cacheDir, TRASH_DIR_NAME).apply { mkdirs() }

	fun get(bookmark: Bookmark): File? {
		if (bookmark.highlightText != null) return null
		return fileFor(bookmark.manga.id, bookmark.pageId).takeIf { it.isFile && it.length() > 0L }
	}

	/** Full-resolution local copy of the bookmarked page, if saved. */
	fun getPage(mangaId: Long, pageId: Long): File? {
		return pageFileFor(mangaId, pageId).takeIf { it.isFile && it.length() > 0L }
	}

	/**
	 * Decodes the bookmarked region of [sourceFile] into a compact WebP thumbnail and, when
	 * [saveFullPage] is true, stores a full copy of the page so opening the bookmark is instant.
	 */
	fun saveFromFile(bookmark: Bookmark, sourceFile: File, saveFullPage: Boolean = true): File? {
		if (bookmark.highlightText != null || !sourceFile.isFile || sourceFile.length() == 0L) return null
		if (saveFullPage) {
			saveFullPageCopy(bookmark.manga.id, bookmark.pageId, sourceFile)
		}
		val target = fileFor(bookmark.manga.id, bookmark.pageId)
		return runCatching {
			val bitmap = decodeThumbnail(sourceFile, bookmark.scroll) ?: return null
			try {
				writeWebp(bitmap, target)
			} finally {
				bitmap.recycle()
			}
			target.takeIf { it.isFile && it.length() > 0L }
		}.onFailure { it.printStackTraceDebug() }.getOrNull()
	}

	/** Stores only the full-resolution page copy (e.g. backfilling older bookmarks on first open). */
	fun saveFullPageCopy(mangaId: Long, pageId: Long, sourceFile: File): File? {
		if (!sourceFile.isFile || sourceFile.length() == 0L) return null
		val target = pageFileFor(mangaId, pageId)
		if (target.isFile && target.length() > 0L) return target
		val tmp = File(target.parentFile, "${target.name}.${System.nanoTime()}.tmp")
		return runCatching {
			sourceFile.inputStream().use { input ->
				FileOutputStream(tmp).use { output -> input.copyTo(output) }
			}
			if (!tmp.renameTo(target)) {
				tmp.copyTo(target, overwrite = true)
				tmp.delete()
			}
			target.takeIf { it.isFile && it.length() > 0L }
		}.onFailure {
			tmp.delete()
			it.printStackTraceDebug()
		}.getOrNull()
	}

	fun delete(mangaId: Long, pageId: Long) {
		runCatching { fileFor(mangaId, pageId).delete() }
		runCatching { pageFileFor(mangaId, pageId).delete() }
	}

	/** Moves both the thumbnail and full page copy aside so an Undo action can restore them. */
	fun trash(mangaId: Long, pageId: Long): TrashedFiles? {
		val stamp = System.nanoTime()
		val thumb = moveToTrash(fileFor(mangaId, pageId), "${mangaId}_${pageId}_${stamp}.webp")
		val page = moveToTrash(pageFileFor(mangaId, pageId), "${mangaId}_${pageId}_${stamp}.img")
		return if (thumb != null || page != null) TrashedFiles(thumb, page) else null
	}

	fun restore(mangaId: Long, pageId: Long, trashed: TrashedFiles) {
		trashed.thumb?.takeIf { it.isFile }?.let { runCatching { it.renameTo(fileFor(mangaId, pageId)) } }
		trashed.page?.takeIf { it.isFile }?.let { runCatching { it.renameTo(pageFileFor(mangaId, pageId)) } }
	}

	private fun moveToTrash(src: File, trashName: String): File? {
		if (!src.isFile) return null
		val dst = File(trashDir, trashName)
		if (src.renameTo(dst)) return dst
		runCatching { src.delete() }
		return null
	}

	private fun fileFor(mangaId: Long, pageId: Long): File = File(dir, "${mangaId}_${pageId}.webp")

	private fun pageFileFor(mangaId: Long, pageId: Long): File = File(pagesDir, "${mangaId}_${pageId}.img")

	private fun decodeThumbnail(file: File, scroll: Int): Bitmap? {
		val regionDecoder = runCatching {
			file.inputStream().use { BitmapDecoderCompat.createRegionDecoder(it) }
		}.getOrNull()
		if (regionDecoder != null) {
			return try {
				val rect = computeRegion(regionDecoder.width, regionDecoder.height, scroll)
				val opts = BitmapFactory.Options().apply {
					inSampleSize = computeSampleSize(rect.width(), rect.height(), THUMB_WIDTH, THUMB_HEIGHT)
					inPreferredConfig = Bitmap.Config.ARGB_8888
				}
				val decoded = regionDecoder.decodeRegion(rect, opts) ?: return null
				scaleDownIfNeeded(decoded)
			} finally {
				regionDecoder.recycle()
			}
		}
		// Fallback for JXL / AVIF or decoders without BitmapRegionDecoder support
		val head = ByteArray(64)
		val read = file.inputStream().use { it.read(head) }.coerceAtLeast(0)
		val bundled = sniffBundledFormat(head.copyOf(read))
		val full = if (bundled != null) {
			file.inputStream().use { BitmapDecoderCompat.decode(it, bundled) }
		} else {
			BitmapFactory.decodeFile(file.absolutePath)
		} ?: return null
		var result: Bitmap? = null
		return try {
			val rect = computeRegion(full.width, full.height, scroll)
			rect.intersect(0, 0, full.width, full.height)
			val scale = min(
				1f,
				min(THUMB_WIDTH.toFloat() / rect.width(), THUMB_HEIGHT.toFloat() / rect.height()),
			)
			val matrix = Matrix().apply { setScale(scale, scale) }
			result = Bitmap.createBitmap(full, rect.left, rect.top, rect.width(), rect.height(), matrix, true)
			result
		} finally {
			if (result !== full) full.recycle()
		}
	}

	private fun scaleDownIfNeeded(src: Bitmap): Bitmap {
		if (src.width <= THUMB_WIDTH && src.height <= THUMB_HEIGHT) return src
		val scale = min(THUMB_WIDTH.toFloat() / src.width, THUMB_HEIGHT.toFloat() / src.height)
		val dstW = (src.width * scale).toInt().coerceAtLeast(1)
		val dstH = (src.height * scale).toInt().coerceAtLeast(1)
		val scaled = Bitmap.createScaledBitmap(src, dstW, dstH, true)
		if (scaled !== src) src.recycle()
		return scaled
	}

	private fun computeRegion(srcWidth: Int, srcHeight: Int, scroll: Int): Rect {
		val dstRatio = THUMB_WIDTH.toDouble() / THUMB_HEIGHT.toDouble()
		val srcRatio = srcWidth.toDouble() / srcHeight.toDouble()
		val rect = if (srcRatio < dstRatio) {
			Rect(0, 0, srcWidth, (srcWidth / dstRatio).toInt().coerceIn(1, srcHeight))
		} else {
			Rect(0, 0, (srcHeight * dstRatio).toInt().coerceIn(1, srcWidth), srcHeight)
		}
		val maxTop = (srcHeight - rect.height()).coerceAtLeast(0)
		val left = ((srcWidth - rect.width()) / 2).coerceAtLeast(0)
		val top = if (scroll < 0) {
			maxTop / 2
		} else {
			(scroll * dstRatio).toInt().coerceIn(0, maxTop)
		}
		rect.offsetTo(left, top)
		return rect
	}

	private fun computeSampleSize(srcW: Int, srcH: Int, dstW: Int, dstH: Int): Int {
		var sample = 1
		while (srcW / (sample * 2) >= dstW && srcH / (sample * 2) >= dstH) {
			sample *= 2
		}
		return sample
	}

	private fun writeWebp(bitmap: Bitmap, target: File) {
		val tmp = File(target.parentFile, "${target.name}.${System.nanoTime()}.tmp")
		val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
			Bitmap.CompressFormat.WEBP_LOSSY
		} else {
			@Suppress("DEPRECATION")
			Bitmap.CompressFormat.WEBP
		}
		try {
			FileOutputStream(tmp).use { out ->
				check(bitmap.compress(format, WEBP_QUALITY, out)) { "Failed to encode bookmark thumbnail" }
			}
			if (!tmp.renameTo(target)) {
				tmp.copyTo(target, overwrite = true)
				tmp.delete()
			}
		} catch (e: Throwable) {
			tmp.delete()
			throw e
		}
	}

	private companion object {
		const val DIR_NAME = "bookmark_thumbs"
		const val PAGES_DIR_NAME = "bookmark_pages"
		const val TRASH_DIR_NAME = "bookmark_thumbs_trash"
		// 13:18 aspect ratio matching BookmarkThumbCard, crisp on high-DPI displays while ~20-40 KB per file
		const val THUMB_WIDTH = 416
		const val THUMB_HEIGHT = 576
		const val WEBP_QUALITY = 82
	}
}
