package org.koitharu.kotatsu.reader.ui.pager.standard

import android.view.View
import androidx.viewpager2.widget.ViewPager2

/** Turns pages around the left edge like in a book, or around the right one when [isReversed]. */
class PageAnimTransformer(private val isReversed: Boolean = false) : ViewPager2.PageTransformer {

	override fun transformPage(page: View, position: Float) = with(page) {
		translationX = -position * width
		pivotX = if (isReversed) width.toFloat() else 0f
		pivotY = height / 2f
		cameraDistance = 20000f
		val isTurning = if (isReversed) position > 0f else position <= 0f
		when {
			position < -1f || position > 1f -> {
				alpha = 0f
				rotationY = 0f
				translationZ = -1f
			}
			isTurning -> {
				alpha = 1f
				rotationY = 120 * position
				translationZ = 2f
			}
			else -> {
				alpha = 1f
				rotationY = 0f
				translationZ = 0f
			}
		}
	}
}
