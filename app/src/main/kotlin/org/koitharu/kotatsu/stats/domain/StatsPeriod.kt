package org.koitharu.kotatsu.stats.domain

import androidx.annotation.StringRes
import org.koitharu.kotatsu.R

enum class StatsPeriod(
	@StringRes val titleResId: Int,
) {

	// Declaration order is the order the filter chips appear in: widest first, so the default
	// selection sits at the start of the row.
	ALL(R.string.all_time),
	YEAR(R.string.year),
	MONTHS_3(R.string.three_months),
	MONTH(R.string.month),
	WEEK(R.string.week),
	DAY(R.string.day),
}
