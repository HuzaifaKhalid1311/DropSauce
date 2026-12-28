// From Mihon (Apache License 2.0, see assets/licenses/mihon.txt), changed for DropSauce.
package tachiyomi.core.common.util.lang

import java.text.Collator
import java.util.Locale

private val collator by lazy {
	Collator.getInstance(Locale.getDefault()).apply {
		strength = Collator.PRIMARY
	}
}

fun String.compareToWithCollator(other: String): Int = collator.compare(this, other)
