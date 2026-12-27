package org.koitharu.kotatsu.list.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.koitharu.kotatsu.core.model.FavouriteCategory
import org.koitharu.kotatsu.core.model.MissingMangaSource
import org.koitharu.kotatsu.parsers.model.MangaTag
import java.time.Instant

class ListFilterOptionTest {

	@Test
	fun everyChipSurvivesARestart() {
		val source = MissingMangaSource("MIHON_123")
		val options = ListFilterOption.Macro.entries +
			ListFilterOption.State.CYCLE.map { ListFilterOption.State(it) } +
			ListFilterOption.ContentKind.CYCLE.map { ListFilterOption.ContentKind(it) } +
			listOf(
				ListFilterOption.Downloaded,
				ListFilterOption.Unread,
				ListFilterOption.SFW,
				ListFilterOption.NOT_FAVORITE,
				ListFilterOption.NOT_COMPLETED,
				ListFilterOption.Source(source),
				ListFilterOption.Tag(MangaTag("Slice: of | Life", "tag:key", source)),
			)
		for (option in options) {
			assertEquals(option, ListFilterOption.fromStorageKey(option.storageKey))
		}
		assertEquals(options.size, options.distinctBy { it.storageKey }.size)
	}

	@Test
	fun categoryIsMatchedByIdAfterBeingRenamed() {
		val option = ListFilterOption.Favorite(
			FavouriteCategory(7, "Reading", 1, ListSortOrder.NEWEST, Instant.now(), true, false, true),
		)
		val restored = ListFilterOption.fromStorageKey(option.storageKey) as ListFilterOption.Favorite
		assertEquals(7, restored.category.id)
		assertEquals(option.storageKey, restored.storageKey)
	}

	@Test
	fun unknownKeysAreIgnored() {
		for (key in listOf("", "GONE", "_state:null", "_state:GONE", "_favcat:x", "_tag:broken")) {
			assertNull(ListFilterOption.fromStorageKey(key))
		}
	}
}
