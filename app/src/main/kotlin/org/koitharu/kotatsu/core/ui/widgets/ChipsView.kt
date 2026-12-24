package org.koitharu.kotatsu.core.ui.widgets

import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes

/** Chips are drawn in Compose (see `ExpressiveQuickFilterRow`); this only holds what one of them shows. */
object ChipsView {

	data class ChipModel(
		val title: CharSequence? = null,
		@StringRes val titleResId: Int = 0,
		@DrawableRes val icon: Int = 0,
		val iconData: Any? = null,
		@ColorRes val tint: Int = 0,
		val counter: Int = 0,
		val isChecked: Boolean = false,
		val isLoading: Boolean = false,
		val isDropdown: Boolean = false,
		val isCloseable: Boolean = false,
		val isCheckedIconVisible: Boolean = true,
		val isIconOnly: Boolean = false,
		val isEnabled: Boolean = true,
		val data: Any? = null,
	)
}
