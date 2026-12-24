package org.koitharu.kotatsu.core.prefs

import androidx.annotation.Keep

/** [extraDistance] is how much further than usual, in dp, a swipe goes before the page follows it. */
@Keep
enum class SwipeSensitivity(val extraDistance: Int) {

	// Do not rename this
	DEFAULT(0), MEDIUM(24), LOW(56);
}
