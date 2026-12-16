package org.koitharu.kotatsu.details.data

import android.content.res.Resources
import org.koitharu.kotatsu.R

data class ReadingTime(
	val minutes: Int,
	val hours: Int,
	val isContinue: Boolean,
) {

	fun formatShort(resources: Resources): String? = when {
		hours == 0 && minutes == 0 -> null
		hours == 0 -> resources.getString(R.string.minutes_short, minutes)
		minutes == 0 -> resources.getString(R.string.hours_short, hours)
		else -> resources.getString(R.string.hours_minutes_short, hours, minutes)
	}
}
