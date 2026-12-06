package org.koitharu.kotatsu.reader.ui.epub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PublisherPageGestureTest {
	@Test fun slowShortDragReturnsToSamePage() {
		assertEquals(0, PublisherPageGesture.direction(-120f, -10f, 1080, 12, 50, false))
	}
	@Test fun flingTurnsPageButTinyMovementDoesNot() {
		assertEquals(1, PublisherPageGesture.direction(-80f, -1500f, 1080, 12, 50, false))
		assertEquals(0, PublisherPageGesture.direction(-8f, -1500f, 1080, 12, 50, false))
	}
	@Test fun slowLongSwipeAndRtl() {
		assertEquals(1, PublisherPageGesture.direction(-400f, -5f, 1080, 12, 50, false))
		assertEquals(-1, PublisherPageGesture.direction(400f, 5f, 1080, 12, 50, false))
		assertEquals(-1, PublisherPageGesture.direction(-400f, -5f, 1080, 12, 50, true))
		assertEquals(1, PublisherPageGesture.direction(400f, 5f, 1080, 12, 50, true))
	}
	@Test fun reversingVelocityDoesNotCommitShortDrag() {
		assertEquals(0, PublisherPageGesture.direction(-80f, 1500f, 1080, 12, 50, false))
	}
	@Test fun durationRespondsToVelocityAndIsBounded() {
		assertTrue(PublisherPageGesture.duration(800, 1080, 8000f) < PublisherPageGesture.duration(800, 1080, 800f))
		assertEquals(90L, PublisherPageGesture.duration(1, 1080, 10000f))
		assertEquals(280L, PublisherPageGesture.duration(1080, 1080, 50f))
		assertEquals(210L, PublisherPageGesture.duration(1080, 1080, 0f))
	}
}
