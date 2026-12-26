package org.koitharu.kotatsu.core.ui.list

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced

/**
 * Titles of a plain scrolling column and where they are, for its pinned header and scrollbar label.
 * Provide it as [LocalScrollSections], put [content] right after `verticalScroll` and [scrollSection] on titles.
 */
@Stable
class ScrollSections {
	private var contentCoordinates: LayoutCoordinates? = null
	private val sections = mutableStateMapOf<Any, Section>()
	val sorted by derivedStateOf { sections.values.sortedBy { it.top } }

	val content = Modifier.onPlaced { contentCoordinates = it }

	/** Title of what is [y] px below the top of the content. */
	fun titleAt(y: Int): String? = sorted.lastOrNull { it.top <= y }?.title

	internal fun place(key: Any, title: String, coordinates: LayoutCoordinates) {
		val content = contentCoordinates?.takeIf { it.isAttached } ?: return
		val top = content.localPositionOf(coordinates, Offset.Zero).y
		val section = Section(title, top, top + coordinates.size.height)
		if (sections[key] != section) sections[key] = section
	}

	internal fun remove(key: Any) {
		sections.remove(key)
	}

	/** [bottom] is that of the title itself, not of everything below it. */
	data class Section(val title: String, val top: Float, val bottom: Float)
}

val LocalScrollSections = staticCompositionLocalOf<ScrollSections?> { null }

/** Marks the start of the part of the page called [title]; does nothing outside of [sections]. */
@Composable
fun Modifier.scrollSection(title: String, sections: ScrollSections? = LocalScrollSections.current): Modifier {
	if (sections == null) return this
	val key = remember { Any() }
	DisposableEffect(sections, key) {
		onDispose { sections.remove(key) }
	}
	return onGloballyPositioned { sections.place(key, title, it) }
}
