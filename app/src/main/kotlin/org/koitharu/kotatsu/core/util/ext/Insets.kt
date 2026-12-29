package org.koitharu.kotatsu.core.util.ext

import android.content.res.Resources
import android.view.View
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsCompat.Type.InsetsType
import androidx.core.view.updatePadding
import androidx.core.view.updatePaddingRelative

/** Keep row actions within reach on large windows, centred between the safe edges. */
fun Insets.listInsets(resources: Resources): Insets {
	val extra = ((resources.configuration.screenWidthDp - 840) * resources.displayMetrics.density).toInt()
	val gutter = ((extra - left - right) / 2).coerceAtLeast(0)
	return Insets.of(left + gutter, top, right + gutter, bottom)
}

fun Insets.end(view: View): Int {
	return if (view.isRtl) left else right
}

fun Insets.start(view: View): Int {
	return if (view.isRtl) right else left
}

val WindowInsetsCompat.systemBarsInsets: Insets
	get() = getInsets(WindowInsetsCompat.Type.systemBars())

fun WindowInsetsCompat.consume(
	v: View,
	@InsetsType typeMask: Int,
	start: Boolean = false,
	top: Boolean = false,
	end: Boolean = false,
	bottom: Boolean = false,
): WindowInsetsCompat {
	val insets = getInsets(typeMask)
	val newInsets = Insets.of(
		/* left = */ if (if (v.isRtl) end else start) 0 else insets.left,
		/* top = */ if (top) 0 else insets.top,
		/* right = */ if (if (v.isRtl) start else end) 0 else insets.right,
		/* bottom = */ if (bottom) 0 else insets.bottom,
	)
	return WindowInsetsCompat.Builder(this)
		.setInsets(typeMask, newInsets)
		.build()
}

fun WindowInsetsCompat.consumeAll(
	@InsetsType typeMask: Int,
): WindowInsetsCompat = WindowInsetsCompat.Builder(this)
	.setInsets(typeMask, Insets.NONE)
	.build()

/** With the status bar hidden, still keeps its space clear: the camera cutout usually sits there. */
fun WindowInsetsCompat.withHiddenStatusBar(): WindowInsetsCompat {
	val bars = systemBarsInsets
	val statusBar = getInsetsIgnoringVisibility(WindowInsetsCompat.Type.statusBars())
	return WindowInsetsCompat.Builder(this)
		.setInsets(
			WindowInsetsCompat.Type.systemBars(),
			Insets.of(bars.left, maxOf(bars.top, statusBar.top), bars.right, bars.bottom),
		)
		.build()
}

fun WindowInsetsCompat.consumeSystemBarsInsets(
	view: View,
	start: Boolean = false,
	top: Boolean = false,
	end: Boolean = false,
	bottom: Boolean = false,
): WindowInsetsCompat = consume(view, WindowInsetsCompat.Type.systemBars(), start, top, end, bottom)

fun WindowInsetsCompat.consumeAllSystemBarsInsets() = consumeAll(WindowInsetsCompat.Type.systemBars())

/** Keeps what's in a bar at the top of the screen clear of the system's [bars]. */
fun View.padTopBar(bars: Insets) = updatePaddingRelative(start = bars.start(this), top = bars.top, end = bars.end(this))

/** Keeps the end of a sheet's [content] clear of the navigation bar. [v] is the view that got the insets. */
fun WindowInsetsCompat.padSheetContent(v: View, content: View?): WindowInsetsCompat {
	content?.updatePadding(bottom = systemBarsInsets.bottom)
	return consumeSystemBarsInsets(v, bottom = true)
}
