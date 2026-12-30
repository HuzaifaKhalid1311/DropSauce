package org.koitharu.kotatsu.core.nav

import android.app.ActivityOptions
import android.graphics.Rect
import android.os.Bundle
import android.view.View
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import org.koitharu.kotatsu.core.util.ext.isOnScreen

inline val FragmentActivity.router: AppRouter
	get() = AppRouter(this)

inline val Fragment.router: AppRouter
	get() = AppRouter(this)

/** The new screen grows out of [view], or out of [bounds] inside it. */
fun scaleUpActivityOptionsOf(view: View, bounds: Rect? = null): Bundle? {
	if (!view.context.isAnimationsEnabled || !view.isOnScreen()) {
		return null
	}
	val area = bounds ?: Rect(0, 0, view.width, view.height)
	return ActivityOptions.makeScaleUpAnimation(
		/* source = */ view,
		/* startX = */ area.left,
		/* startY = */ area.top,
		/* width = */ area.width(),
		/* height = */ area.height(),
	).toBundle()
}
