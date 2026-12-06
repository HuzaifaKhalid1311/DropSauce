package org.koitharu.kotatsu.reader.ui.epub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PublisherScrollRestoreTest {
	@Test
	fun waitsForMatchingNativeAndCssRanges() {
		assertFalse(PublisherScrollRestore.rangeReady(10000.0, 2.0, 0, 2000, true))
		assertFalse(PublisherScrollRestore.rangeReady(10000.0, 2.0, 10000, 2000, true))
		assertFalse(PublisherScrollRestore.rangeReady(10000.0, 2.0, 20000, 2000, false))
		assertTrue(PublisherScrollRestore.rangeReady(10000.0, 2.0, 20000, 2000, true))
		assertTrue(PublisherScrollRestore.rangeReady(0.0, 2.0, 0, 2000, true))
	}

	@Test
	fun usesMeasuredViewportScaleInsteadOfDeviceDensity() {
		assertEquals(1500, PublisherScrollRestore.target(10000, 1.5, 1000.0, 0.1))
	}

	@Test
	fun clampsAnchorAtChapterEndAndStart() {
		assertEquals(10000, PublisherScrollRestore.target(10000, 2.0, 9000.0, 0.5))
		assertEquals(0, PublisherScrollRestore.target(10000, 2.0, -20.0, 0.0))
		assertEquals(5000, PublisherScrollRestore.target(10000, 2.0, 0.0, 0.5))
	}

	@Test
	fun usesFractionWhenTextAnchorIsUnavailable() {
		assertEquals(5950, PublisherScrollRestore.target(10000, 1.5, Double.NaN, 0.595))
		assertEquals(0, PublisherScrollRestore.target(0, 1.5, Double.NaN, 0.595))
		assertEquals(0, PublisherScrollRestore.target(10000, 1.5, Double.NaN, Double.NaN))
	}
}
