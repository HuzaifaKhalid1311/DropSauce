package org.koitharu.kotatsu.reader.ui.pager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.Polygon
import java.awt.RenderingHints
import java.awt.geom.Area
import java.awt.geom.Ellipse2D
import java.awt.image.BufferedImage

class SpeechBubbleDetectorTest {

	@Test
	fun `a tap on a letter includes both lines but not the adjacent balloon`() {
		for (paper in listOf(Color.WHITE, Color(255, 229, 193), Color(25, 25, 40))) {
			val box = checkNotNull(detect(67, 95) {
				for (x in listOf(74, 202)) {
					color = Color.BLACK
					fillOval(x - 65, 60, 130, 96)
					color = paper
					fillOval(x - 63, 62, 126, 92)
					color = if (paper.red < 128) Color.WHITE else Color.BLACK
					drawString("HELLO", x - 28, 100)
					drawString("THERE!", x - 30, 122)
				}
			})
			val bounds = box.bounds
			assertTrue("$bounds", bounds.left in 8..10 && bounds.right in 137..140 && bounds.top in 59..61)
			assertTrue(box.paperColor == paper.rgb)
		}
	}

	@Test
	fun `tapping either lobe keeps both halves of a joined balloon`() {
		for ((dx, dy) in listOf(100 to 40, 38 to 86)) {
			for ((x, y) in listOf(80 to 80, 80 + dx to 80 + dy)) {
				val bubble = checkNotNull(detect(x, y) {
					val body = Area(Ellipse2D.Double(20.0, 30.0, 120.0, 100.0))
					body.add(Area(Ellipse2D.Double(20.0 + dx, 30.0 + dy, 120.0, 100.0)))
					color = Color(255, 235, 248)
					fill(body)
					color = Color.BLACK
					stroke = BasicStroke(2f)
					draw(body)
					drawString("HELLO!", 48, 86)
					drawString("THERE!", 48 + dx, 86 + dy)
				})
				val bounds = bubble.bounds
				assertTrue("$bounds", bounds.left in 18..20 && bounds.bottom in 130 + dy..132 + dy)
				assertTrue(bounds.top in 28..30 && bounds.right in 140 + dx..142 + dx)
			}
		}
	}

	@Test
	fun `holding either colour of a joined balloon at the page edge gives the same outline`() {
		fun tap(x: Int, y: Int) = detect(x, y, wide = true) {
			val body = Area(Ellipse2D.Double(85.0, 62.0, 109.0, 117.0))
			body.add(Area(Ellipse2D.Double(169.0, 29.0, 125.0, 120.0)))
			paint = java.awt.GradientPaint(0f, 92f, Color(204, 249, 244), 0f, 135f, Color.WHITE)
			fill(body)
			color = Color.BLACK
			stroke = BasicStroke(2f)
			draw(body)
			color = Color(34, 55, 101)
			drawString("YES", 210, 79)
			drawString("HERE", 116, 145)
		}
		val blue = checkNotNull(tap(215, 74))
		val white = checkNotNull(tap(140, 145))
		assertEquals(blue.bounds, white.bounds)
		assertTrue(blue.bounds.left <= 85 && blue.bounds.right >= 278)
	}

	@Test
	fun `a printed divider keeps both overlapping balloons in the same cutout from either side`() {
		for ((dx, dy) in listOf(90 to 14, -20 to 76)) {
			fun tap(x: Int, y: Int, empty: Boolean = false) = detect(x, y) {
				for (i in 0..1) {
					val cx = 95 + i * dx
					val cy = 80 + i * dy
					color = Color.BLACK
					fillOval(cx - 59, cy - 50, 118, 100)
					color = Color(255, 235, 248)
					fillOval(cx - 57, cy - 48, 114, 96)
					color = Color.BLACK
					if (!empty || i == 0) drawString("YES", cx - 17, cy + 6)
				}
			}
			val a = checkNotNull(tap(95, 80))
			val b = checkNotNull(tap(95 + dx, 80 + dy))
			assertTrue("${a.bounds} ${b.bounds}", a.joined && b.joined)
			assertEquals(a.bounds, b.bounds)
			assertTrue(checkNotNull(a.single).bounds.distance(95 + dx, 80 + dy) > 0)
			assertTrue(checkNotNull(b.single).bounds.distance(95, 80) > 0)
			assertTrue(a.bounds.width >= 117 + kotlin.math.abs(dx) && a.bounds.height >= 99 + dy)
			val single = checkNotNull(tap(95, 80, empty = true))
			assertTrue(!single.joined && single.bounds.distance(95 + dx, 80 + dy) > 0)
		}
	}

