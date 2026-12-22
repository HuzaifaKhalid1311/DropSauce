package org.koitharu.kotatsu.reader.ui.pager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.image.BufferedImage
import java.io.File

class GuidedPageTest {

	@Test
	fun `the shipped network finds ordinary balloons in reading order`() {
		val net = File("src/main/res/raw/bubble_net.weights").inputStream().use(::BubbleNet)
		for (order in BubbleOrder.entries) {
			val stops = page { panels(); balloon(40, 40); balloon(420, 60); balloon(60, 520) }.scan(net, order)
			assertEquals(3, stops.size)
			val first = if (order == BubbleOrder.LTR) 120 else 500
			assertTrue(stops[0].includes(first, 90) && stops[1].includes(620 - first, 110) && stops[2].includes(140, 570))
		}
	}

	@Test
	fun `artwork without lettering has no stops`() {
		val net = File("src/main/res/raw/bubble_net.weights").inputStream().use(::BubbleNet)
		val stops = page {
			panels()
			color = Color.WHITE
			fillOval(60, 60, 170, 110)
			fillRect(380, 520, 120, 200)
		}.scan(net, BubbleOrder.LTR)
		assertTrue(stops.isEmpty())
	}

	@Test
	fun `the frame follows the printed edge`() {
		val stop = page { panels(); balloon(40, 40) }.frames(listOf(hit(40, 40)), BubbleOrder.LTR).single()
		assertTrue(stop.includes(120, 44) && stop.includes(120, 136))
		assertTrue(!stop.includes(46, 46) && !stop.includes(194, 134))
	}

	@Test
	fun `a balloon with a broken border still gets a close frame`() {
		val stop = page {
			color = Color.WHITE
			fillRect(0, 0, 620, 900)
			balloon(40, 40)
			// Cut the border away on one side, as where a balloon leaves its panel.
			fillRect(150, 30, 60, 120)
		}.frames(listOf(hit(40, 40)), BubbleOrder.LTR).single()
		assertTrue(stop.bounds.toString(), stop.bounds.left in 34..44 && stop.bounds.right in 180..206)
		assertTrue(stop.bounds.top in 34..44 && stop.bounds.bottom in 136..146)
	}

	@Test
	fun `balloons that share their paper keep their own side`() {
		val stops = page { panels(); balloon(40, 40); balloon(170, 60) }
			.frames(listOf(hit(40, 40), hit(170, 60)), BubbleOrder.LTR)
		assertTrue(stops[0].includes(110, 90) && !stops[0].includes(260, 110))
		assertTrue(stops[1].includes(260, 110) && !stops[1].includes(110, 90))
	}

	@Test
	fun `rows of panels are read before columns`() {
		val stops = page { panels(); balloon(40, 330); balloon(420, 40); balloon(60, 520) }
			.frames(listOf(hit(40, 330), hit(420, 40), hit(60, 520)), BubbleOrder.LTR)
		// The first panel's balloon sits lower than the second panel's, but its panel comes first.
		assertEquals(listOf(40, 420, 60), stops.map { (it.bounds.left + 9) / 20 * 20 })
	}

	@Test
	fun `dense bold lettering still gets the whole balloon`() {
		val stop = page {
			panels()
			color = Color.WHITE
			fillOval(62, 50, 180, 160)
			color = Color.BLACK
			drawOval(62, 50, 180, 160)
			font = Font(Font.SANS_SERIF, Font.BOLD, 26)
			// Letters this close together look like a wall between their gaps and the paper around them.
			for (line in 0..5) drawString("MWMWMW", 80, 88 + line * 20)
		}.frames(listOf(BubbleHit(floatArrayOf(62f, 50f, 242f, 210f), floatArrayOf(78f, 68f, 223f, 189f), 1f)), BubbleOrder.LTR).single()
		assertTrue(stop.includes(152, 58) && stop.includes(152, 202) && stop.includes(70, 130) && stop.includes(234, 130))
	}

	@Test
	fun `joined balloons are accepted as one but not with artwork that leaked in`() {
		val net = File("src/main/res/raw/bubble_net.weights").inputStream().use(::BubbleNet)
		val page = page { panels(); balloon(40, 40); balloon(90, 120) }
		val spots = page.suggest(net)
		fun oval(x: Int, y: Int): (Float, Float) -> Boolean = { px, py ->
			val dx = (px - x - 80) / 82; val dy = (py - y - 50) / 52
			dx * dx + dy * dy <= 1
		}
		val first = oval(40, 40); val second = oval(90, 120)
		assertTrue(page.agrees(net, spots, BubbleBounds(38, 38, 252, 222)) { x, y -> first(x, y) || second(x, y) })
		assertTrue(!page.agrees(net, spots, BubbleBounds(38, 38, 298, 442)) { x, y -> first(x, y) || second(x, y) || y > 222 })
	}

	@Test
	fun `joined balloons are one stop unless they are too big together`() {
		val net = File("src/main/res/raw/bubble_net.weights").inputStream().use(::BubbleNet)
		fun page() = page { panels(); balloon(40, 40); balloon(90, 126); balloon(420, 60) }
		val stops = page().scan(net, BubbleOrder.LTR)
		assertEquals(2, stops.size)
		assertTrue(stops[0].includes(110, 90) && stops[0].includes(180, 180) && stops[1].includes(500, 110))
		assertEquals(3, page().scan(net, BubbleOrder.LTR, { !it.joined }).size)
	}

	private fun hit(x: Int, y: Int) = BubbleHit(
		floatArrayOf(x.toFloat(), y.toFloat(), x + 160f, y + 100f), floatArrayOf(x + 40f, y + 28f, x + 120f, y + 74f), 1f,
	)

	private fun Graphics2D.panels() {
		color = Color(120, 130, 140)
		fillRect(20, 20, 280, 440)
		fillRect(320, 20, 280, 440)
		fillRect(20, 480, 580, 400)
		color = Color.BLACK
		stroke = BasicStroke(3f)
		drawRect(20, 20, 280, 440)
		drawRect(320, 20, 280, 440)
		drawRect(20, 480, 580, 400)
	}

	private fun Graphics2D.balloon(x: Int, y: Int) {
		color = Color.WHITE
		fillOval(x, y, 160, 100)
		color = Color.BLACK
		stroke = BasicStroke(3f)
		drawOval(x, y, 160, 100)
		drawString("WAIT FOR", x + 40, y + 46)
		drawString("ME HERE", x + 44, y + 70)
		color = Color.WHITE
	}

	private fun page(draw: Graphics2D.() -> Unit): GuidedPage {
		val image = BufferedImage(620, 900, BufferedImage.TYPE_INT_RGB)
		with(image.createGraphics()) {
			color = Color.WHITE
			fillRect(0, 0, 620, 900)
			font = Font(Font.SANS_SERIF, Font.BOLD, 16)
			draw()
			dispose()
		}
		return GuidedPage(image.getRGB(0, 0, 620, 900, null, 0, 620), 620, 900)
	}
}
