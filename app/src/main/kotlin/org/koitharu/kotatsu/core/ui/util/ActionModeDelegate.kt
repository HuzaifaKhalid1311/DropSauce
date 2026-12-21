package org.koitharu.kotatsu.core.ui.util

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.TextWatcher
import android.graphics.Typeface
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.view.ActionMode
import androidx.appcompat.widget.ActionBarContextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.TextViewCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.settings.compose.DropSauceFonts
import org.koitharu.kotatsu.core.util.ext.getThemeDimensionPixelOffset
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import com.google.android.material.R as materialR

@SuppressLint("RestrictedApi") // intentional access to AppCompat's ActionBarContextView for edge-to-edge handling
class ActionModeDelegate(
	// Resolves the colour the contextual bar paints so it blends with the surface it floats over.
	// Defaults to the window background (regular screens); hosts on a different surface (e.g. a bottom
	// sheet) supply a resolver that returns that surface's actual colour so the bar matches its top bar.
	private val backgroundColorResolver: (Window) -> Int = { it.context.getThemeColor(android.R.attr.colorBackground) },
	// The view the back-gesture preview shrinks while selection mode is being dismissed. Hosts that
	// can supply their content root pass it here; without one the gesture still works, just unpreviewed.
	private val backPreviewTargetProvider: () -> View? = { null },
) : PredictiveBackCallback(false) {

	override val backPreviewTarget: View?
		get() = backPreviewTargetProvider()

	private var activeActionMode: ActionMode? = null
	private var exitingActionMode: ActionMode? = null
	private var listeners: MutableList<ActionModeListener>? = null
	private var actionModePreDraw: Pair<ActionBarContextView, ViewTreeObserver.OnPreDrawListener>? = null
	private var exitCompleteActions: MutableList<() -> Unit>? = null

	val isActionModeStarted: Boolean
		get() = activeActionMode != null

	override fun onBackConfirmed() {
		finishActionMode()
	}

	fun onSupportActionModeStarted(mode: ActionMode, window: Window?) {
		exitingActionMode = null
		exitCompleteActions = null
		activeActionMode = mode
		isEnabled = true
		listeners?.forEach { it.onActionModeStarted(mode) }
		if (window != null) {
			// The contextual bar is drawn as a single continuous surface that extends edge-to-edge
			// behind the (transparent) status bar, so the status region and the icons region are one
			// view that fades in/out as a unit. Painting window.statusBarColor separately created a
			// second surface that snapped in instantly while the bar faded — that mismatch was the
			// "split top bar" that flickered on selection. We keep the status bar transparent and let
			// the bar paint the whole area in the window background, matching every other top bar.
			val actionModeColor = backgroundColorResolver(window)
			// Ignore visibility: with the "hide status bar" setting the rest of the UI still lays out
			// with the status-bar height (see BaseActivity.setContentView), so the bar must too.
			val statusBarHeight = ViewCompat.getRootWindowInsets(window.decorView)
				?.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.statusBars())?.top ?: 0
			window.decorView.findViewById<ActionBarContextView?>(androidx.appcompat.R.id.action_mode_bar)?.apply {
				applyEdgeToEdgeActionMode(color = actionModeColor, statusBarHeight = statusBarHeight)
				keepActionModeEdgeToEdge(mode, color = actionModeColor, statusBarHeight = statusBarHeight)
				applyTonalActionModeStyle(installLayoutHooks = true)
			}
		}
	}

	fun onSupportActionModeFinished(mode: ActionMode, window: Window?) {
		activeActionMode = null
		exitingActionMode = mode
		isEnabled = false
		listeners?.forEach { it.onActionModeFinished(mode) }
		val actionModeView = actionModePreDraw?.first
		if (actionModeView == null) {
			completeActionModeExit()
		} else {
			actionModeView.postDelayed({
				if (exitingActionMode === mode) {
					completeActionModeExit()
				}
			}, ACTION_MODE_EXIT_CLEANUP_DELAY_MS)
		}
	}

	fun addListener(listener: ActionModeListener) {
		if (listeners == null) {
			listeners = ArrayList()
		}
		checkNotNull(listeners).add(listener)
	}

	fun removeListener(listener: ActionModeListener) {
		listeners?.remove(listener)
	}

	fun addListener(listener: ActionModeListener, owner: LifecycleOwner) {
		addListener(listener)
		owner.lifecycle.addObserver(ListenerLifecycleObserver(listener))
	}

	fun finishActionMode() {
		activeActionMode?.finish()
	}

	fun runAfterActionModeExit(action: () -> Unit) {
		if (exitingActionMode == null) {
			action()
		} else {
			if (exitCompleteActions == null) {
				exitCompleteActions = ArrayList()
			}
			exitCompleteActions?.add(action)
		}
	}

	/**
	 * Forces the contextual bar to span edge-to-edge under the status bar. Returns `true` when it had
	 * to mutate layout-affecting state (content height / padding / margin) — the caller skips drawing
	 * that frame so the bar is never shown in its transient, mis-positioned state (the visible "jump
	 * down" flicker that happened on invalidate and on back-gesture exit).
	 */
	private fun ActionBarContextView.applyEdgeToEdgeActionMode(color: Int, statusBarHeight: Int): Boolean {
		val actionBarHeight = context.getThemeDimensionPixelOffset(
			androidx.appcompat.R.attr.actionBarSize,
			contentHeight,
		)
		val totalHeight = actionBarHeight + statusBarHeight
		if ((background as? ColorDrawable)?.color != color) {
			setBackgroundColor(color)
		}
		var needsLayout = false
		// Since AppCompat 1.8 the bar adds the visible system-bar insets on top of any padding set here
		// (and to its content height), so only our own share is tracked and compared. Comparing the
		// total padding never matched, which skipped every frame and froze the screen in selection mode.
		val ownPadding = getTag(R.id.tag_action_mode_padding) as? Insets ?: Insets.NONE
		val insetTop = paddingTop - ownPadding.top
		// Inset the bar's content to match the regular top bars: the close "X" gets its start inset from
		// its own margin (which ActionBarContextView honours), but the action pill's end margin is
		// ignored by this view's layout — its end inset has to come from the bar's end padding instead.
		val edgeInset = resources.getDimensionPixelSize(R.dimen.top_bar_navigation_button_margin_start)
		// Stored as (start, top, end, bottom).
		val padding = Insets.of(0, (statusBarHeight - insetTop).coerceAtLeast(0), edgeInset, 0)
		if (padding != ownPadding) {
			setPaddingRelative(padding.left, padding.top, padding.right, padding.bottom)
			setTag(R.id.tag_action_mode_padding, padding)
			needsLayout = true
		}
		if (contentHeight != actionBarHeight + padding.top) {
			setContentHeight(actionBarHeight + padding.top)
			needsLayout = true
		}
		if (minimumHeight != totalHeight) {
			minimumHeight = totalHeight
			needsLayout = true
		}
		val params = layoutParams as? ViewGroup.MarginLayoutParams
		if (params != null && params.topMargin != 0) {
			params.topMargin = 0
			layoutParams = params
			needsLayout = true
		}
		if (needsLayout) {
			requestLayout()
		}
		return needsLayout
	}

	private fun ActionBarContextView.keepActionModeEdgeToEdge(
		mode: ActionMode,
		color: Int,
		statusBarHeight: Int,
	) {
		clearActionModePreDraw()
		val listener = ViewTreeObserver.OnPreDrawListener {
			when {
				activeActionMode === mode -> {
					applyTonalActionModeStyle(installLayoutHooks = false)
					// Skip drawing this frame if we had to re-fix the layout, so the bar is never
					// painted in its transient (shrunk / shifted) state.
					!applyEdgeToEdgeActionMode(color = color, statusBarHeight = statusBarHeight)
				}
				exitingActionMode === mode && visibility == View.VISIBLE -> {
					applyTonalActionModeStyle(installLayoutHooks = false)
					!applyEdgeToEdgeActionMode(color = color, statusBarHeight = statusBarHeight)
				}
				else -> {
					if (exitingActionMode === mode) {
						completeActionModeExit()
					} else {
						clearActionModePreDraw()
					}
					true
				}
			}
		}
		viewTreeObserver.addOnPreDrawListener(listener)
		actionModePreDraw = this to listener
	}

	private fun ActionBarContextView.applyTonalActionModeStyle(installLayoutHooks: Boolean) {
		// Wrap the close "X" in a tonal circle to match the back buttons in the rest of the app.
		findViewById<ImageView?>(androidx.appcompat.R.id.action_mode_close_button)
			?.applyTonalIconButtonStyle()
		// Style the selection count in the header font and roll it up/down as the number changes.
		applyRollingActionModeTitle(reset = installLayoutHooks)
		// Group the selection actions into the same tonal pill used by the regular top bars.
		if (installLayoutHooks) {
			applyTonalActionMenuStyle()
		} else {
			applyTonalActionMenuStyleNow()
		}
	}

	private fun ActionBarContextView.applyRollingActionModeTitle(reset: Boolean) {
		val titleView = findViewById<TextView?>(androidx.appcompat.R.id.action_bar_title) ?: return
		val existing = getTag(R.id.tag_action_mode_title_holder) as? ActionModeRollingTitle
		if (existing != null) {
			if (titleView.visibility != View.GONE) {
				titleView.visibility = View.GONE
			}
			if (reset) {
				existing.reset(titleView.text)
			} else {
				existing.setText(titleView.text, animate = true)
			}
			return
		}
		val parent = titleView.parent as? ViewGroup ?: return
		val holder = ActionModeRollingTitle(context)
		val index = parent.indexOfChild(titleView)
		parent.addView(
			holder.view,
			index,
			ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
		)
		titleView.visibility = View.GONE
		setTag(R.id.tag_action_mode_title_holder, holder)
		holder.reset(titleView.text)
		titleView.addTextChangedListener(
			object : TextWatcher {
				override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
				override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
				override fun afterTextChanged(s: Editable?) {
					holder.setText(s, animate = true)
				}
			},
		)
	}

	private fun clearActionModePreDraw() {
		val (view, listener) = actionModePreDraw ?: return
		if (view.viewTreeObserver.isAlive) {
			view.viewTreeObserver.removeOnPreDrawListener(listener)
		}
		actionModePreDraw = null
	}

	private fun completeActionModeExit() {
		exitingActionMode = null
		clearActionModePreDraw()
		val actions = exitCompleteActions ?: return
		exitCompleteActions = null
		actions.forEach { it() }
	}

	private companion object {
		private const val ACTION_MODE_EXIT_CLEANUP_DELAY_MS = 500L
		private const val ROLL_IN_MS = 200L
		private const val ROLL_OUT_MS = 150L
		private val ROLL_INTERPOLATOR = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
	}

	/**
	 * Replaces the contextual selection bar's plain title with a clipped two-layer view using the
	 * header font (`gflex_topbar`) that rolls vertically up/down whenever the selected count changes.
	 */
	private class ActionModeRollingTitle(context: Context) {
		private val first = createTitleTextView(context)
		private val second = createTitleTextView(context).apply {
			alpha = 0f
			visibility = View.INVISIBLE
		}
		private var active: TextView = first
		private var standby: TextView = second
		private var currentText: String = ""
		private var hasShownInitial = false

		val view: FrameLayout = FrameLayout(context).apply {
			clipChildren = true
			clipToPadding = true
			addView(first)
			addView(second)
		}

		fun reset(text: CharSequence?) {
			hasShownInitial = false
			setText(text, animate = false)
		}

		fun setText(text: CharSequence?, animate: Boolean) {
			val next = text?.toString().orEmpty()
			if (next == currentText && hasShownInitial) return
			val prev = currentText
			currentText = next
			val prevNum = prev.toIntOrNull()
			val nextNum = next.toIntOrNull()
			val shouldAnimate = animate &&
				hasShownInitial &&
				prevNum != null &&
				nextNum != null &&
				prevNum != nextNum &&
				view.context.isAnimationsEnabled
			hasShownInitial = next.isNotEmpty()
			active.animate().cancel()
			standby.animate().cancel()
			if (!shouldAnimate) {
				active.text = next
				active.translationY = 0f
				active.alpha = 1f
				active.visibility = View.VISIBLE
				standby.alpha = 0f
				standby.translationY = 0f
				standby.visibility = View.INVISIBLE
				return
			}
			val up = nextNum > prevNum
			val travel = maxOf(view.height, active.lineHeight).toFloat()
			val outgoing = active
			val incoming = standby
			active = incoming
			standby = outgoing

			outgoing.translationY = 0f
			outgoing.alpha = 1f
			outgoing.visibility = View.VISIBLE
			outgoing.animate()
				.translationY(if (up) -travel else travel)
				.alpha(0f)
				.setDuration(ROLL_OUT_MS)
				.setInterpolator(ROLL_INTERPOLATOR)
				.withEndAction {
					outgoing.visibility = View.INVISIBLE
					outgoing.translationY = 0f
				}
				.start()

			incoming.text = next
			incoming.translationY = if (up) travel else -travel
			incoming.alpha = 0f
			incoming.visibility = View.VISIBLE
			incoming.animate()
				.translationY(0f)
				.alpha(1f)
				.setDuration(ROLL_IN_MS)
				.setInterpolator(ROLL_INTERPOLATOR)
				.start()
		}

		private fun createTitleTextView(context: Context): TextView = TextView(context).apply {
			if (DropSauceFonts.useSystemFont) {
				TextViewCompat.setTextAppearance(this, R.style.TextAppearance_Kotatsu_SystemFont_CollapsedTitle)
				typeface = Typeface.DEFAULT_BOLD
			} else {
				TextViewCompat.setTextAppearance(this, R.style.TextAppearance_Kotatsu_CollapsedTitle)
				ResourcesCompat.getFont(context, R.font.gflex_topbar)?.let { typeface = it }
			}
			setTextColor(context.getThemeColor(materialR.attr.colorOnSurface))
			fontFeatureSettings = "tnum"
			includeFontPadding = false
			maxLines = 1
			gravity = Gravity.START or Gravity.CENTER_VERTICAL
			layoutParams = FrameLayout.LayoutParams(
				ViewGroup.LayoutParams.WRAP_CONTENT,
				ViewGroup.LayoutParams.WRAP_CONTENT,
				Gravity.START or Gravity.CENTER_VERTICAL,
			)
		}
	}

	private inner class ListenerLifecycleObserver(
		private val listener: ActionModeListener,
	) : DefaultLifecycleObserver {

		override fun onDestroy(owner: LifecycleOwner) {
			super.onDestroy(owner)
			removeListener(listener)
		}
	}
}

/**
 * Selection action bars only show a count on the left, leaving room for up to [maxSlots] tonal
 * icon segments on the right (all [maxSlots] directly when everything fits, or `maxSlots - 1`
 * icons plus the 3-dot overflow button when extra items or submenus exist).
 */
internal fun Menu.applySelectionActionLimit(maxSlots: Int = 5) {
	val visible = ArrayList<MenuItem>(size())
	for (i in 0 until size()) {
		val item = getItem(i)
		if (item.isVisible) {
			visible += item
		}
	}
	// Items with submenus must stay in overflow so they open in ExpressiveMenu rather than AppCompat's popup.
	val needsOverflow = visible.size > maxSlots || visible.any { it.hasSubMenu() }
	val actionLimit = if (needsOverflow) (maxSlots - 1).coerceAtLeast(0) else maxSlots
	var shown = 0
	for (item in visible) {
		if (!item.hasSubMenu() && shown < actionLimit) {
			item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
			shown++
		} else {
			item.setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
		}
	}
}
