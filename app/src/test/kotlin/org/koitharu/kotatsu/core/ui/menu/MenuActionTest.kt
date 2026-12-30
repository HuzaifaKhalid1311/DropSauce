package org.koitharu.kotatsu.core.ui.menu

import org.junit.Assert.assertEquals
import org.junit.Test
import org.koitharu.kotatsu.core.ui.menu.MenuAction.InBar

class MenuActionTest {

	private fun action(title: String, inBar: InBar = InBar.NEVER, order: Int = 0, hasChildren: Boolean = false) =
		MenuAction(title, inBar = inBar, order = order, children = if (hasChildren) ({ emptyList() }) else null)

	private fun BarButtons.titles() = buttons.joinToString("") { it.title } to overflow.joinToString("") { it.title }

	@Test
	fun `entries of several providers are sorted and keep their place when equal`() {
		val merged = listOf(
			listOf(action("a", order = 10), action("b")),
			listOf(action("c", order = 5), action("d")),
		).merged()
		assertEquals("bdca", merged.joinToString("") { it.title })
	}

	@Test
	fun `everything stays in the bar when it fits`() {
		val actions = listOf(action("a", InBar.IF_ROOM), action("b", InBar.ALWAYS), action("c", InBar.IF_ROOM))
		assertEquals("abc" to "", actions.splitForTopBar(3, isSearchOpen = false).titles())
	}

	@Test
	fun `the 3-dot button takes a place`() {
		val actions = listOf(
			action("a", InBar.IF_ROOM),
			action("b", InBar.IF_ROOM),
			action("c", InBar.IF_ROOM),
			action("d"),
		)
		assertEquals("ab" to "cd", actions.splitForTopBar(3, isSearchOpen = false).titles())
		assertEquals("abc" to "d", actions.splitForTopBar(4, isSearchOpen = false).titles())
	}

	@Test
	fun `buttons that always show push out the others`() {
		val actions = listOf(action("a", InBar.IF_ROOM), action("b", InBar.ALWAYS), action("c", InBar.ALWAYS))
		assertEquals("bc" to "a", actions.splitForTopBar(2, isSearchOpen = false).titles())
	}

	@Test
	fun `the same buttons stay beside an open search`() {
		val search = action("s", InBar.IF_ROOM)
		val actions = listOf(action("a", InBar.IF_ROOM), action("b"))
		assertEquals("sa" to "b", (listOf(search) + actions).splitForTopBar(3, isSearchOpen = false).titles())
		assertEquals("a" to "b", actions.splitForTopBar(3, isSearchOpen = true).titles())
		assertEquals("s" to "ab", (listOf(search) + actions).splitForTopBar(2, isSearchOpen = false).titles())
		assertEquals("" to "ab", actions.splitForTopBar(2, isSearchOpen = true).titles())
	}

	@Test
	fun `selection bar shows five buttons, or four and the 3-dot button`() {
		val five = "abcde".map { action(it.toString()) }
		assertEquals("abcde" to "", five.splitForSelectionBar().titles())
		assertEquals("abcd" to "ef", (five + action("f")).splitForSelectionBar().titles())
	}

	@Test
	fun `selection bar opens sub-menus from the 3-dot menu`() {
		val actions = listOf(action("a"), action("b", hasChildren = true), action("c"))
		assertEquals("ac" to "b", actions.splitForSelectionBar().titles())
	}

	@Test
	fun `number of buttons follows the screen width`() {
		assertEquals(2, maxBarButtons(widthDp = 340, heightDp = 700, smallestWidthDp = 340))
		assertEquals(3, maxBarButtons(widthDp = 411, heightDp = 900, smallestWidthDp = 411))
		assertEquals(4, maxBarButtons(widthDp = 560, heightDp = 480, smallestWidthDp = 480))
		assertEquals(5, maxBarButtons(widthDp = 900, heightDp = 411, smallestWidthDp = 411))
	}
}
