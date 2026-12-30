package org.koitharu.kotatsu.core.ui.menu

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Immutable
import org.koitharu.kotatsu.core.logs.breadcrumb

/**
 * One entry of a menu, a top bar or a selection bar. The lists are built anew every time they are shown,
 * so an entry holds plain values and one that should not be visible is simply left out.
 */
@Immutable
class MenuAction(
	/** Also what TalkBack and the long press tooltip say when only the icon is shown. */
	val title: String,
	@DrawableRes val icon: Int = 0,
	/** Whether it is a button of its own in a top bar. Menus and selection bars ignore it. */
	val inBar: InBar = InBar.NEVER,
	/** Null for an entry that can't be checked. */
	val isChecked: Boolean? = null,
	val isRadio: Boolean = false,
	val isEnabled: Boolean = true,
	/** A greyed out bar button that can still be tapped, to say why. */
	val isDimmed: Boolean = false,
	/** Entries of all providers are sorted by it. */
	val order: Int = 0,
	/** Menus draw a line where it changes. */
	val group: Int = 0,
	/** Shown after the title: null for none, 0 to only keep its space. */
	@DrawableRes val trailingIcon: Int? = null,
	/** Picking it reloads the open menu instead of closing it. */
	val keepOpen: Boolean = false,
	/** Rows of the sub-menu it opens in place, read when it opens. */
	val children: (() -> List<MenuAction>)? = null,
	onClick: () -> Unit = {},
) {

	val onClick: () -> Unit = {
		breadcrumb("Menu") { title }
		onClick()
	}

	enum class InBar {
		ALWAYS,

		/** As long as the screen is wide enough for it, see [maxBarButtons]. */
		IF_ROOM,
		NEVER,
	}
}

/** The entries of several providers as one menu. */
internal fun List<List<MenuAction>>.merged(): List<MenuAction> = flatten().sortedBy { it.order }

/** Which entries are buttons in a bar, and which ones wait behind its 3-dot button. */
internal class BarButtons(val buttons: List<MenuAction>, val overflow: List<MenuAction>)

internal fun List<MenuAction>.splitForTopBar(maxButtons: Int, isSearchOpen: Boolean): BarButtons {
	val required = count { it.inBar == MenuAction.InBar.ALWAYS }
	val requested = count { it.inBar == MenuAction.InBar.IF_ROOM }
	// The open field keeps the place of its button, so nothing moves in or out of the 3-dot menu
	var room = if (isSearchOpen) maxButtons - 1 else maxButtons
	// The 3-dot button needs a place too
	if (required + requested < size || required + requested > room) room--
	room -= required
	val (buttons, overflow) = partition {
		when (it.inBar) {
			MenuAction.InBar.ALWAYS -> true
			MenuAction.InBar.IF_ROOM -> room-- > 0
			MenuAction.InBar.NEVER -> false
		}
	}
	return BarButtons(buttons, overflow)
}

/** Selection bars only have a number on the other side, so they fit [maxButtons] on every screen. */
internal fun List<MenuAction>.splitForSelectionBar(maxButtons: Int = 5): BarButtons {
	// A sub-menu only opens from the 3-dot menu
	val hasOverflow = size > maxButtons || any { it.children != null }
	var room = if (hasOverflow) maxButtons - 1 else maxButtons
	val (buttons, overflow) = partition { it.children == null && room-- > 0 }
	return BarButtons(buttons, overflow)
}

/** Android's own limits for action bars. */
internal fun maxBarButtons(widthDp: Int, heightDp: Int, smallestWidthDp: Int): Int = when {
	smallestWidthDp > 600 || widthDp > 600 -> 5
	widthDp >= 500 || (widthDp > 480 && heightDp > 640) -> 4
	widthDp >= 360 -> 3
	else -> 2
}
