package org.koitharu.kotatsu.local.ui

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.MenuItem
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.view.ActionMode
import androidx.fragment.app.viewModels
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.LocalMangaSource
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.list.ListSelectionController
import org.koitharu.kotatsu.core.util.ext.addMenuProvider
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.tryLaunch
import org.koitharu.kotatsu.favourites.ui.list.FavouritesHostBinding
import org.koitharu.kotatsu.filter.ui.FilterCoordinator
import org.koitharu.kotatsu.list.ui.MangaListFragment
import org.koitharu.kotatsu.remotelist.ui.MangaSearchMenuProvider
import org.koitharu.kotatsu.remotelist.ui.RemoteListFragment
import org.koitharu.kotatsu.settings.storage.RequestStorageManagerPermissionContract

/** Local storage: the downloaded and imported titles. */
@AndroidEntryPoint
class LocalListFragment : MangaListFragment(), FilterCoordinator.Owner {

	override val viewModel by viewModels<LocalListViewModel>()
	override val selectionMenu = R.menu.mode_local

	override val filterCoordinator: FilterCoordinator
		get() = viewModel.filterCoordinator

	private val permissionRequestLauncher = registerForActivityResult(
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
			RequestStorageManagerPermissionContract()
		} else {
			ActivityResultContracts.RequestPermission()
		},
	) {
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

	override fun onViewBindingCreated(binding: FavouritesHostBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		addMenuProvider(LocalListMenuProvider(this) { router.showImportDialog() })
		addMenuProvider(MangaSearchMenuProvider(filterCoordinator, viewModel, activity))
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

	override fun onActionItemClicked(controller: ListSelectionController, mode: ActionMode?, item: MenuItem): Boolean {
		if (item.itemId != R.id.action_remove) {
			return super.onActionItemClicked(controller, mode, item)
		}
		val ids = controller.snapshot()
		showConfirmDialog(
			context = context ?: return false,
			icon = R.drawable.ic_delete,
			title = getString(R.string.delete_manga),
			message = getString(R.string.text_delete_local_manga_batch),
			confirmLabel = getString(R.string.delete),
			destructive = true,
		) {
			viewModel.delete(ids)
			mode?.finish()
		}
		return true
	}
}
