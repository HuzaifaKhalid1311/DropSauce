package org.koitharu.kotatsu.favourites.ui.list

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.core.model.LocalMangaSource
import org.koitharu.kotatsu.favourites.ui.container.FavouriteTabModel
import org.koitharu.kotatsu.favourites.ui.container.FavouritesDragController
import org.koitharu.kotatsu.favourites.ui.container.TabStripLiveGeometry
import org.koitharu.kotatsu.list.ui.model.ListHeader
import org.koitharu.kotatsu.list.ui.model.LoadingFooter
import org.koitharu.kotatsu.list.ui.model.MangaGridModel
import org.koitharu.kotatsu.parsers.model.Manga

class FavouritesPagePartitionTest {

	private fun dummyManga(id: Long, title: String = "Manga $id") = Manga(
		id = id,
		title = title,
		altTitles = emptySet(),
		url = "/manga/$id",
		publicUrl = "https://example.com/$id",
		rating = -1f,
		contentRating = null,
		coverUrl = null,
		tags = emptySet(),
		state = null,
		authors = emptySet(),
		source = LocalMangaSource,
	)

	private fun dummyGridModel(id: Long) = MangaGridModel(
		manga = dummyManga(id),
		override = null,
		counter = 0,
		progress = null,
		isFavorite = false,
		isSaved = false,
	)

	@Test
	fun partitionPinnedFavourites_preservesPinOrderDeduplicatesAndSeparatesUnpinned() {
		val models = listOf(dummyGridModel(1), dummyGridModel(2), dummyGridModel(3), dummyGridModel(4))
		// Duplicate 4L in prefs must not emit a duplicate item / LazyGrid key.
		val (pinned, regular) = partitionPinnedFavourites(models, pinnedIds = listOf(4L, 2L, 4L, 99L))

		assertEquals(listOf(4L, 2L), pinned.map { it.id })
		assertTrue(pinned.all { (it as MangaGridModel).isPinned })
		assertEquals(listOf(1L, 3L), regular.map { it.id })
		assertTrue(regular.none { (it as MangaGridModel).isPinned })
	}

	@Test
	fun partitionPinnedFavourites_noPinsLeavesAllRegular() {
		val models = listOf(dummyGridModel(1), dummyGridModel(2))
		val (pinned, regular) = partitionPinnedFavourites(models, pinnedIds = emptyList())

		assertTrue(pinned.isEmpty())
		assertEquals(listOf(1L, 2L), regular.map { it.id })
	}

	@Test
	fun toPageState_keepsGroupsAndFooter() {
		val state = listOf(
			ListHeader("History"),
			dummyGridModel(1),
			dummyGridModel(2),
			ListHeader("Reading"),
			dummyGridModel(1),
			LoadingFooter(),
		).toPageState()

		assertFalse(state.isLoading)
		assertEquals(listOf(1L, 2L, 1L), state.regular.map { it.id })
		assertEquals(setOf(0, 2), state.headers.keys)
		assertEquals(LoadingFooter(), state.footer)
	}

	@Test
	fun dragController_rejectsAllAndSource_tracksLiveGeometryAndRefreshHover() {
		val controller = FavouritesDragController()
		val allTab = FavouriteTabModel(0L, null)
		val readingTab = FavouriteTabModel(1L, "Reading")
		val completedTab = FavouriteTabModel(2L, "Completed")
		val droppedTab = FavouriteTabModel(3L, "Dropped")
		controller.updateTabs(listOf(allTab, readingTab, completedTab, droppedTab))

		var scrollShift = 0f
		controller.setGeometryProvider {
			TabStripLiveGeometry(
				stripWindowBounds = Rect(0f, 100f, 400f, 150f),
				tabWindowBounds = mapOf(
					0L to Rect(0f - scrollShift, 100f, 120f - scrollShift, 150f),
					1L to Rect(120f - scrollShift, 100f, 240f - scrollShift, 150f),
					2L to Rect(240f - scrollShift, 100f, 380f - scrollShift, 150f),
					3L to Rect(380f - scrollShift, 100f, 520f - scrollShift, 150f),
				),
			)
		}

		val lead = dummyGridModel(10)
		assertTrue(
			controller.startDrag(
				fromCategoryId = 1L,
				lead = lead,
				selectedManga = setOf(lead.manga),
				windowPosition = Offset(200f, 300f),
			),
		)

		// Hovering over "All" or source category (1L) yields no target.
		assertNull(controller.updateDrag(Offset(60f, 125f)))
		assertNull(controller.hoveredTab)
		assertNull(controller.updateDrag(Offset(180f, 125f)))
		assertNull(controller.hoveredTab)

		// Hovering over category 2L selects it and exposes its live window bounds for pill anchoring.
		val entered = controller.updateDrag(Offset(350f, 125f))
		assertEquals(2L, entered?.id)
		assertEquals(2L, controller.hoveredTab?.id)
		assertEquals(Rect(240f, 100f, 380f, 150f), controller.liveHoveredTabBounds())

		// Simulate tab strip auto-scrolling left by 100px while finger stays stationary at x=350.
		scrollShift = 100f
		val afterScroll = controller.refreshHover()
		assertEquals(3L, afterScroll?.id)
		assertEquals(3L, controller.hoveredTab?.id)
		assertEquals(Rect(280f, 100f, 420f, 150f), controller.liveHoveredTabBounds())

		val result = controller.finishDrag()
		assertNotNull(result)
		assertEquals(1L, result?.sourceCategoryId)
		assertEquals(3L, result?.targetTab?.id)
		assertFalse(controller.isDragging)
	}

	@Test
	fun dragController_capsPreviewCoversAtThreeWithLeadFirst() {
		val controller = FavouritesDragController()
		controller.updateTabs(
			listOf(
				FavouriteTabModel(1L, "Reading"),
				FavouriteTabModel(2L, "Completed"),
			),
		)
		val lead = dummyGridModel(30)
		val selected = linkedSetOf(
			dummyManga(10),
			dummyManga(20),
			lead.manga,
			dummyManga(40),
			dummyManga(50),
		)

		assertTrue(
			controller.startDrag(
				fromCategoryId = 1L,
				lead = lead,
				selectedManga = selected,
				windowPosition = Offset(100f, 200f),
			),
		)
		assertEquals(listOf(30L, 10L, 20L), controller.previewCovers.map { it.id })
		assertEquals(5, controller.draggedManga.size)

		controller.cancelDrag()
		assertTrue(controller.previewCovers.isEmpty())
	}
}
