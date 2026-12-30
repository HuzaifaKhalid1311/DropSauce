package org.koitharu.kotatsu.stats.ui

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import coil3.ImageLoader
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.compose.CollapsingComposeActivity
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.util.ext.observeEvent
import javax.inject.Inject

/**
 * Reading statistics, see [StatsScreen] for the content. The activity only owns the window: the top bar,
 * the destructive "clear" dialog and the undo snackbar.
 */
@AndroidEntryPoint
class StatsActivity : CollapsingComposeActivity() {

	override val isListPage: Boolean
		get() = false

	@Inject
	lateinit var coil: ImageLoader

	private val viewModel: StatsViewModel by viewModels()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setTitle(R.string.reading_stats)
		bar.addActions(this) {
			listOf(MenuAction(getString(R.string.clear_stats), R.drawable.ic_delete_all, onClick = ::showClearConfirmDialog))
		}
		setPageContent { bottomInset ->
			val stats by viewModel.stats.collectAsState()
			val isLoading by viewModel.isLoading.collectAsState()
			val period by viewModel.period.collectAsState()
			val selectedCategories by viewModel.selectedCategories.collectAsState()
			val categories by viewModel.favoriteCategories.collectAsState(emptyList())
			StatsScreen(
				stats = stats,
				isLoading = isLoading,
				period = period,
				categories = categories,
				selectedCategories = selectedCategories,
				imageLoader = coil,
				bottomInset = bottomInset,
				onPeriodChange = { viewModel.period.value = it },
				onCategoryToggle = viewModel::toggleCategory,
				onCategoriesClear = viewModel::clearCategories,
				onMangaClick = { router.openDetails(it) },
			)
		}
		viewModel.onActionDone.observeEvent(this, ReversibleActionObserver(composeView))
	}

	private fun showClearConfirmDialog() {
		showConfirmDialog(
			context = this,
			icon = R.drawable.ic_delete_all,
			title = getString(R.string.clear_stats),
			message = getString(R.string.clear_stats_confirm),
			confirmLabel = getString(R.string.clear),
			destructive = true,
		) { viewModel.clearStats() }
	}
}
