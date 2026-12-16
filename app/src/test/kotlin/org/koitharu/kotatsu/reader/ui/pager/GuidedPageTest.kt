package org.koitharu.kotatsu.reader.ui.pager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.image.BufferedImage

class GuidedPageTest {

	@Test
	fun `a gradient caption keeps all lines and ignores an empty matching panel`() {
		val stops = scan(BubbleOrder.LTR) {
			font = font.deriveFont(14f)
			for (y in listOf(60, 250)) {
				paint = java.awt.GradientPaint(0f, y.toFloat(), Color(205, 66, 32), 0f, y + 80f, Color(205, 185, 164))
				fillRect(105, y, 170, 80)
			}
			color = Color.BLACK
			drawString("THE CITY WAS", 118, 80)
			drawString("QUIET THAT DAY", 118, 102)
			drawString("UNTIL NIGHTFALL", 118, 124)
		}
		val frame = stops.single()
		assertTrue(frame.bounds.toString(), frame.includes(160, 76) && frame.includes(160, 121))
	}

	@Test
	fun `a gradient behind a speech bubble keeps the bubble frame`() {
		val stops = scan(BubbleOrder.LTR) {
			paint = java.awt.GradientPaint(0f, 60f, Color(219, 175, 151), 0f, 205f, Color(221, 115, 48))
			fillRect(100, 60, 180, 145)
			color = Color.WHITE
			fillOval(119, 80, 142, 90)
			color = Color.BLACK
			drawOval(119, 80, 142, 90)
			drawString("WAIT", 162, 118)
			drawString("HERE", 162, 142)
		}
		val frame = stops.single()
		assertTrue(frame.includes(190, 120) && !frame.includes(190, 190))
	}

	@Test
	fun `a caption crossing a gutter stays in one piece`() {
		val stops = scan(BubbleOrder.RTL) {
			color = Color.WHITE
			fillRect(185, 0, 10, 480)
			fillRect(150, 140, 80, 180)
			color = Color.BLACK
			drawString("ONE", 165, 196)
			drawString("TWO", 165, 237)
			drawString("END", 165, 278)
		}
		val frame = stops.single()
		assertTrue(frame.includes(190, 190) && frame.includes(190, 274))
		assertTrue(!frame.includes(190, 100) && !frame.includes(190, 350))
	}

	@Test
	fun `a table divider distinguishes a score from an underlined caption`() {
		val stops = scan(BubbleOrder.LTR) {
			for (y in listOf(60, 230)) {
				color = Color.WHITE
				fillRect(90, y, 200, 80)
				color = Color.GRAY
				drawLine(94, y + 40, 285, y + 40)
				if (y == 60) drawLine(190, y + 2, 190, y + 77)
				color = Color.BLACK
				drawString("EAST", 110, y + 27)
				drawString("WEST", 210, y + 27)
				drawString("TEN", 110, y + 66)
				drawString("FIVE", 210, y + 66)
			}
		}
		assertTrue(stops.single().includes(190, 270))
	}

	@Test
	fun `paired punctuation is kept without stopping on a pair of dots`() {
		val stops = scan(BubbleOrder.LTR) {
			for (x in listOf(95, 275)) {
				color = Color.WHITE
				fillOval(x - 40, 60, 80, 110)
				color = Color.BLACK
				for (left in listOf(x - 15, x + 5)) {
					if (x == 95) fillRect(left, 91, 10, 31)
					fillRect(left, 129, 10, 10)
				}
			}
		}
		assertTrue(stops.single().includes(95, 115))
	}

	@Test
	fun `short replies are read in both directions without stopping on empty shapes`() {
		for (order in BubbleOrder.entries) {
			val stops = scan(order) {
				for (x in listOf(70, 190, 310)) {
					color = Color.WHITE
					fillOval(x - 36, 60, 72, 124)
					color = Color.BLACK
					if (x == 190) fillOval(x - 8, 115, 16, 16) else drawString("OK", x - 15, 129)
				}
			}
			assertEquals(2, stops.size)
			val first = if (order == BubbleOrder.LTR) 70 else 310
			assertTrue(stops.first().includes(first, 120))
			assertTrue(stops.last().includes(380 - first, 120))
		}
	}

	@Test
	fun `offset captions that touch keep both words and omit the empty corners`() {
		val stops = scan(BubbleOrder.RTL) {
			color = Color.WHITE
			fillRect(180, 40, 84, 142)
			fillRect(100, 140, 84, 142)
			color = Color.BLACK
			// Connected letter strokes and detached dots, as in cursive scripts.
			for ((x, y) in listOf(192 to 130, 112 to 230)) {
				fillRect(x, y, 60, 8)
				for (dx in 0..50 step 10) fillRect(x + dx, y - 24, 6, 26)
				fillRect(x + 20, y - 38, 6, 6)
			}
		}
		assertEquals(1, stops.size)
		val stop = stops.single()
		assertTrue(stop.includes(223, 110) && stop.includes(140, 210))
		assertTrue(!stop.includes(130, 60) && !stop.includes(235, 250))
	}

	private fun scan(order: BubbleOrder, draw: Graphics2D.() -> Unit): List<GuidedBubble> {
		val page = BufferedImage(380, 480, BufferedImage.TYPE_INT_RGB)
		with(page.createGraphics()) {
			font = Font(Font.SANS_SERIF, Font.BOLD, 20)
			draw()
			dispose()
		}
		return GuidedPage(page.getRGB(0, 0, 380, 480, null, 0, 380), 380, 480)
			.scan(order, { true }, LetterBank())
	}
}
