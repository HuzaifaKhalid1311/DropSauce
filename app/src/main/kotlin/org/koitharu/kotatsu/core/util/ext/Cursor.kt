package org.koitharu.kotatsu.core.util.ext

import android.database.Cursor
import androidx.collection.ArraySet

inline fun <T> Cursor.map(mapper: (Cursor) -> T): List<T> = mapTo(ArrayList(count), mapper)

inline fun <T> Cursor.mapToSet(mapper: (Cursor) -> T): Set<T> = mapTo(ArraySet(count), mapper)

inline fun <T, C: MutableCollection<in T>> Cursor.mapTo(destination: C, mapper: (Cursor) -> T): C = use { c ->
	if (c.moveToFirst()) {
		do {
			destination.add(mapper(c))
		} while (c.moveToNext())
	}
	destination
}

