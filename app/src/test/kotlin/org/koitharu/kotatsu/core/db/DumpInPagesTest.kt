package org.koitharu.kotatsu.core.db

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class DumpInPagesTest {

	@Test
	fun `every row is read once, also at the edge of a page`() = runTest {
		for (count in listOf(0, 1, 199, 200, 201, 400, 401)) {
			// Deleted rows leave gaps in the ids
			val table = List(count) { it * 3L + 1L }
			val dumped = dumpInPages({ it }) { lastRowId, limit -> table.filter { it > lastRowId }.take(limit) }
			assertEquals(table, dumped.toList())
		}
	}
}
