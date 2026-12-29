package org.koitharu.kotatsu.settings.compose

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.core.ui.list.LocalScrollSections
import org.koitharu.kotatsu.core.ui.list.PinnedHeader
import org.koitharu.kotatsu.core.ui.list.ScrollSections
import org.koitharu.kotatsu.core.ui.list.clipBelowPinnedHeader
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.ui.list.rememberPinnedHeaderState
import org.koitharu.kotatsu.settings.SettingsActivity

/**
 * Window-Y based scroll request used by settings-search highlighting. The scaffold provides an
 * implementation; a highlighted [SettingsItem] passes its own window Y so the scaffold scrolls it
 * comfortably into view. (We do NOT use bringIntoViewRequester — it proved unreliable here.)
 */
val LocalSettingsHighlightScroll = compositionLocalOf<(Float) -> Unit> { {} }

private val ContentTop = 8.dp
private val ContentBottom = 24.dp

/**
 * Top-level container for every redesigned settings screen.
 *
 * Uses a plain scrolling [Column] (not a LazyColumn) so EVERY row is composed and laid out even
 * when off-screen — that is what lets settings-search reliably scroll to and highlight an option
 * anywhere on the page. Settings screens are short enough that non-lazy composition is fine.
 */
@Composable
fun SettingsScaffold(
	modifier: Modifier = Modifier,
	content: SettingsListScope.() -> Unit,
) {
	val scope = SettingsListScope()
	scope.content()

	val scrollState = rememberScrollState()
	val activity = LocalContext.current.findSettingsActivity()
	LaunchedEffect(activity, scrollState) {
		activity?.onPageShown(isScrolled = scrollState.value > 0)
	}
	val coroutineScope = rememberCoroutineScope()
	val viewportTop = remember { mutableFloatStateOf(0f) }
	val viewportHeight = remember { mutableIntStateOf(0) }
	val scrollTo = remember(scrollState, coroutineScope) {
		{ windowY: Float ->
			val bias = viewportHeight.intValue * 0.28f
			val target = (scrollState.value + (windowY - viewportTop.floatValue) - bias)
				.toInt()
				.coerceIn(0, scrollState.maxValue)
			coroutineScope.launch { scrollState.animateScrollTo(target) }
			Unit
		}
	}

	val sections = remember { ScrollSections() }
	val pinnedHeader = rememberPinnedHeaderState(scrollState, sections, ContentTop, SettingsTitleTopGap)

	Box(
		modifier = modifier
			.fillMaxSize()
			.nestedScroll(rememberNestedScrollInteropConnection())
			.onGloballyPositioned {
				viewportTop.floatValue = it.positionInWindow().y
				viewportHeight.intValue = it.size.height
			},
	) {
		CompositionLocalProvider(
			LocalSettingsHighlightScroll provides scrollTo,
			LocalScrollSections provides sections,
		) {
			Column(
				modifier = Modifier
					.fillMaxSize()
					// Rounded top so content scrolling under the app bar is cut with the same
					// radius as the setting cards instead of a flat line.
					.clipBelowPinnedHeader(pinnedHeader, radius = 24.dp, ListMarginStart, ListMarginEnd)
					.verticalScroll(scrollState)
					.then(sections.content)
					.padding(start = ListMarginStart, end = ListMarginEnd, top = ContentTop, bottom = ContentBottom),
			) {
				scope.items.forEach { item ->
					Box(Modifier.fillMaxWidth()) { item() }
				}
			}
		}
		PinnedHeader(pinnedHeader, Modifier.padding(start = ListMarginStart, end = ListMarginEnd)) { index ->
			sections.sorted.getOrNull(index)?.let { SettingsGroupTitle(it.title, Modifier.fillMaxWidth(), topPadding = 8.dp) }
		}
	}
}

private tailrec fun Context.findSettingsActivity(): SettingsActivity? = when (this) {
	is SettingsActivity -> this
	is ContextWrapper -> baseContext.findSettingsActivity()
	else -> null
}

/** Minimal builder mirroring the old `LazyListScope.item { }` call sites used across screens. */
class SettingsListScope {
	internal val items = mutableListOf<@Composable () -> Unit>()
	fun item(content: @Composable () -> Unit) {
		items += content
	}

	/** Space between two groups, or a bigger one at the end of the page. */
	fun gap(height: Dp = 8.dp) = item { Spacer(Modifier.height(height)) }
}