	@Test
	fun `unequal overlapping balloons share one outline from either side`() {
		fun tap(x: Int) = checkNotNull(detect(x, 120) {
			color = Color.GRAY
			fillRect(0, 0, 280, 240)
			font = font.deriveFont(14f)
			for ((cx, radius) in listOf(110 to 52, 170 to 28)) {
				color = Color.BLACK
				fillOval(cx - radius, 120 - radius, radius * 2, radius * 2)
				color = Color.WHITE
				fillOval(cx - radius + 2, 122 - radius, radius * 2 - 4, radius * 2 - 4)
				color = Color.BLACK
				drawString("OK", cx - 11, 125)
			}
		})
		val left = tap(110)
		val right = tap(170)
		assertTrue(left.joined && right.joined)
		assertEquals(left.bounds, right.bounds)
	}

	@Test
	fun `a chain follows both dividers even when held in the middle`() {
		val centers = listOf(66, 138, 210)
		val page = drawPage {
			color = Color.GRAY
			fillRect(0, 0, 280, 240)
			for (cx in centers) {
				color = Color.BLACK
				fillOval(cx - 44, 80, 88, 80)
				color = Color.WHITE
				fillOval(cx - 42, 82, 84, 76)
				color = Color.BLACK
				drawString("OK", cx - 12, 125)
			}
		}
		for (x in centers) {
			fun tap(w: Int): Pair<DetectedBubble, Boolean> {
				val detector = SpeechBubbleDetector(page.getRGB(0, 0, w, 240, null, 0, w), w, 240)
				return checkNotNull(detector.find(x, 120)) to detector.clipped
			}
			val (all, _) = tap(280)
			assertEquals(BubbleBounds(22, 80, 254, 160), all.bounds)
			assertTrue(checkNotNull(all.single).bounds.distance(x, 120) == 0)
			if (x < 200) {
				val (pair, clipped) = tap(217)
				assertTrue(pair.joined && clipped)
			}
		}
	}

	@Test
	fun `a clipped second balloon requests a wider look and keeps the first as a fallback`() {
		val image = drawPage {
			color = Color.GRAY
			fillRect(0, 0, 280, 240)
			for (y in listOf(22, 107)) {
				color = Color.BLACK
				fillOval(70, y, 140, 110)
				color = Color.WHITE
				fillOval(72, y + 2, 136, 106)
				color = Color.BLACK
				drawString("OK", 127, y + 60)
			}
		}
		fun detector(h: Int) = SpeechBubbleDetector(image.getRGB(0, 0, 280, h, null, 0, 280), 280, h)
		val cropped = detector(150)
		assertTrue(checkNotNull(cropped.find(140, 76)).bounds.bottom < 150)
		assertTrue(cropped.clipped)
		val pair = checkNotNull(detector(240).find(140, 76, wide = true))
		assertTrue(pair.joined && pair.bounds.bottom >= 216)
	}

	@Test
	fun `the original border and long narrow tail stay in the cutout`() {
		val bubble = checkNotNull(detect(155, 118) {
			color = Color.BLACK
			fillOval(104, 76, 126, 88)
			fillRect(18, 117, 104, 7)
			color = Color.WHITE
			fillOval(106, 78, 122, 84)
			fillRect(20, 119, 102, 3)
			color = Color.BLACK
			drawString("HELLO!", 136, 126)
		})
		assertEquals(BubbleBounds(18, 76, 230, 164), bubble.bounds)
	}

