package org.koitharu.kotatsu.core.prefs

import androidx.annotation.Keep

/** How much accidental finger movement the reader ignores before it turns a page or scrolls. */
@Keep
enum class SwipeTolerance {

	// Do not rename this
	DEFAULT, RELAXED, STRICT;
}
