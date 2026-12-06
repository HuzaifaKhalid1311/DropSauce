package org.koitharu.kotatsu.reader.ui.epub

import org.junit.Assert.*
import org.junit.Test

class PublisherZoomGeometryTest {
	@Test fun residualScaleFromDeviceLogIsNotAReset() {
		assertFalse(PublisherZoomGeometry.isUnit(1.010919213294983))
		assertFalse(PublisherZoomGeometry.isUnit(1.0145183801651))
		assertFalse(PublisherZoomGeometry.reached(1.010919213294983,1f))
		assertFalse(PublisherZoomGeometry.reached(1.0145183801651,1f))
		assertTrue(PublisherZoomGeometry.isUnit(1.0))
		assertFalse(PublisherZoomGeometry.isUnit(Double.NaN))
		assertEquals(.5f,PublisherZoomGeometry.requestFactor(1.0145183801651,1f),0f)
	}
	@Test fun logicalPagesDoNotFollowZoomedNativeRange() {
		val baseline = PublisherLogicalPages.capture(175*1080,1080)
		assertEquals(176,baseline.count)
		assertEquals(132840,baseline.offset(123))
		assertEquals(123,baseline.index(132840))
		val residual = (baseline.maxOffset*1.0145183801651+1080*.0145183801651).toInt()
		assertTrue(PublisherPageGeometry.count(residual,1080)>baseline.count)
		assertFalse(PublisherZoomGeometry.rangeRestored(residual,baseline.maxOffset))
		val recovered = PublisherLogicalPages.fromLayout(176,residual,1080)
		assertEquals(baseline,recovered)
		assertEquals(176,baseline.count)
		assertEquals(132840,baseline.offset(123))
	}
	@Test fun validNonUnitTargetsAllowSmallCompositorRounding() {
		assertTrue(PublisherZoomGeometry.reached(2.4870660305023193,2.5f))
		assertTrue(PublisherZoomGeometry.reached(2.5,2.5f))
		assertFalse(PublisherZoomGeometry.reached(1.0,2.5f))
		assertEquals(2f,PublisherZoomGeometry.requestFactor(1.0,2f),.0001f)
		assertEquals(1.25f,PublisherZoomGeometry.requestFactor(2.0,2.5f),.0001f)
	}
	@Test fun panUsesActualScaleWithoutChangingLogicalPage() {
		val pages = PublisherLogicalPages.capture(175*1080,1080)
		val x = PublisherZoomGeometry.panOffset(pages.offset(123),2.5,-1000f,2.5f,500000)
		assertEquals(333100,x)
		assertEquals(123,pages.index(pages.offset(123)))
		assertEquals(0,PublisherZoomGeometry.panOffset(0,2.5,1000f,2.5f,500000))
		assertEquals(100,PublisherZoomGeometry.panOffset(1000,2.5,-1000f,2.5f,100))
	}
	@Test fun rangeVerificationRetainsDevicePixelRounding() {
		val baseline = PublisherLogicalPages.capture(175*1080+2,1080)
		assertEquals(176,baseline.count)
		assertEquals(189002,baseline.offset(175))
		assertTrue(PublisherZoomGeometry.rangeRestored(189004,baseline.maxOffset))
		assertFalse(PublisherZoomGeometry.rangeRestored(189006,baseline.maxOffset))
	}

	@Test fun magnifiedPageCannotPanIntoOtherColumns() {
		val pages = PublisherLogicalPages.capture(17280,1080)
		assertEquals(4320..5400,PublisherZoomGeometry.pagePanBounds(pages,2,1080,35640,1080))
		assertEquals(5400..7020,PublisherZoomGeometry.pagePanBounds(pages,2,1080,44820,1080))
		val bounds = PublisherZoomGeometry.pagePanBounds(pages,2,1080,35640,1080)
		assertEquals(5400,34450.coerceIn(bounds.first,bounds.last))
		assertEquals(4320,0.coerceIn(bounds.first,bounds.last))
		assertEquals(5000,5000.coerceIn(bounds.first,bounds.last))
	}

	@Test fun pagePanBoundsCoverFirstLastAndSinglePage() {
		val pages = PublisherLogicalPages.capture(17280,1080)
		assertEquals(0..1080,PublisherZoomGeometry.pagePanBounds(pages,0,1080,35640,1080))
		assertEquals(34560..35640,PublisherZoomGeometry.pagePanBounds(pages,16,1080,35640,1080))
		assertEquals(2160..2160,PublisherZoomGeometry.pagePanBounds(pages,2,1080,17280,1080))
		assertEquals(0..1620,PublisherZoomGeometry.pagePanBounds(PublisherLogicalPages.capture(0,1080),0,1080,1620,1080))
		assertEquals(0..0,PublisherZoomGeometry.pagePanBounds(pages,2,0,35640,1080))
	}

	@Test fun pagePanBoundsFollowIntermediateScaleAndNativeRounding() {
		val pages = PublisherLogicalPages.capture(189002,1080)
		val unit = PublisherZoomGeometry.pagePanBounds(pages,123,1080,189002,1080)
		assertTrue(unit.first <= unit.last)
		assertEquals(pages.offset(123),unit.first)
		val zoomed = PublisherZoomGeometry.pagePanBounds(pages,123,1080,284043,1080)
		assertTrue(zoomed.first > unit.first)
		assertTrue(zoomed.last >= zoomed.first)
		assertTrue(zoomed.last <= 284043)
	}
}