	@Test
	fun `curved borders keep their ink even where the strokes cross diagonally`() {
		for (weight in 1..5) {
			val bubble = checkNotNull(detect(130, 122) {
				color = Color.BLACK
				fillOval(60, 60, 160, 118)
				color = Color.WHITE
				fillOval(60 + weight, 60 + weight, 160 - 2 * weight, 118 - 2 * weight)
				color = Color.BLACK
				drawString("HELLO", 112, 122)
			})
			val cutout = Polygon()
			val points = bubble.points
			for (i in points.indices step 2) cutout.addPoint(points[i], points[i + 1])
			val interior = Ellipse2D.Double(60.7, 60.7, 158.6, 116.6)
			for (y in 60 until 178) for (x in 60 until 220) {
				if (interior.contains(x + 0.5, y + 0.5)) {
					assertTrue("Missing ($x, $y) at weight $weight", cutout.contains(x + 0.5, y + 0.5))
				}
			}
		}
	}

	@Test
	fun `small replies enlarge more than tall dialogue without taking over the screen`() {
		val reply = bubbleZoomFactor(120f, 241f, 1200f, 2600f)
		val dialogue = bubbleZoomFactor(239f, 384f, 1200f, 2600f)
		assertTrue(reply in 2f..2.5f)
		assertTrue(dialogue in 1.5f..2f)
		assertEquals(dialogue, bubbleZoomFactor(384f, 239f, 2600f, 1200f), 0.001f)
		assertTrue(bubbleZoomFactor(220f, 250f, 360f, 760f) * 220 <= 260)
		assertTrue(bubbleZoomFactor(10f, 10f, 360f, 760f) <= 4f)
		assertTrue(bubbleZoomFactor(720f, 1060f, 1200f, 2600f, joined = true) in 1.1f..1.21f)
	}

	@Test
	fun `bubble sizes keep short replies and joined dialogue inside the reader`() {
		for ((width, height) in listOf(10f to 10f, 120f to 241f, 720f to 1060f)) {
			val base = bubbleZoomFactor(width, height, 1200f, 2600f, joined = true)
			val small = adjustBubbleZoom(base, 0)
			val normal = adjustBubbleZoom(base, 1)
			val large = adjustBubbleZoom(base, 2)
			assertEquals(base, small, 0.001f)
			assertEquals(base * 1.15f, normal, 0.001f)
			assertEquals(base * 1.25f, large, 0.001f)
			assertTrue(width * large <= 1200f * 0.9f && height * large <= 2600f * 0.9f)
		}
	}

	@Test
	fun `vertical lettering in a rectangular caption`() {
		val box = checkNotNull(detect(137, 134) {
			color = Color.BLACK
			drawRect(94, 70, 80, 130)
			for (x in listOf(113, 138)) {
				for (y in 96..171 step 25) drawString("R", x, y)
			}
		})
		assertTrue(box.bounds.width >= 80 && box.bounds.height >= 130)
	}

	@Test
	fun `short bold reply in a small balloon`() {
		checkNotNull(detect(94, 88) {
			color = Color.BLACK
			drawOval(73, 75, 42, 27)
			font = font.deriveFont(10f)
			drawString("HEY", 84, 92)
		})
	}

	@Test
	fun `a small reply accepts taps on the paper and just beyond its edge`() {
		fun tap(x: Int, y: Int, busy: Boolean = false) = detect(x, y, tapRadius = 36) {
			color = Color.BLACK
			if (busy) fillRect(81, 95, 12, 50)
			drawOval(100, 55, 60, 128)
			font = font.deriveFont(12f)
			drawString("OK", 120, 123)
		}
		val bounds = checkNotNull(tap(130, 120)).bounds
		assertEquals(bounds, tap(130, 73)?.bounds)
		assertEquals(bounds, tap(94, 120)?.bounds)
		assertNull(tap(94, 120, busy = true))
		assertNull(tap(76, 120))
		assertNull(tap(95, 53))
	}

	@Test
	fun `holding blank paper above the lettering opens the same balloon`() {
		fun tap(y: Int) = detect(140, y) {
			color = Color.BLACK
			drawOval(56, 45, 168, 150)
			drawString("HELLO", 110, 115)
			drawString("THERE!", 107, 138)
		}
		val text = checkNotNull(tap(110))
		assertEquals(text.bounds, tap(62)?.bounds)
		assertNull(tap(37))
	}

