package org.koitharu.kotatsu.remotelist.ui

import android.os.Bundle
import android.widget.Toast
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import androidx.core.view.MenuProvider
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.util.ext.addMenuProvider
import org.koitharu.kotatsu.core.util.ext.getCauseUrl
import org.koitharu.kotatsu.core.util.ext.isHttpUrl
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.withArgs
import org.koitharu.kotatsu.explore.ui.openRandomManga
import org.koitharu.kotatsu.extensions.install.ExtensionUpdateInstaller
import org.koitharu.kotatsu.favourites.ui.list.FavouritesHostBinding
import org.koitharu.kotatsu.filter.ui.FilterCoordinator
import org.koitharu.kotatsu.list.ui.MangaListFragment
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.search.domain.SearchKind
import javax.inject.Inject

@AndroidEntryPoint
class RemoteListFragment : MangaListFragment(), FilterCoordinator.Owner {

    override val viewModel by viewModels<RemoteListViewModel>()

    override val filterCoordinator: FilterCoordinator
        get() = viewModel.filterCoordinator

    @Inject
    lateinit var extensionUpdateInstallerFactory: ExtensionUpdateInstaller.Factory

    private lateinit var extensionUpdateInstaller: ExtensionUpdateInstaller
    private var isInstallingUpdate = false
    private var lastVisibleIndex = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        extensionUpdateInstaller = extensionUpdateInstallerFactory.create(this)
    }

    override fun onViewBindingCreated(binding: FavouritesHostBinding, savedInstanceState: Bundle?) {
        super.onViewBindingCreated(binding, savedInstanceState)
        addMenuProvider(RemoteListMenuProvider())
        addMenuProvider(MangaSearchMenuProvider(filterCoordinator, viewModel, activity))
        viewModel.onBrokenSortFallback.observeEvent(viewLifecycleOwner) {
            showMessage(R.string.source_sort_broken_warning, Snackbar.LENGTH_LONG)
        }
        // A short page can end within reach of the screen, and then no scroll would ask for the next one.
        viewModel.state.observe(viewLifecycleOwner) { loadNextPageIfNeeded() }
        filterCoordinator.observe().distinctUntilChangedBy { it.listFilter.isEmpty() }
            .drop(1)
            .observe(viewLifecycleOwner) {
                activity?.invalidateMenu()
            }
    }

    override fun onVisible(first: Int, last: Int) {
        lastVisibleIndex = last
        loadNextPageIfNeeded()
    }

    private fun loadNextPageIfNeeded() {
        val state = viewModel.state.value
        if (state.hasManga && lastVisibleIndex >= state.regular.size - PAGINATION_PREFETCH_ITEMS) {
            viewModel.loadNextPage()
        }
    }

    override fun onClearFiltersClick() = filterCoordinator.reset()

    override fun onFooterButtonClick() {
        val filter = filterCoordinator.snapshot().listFilter
        when {
            !filter.query.isNullOrEmpty() -> router.openSearch(filter.query.orEmpty(), SearchKind.SIMPLE)
            !filter.author.isNullOrEmpty() -> router.openSearch(filter.author.orEmpty(), SearchKind.AUTHOR)
            filter.tags.size == 1 -> router.openSearch(filter.tags.singleOrNull()?.title.orEmpty(), SearchKind.TAG)
        }
    }

    override fun onSecondaryErrorClick() {
        val url = viewModel.state.value.error?.exception?.getCauseUrl()
        if (url?.isHttpUrl() == true) {
            router.openBrowser(
                url = url,
                source = viewModel.source,
                title = viewModel.source.getTitle(requireContext()),
            )
        } else {
            showMessage(R.string.operation_not_supported)
        }
    }

    /** Downloads and installs the extension's update in place, then reloads extensions so the source picks it up. */
    override fun onTipPrimaryClick() {
        val packageName = viewModel.extensionUpdatePackage.value
        if (packageName == null || isInstallingUpdate) {
            return
        }
        isInstallingUpdate = true
        Toast.makeText(requireContext(), R.string.download_started, Toast.LENGTH_SHORT).show()
        viewLifecycleOwner.lifecycleScope.launch {
            val result = runCatchingCancellable {
                extensionUpdateInstaller.installUpdate(packageName)
            }.onFailure {
                it.printStackTraceDebug()
            }.getOrDefault(ExtensionUpdateInstaller.Result.FAILED)
            isInstallingUpdate = false
            val message = when (result) {
                ExtensionUpdateInstaller.Result.SUCCESS -> R.string.extension_updated
                ExtensionUpdateInstaller.Result.NO_UPDATE -> R.string.no_update_available
                ExtensionUpdateInstaller.Result.DOWNLOAD_FAILED -> R.string.extension_download_failed
                ExtensionUpdateInstaller.Result.INVALID -> R.string.shizuku_invalid_package
                ExtensionUpdateInstaller.Result.FAILED -> R.string.error_occurred
            }
            showMessage(message, Snackbar.LENGTH_LONG)
        }
    }

    private inner class RemoteListMenuProvider : MenuProvider {

        override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
            menuInflater.inflate(R.menu.opt_list_remote, menu)
        }

        override fun onMenuItemSelected(menuItem: MenuItem): Boolean = when (menuItem.itemId) {
            R.id.action_source_settings -> {
                router.openSourceSettings(viewModel.source)
                true
            }

            R.id.action_random -> {
                openRandomManga(viewModel::findRandomManga)
                true
            }

            R.id.action_filter -> {
                router.showFilterSheet()
                true
            }

            R.id.action_filter_reset -> {
                filterCoordinator.reset()
                true
            }

            else -> false
        }

        override fun onPrepareMenu(menu: Menu) {
            super.onPrepareMenu(menu)
            menu.findItem(R.id.action_filter_reset)?.isVisible = filterCoordinator.isFilterApplied
        }
    }

    companion object {

        const val ARG_SOURCE = "provider"

        /** Set when the opener applies a filter/sort right after creation (see MangaListActivity). */
        const val ARG_PRESET_FILTER = "preset_filter"

        // Like Mihon's paging prefetch distance. Asking only at the very end showed the loading
        // footer for the whole network round trip on every page.
        private const val PAGINATION_PREFETCH_ITEMS = 25

        fun newInstance(source: MangaSource) = RemoteListFragment().withArgs(1) {
            putString(ARG_SOURCE, source.name)
        }
    }
}
