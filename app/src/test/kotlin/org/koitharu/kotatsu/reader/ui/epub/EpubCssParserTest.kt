package org.koitharu.kotatsu.reader.ui.epub

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EpubCssParserTest {

	@Test
	fun `resolves selector specificity and inline overrides`() {
		val css = """
			/* comment */
			@font-face { font-family: Custom; src: url(a.ttf); }
			@media screen { .ignored { font-weight: bold; } }
			p { text-align: left; text-indent: 1.5em; }
			p.center { text-align: center; text-indent: 0; }
			#title { font-size: 130%; font-weight: 700; }
			div.box > p { font-style: italic; }
		""".trimIndent()
		val sheet = EpubCssStylesheet.parse(listOf(css))
		val doc = Jsoup.parse(
			"""
			<div class="box">
				<p id="title" class="center" style="text-align: right; text-decoration: underline;">Heading</p>
			</div>
			""".trimIndent(),
		)
		val p = doc.selectFirst("p")!!
		val props = sheet.resolve(p)

		assertEquals("right", props.textAlign)
		assertEquals(0f, props.textIndentEm)
		assertEquals(1.3f, props.fontSizeScale)
		assertEquals(true, props.fontWeightBold)
		assertEquals(true, props.fontStyleItalic)
		assertEquals(true, props.underline)
	}

	@Test
	fun `detects visible borders and shaded backgrounds while ignoring white and none`() {
		val sheet = EpubCssStylesheet.parse(
			listOf(
				"""
				.sys { border: 1px solid #333; padding: 8px; }
				.sys-rgb { border: 1px solid rgb(0 0 0 / 0.2); }
				.note { border-left: 3px solid #888; }
				.tinted { background-color: #eef2f6; }
				.plain { background: #ffffff; border: 0px solid black; }
				.clear { background-color: rgba(0, 0, 0, 0); border: none; }
				.width-only { border-width: 1px; }
				.zero-solid { border-style: solid; border-width: 0; }
				.bg-white-shorthand { background: white no-repeat center; }
				.bg-url-white { background: #fff url(bg.png) no-repeat; }
				.bg-rgba-white { background: rgba(255, 255, 255, 1); }
				.bg-hex-trans { background: #0000; }
				.bg-hex8-trans { background: #ffffff00; }
				.hidden { display: none; }
				.shown { display: block; }
				""".trimIndent(),
			),
		)
		val doc = Jsoup.parse(
			"""
			<div class="sys"></div>
			<div class="sys clear"></div>
			<div class="sys-rgb"></div>
			<div class="note"></div>
			<div class="tinted"></div>
			<div class="plain"></div>
			<div class="clear"></div>
			<div class="width-only"></div>
			<div class="zero-solid"></div>
			<div class="bg-white-shorthand"></div>
			<div class="bg-url-white"></div>
			<div class="bg-rgba-white"></div>
			<div class="bg-hex-trans"></div>
			<div class="bg-hex8-trans"></div>
			<div class="hidden"></div>
			<div class="hidden shown"></div>
			""".trimIndent(),
		)
		assertEquals(BoxStyle.CARD, sheet.resolve(doc.selectFirst(".sys")!!).boxStyle)
		assertEquals(BoxStyle.NONE, sheet.resolve(doc.selectFirst(".sys.clear")!!).boxStyle)
		assertEquals(BoxStyle.CARD, sheet.resolve(doc.selectFirst(".sys-rgb")!!).boxStyle)
		assertEquals(BoxStyle.CALLOUT, sheet.resolve(doc.selectFirst(".note")!!).boxStyle)
		assertEquals(BoxStyle.CARD, sheet.resolve(doc.selectFirst(".tinted")!!).boxStyle)
		assertEquals(BoxStyle.NONE, sheet.resolve(doc.selectFirst(".plain")!!).boxStyle)
		assertEquals(BoxStyle.NONE, sheet.resolve(doc.selectFirst(".clear")!!).boxStyle)
		assertNull(sheet.resolve(doc.selectFirst(".width-only")!!).boxStyle)
		assertEquals(BoxStyle.NONE, sheet.resolve(doc.selectFirst(".zero-solid")!!).boxStyle)
		assertNull(sheet.resolve(doc.selectFirst(".bg-white-shorthand")!!).boxStyle)
		assertNull(sheet.resolve(doc.selectFirst(".bg-url-white")!!).boxStyle)
		assertNull(sheet.resolve(doc.selectFirst(".bg-rgba-white")!!).boxStyle)
		assertNull(sheet.resolve(doc.selectFirst(".bg-hex-trans")!!).boxStyle)
		assertNull(sheet.resolve(doc.selectFirst(".bg-hex8-trans")!!).boxStyle)
		assertEquals(true, sheet.resolve(doc.selectFirst(".hidden")!!).displayNone)
		assertEquals(false, sheet.resolve(doc.selectFirst(".hidden.shown")!!).displayNone)
	}

	@Test
	fun `scene break detector matches decorative breaks and rejects ellipses dialogue dashes or prose`() {
		assertTrue(EpubHtmlCompiler.isSceneBreakText("***"))
		assertTrue(EpubHtmlCompiler.isSceneBreakText("* * *"))
		assertTrue(EpubHtmlCompiler.isSceneBreakText("---"))
		assertTrue(EpubHtmlCompiler.isSceneBreakText("———"))
		assertTrue(EpubHtmlCompiler.isSceneBreakText("━━━━━"))
		assertTrue(EpubHtmlCompiler.isSceneBreakText("==="))
		assertTrue(EpubHtmlCompiler.isSceneBreakText("◆ ◆ ◆"))
		assertFalse(EpubHtmlCompiler.isSceneBreakText("——"))
		assertFalse(EpubHtmlCompiler.isSceneBreakText("--"))
		assertFalse(EpubHtmlCompiler.isSceneBreakText("..."))
		assertFalse(EpubHtmlCompiler.isSceneBreakText(". . ."))
		assertFalse(EpubHtmlCompiler.isSceneBreakText("*"))
		assertFalse(EpubHtmlCompiler.isSceneBreakText("Chapter 1"))
	}

	@Test
	fun `uri decode preserves plus signs and survives malformed percent escapes`() {
		assertEquals("a+b", EpubHtmlCompiler.decodeUriPart("a+b"))
		assertEquals("note 1+2", EpubHtmlCompiler.decodeUriPart("note%201+2"))
		assertEquals("100%raw", EpubHtmlCompiler.decodeUriPart("100%raw"))
	}

	@Test
	fun `backlink text detector identifies return arrows without false positives`() {
		assertTrue(EpubHtmlCompiler.isBacklinkText("↩"))
		assertTrue(EpubHtmlCompiler.isBacklinkText("↑"))
		assertTrue(EpubHtmlCompiler.isBacklinkText("[back]"))
		assertFalse(EpubHtmlCompiler.isBacklinkText("[1]"))
		assertFalse(EpubHtmlCompiler.isBacklinkText("1"))
	}

	@Test
	fun `self healing highlight reanchors shifted snippet to nearest occurrence`() {
		val text = "The hero ran. Later, the hero ran again."
		// Exact match stays in place.
		assertEquals(4..11, resolveHighlightRange(text, 4, 12, "hero ran"))
		// Shifted offset near second occurrence re-anchors to the second "hero ran" (index 25..32).
		assertEquals(25..32, resolveHighlightRange(text, 22, 30, "hero ran"))
		// Shifted offset near first occurrence re-anchors to the first "hero ran" (index 4..11).
		assertEquals(4..11, resolveHighlightRange(text, 1, 9, "hero ran"))
		// Missing snippet falls back cleanly to clamped original indices.
		assertEquals(0..3, resolveHighlightRange(text, 0, 4, "vanished"))
	}

	@Test
	fun `unscaled image height cancels line spacing multiplier without clipping`() {
		assertEquals(800, unscaledHeightForMultiplier(800, 1.0f))
		for (lineHeightPercent in 105..240 step 5) {
			val mult = lineHeightPercent / 100f
			for (height in intArrayOf(1, 24, 150, 600, 999, 1000, 1200, 1875)) {
				val base = unscaledHeightForMultiplier(height, mult)
				val rendered = base + (base * (mult - 1f).toDouble() + 0.5).toInt()
				assertTrue("height=$height mult=$mult rendered=$rendered clipped", rendered >= height)
				assertTrue("height=$height mult=$mult rendered=$rendered bloated", rendered <= height + 2)
			}
		}
	}

	@Test
	fun `fitImageSize shrinks oversized photos proportionally without upscaling`() {
		assertEquals(400 to 600, fitImageSize(400, 600, maxWidth = 800, maxHeight = 1000))
		assertEquals(300 to 450, fitImageSize(600, 900, maxWidth = 800, maxHeight = 450))
		assertEquals(400 to 600, fitImageSize(800, 1200, maxWidth = 400, maxHeight = 1000))
		assertEquals(400 to 600, fitImageSize(800, 1200, maxWidth = 400, maxHeight = 0))
	}
}
