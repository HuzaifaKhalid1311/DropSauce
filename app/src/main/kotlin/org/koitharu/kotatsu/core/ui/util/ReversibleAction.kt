package org.koitharu.kotatsu.core.ui.util

import androidx.annotation.StringRes

class ReversibleAction(
	@StringRes val stringResId: Int,
	val formatArgs: List<Any>,
	val handle: ReversibleHandle?,
) {
	constructor(
		@StringRes stringResId: Int,
		handle: ReversibleHandle?,
	) : this(stringResId, emptyList(), handle)
}
