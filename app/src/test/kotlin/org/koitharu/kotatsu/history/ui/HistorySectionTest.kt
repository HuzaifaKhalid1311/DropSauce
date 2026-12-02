package org.koitharu.kotatsu.history.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class HistorySectionTest {

	private val utc = ZoneOffset.UTC

	@Test
	fun `date sections split today, yesterday, week, this month and older months monotonically`() {
		val today = LocalDate.of(2026, 5, 20)
		val resolver = HistorySectionResolver(today, utc)

		fun at(year: Int, month: Int, day: Int) =
			LocalDate.of(year, month, day).atTime(12, 0).toInstant(utc).toEpochMilli()

		assertEquals("today", resolver.resolve(at(2026, 5, 25))) // future clock skew stays in today
		assertEquals("today", resolver.resolve(at(2026, 5, 20)))
		assertEquals("yesterday", resolver.resolve(at(2026, 5, 19)))
		assertEquals("week", resolver.resolve(at(2026, 5, 14)))
		assertEquals("month", resolver.resolve(at(2026, 5, 13)))
		assertEquals("m:2026-04", resolver.resolve(at(2026, 4, 30)))
		assertEquals("unknown", resolver.resolve(0L))
	}

	@Test
	fun `early month skips this-month bucket when last 7 days already crosses into previous month`() {
		val today = LocalDate.of(2026, 5, 3)
		val resolver = HistorySectionResolver(today, utc)

		fun at(month: Int, day: Int) =
			LocalDate.of(2026, month, day).atTime(12, 0).toInstant(utc).toEpochMilli()

		assertEquals("week", resolver.resolve(at(4, 28)))
		assertEquals("m:2026-04", resolver.resolve(at(4, 25)))
	}

	@Test
	fun `section is fully loaded only when count is exact and all ids are present`() {
		val base = HistorySection(
			key = "today",
			count = 4,
			isCountExact = true,
			isCollapsed = false,
			itemIds = listOf(1L, 2L, 3L, 4L),
			previews = emptyList(),
		)
		assertTrue(base.isFullyLoaded)
		assertFalse(base.copy(itemIds = listOf(1L, 2L)).isFullyLoaded)
		assertFalse(base.copy(isCountExact = false).isFullyLoaded)
	}
}
