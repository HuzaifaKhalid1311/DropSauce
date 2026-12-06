package org.koitharu.kotatsu.reader.ui.epub

import android.content.res.Resources
import android.graphics.drawable.GradientDrawable
import androidx.core.graphics.ColorUtils

internal fun epubSelectionHandle(resources: Resources, highlightColor: Int): GradientDrawable {
	val size = (14 * resources.displayMetrics.density).toInt()
	return GradientDrawable().apply {
		shape = GradientDrawable.OVAL
		setColor(ColorUtils.setAlphaComponent(highlightColor, 255))
		setSize(size, size)
	}
}
