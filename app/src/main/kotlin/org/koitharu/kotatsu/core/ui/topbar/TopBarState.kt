package org.koitharu.kotatsu.core.ui.topbar

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.ui.menu.merged
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.appcompat.R as appcompatR

private val DecelerateEasing = Easing { 1f - (1f - it) * (1f - it) }

/**
 * What the top bar of a screen shows and how far it is collapsed. [TopBar] draws it.
 *
 * It is moved either by Compose content ([TopBarPage]) or by an `AppBarLayout` ([showTopBar]).
 */
@Stable
class TopBarState(
	title: String = "",
	@DrawableRes val navigationIcon: Int = R.drawable.ic_arrow_back,
	/** With the big title below the buttons, that moves up between them when the page is scrolled. */
	val isCollapsing: Boolean = true,
	val titleStyle: TopBarTitleStyle = TopBarTitleStyle.FIT,
	val onNavigateUp: () -> Unit = {},
) {

	var title by mutableStateOf(title)

	/** Gives way to [title] early on as [titleProgress] goes from 0 to 1. */
	var previousTitle by mutableStateOf<String?>(null)
	var titleProgress by mutableFloatStateOf(1f)

	/** Adds a search button that swaps the bar's buttons for a text field. */
	var search by mutableStateOf<TopBarSearch?>(null)
	internal var onSearchOpenChanged: (Boolean) -> Unit = {}

	/** Anything after the buttons, at the end of the bar. */
	var endContent by mutableStateOf<(@Composable () -> Unit)?>(null)

	/** Shares the space of the big title, like the buttons beside it on a source's page. Gone once the bar collapses. */
	var expandedContent by mutableStateOf<(@Composable BoxScope.() -> Unit)?>(null)

	/** Room that [expandedContent] needs at the end of the bar, beside the big title. Set it while measuring. */
	var titleEndMargin by mutableStateOf(TitleMargin)

	/** Pixels that [expandedContent] needs right after the big title, with the gap before it. Set it while measuring. */
	var titleTrailingWidth by mutableIntStateOf(0)

	/** 0 as long as that fits, otherwise the height of a line below the big title for it. */
	var titleBottomSpace by mutableStateOf(0.dp)
		internal set

	/** From the start of the bar to the end of the big title's last line, in pixels. */
	var titleEnd by mutableIntStateOf(0)
		internal set

	/** What the bar keeps clear for the system bars. Stays empty inside an AppBarLayout, which has its own padding. */
	var insets by mutableStateOf(Insets.NONE)

	// region Buttons

	private class ActionsEntry(val owner: LifecycleOwner, val minState: Lifecycle.State, val provider: () -> List<MenuAction>)

	private val entries = mutableStateListOf<ActionsEntry>()
	private var version by mutableIntStateOf(0)

	/** All the entries of the screen as it is now: the buttons and what's in the 3-dot menu. */
	val actions: List<MenuAction> by derivedStateOf {
		version // the lifecycles and whatever the providers read aren't Compose states
		readActions()
	}

	internal var overflowOpener: (() -> Unit)? = null

	/**
	 * Adds the entries of [provider] while [owner] is at least in [minState]. It is read again after [invalidate],
	 * when a Compose state it reads changes, and every time the 3-dot menu opens.
	 */
	fun addActions(
		owner: LifecycleOwner,
		minState: Lifecycle.State = Lifecycle.State.CREATED,
		provider: () -> List<MenuAction>,
	) {
		val entry = ActionsEntry(owner, minState, provider)
		entries += entry
		owner.lifecycle.addObserver(
			LifecycleEventObserver { _, event ->
				if (event == Lifecycle.Event.ON_DESTROY) entries -= entry
				invalidate()
			},
		)
	}

	/** Something the entries depend on has changed. */
	fun invalidate() {
		version++
	}

	/** Reads the entries right now, for a menu that is about to open. */
	internal fun readActions(): List<MenuAction> {
		val search = search?.takeIf { it.isAvailable() }
		return buildList {
			if (search != null && !search.isOpen) add(listOf(search.toAction()))
			entries.forEach { if (it.owner.lifecycle.currentState.isAtLeast(it.minState)) add(it.provider()) }
		}.merged()
	}

	/** For the menu key of keyboards and old phones. */
	val hasOverflow: Boolean
		get() = overflowOpener != null

	fun openOverflow() {
		overflowOpener?.invoke()
	}

	// endregion

	// region Collapsing

	private var rawOffset by mutableFloatStateOf(0f)

	/** How far the bar can move up. Known once it is laid out. */
	var range by mutableIntStateOf(0)
		internal set

	internal var expandedHeight = 1

	/** How far the bar has moved up in pixels, from 0 (expanded) to -[range]. Read it when placing or drawing. */
	val offset: Float
		get() = rawOffset.coerceIn(-range.toFloat(), 0f)

	/** 0 for the big title below the buttons, 1 for the small one between them. */
	val fraction: Float
		get() = if (range > 0) -offset / range else 1f

	/** Whether the title is closer to the buttons than to its own place. */
	val isCollapsed: Boolean
		get() = fraction > 0.5f

	internal var scope: CoroutineScope? = null

	/** Moves the bar by [delta] pixels and returns how much of it was possible. */
	internal fun scrollBy(delta: Float): Float {
		val old = offset
		moveTo(old + delta)
		return offset - old
	}

	internal fun moveTo(offset: Float) {
		// A collapsed bar stays collapsed when a longer title makes it taller
		rawOffset = if (range > 0 && offset <= -range) Float.NEGATIVE_INFINITY else offset.coerceAtMost(0f)
	}

	/** On a [TopBarPage] only: with an AppBarLayout use its own `setExpanded`. */
	fun setExpanded(isExpanded: Boolean, isAnimated: Boolean) {
		val scope = scope
		if (isAnimated && scope != null) {
			scope.launch { animateTo(isExpanded) }
		} else {
			rawOffset = if (isExpanded) 0f else Float.NEGATIVE_INFINITY
		}
	}

	/** Gives up as soon as something else moves the bar. */
	internal suspend fun animateTo(isExpanded: Boolean) {
		val start = offset
		val target = if (isExpanded) 0f else -range.toFloat()
		if (start == target) return
		var last = start
		// The time and curve AppBarLayout takes for it
		val duration = (abs(target - start) / expandedHeight + 1f) * 150f
		Animatable(start).animateTo(target, tween(duration.roundToInt(), easing = DecelerateEasing)) {
			if (offset == last) {
				moveTo(value)
				last = offset
			}
		}
	}

	// endregion
}

