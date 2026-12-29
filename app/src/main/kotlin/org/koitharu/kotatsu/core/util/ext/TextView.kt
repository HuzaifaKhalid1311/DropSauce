package org.koitharu.kotatsu.core.util.ext

import android.widget.TextView
import androidx.annotation.AttrRes
import androidx.annotation.StringRes
import androidx.core.view.isGone
import androidx.core.view.isVisible

var TextView.textAndVisible: CharSequence?
	get() = text?.takeIf { isVisible }
	set(value) {
		text = value
		isGone = value.isNullOrEmpty()
	}

fun TextView.setTextAndVisible(@StringRes textResId: Int) {
	if (textResId == 0) {
		text = null
		isGone = true
	} else {
		setText(textResId)
		isGone = text.isNullOrEmpty()
	}
}

fun TextView.setTextColorAttr(@AttrRes attrResId: Int) {
	setTextColor(context.getThemeColorStateList(attrResId))
}
