package org.koitharu.kotatsu.settings.nav

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.NavItem
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.core.ui.util.ActivityRecreationHandle
import org.koitharu.kotatsu.main.ui.MainActivity
import org.koitharu.kotatsu.parsers.util.move
import javax.inject.Inject

@HiltViewModel
class NavConfigViewModel @Inject constructor(
	private val settings: AppSettings,
	private val activityRecreationHandle: ActivityRecreationHandle,
) : BaseViewModel() {

	/** Compose state rather than a flow: a dragged row must see its new place in the same frame. */
	var items by mutableStateOf(settings.mainNavItems.distinct())
		private set

	private var commitJob: Job? = null

	val availableItems
		get() = NavItem.entries.filterNot { it in items }

	fun reorder(fromPos: Int, toPos: Int) = update(items.toMutableList().apply { move(fromPos, toPos) })

	fun addItem(item: NavItem) = update(items + item)

	fun removeItem(item: NavItem) = update((items - item).ifEmpty { listOf(NavItem.EXPLORE) })

	private fun update(value: List<NavItem>) {
		items = value
		val prevJob = commitJob
		commitJob = launchJob {
			prevJob?.cancelAndJoin()
			delay(500)
			settings.mainNavItems = value
			activityRecreationHandle.recreate(MainActivity::class.java)
		}
	}

	/** Why [item] doesn't show up in the bar for now, or 0. */
	fun getUnavailabilityHint(item: NavItem) = if (item.isAvailable(settings)) {
		0
	} else when (item) {
		NavItem.FEED -> R.string.check_for_new_chapters_disabled
		NavItem.SUGGESTIONS -> R.string.suggestions_unavailable_text
		else -> 0
	}
}