	@Test
	fun `a tinted panel cannot borrow a white balloon's lettering`() {
		fun tap(x: Int) = detect(x, 120) {
			color = Color(205, 205, 205)
			fillRect(50, 60, 180, 120)
			color = Color.WHITE
			fillOval(86, 80, 108, 80)
			color = Color.BLACK
			drawString("WELCOME", 94, 126)
		}
		assertNull(tap(71))
		assertTrue(checkNotNull(tap(140)).bounds.width < 120)
	}

	@Test
	fun `scattered marks in a panel are not sparse dialogue`() {
		assertNull(detect(140, 120) {
			color = Color.BLACK
			drawOval(50, 40, 180, 160)
			for (x in 92..182 step 30) {
				for (y in 82..152 step 35) fillRect(x, y, 6, 6)
			}
		})
	}

	@Test
	fun `short rows of punctuation still count as dialogue`() {
		checkNotNull(detect(140, 98) {
			color = Color.BLACK
			drawOval(80, 60, 120, 120)
			for (x in 117..157 step 20) {
				for (y in listOf(95, 139)) fillRect(x, y, 6, 6)
			}
		})
	}

	@Test
	fun `loose words and effects leave the gesture to the reader`() {
		assertNull(detect(122, 116) {
			color = Color.BLACK
			drawString("Where are", 94, 112)
			drawString("we going?", 94, 135)
		})
		assertNull(detect(128, 96, wide = true) {
			color = Color.BLACK
			font = font.deriveFont(32f)
			drawString("CRASH!", 70, 108)
		})
	}

	@Test
	fun `wider retry closes a printed gap but ignores a loose sound effect nearby`() {
		fun tap(x: Int) = detect(x, 116, wide = true) {
			color = Color.BLACK
			drawOval(20, 81, 104, 66)
			drawString("WHAT?", 40, 121)
			drawString("BOOM", 169, 121)
			color = Color.WHITE
			fillRect(72, 78, 1, 7)
		}
		val result = checkNotNull(tap(70))
		assertTrue(result.bounds.right in 123..126)
		assertNull(tap(190))
	}

	@Test
	fun `blank margins empty balloons and a simple face leave tap controls alone`() {
		assertNull(detect(0, 0) {})
		assertNull(detect(124, 100) {
			color = Color.BLACK
			drawOval(78, 44, 96, 110)
		})
		assertNull(detect(124, 100) {
			color = Color.BLACK
			drawOval(78, 44, 96, 110)
			fillOval(106, 80, 6, 15)
			fillOval(141, 80, 6, 15)
			drawArc(114, 98, 24, 16, 0, -180)
		})
	}

	@Test
	fun `both ends of a narrow connection give the same outline even for a tiny reply`() {
		fun tap(x: Int) = checkNotNull(detect(x, 120) {
			color = Color.BLACK
			fillOval(27, 82, 76, 76)
			fillOval(133, 69, 118, 102)
			fillRect(98, 117, 40, 6)
			color = Color.WHITE
			fillOval(29, 84, 72, 72)
			fillOval(135, 71, 114, 98)
			fillRect(96, 119, 45, 2)
			color = Color.BLACK
			drawString("WAIT FOR", 148, 116)
			drawString("ME!", 176, 139)
			font = font.deriveFont(9f)
			drawString("OK", 58, 123)
		})
		val left = tap(64)
		val right = tap(191)
		assertTrue(left.points.contentEquals(right.points))
		assertEquals(BubbleBounds(27, 69, 251, 171), left.bounds)
	}

	@Test
	fun `small reply with generous space and a tapered pointer`() {
		for (x in listOf(109, 124, 146)) {
			val result = checkNotNull(detect(x, 116) {
				val body = Area(Ellipse2D.Double(82.0, 83.0, 86.0, 68.0))
				body.add(Area(Polygon(intArrayOf(145, 209, 155), intArrayOf(125, 169, 110), 3)))
				color = Color.BLACK
				stroke = BasicStroke(2f)
				draw(body)
				font = font.deriveFont(9f)
				drawString("YES", 116, 120)
			})
			assertTrue(result.bounds.right >= 206)
		}
	}

