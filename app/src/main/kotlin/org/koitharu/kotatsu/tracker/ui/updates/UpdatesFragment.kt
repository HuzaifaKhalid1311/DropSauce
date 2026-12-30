package org.koitharu.kotatsu.tracker.ui.updates

import androidx.fragment.app.viewModels
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.ui.list.SelectionController
import org.koitharu.kotatsu.list.ui.MangaListFragment
import org.koitharu.kotatsu.list.ui.config.ListConfigSection
import org.koitharu.kotatsu.list.ui.saveAction
import org.koitharu.kotatsu.list.ui.shareAction

@AndroidEntryPoint
class UpdatesFragment : MangaListFragment() {

	override val viewModel by viewModels<UpdatesViewModel>()
	override val isSwipeRefreshEnabled = false
	override val listConfigSection = ListConfigSection.Updated

	override fun selectionActions(controller: SelectionController) = listOfNotNull(
		shareAction(::selectedItems),
		selectionAction(R.string.delete, R.drawable.ic_delete) { viewModel.remove(controller.snapshot()) },
		saveAction(::selectedItems).takeIf { selectedItems.none { it.isLocal } },
		selectAllAction(controller),
	)
}
