package org.koitharu.kotatsu.main.ui.owners

import android.view.View
import org.koitharu.kotatsu.main.ui.nav.BottomNavView

interface BottomNavOwner {

	val bottomNav: BottomNavView?

	/** A still view at the top of the nav bar's resting spot, so snackbars never end up under the bar. */
	val snackbarAnchor: View?
}
