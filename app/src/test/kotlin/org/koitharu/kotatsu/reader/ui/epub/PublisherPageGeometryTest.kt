package org.koitharu.kotatsu.reader.ui.epub

import org.junit.Assert.assertEquals
import org.junit.Test

class PublisherPageGeometryTest {
	@Test
	fun pageOffsetsIncludeFullFinalPage() {
		val width = 393
		val max = 9 * width
		val count = PublisherPageGeometry.count(max, width)
		assertEquals(10, count)
		for (page in 0 until count) {
			assertEquals(page * width, PublisherPageGeometry.offset(page, count, max))
			assertEquals(page, PublisherPageGeometry.index(PublisherPageGeometry.fraction(page, count), count))
		}
	}

	@Test
	fun devicePixelRoundingDoesNotCreateExtraPages() {
		val width = 1080
		val max = 9 * width + 5
		val count = PublisherPageGeometry.count(max, width)
		assertEquals(10, count)
		assertEquals(max, PublisherPageGeometry.offset(9, count, max))
		assertEquals(0, PublisherPageGeometry.offset(-1, count, max))
		assertEquals(max, PublisherPageGeometry.offset(10, count, max))
	}

	@Test
	fun singlePageAndZeroSizeAreSafe() {
		assertEquals(1, PublisherPageGeometry.count(0, 393))
		assertEquals(1, PublisherPageGeometry.count(0, 0))
		assertEquals(0, PublisherPageGeometry.offset(0, 1, 0))
		assertEquals(0, PublisherPageGeometry.index(1.0, 1))
		assertEquals(0.0, PublisherPageGeometry.fraction(0, 1), 0.0)
	}
}