	@Test
	fun `small joined lettering followed by separate dots stays readable`() {
		for (y in listOf(103, 120, 137)) {
			val bubble = checkNotNull(detect(140, y, tapRadius = 44) {
				color = Color.BLACK
				drawOval(94, 72, 92, 96)
				font = font.deriveFont(11f)
				drawString("W", 103, 124)
				drawString("ELCOME", 116, 124)
				// Simulate the strokes touching after the page is scaled down.
				fillRect(117, 119, 47, 1)
				for (x in 166..174 step 4) fillRect(x, 122, 2, 2)
			})
			assertTrue(bubble.bounds.width in 90..96)
		}
	}

	@Test
	fun `dense lettering on grey paper stays distinct despite soft ink edges`() {
		val bubble = checkNotNull(detect(140, 119) {
			color = Color.BLACK
			fillOval(93, 96, 94, 48)
			color = Color(205, 205, 205)
			fillOval(95, 98, 90, 44)
			font = font.deriveFont(12f)
			for (y in listOf(118, 132)) {
				// Downsampling leaves grey pixels between the dark letter strokes.
				color = Color(154, 154, 154)
				fillRect(108, y - 10, 64, 10)
				color = Color.BLACK
				drawString("HELLO!", 115, y)
			}
		})
		assertTrue(bubble.bounds.width in 92..96)
	}

	@Test
	fun `a left aligned background sign does not open as a caption`() {
		assertNull(detect(131, 122) {
			color = Color.BLACK
			drawRect(80, 60, 120, 120)
			font = font.deriveFont(13f)
			for (y in 80..165 step 17) drawString("NORTH EXIT", 85, y)
		})
	}

	@Test
	fun `a thick rim against dark artwork keeps its full width`() {
		val bubble = checkNotNull(detect(140, 120) {
			color = Color(80, 80, 80)
			fillRect(0, 0, 280, 240)
			color = Color.WHITE
			fillOval(60, 62, 160, 116)
			color = Color.BLACK
			stroke = BasicStroke(5f)
			drawOval(60, 62, 160, 116)
			drawString("HELLO", 111, 125)
		})
		assertTrue(bubble.bounds.width in 164..166 && bubble.bounds.height in 120..122)
	}

	@Test
	fun `a tapered tail follows the ink past the end of the white centre`() {
		val result = checkNotNull(detect(80, 120) {
			val body = Area(Ellipse2D.Double(30.0, 70.0, 100.0, 100.0))
			body.add(Area(Polygon(intArrayOf(90, 255, 90), intArrayOf(112, 118, 123), 3)))
			color = Color.BLACK
			stroke = BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
			draw(body)
			drawString("OK", 68, 125)
		})
		assertTrue("${result.bounds}", result.bounds.right in 253..257)
	}

	@Test
	fun `holding either section of a stepped caption closes the offset opening at the gutter`() {
		// Chapter 278, image 7. From the longer text block the first ledge is solid.
		val image = drawPage {
			color = Color.BLACK
			stroke = BasicStroke(2f)
			drawPolyline(
				intArrayOf(0, 90, 90, 132, 132, 216, 216, 155, 155, 280),
				intArrayOf(177, 177, 88, 88, 20, 20, 148, 148, 177, 177), 10,
			)
			drawString("WE", 160, 59)
			drawString("MET", 155, 84)
			drawString("THEN", 149, 109)
			drawString("AND", 103, 123)
			drawString("RAN", 103, 149)
			drawLine(0, 198, 280, 198)
		}
		for ((x, y) in listOf(172 to 55, 185 to 82, 118 to 142)) {
			val pixels = image.getRGB(0, 0, 280, 240, null, 0, 280)
			val box = checkNotNull(SpeechBubbleDetector(pixels, 280, 240).find(x, y, wide = true)) { "$x,$y" }.bounds
			assertTrue("$box", box.left in 87..91 && box.top in 17..21 && box.right in 216..219 && box.bottom in 176..180)
		}
	}

	@Test
	fun `an open balloon stops at the panel edge without absorbing the gutter`() {
		for (mirror in listOf(false, true)) {
			val b = checkNotNull(detect(if (mirror) 105 else 175, 120, wide = true) {
				if (mirror) {
					translate(280, 0)
					scale(-1.0, 1.0)
				}
				color = Color.DARK_GRAY
				fillRect(0, 0, 220, 240)
				color = Color.WHITE
				fillOval(110, 55, 143, 130)
				color = Color.BLACK
				drawString("HELLO", 145, 125)
			})
			val edge = if (mirror) 280 - b.bounds.left else b.bounds.right
			assertTrue("${b.bounds}", edge in 219..222)
		}
	}

