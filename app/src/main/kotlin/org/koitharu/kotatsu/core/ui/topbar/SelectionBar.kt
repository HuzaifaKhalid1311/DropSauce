package org.koitharu.kotatsu.core.ui.topbar

import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.compose.topBarSidePadding
import org.koitharu.kotatsu.core.ui.list.SelectionController
import org.koitharu.kotatsu.core.ui.menu.BarButtons
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.ui.menu.splitForSelectionBar
import org.koitharu.kotatsu.core.ui.util.PredictiveBackCallback
import org.koitharu.kotatsu.core.ui.util.predictiveBackTarget
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import androidx.appcompat.R as appcompatR

/**
 * Shows the bar of the running selection on top of everything in [activity], see
 * [org.koitharu.kotatsu.core.ui.BaseActivity.selectionBar]. Back ends the selection.
 */
class SelectionBarHost(private val activity: ComponentActivity) : PredictiveBackCallback(false) {

	interface Listener {

		fun onSelectionStarted()

		/** The bar is still fading out, see [runAfterExit]. */
		fun onSelectionFinished()
	}

	private class Bar(val view: ComposeView, val state: SelectionBarState)

	override val backPreviewTarget: View?
		get() = activity.predictiveBackTarget()

	private val listeners = ArrayList<Listener>()
	private var current: SelectionController? = null
	private var bar: Bar? = null // also while it fades out
	private val exitActions = ArrayList<() -> Unit>()

	val isActive: Boolean
		get() = current != null

	fun addListener(listener: Listener) {
		listeners += listener
	}

	/** Ends the running selection. */
	fun finish() {
		current?.clear()
	}

	/** Runs [action] once the bar is gone, right away if there is none. */
	fun runAfterExit(action: () -> Unit) {
		if (bar != null && current == null) exitActions += action else action()
	}

	override fun onBackConfirmed() = finish()

	internal fun isShowing(controller: SelectionController) = current === controller

	internal fun show(controller: SelectionController) {
		if (current === controller) return
		finish()
		// The new bar takes over from one that was still fading out
		exitActions.clear()
		removeBar()
		val decor = activity.window.decorView as ViewGroup
		current = controller
		val state = SelectionBarState(::finish)
		val view = ComposeView(activity).apply {
			alpha = 0f
			setContent { DropSauceTheme { SelectionBar(state) } }
		}
		bar = Bar(view, state)
		decor.addView(view, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
		view.animate().alpha(1f)
		isEnabled = true
		listeners.toList().forEach { it.onSelectionStarted() }
	}

	internal fun update(controller: SelectionController) {
		if (current !== controller || controller.count == 0) return
		val state = bar?.state ?: return
		state.count = controller.count
		state.buttons = controller.actions().splitForSelectionBar()
		state.readOverflow = { controller.actions().splitForSelectionBar().overflow }
	}

	internal fun hide(controller: SelectionController) {
		if (current !== controller) return
		current = null
		isEnabled = false
		// What it shows stays as it was while it fades out
		bar?.view?.animate()?.alpha(0f)?.withEndAction(::removeBar)
		listeners.toList().forEach { it.onSelectionFinished() }
	}

	private fun removeBar() {
		val view = bar?.view ?: return
		bar = null
		view.animate().cancel()
		(view.parent as? ViewGroup)?.removeView(view)
		val actions = exitActions.toList()
		exitActions.clear()
		actions.forEach { it() }
	}
}

private class SelectionBarState(val onClose: () -> Unit) {
	var count by mutableIntStateOf(0)
	var buttons by mutableStateOf(BarButtons(emptyList(), emptyList()))
	var readOverflow: () -> List<MenuAction> = { emptyList() }
}

private val CountEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectionBar(state: SelectionBarState) {
	// Match the page even when the status bar is hidden or the window changes size.
	val insets = WindowInsets.systemBars.union(WindowInsets.statusBarsIgnoringVisibility)
		.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)
	// The first number rolls in from 0
	var shownCount by remember { mutableIntStateOf(0) }
	LaunchedEffect(state.count) { shownCount = state.count }
	Row(
		verticalAlignment = Alignment.CenterVertically,
		modifier = Modifier
			.fillMaxWidth()
			.background(MaterialTheme.colorScheme.background)
			// Taps beside the buttons must not reach the page's own bar
			.pointerInput(Unit) {}
			.semantics { paneTitle = state.count.toString() }
			.windowInsetsPadding(insets)
			.height(PinnedHeight)
			.padding(horizontal = topBarSidePadding()),
	) {
		BarButton(
			icon = painterResource(R.drawable.ic_close),
			label = stringResource(appcompatR.string.abc_action_mode_done),
			index = 0,
			count = 1,
			onClick = state.onClose,
		)
		Spacer(Modifier.width(16.dp))
		Box(Modifier.weight(1f)) {
			AnimatedContent(
				targetState = shownCount,
				transitionSpec = {
					val direction = if (targetState > initialState) 1 else -1
					slideInVertically(tween(200, easing = CountEasing)) { it * direction } +
						fadeIn(tween(200, easing = CountEasing)) togetherWith
						slideOutVertically(tween(150, easing = CountEasing)) { -it * direction } +
						fadeOut(tween(150, easing = CountEasing)) using SizeTransform(clip = true)
				},
				label = "selectionCount",
			) { count ->
				Text(
					text = count.toString(),
					style = topBarTitleStyle().copy(fontFeatureSettings = "tnum"),
					color = MaterialTheme.colorScheme.onSurface,
					maxLines = 1,
					softWrap = false,
				)
			}
		}
		BarButtonsRow(content = state.buttons, readOverflow = { state.readOverflow() })
	}
}
