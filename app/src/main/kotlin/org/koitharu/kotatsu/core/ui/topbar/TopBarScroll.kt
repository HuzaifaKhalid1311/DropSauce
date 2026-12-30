package org.koitharu.kotatsu.core.ui.topbar

import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import com.google.android.material.appbar.AppBarLayout
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import kotlin.math.abs
import kotlin.math.roundToInt

private val LocalTopBarScroll = compositionLocalOf<TopBarScrollConnection?> { null }

/**
 * For `Modifier.nestedScroll` around whatever scrolls on a page, inside its pull to refresh: moves the top bar,
 * no matter if the page is a [TopBarPage] or sits below an `AppBarLayout`.
 */
@Composable
fun topBarScrollConnection(): NestedScrollConnection =
	LocalTopBarScroll.current ?: rememberNestedScrollInteropConnection()

/**
 * A whole screen in Compose: the bar and, below it, [content]. The bar moves with what scrolls in there as long
 * as that uses [topBarScrollConnection]. The content always ends at the screen's bottom edge.
 */
@Composable
fun TopBarPage(state: TopBarState, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
	val decay = rememberSplineBasedDecay<Float>()
	val connection = remember(state, decay) { TopBarScrollConnection(state, decay) }
	val scope = rememberCoroutineScope()
	SideEffect { state.scope = scope }
	Layout(
		modifier = modifier,
		content = {
			TopBar(
				state = state,
				modifier = Modifier.draggable(
					state = rememberDraggableState { if (connection.isContentAtTop) state.scrollBy(it) },
					orientation = Orientation.Vertical,
					enabled = state.isCollapsing,
					onDragStopped = { if (connection.isContentAtTop) connection.settle(it) },
				),
			)
			CompositionLocalProvider(LocalTopBarScroll provides connection) {
				Box(propagateMinConstraints = true) { content() }
			}
		},
	) { (bar, page), constraints ->
		val placedBar = bar.measure(constraints.copy(minHeight = 0))
		val offset = state.offset.roundToInt()
		val top = placedBar.height + offset
		val insets = state.insets
		val placedPage = page.measure(
			Constraints.fixed(
				width = (constraints.maxWidth - insets.left - insets.right).coerceAtLeast(0),
				height = (constraints.maxHeight - top).coerceAtLeast(0),
			),
		)
		layout(constraints.maxWidth, constraints.maxHeight) {
			placedPage.place(insets.left, top)
			placedBar.place(0, offset)
		}
	}
}

/**
 * The rules of AppBarLayout's `scroll|exitUntilCollapsed|snap`: the bar collapses before the page scrolls, comes
 * back once the page is at its top, takes part in flings both ways and never rests in between.
 *
 * Material's exitUntilCollapsedScrollBehavior drops what is left of the frame in which the bar gets collapsed.
 */
private class TopBarScrollConnection(
	private val state: TopBarState,
	private val decay: DecayAnimationSpec<Float>,
) : NestedScrollConnection {

	/** Dragging the bar itself only does something as long as the page isn't scrolled. */
	var isContentAtTop = true
		private set

	override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
		if (available.y < 0f) Offset(0f, state.scrollBy(available.y)) else Offset.Zero

	override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
		if (consumed.y < 0f) isContentAtTop = false
		if (available.y <= 0f) return Offset.Zero
		isContentAtTop = true
		return Offset(0f, state.scrollBy(available.y))
	}

	override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
		settle(available.y)
		return Velocity.Zero
	}

	suspend fun settle(velocity: Float) {
		if (abs(velocity) > 1f) {
			var last = 0f
			AnimationState(initialValue = 0f, initialVelocity = velocity).animateDecay(decay) {
				val delta = value - last
				last = value
				if (abs(state.scrollBy(delta) - delta) > 0.5f) cancelAnimation()
			}
		}
		state.animateTo(isExpanded = !state.isCollapsed)
	}
}

/**
 * Puts the bar into this empty AppBarLayout, for screens whose pages are fragments. The AppBarLayout stays in
 * charge of the scrolling and of the system bars' insets (its padding).
 */
fun AppBarLayout.showTopBar(state: TopBarState) {
	val view = ComposeView(context).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		minimumHeight = (PinnedHeight.value * resources.displayMetrics.density).roundToInt()
		setContent { DropSauceTheme { TopBar(state) } }
	}
	addView(
		view,
		AppBarLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
			if (state.isCollapsing) {
				scrollFlags = AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL or
					AppBarLayout.LayoutParams.SCROLL_FLAG_EXIT_UNTIL_COLLAPSED or
					AppBarLayout.LayoutParams.SCROLL_FLAG_SNAP
			}
		},
	)
	var lastRange = 0
	addOnOffsetChangedListener(
		AppBarLayout.OnOffsetChangedListener { bar, offset ->
			// A collapsed bar stays collapsed when a longer title makes it taller
			if (bar.totalScrollRange > lastRange && lastRange > 0 && offset == -lastRange) {
				bar.post { bar.setExpanded(false, false) }
			}
			lastRange = bar.totalScrollRange
			state.moveTo(offset.toFloat())
			// Otherwise the bar would only hear about it in the next frame
			Snapshot.sendApplyNotifications()
		},
	)
}
