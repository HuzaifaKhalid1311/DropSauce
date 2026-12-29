package org.koitharu.kotatsu.core.db

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive

private const val DUMP_PAGE_SIZE = 200

/**
 * Reads a whole table for a backup, a page at a time. [findAfter] returns up to `limit` rows whose [rowId] is above
 * the given one, in that order.
 */
fun <T> dumpInPages(rowId: (T) -> Long, findAfter: suspend (lastRowId: Long, limit: Int) -> List<T>): Flow<T> = flow {
	var lastRowId = 0L
	while (currentCoroutineContext().isActive) {
		val rows = findAfter(lastRowId, DUMP_PAGE_SIZE)
		for (row in rows) {
			emit(row)
		}
		if (rows.size < DUMP_PAGE_SIZE) {
			break
		}
		lastRowId = rowId(rows.last())
	}
}