/** An inline search field, see [TopBarState.search]. */
@Stable
class TopBarSearch(
	/** Title of its button and what the empty field says. */
	val hint: String,
	/** Null keeps it closed. Pass what was searched for before a rotation to have it back. */
	query: String? = null,
	/** Puts the magnifier in front of the field instead of into the hint. */
	val hasLeadingIcon: Boolean = false,
	val isAvailable: () -> Boolean = { true },
	/** What the field starts with when it opens. */
	val initialQuery: () -> String = { "" },
	/** Asks the keyboard not to learn from what is typed. */
	val isIncognito: () -> Boolean = { false },
	/** The keyboard's search key. Return true to keep the keyboard open. */
	val onSubmit: (String) -> Boolean = { false },
	/** Gets every change of the text, "" when it opens and null when it is closed. */
	val onQueryChange: (String?) -> Unit,
) {

	/** Null while the search is closed. */
	var query by mutableStateOf(query)
		private set

	val isOpen: Boolean
		get() = query != null

	fun open() {
		if (!isOpen) update(initialQuery())
	}

	fun close() {
		if (isOpen) update(null)
	}

	internal fun update(value: String?) {
		if (query == value) return
		query = value
		onQueryChange(value)
	}

	internal fun toAction() = MenuAction(
		title = hint,
		icon = appcompatR.drawable.abc_ic_search_api_material,
		inBar = MenuAction.InBar.IF_ROOM,
		onClick = ::open,
	)
}

/** The top bar of the screen this fragment is in. */
val Fragment.topBar: TopBarState?
	get() = (activity as? BaseActivity)?.topBar

/** Adds the entries of this fragment's view to the top bar of its screen while the fragment is in front. */
fun Fragment.addTopBarActions(provider: () -> List<MenuAction>) {
	topBar?.addActions(viewLifecycleOwner, Lifecycle.State.RESUMED, provider)
}
