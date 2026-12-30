package org.koitharu.kotatsu.local.ui

import android.Manifest
import android.os.Bundle
import androidx.fragment.app.viewModels
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.LocalMangaSource
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.list.SelectionController
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.ui.topbar.addTopBarActions
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.tryLaunch
import org.koitharu.kotatsu.filter.ui.FilterCoordinator
import org.koitharu.kotatsu.list.ui.MangaListFragment
import org.koitharu.kotatsu.list.ui.editAction
import org.koitharu.kotatsu.list.ui.favouriteAction
import org.koitharu.kotatsu.remotelist.ui.RemoteListFragment
import org.koitharu.kotatsu.remotelist.ui.addMangaListSearch
import org.koitharu.kotatsu.settings.storage.registerForStorageAccess

/** Local storage: the downloaded and imported titles. */
@AndroidEntryPoint
class LocalListFragment : MangaListFragment(), FilterCoordinator.Owner {

	override val viewModel by viewModels<LocalListViewModel>()

	override val filterCoordinator: FilterCoordinator
		get() = viewModel.filterCoordinator

	private val permissionRequestLauncher = registerForStorageAccess {
		if (it) {
			viewModel.onRefresh()
		}
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		val args = arguments ?: Bundle(1)
		args.putString(
			RemoteListFragment.ARG_SOURCE,
			LocalMangaSource.name,
		) // required by FilterCoordinator
		arguments = args
	}

	override fun onPageCreated(host: MovingContainerComposeHost, savedInstanceState: Bundle?) {
		super.onPageCreated(host, savedInstanceState)
		addTopBarActions(::menuActions)
		addMangaListSearch(filterCoordinator, viewModel)
		viewModel.onMangaRemoved.observeEvent(viewLifecycleOwner) { showMessage(R.string.removal_completed) }
	}

	/** The empty page's button: "Reset filter" when a filter hides everything, otherwise "Import". */
	override fun onClearFiltersClick() {
		if (filterCoordinator.isFilterApplied) {
			viewModel.clearFilter()
		} else {
			router.showImportDialog()
		}
	}

	override fun onTipPrimaryClick() {
		if (!permissionRequestLauncher.tryLaunch(Manifest.permission.READ_EXTERNAL_STORAGE)) {
			showMessage(R.string.operation_not_supported)
		}
	}

	override fun onTipSecondaryClick() = router.openDirectoriesSettings()

	override fun selectionActions(controller: SelectionController) = listOfNotNull(
		favouriteAction(::selectedItems),
		MenuAction(getString(R.string.delete), R.drawable.ic_delete) { confirmDelete(controller) },
		editAction(controller, ::selectedItems),
		selectAllAction(controller),
	)

	private fun confirmDelete(controller: SelectionController) {
		val ids = controller.snapshot()
		showConfirmDialog(
			context = context ?: return,
			icon = R.drawable.ic_delete,
			title = getString(R.string.delete_manga),
			message = getString(R.string.text_delete_local_manga_batch),
			confirmLabel = getString(R.string.delete),
			destructive = true,
		) {
			viewModel.delete(ids)
			controller.clear()
		}
	}

	private fun menuActions() = buildList {
		// Comes after everything else
		add(
			MenuAction(
				title = getString(R.string._import),
				icon = R.drawable.ic_add,
				inBar = MenuAction.InBar.IF_ROOM,
				order = Int.MAX_VALUE,
				onClick = router::showImportDialog,
			),
		)
		if (router.isFilterSupported()) {
			add(MenuAction(getString(R.string.filter), R.drawable.ic_filter_menu, order = 30, onClick = router::showFilterSheet))
		}
		add(
			MenuAction(
				title = getString(R.string.directories),
				icon = R.drawable.ic_folder_file,
				order = 80,
				onClick = router::openDirectoriesSettings,
			),
		)
	}
}
