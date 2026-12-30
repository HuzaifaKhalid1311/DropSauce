package org.koitharu.kotatsu.details.ui

import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.FragmentContainerView
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.compose.withSwipeableSnackbars

/**
 * Just the page, or in landscape and on wide screens (same rule as settings' two panes) the page with the
 * chapters always open after it, both on one backdrop. The chapters are a fragment, which needs a real view.
 *
 * The frames have no ids: different views sharing one crash the state restore on rotation.
 */
class DetailsFrame(page: ComposeView) {

	val root: View

	/** Both are null when the page has the window to itself. */
	val composeViewBackdrop: ComposeView?
	val containerChapters: FragmentContainerView?

	init {
		val context = page.context
		val pageFrame = page.withSwipeableSnackbars()
		val widthDp = context.resources.configuration.screenWidthDp
		if (widthDp < 600) {
			composeViewBackdrop = null
			containerChapters = null
			root = pageFrame
		} else {
			val backdrop = ComposeView(context).apply {
				setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
			}
			val chapters = FragmentContainerView(context).apply { id = R.id.container_chapters }
			val panes = LinearLayout(context).apply {
				isBaselineAligned = false
				addView(pageFrame, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
				addView(chapters, LinearLayout.LayoutParams(0, MATCH_PARENT, if (widthDp < 840) 1.25f else 1.15f))
			}
			composeViewBackdrop = backdrop
			containerChapters = chapters
			root = FrameLayout(context).apply {
				addView(backdrop, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
				addView(panes, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
			}
		}
	}
}
