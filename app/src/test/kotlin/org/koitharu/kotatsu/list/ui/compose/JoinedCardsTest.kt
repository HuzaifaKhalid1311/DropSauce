package org.koitharu.kotatsu.list.ui.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JoinedCardsTest {

	/** 0 1 / 2 3 / 4 4 */
	private fun mask(index: Int, vararg selected: Long) =
		selectionMask(5, index, 2, selected.toSet(), hasWideEnd = true) { it.toLong() }

	private fun bits(vararg cells: Pair<Int, Int>) = cells.fold(0) { mask, (dx, dy) -> mask or selectionBit(dx, dy) }

	@Test
	fun `only an odd last item of two columns is wide`() {
		assertTrue(hasWideEnd(5, 2))
		assertTrue(hasWideEnd(1, 2))
		assertFalse(hasWideEnd(4, 2))
		assertFalse(hasWideEnd(5, 1))
	}

	@Test
	fun `wide item takes both cells of its row`() {
		assertEquals(bits(0 to 0, 1 to 0), mask(4, 4))
		assertEquals(bits(0 to 0, 1 to 0, 1 to -1), mask(4, 3, 4))
		assertEquals(bits(0 to 0, 1 to 0, 0 to -1), mask(4, 2, 4))
	}

	@Test
	fun `both items above touch the wide one`() {
		assertEquals(bits(0 to 0, 0 to 1, 1 to 1), mask(2, 2, 4))
		assertEquals(bits(0 to 0, 0 to 1, -1 to 1), mask(3, 3, 4))
		assertEquals(0, mask(3, 4))
	}
}
