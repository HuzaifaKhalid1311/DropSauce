package org.koitharu.kotatsu.core.ui.list

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** Headers are 40 high; the rows of the two sections (100 each) are 10 per section. */
class PinnedHeaderStateTest {

	private val scroll = mutableIntStateOf(0)
	private var sections by mutableStateOf(
		listOf(PinnedSection(1), PinnedSection(12, topGap = 10.dp), PinnedSection(23, hasHeader = false)),
	)

	// 0 = chips (50), 1 = header, 2..11 rows, 12 = header (10 gap), 13..22 rows, 23 = spacer, 24.. rows
	private val heights = IntArray(40) { if (it == 0) 50 else if (it == 1) 40 else if (it == 12) 50 else 100 }

	private fun top(index: Int) = heights.take(index).sum() - scroll.intValue

	private val state = PinnedHeaderState(
		scrollState = ScrollableState { it },
		density = Density(1f),
		allSections = { sections },
		firstVisibleIndex = { heights.indices.first { top(it) + heights[it] > 0 } },
		contentTop = { 0 },
		firstCard = { 2 },
		itemTop = { index -> top(index).takeIf { it + heights[index] > 0 && it < 800 } },
	).apply { headerHeightPx = 40 }

	private fun assertAt(scrollTo: Int, index: Int, headerTop: Int, clipTop: Int) {
		scroll.intValue = scrollTo
		assertEquals("at $scrollTo", Triple(index, headerTop, clipTop), Triple(state.index, state.headerTop, state.clipTop))
	}

	@Test
	fun staysInPlaceUntilTheNextOneTakesOver() {
		assertAt(0, -1, 0, 0)
		assertAt(49, -1, 0, 0)
		assertAt(50, 1, 0, 40)
		assertAt(700, 1, 0, 40)
		// The second header's text starts at 1100. Once it touches the first one it takes over, and the
		// list starts below the list's own copy of it.
		assertAt(1060, 1, 0, 40)
		assertAt(1061, 12, 0, 79)
		assertAt(1099, 12, 0, 41)
		assertAt(1100, 12, 0, 40)
		// Ends where the nameless part starts (2140).
		assertAt(2130, 12, -30, 10)
		assertAt(2140, -1, 0, 0)
		assertAt(2600, -1, 0, 0)
	}

	@Test
	fun staysBelowTheStatusBar() {
		state.coveredPx = 30
		assertAt(0, -1, 0, 10)
		assertAt(10, -1, 0, 20)
		assertAt(20, 1, 30, 70)
		assertAt(1030, 1, 30, 70)
		assertAt(1060, 12, 30, 80)
		assertAt(1070, 12, 30, 70)
		assertAt(2110, -1, 0, 30)
		assertAt(2130, -1, 0, 10)
		assertAt(2140, -1, 0, 0)
	}

	@Test
	fun foldedSectionsScrollUnderThePinnedHeader() {
		sections = listOf(PinnedSection(1), PinnedSection(12, topGap = 10.dp, isFolded = true), PinnedSection(14))
		assertAt(1090, 1, 0, 40)
		assertAt(1150, 1, 0, 40)
		assertAt(1201, 14, 0, 79)
		// Folding goes to right below the header that takes its place.
		scroll.intValue = heights.take(12).sum() + state.foldedScrollOffsetFor(12)
		assertEquals(1, state.index)
		assertEquals(40, top(12))
		// Nothing pinned before it: nothing is cut, and it stays at the top itself.
		sections = listOf(PinnedSection(1, isFolded = true), PinnedSection(12, topGap = 10.dp, isFolded = true))
		assertAt(1060, -1, 0, 0)
		scroll.intValue = heights.take(12).sum() + state.foldedScrollOffsetFor(12)
		assertEquals(0, top(12) + 10)
	}

	@Test
	fun scrollbarStartsAtTheFirstCardThenBelowTheHeader() {
		fun tops(scrollTo: Int): Pair<Int, Int> {
			scroll.intValue = scrollTo
			return state.scrollbarTop to state.chipsBottom
		}
		assertEquals(90 to 50, tops(0))
		assertEquals(60 to 20, tops(30))
		assertEquals(40 to 0, tops(50))
		// Holds still while one header takes over from the other, and only goes up where none follows.
		assertEquals(40 to 0, tops(1080))
		assertEquals(40 to 0, tops(1100))
		assertEquals(10 to 0, tops(2130))
		assertEquals(0 to 0, tops(2140))
	}

	@Test
	fun titleRollsTheWayTheListMoves() {
		fun roll(scrollTo: Int, last: HeaderRoll): HeaderRoll {
			scroll.intValue = scrollTo
			return state.nextRoll(last, state.index)
		}
		fun assertRoll(from: Int, to: Int, startOffset: Int, roll: HeaderRoll) =
			assertEquals(Triple(from, to, startOffset), Triple(roll.from, roll.to, roll.startOffset))

		val first = roll(50, HeaderRoll(-1))
		assertRoll(-1, 1, 0, first)
		// Continues from where the second header is in the list, or fades in if it was skipped.
		assertRoll(1, 12, 39, roll(1061, first))
		val skipped = roll(1400, first)
		assertRoll(1, 12, 20, skipped)
		assertEquals(0f, skipped.startAlpha)
		// A running one is left to finish.
		assertSame(skipped, roll(700, skipped))
		skipped.isRunning = false
		assertRoll(-1, 1, 0, roll(700, skipped))
		assertRoll(12, 1, -20, roll(900, HeaderRoll(12, ordinal = 1)))
		// Rows added above the pinned section move its index, not its title.
		assertRoll(-1, 12, 0, roll(1400, HeaderRoll(11, ordinal = 1)))
	}

	@Test
	fun scrollOffsetPutsTheHeaderWhereItIsPinned() {
		state.coveredPx = 30
		scroll.intValue = heights.take(12).sum() + state.scrollOffsetFor(12)
		assertEquals(12, state.index)
		assertEquals(30, state.headerTop)
		assertEquals(30, top(12) + 10)
	}
}
