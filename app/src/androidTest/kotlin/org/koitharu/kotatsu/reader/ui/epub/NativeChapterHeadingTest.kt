package org.koitharu.kotatsu.reader.ui.epub

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.LineHeightSpan
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeChapterHeadingTest {
	@Test
	fun headingDoesNotChangeWrappedParagraphLineMetrics() {
		val body = "A long paragraph should wrap into several normal lines. ".repeat(12)
		val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
			textSize = 32f
			color = Color.BLACK
			typeface = Typeface.SERIF
		}
		val width = 360
		fun layout() = StaticLayout.Builder.obtain(body, 0, body.length, paint, width)
			.setAlignment(Layout.Alignment.ALIGN_NORMAL)
			.setLineSpacing(0f, 1.2f)
			.build()
		val before = layout()
		val heading = NativeChapterHeading("Chapter 1 Nightmare Begins", paint, width)
		assertTrue(heading.height > 0)
		assertFalse(LineHeightSpan::class.java.isAssignableFrom(heading.javaClass))
		val bitmap = Bitmap.createBitmap(width, heading.height, Bitmap.Config.ARGB_8888)
		try {
			heading.draw(Canvas(bitmap), Color.WHITE, 0, 0, width)
			val after = layout()
			assertEquals(32f, paint.textSize, 0f)
			assertEquals(Color.BLACK, paint.color)
			assertEquals(before.lineCount, after.lineCount)
			assertArrayEquals(
				IntArray(before.lineCount + 1) { before.getLineTop(it) },
				IntArray(after.lineCount + 1) { after.getLineTop(it) },
			)
		} finally {
			bitmap.recycle()
		}
	}
}
