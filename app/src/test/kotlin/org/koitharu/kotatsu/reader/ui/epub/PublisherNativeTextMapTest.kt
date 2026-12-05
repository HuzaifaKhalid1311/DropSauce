package org.koitharu.kotatsu.reader.ui.epub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PublisherNativeTextMapTest {
	@Test
	fun mapsNativeParagraphSpacingAndImagePlaceholders() {
		val text = "Alpha\n\nBeta\u00a0\uFFFC  Gamma delta"
		val map = PublisherNativeTextMap(text)
		val start = text.indexOf("Gamma")
		assertEquals(PublisherTextAnchor(9, "Gammadelta"), map.anchorAt(start))
		assertEquals(start, map.nativeOffset(PublisherTextAnchor(9, "Gammadelta")))
		assertEquals(start, map.nativeOffset(PublisherTextAnchor(12, "Gammadelta")))
	}

	@Test
	fun roundTripsMeaningfulCharactersWithoutWhitespaceDrift() {
		val text = "One.\n\nTwo words.\tThree\u200B words.\nFour."
		val map = PublisherNativeTextMap(text)
		for (i in text.indices) {
			if (text[i].isWhitespace() || text[i] == '\u200B') continue
			assertEquals(i, map.nativeOffset(map.anchorAt(i)))
		}
	}

	@Test
	fun repeatedQuotesPreferTheNearestOccurrence() {
		val text = "Before alpha repeat phrase middle alpha repeat phrase after"
		val map = PublisherNativeTextMap(text)
		val start = text.lastIndexOf("repeat")
		val expected = map.anchorAt(start)
		assertEquals(start, map.nativeOffset(PublisherTextAnchor(expected.index - 2, "repeatphrase")))
	}

	@Test
	fun unmatchedOrArtworkOnlyTextUsesFallback() {
		assertNull(PublisherNativeTextMap("Hello world").nativeOffset(PublisherTextAnchor(3, "unmatchedquote")))
		val image = PublisherNativeTextMap("\uFFFC\n")
		assertEquals(-1, image.anchorAt(0).index)
		assertNull(image.nativeOffset(PublisherTextAnchor(0, "")))
	}
}
