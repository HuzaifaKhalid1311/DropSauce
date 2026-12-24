package org.koitharu.kotatsu.lnreader

import org.junit.Assert.assertEquals
import org.junit.Test
import org.koitharu.kotatsu.lnreader.model.parseReleaseTime
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime

class ReleaseTimeTest {

	private val now = ZonedDateTime.of(2026, 12, 24, 12, 0, 0, 0, ZoneOffset.UTC)

	private fun assertRead(expected: String, value: String) =
		assertEquals(value, Instant.parse(expected).toEpochMilli(), parseReleaseTime(value, now))

	@Test
	fun `dates plugins send are read`() {
		assertRead("2026-01-02T00:00:00Z", "2026-01-02")
		assertRead("2026-01-02T00:00:00Z", "January 2, 2026")
		assertRead("2026-01-02T00:00:00Z", " Jan 2, 2026 ")
		assertRead("2026-01-02T00:00:00Z", "2 January 2026")
		assertRead("2026-01-02T03:04:05Z", "2026-01-02T03:04:05.000Z")
		assertRead("2026-01-02T01:04:05Z", "2026-01-02T03:04:05+02:00")
		assertRead("2026-01-02T03:04:00Z", "2026-01-02 03:04")
		assertRead("2026-12-21T12:00:00Z", "3 days ago")
		assertRead("2026-12-24T11:00:00Z", "an hour ago")
		assertRead("2026-10-24T12:00:00Z", "Updated 2 Months ago")
		assertRead("2026-01-02T00:00:00Z", "1767312000")
		assertRead("2026-01-02T00:00:00Z", "1767312000000")
	}

	@Test
	fun `anything else is unknown`() {
		for (value in listOf("", "null", "yesterday-ish", "Глава 5", "0")) {
			assertEquals(value, 0L, parseReleaseTime(value, now))
		}
	}
}
