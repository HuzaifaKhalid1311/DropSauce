package org.koitharu.kotatsu.suggestions.ui

import android.os.Bundle
import androidx.fragment.app.viewModels
import com.google.android.material.snackbar.Snackbar
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.ui.topbar.addTopBarActions
import org.koitharu.kotatsu.list.ui.MangaListFragment
import org.koitharu.kotatsu.list.ui.config.ListConfigSection

class SuggestionsFragment : MangaListFragment() {

	override val viewModel by viewModels<SuggestionsViewModel>()
	override val listConfigSection = ListConfigSection.Suggestions

	override fun onPageCreated(host: MovingContainerComposeHost, savedInstanceState: Bundle?) {
		super.onPageCreated(host, savedInstanceState)
		addTopBarActions {
			listOf(
				MenuAction(getString(R.string.update), R.drawable.ic_updated, order = 50) {
					viewModel.updateSuggestions()
					showMessage(R.string.suggestions_updating, Snackbar.LENGTH_LONG)
				},
				MenuAction(getString(R.string.settings), R.drawable.ic_suggestion_checked, order = 90) {
					router.openSuggestionsSettings()
				},
			)
		}
	}

	/** Pull-to-refresh regenerates the suggestions, same as the "Update" menu item. */
	override fun onRefresh() {
		super.onRefresh()
		showMessage(R.string.suggestions_updating, Snackbar.LENGTH_LONG)
	}
}
