package org.koitharu.kotatsu.reader.domain

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EdgeDetectorTest {

	private fun margins(pixel: (x: Int, y: Int) -> Int): List<Int>? =
		EdgeDetector.findMargins(IntArray(WIDTH * HEIGHT) { pixel(it % WIDTH, it / WIDTH) }, WIDTH, HEIGHT)?.toList()

	private fun isArt(x: Int, y: Int) = x in 100..699 && y in 150..1049

	private fun assertMargins(actual: List<Int>?) =
		assertArrayEquals(intArrayOf(100, 150, 100, 150), actual?.toIntArray())

	@Test
	fun `light and dark margins are cropped`() {
		assertMargins(margins { x, y -> if (isArt(x, y)) 0 else 255 })
		assertMargins(margins { x, y -> if (isArt(x, y)) 255 else 0 })
	}

	@Test
	fun `specks and faint marks in a margin are ignored`() {
		assertMargins(margins { x, y -> if (isArt(x, y) || x in 10..11 && y == 600) 0 else 255 })
		assertMargins(margins { x, y -> if (isArt(x, y)) 0 else if (x == 20) 230 else 255 })
	}

	@Test
	fun `blank and two-tone pages are left whole`() {
		assertNull(margins { _, _ -> 255 })
		assertNull(margins { _, y -> if (y < 600) 255 else 0 })
		assertNull(margins { _, y -> if (y < 600) 0 else 255 })
		assertNull(margins { x, _ -> if (x < 400) 255 else 0 })
		// a soft edge between the halves would leave a sliver
		assertNull(margins { _, y -> if (y < 600) 255 else if (y < 603) 120 else 0 })
	}

	private companion object {

		const val WIDTH = 800
		const val HEIGHT = 1200
	}
}
