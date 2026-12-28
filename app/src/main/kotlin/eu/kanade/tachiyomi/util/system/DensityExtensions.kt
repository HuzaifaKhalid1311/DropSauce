// From Mihon (Apache License 2.0, see assets/licenses/mihon.txt), changed for DropSauce.
package eu.kanade.tachiyomi.util.system

import android.content.res.Resources

val Int.dpToPx: Int
	get() = (this * Resources.getSystem().displayMetrics.density).toInt()
