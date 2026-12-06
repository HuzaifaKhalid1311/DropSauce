package org.koitharu.kotatsu.reader.ui.epub

import org.junit.Assert.assertEquals
import org.junit.Test

class PublisherScrollMotionTest {
	@Test fun flingUsesDeviceLimitsInBothDirections() {
		assertEquals(8000, PublisherScrollMotion.velocity(100000f, 50, 8000))
		assertEquals(-8000, PublisherScrollMotion.velocity(-100000f, 50, 8000))
		assertEquals(2000, PublisherScrollMotion.velocity(2000f, 50, 8000))
		assertEquals(-2000, PublisherScrollMotion.velocity(-2000f, 50, 8000))
	}
	@Test fun belowThresholdAndInvalidInputDoNotFling() {
		assertEquals(0, PublisherScrollMotion.velocity(49f, 50, 8000))
		assertEquals(0, PublisherScrollMotion.velocity(-49f, 50, 8000))
		assertEquals(50, PublisherScrollMotion.velocity(50f, 50, 8000))
		assertEquals(0, PublisherScrollMotion.velocity(Float.NaN, 50, 8000))
		assertEquals(0, PublisherScrollMotion.velocity(Float.POSITIVE_INFINITY, 50, 8000))
		assertEquals(0, PublisherScrollMotion.velocity(100f, 50, 0))
	}
	@Test fun launchGainPreservesNativeVelocityCapAndThreshold() {
		assertEquals(2240, PublisherScrollMotion.velocity(2000f, 50, 8000, 1.12f))
		assertEquals(-2240, PublisherScrollMotion.velocity(-2000f, 50, 8000, 1.12f))
		assertEquals(8000, PublisherScrollMotion.velocity(7900f, 50, 8000, 1.12f))
		assertEquals(-8000, PublisherScrollMotion.velocity(-7900f, 50, 8000, 1.12f))
		assertEquals(0, PublisherScrollMotion.velocity(49f, 50, 8000, 1.12f))
		assertEquals(0, PublisherScrollMotion.velocity(500f, 50, 8000, Float.NaN))
		assertEquals(0, PublisherScrollMotion.velocity(500f, 50, 8000, 0f))
	}
	@Test fun relativeDeltasSurviveWindowRebaseAndSliderJump() {
		assertEquals(10300, PublisherScrollMotion.advance(10000, 300, 50000))
		// Removing a preceding iframe rebases 10300 to 300: the next
		// fling frame still advances by its own delta, not the old origin.
		assertEquals(550, PublisherScrollMotion.advance(300, 250, 50000))
		assertEquals(24250, PublisherScrollMotion.advance(24000, 250, 50000))
		assertEquals(23900, PublisherScrollMotion.advance(24000, -100, 50000))
	}
	@Test fun clampToCurrentScrollRangeWithoutOverflow() {
		assertEquals(0, PublisherScrollMotion.advance(100, -500, 50000))
		assertEquals(50000, PublisherScrollMotion.advance(49900, 500, 50000))
		assertEquals(Int.MAX_VALUE, PublisherScrollMotion.advance(Int.MAX_VALUE-1, 500, Int.MAX_VALUE))
		assertEquals(0, PublisherScrollMotion.advance(100, 100, -1))
	}
}
