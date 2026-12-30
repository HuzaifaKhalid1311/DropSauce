package org.koitharu.kotatsu.core.ui.sheet

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection

/**
 * The view of every sheet: its Compose content, over an empty view as big as the part of it that scrolls.
 *
 * Material asks a scrolling view whether a drag is meant for it or for the sheet. The whole Compose content can't be
 * that view: the sheet could no longer be dragged by its handle and header.
 */
@SuppressLint("ViewConstructor")
internal class SheetHostView(context: Context) : ViewGroup(context) {

	val composeView = ComposeView(context)

	val scrollTarget = object : View(context) {
		override fun canScrollVertically(direction: Int) =
			composeView.getChildAt(0)?.canScrollVertically(direction) == true
	}

	init {
		scrollTarget.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
		addView(scrollTarget)
		addView(composeView)
	}

	fun setScrollArea(top: Int, bottom: Int) = scrollTarget.layout(0, top, width, bottom)

	override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
		composeView.measure(widthMeasureSpec, heightMeasureSpec)
		setMeasuredDimension(composeView.measuredWidth, composeView.measuredHeight)
	}

	override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = composeView.layout(0, 0, r - l, b - t)
}

internal val LocalSheetScrollTarget = staticCompositionLocalOf<View?> { null }

/** Passes scrolls on to the sheet, which moves with the finger once a list is at its top. */
@Composable
internal fun rememberSheetScrollConnection(): NestedScrollConnection =
	rememberNestedScrollInteropConnection(LocalSheetScrollTarget.current ?: LocalView.current)
