package org.koitharu.kotatsu.reader.ui.upscale

import org.junit.Assert.assertEquals
import org.junit.Test

class PreviewTransformTest {

	/** A 500 x 1000 page in a 1000 x 1000 preview. */
	private fun transform(scale: Float = 4f, centerX: Float = 250f, centerY: Float = 500f) =
		PreviewTransform(500, 1000, 1000, 1000, scale, centerX, centerY)

	private fun PreviewTransform.check(scale: Float, x: Float, y: Float) {
		assertEquals(scale, this.scale, 0.01f)
		assertEquals(x, this.x, 0.01f)
		assertEquals(y, this.y, 0.01f)
	}

	@Test
	fun `starts at the point the reader shows`() {
		transform().check(4f, -500f, -1500f)
		transform(centerX = 0f, centerY = 0f).check(4f, 0f, 0f)
	}

	@Test
	fun `panning stops at the edges of the page`() {
		val transform = transform()
		transform.pan(100f, -50f)
		transform.check(4f, -400f, -1550f)
		transform.pan(9999f, -9999f)
		transform.check(4f, 0f, -3000f)
	}

	@Test
	fun `zooming keeps the point between the fingers`() {
		val transform = transform()
		transform.zoom(2f, 100f, 200f)
		transform.check(8f, -1100f, -3200f)
	}

	@Test
	fun `zoom has limits and a small page is centered`() {
		val transform = transform()
		transform.zoom(100f, 500f, 500f)
		assertEquals(10f, transform.scale, 0.01f)
		transform.zoom(0.001f, 0f, 0f)
		transform.check(0.5f, 375f, 250f)
	}
}
