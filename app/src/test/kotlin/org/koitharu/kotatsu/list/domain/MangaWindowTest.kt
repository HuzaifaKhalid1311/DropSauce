package org.koitharu.kotatsu.list.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MangaWindowTest {
	@Test
	fun distantJumpAndReturn() {
		val initial = MangaWindow(retained = setOf(7L))
		val far = initial.move(5000, 5011)
		assertFalse(0 in far.range)
		assertTrue(5000 in far.range && 5011 in far.range)
		assertTrue(far.range.count() <= 96)
		assertEquals(initial, far.move(0, 10))
		assertEquals(initial.retained, far.retained)
	}

	@Test
	fun visibleRowsAndPrefetchFitEvenOnLargeGrids() {
		for (first in 0..99) for (count in listOf(1, 12, 24, 65, 120)) {
			val last = first + count - 1
			val range = MangaWindow().move(first, last).range
			assertTrue(range.first >= 0)
			assertTrue(maxOf(0, first - 24) in range)
			assertTrue(last + 24 in range)
			assertTrue(range.count() <= count + 94)
		}
	}
}