	@Test
	fun `long pipes stay joined when they fit and otherwise keep the held end`() {
		val image = drawPage {
			color = Color.BLACK
			val body = Area(Ellipse2D.Double(20.0, 80.0, 80.0, 80.0))
			body.add(Area(Ellipse2D.Double(180.0, 80.0, 80.0, 80.0)))
			body.add(Area(java.awt.Rectangle(80, 116, 120, 8)))
			stroke = BasicStroke(2f)
			draw(body)
			for (x in listOf(60, 220)) drawString("OK", x - 12, 125)
		}
		for (x in listOf(60, 220)) {
			fun tap(fits: Boolean): BubbleBounds {
				val pixels = image.getRGB(0, 0, 280, 240, null, 0, 280)
				return checkNotNull(SpeechBubbleDetector(pixels, 280, 240).find(x, 120) { fits }).bounds
			}
			assertTrue(tap(true).width >= 240)
			val one = tap(false)
			assertTrue("$one", one.width in 79..85 && one.distance(x, 120) == 0)
		}
	}

	@Test
	fun `the wide retry only seals real page edges`() {
		val page = drawPage {
			color = Color.BLACK
			drawOval(184, 65, 112, 108)
			drawString("WAIT!", 209, 124)
		}
		fun detector() = SpeechBubbleDetector(page.getRGB(0, 0, 280, 240, null, 0, 280), 280, 240)
		assertTrue(checkNotNull(detector().find(233, 121, wide = true)).bounds.right >= 278)
		val cropped = detector().apply { pageBounds = BubbleBounds(0, 0, 400, 240) }
		assertNull(cropped.find(233, 121, wide = true))
		assertTrue(cropped.clipped)
	}

	@Test
	fun `a break in a straight rim closes without including the sound effect`() {
		val result = checkNotNull(detect(110, 120, wide = true) {
			color = Color.BLACK
			drawRect(44, 80, 132, 73)
			drawString("REALLY?", 72, 122)
			drawString("BOOM", 196, 116)
			color = Color.WHITE
			fillRect(174, 98, 5, 2)
		})
		assertTrue(result.bounds.right in 175..179)
	}

	@Test
	fun `a balloon on a pale sky keeps its shape through a missing section of rim`() {
		val result = checkNotNull(detect(136, 118, wide = true) {
			color = Color(255, 215, 205)
			fillRect(0, 0, 280, 240)
			color = Color.WHITE
			fillOval(62, 80, 150, 76)
			color = Color.BLACK
			drawString("WELCOME", 92, 124)
		})
		assertTrue("${result.bounds}", result.bounds.left in 59..65 && result.bounds.right in 209..215)
	}

	@Test
	fun `dark captions can open into a black gutter`() {
		val box = checkNotNull(detect(172, 118, wide = true) {
			color = Color.BLACK
			fillRect(216, 0, 64, 240)
			fillRect(94, 76, 128, 80)
			color = Color.WHITE
			drawString("HELLO", 128, 121)
		})
		assertTrue("${box.bounds}", box.bounds.right in 214..218)
	}

	private fun detect(
		x: Int, y: Int, wide: Boolean = false, tapRadius: Int = 24, draw: Graphics2D.() -> Unit,
	): DetectedBubble? {
		val image = drawPage(draw)
		val pixels = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
		return SpeechBubbleDetector(pixels, image.width, image.height).find(x, y, wide, tapRadius)
	}

	private fun drawPage(draw: Graphics2D.() -> Unit): BufferedImage {
		val image = BufferedImage(280, 240, BufferedImage.TYPE_INT_ARGB)
		with(image.createGraphics()) {
			color = Color.WHITE
			fillRect(0, 0, image.width, image.height)
			font = Font(Font.SANS_SERIF, Font.BOLD, 16)
			setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
			draw()
			dispose()
		}
		return image
	}
}
