package org.koitharu.kotatsu.search.ui.multi

import android.os.Bundle
import android.view.View
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.WindowInsetsCompat
import coil3.ImageLoader
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.util.ShareHelper
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.databinding.ActivitySearchBinding
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.search.domain.SearchKind
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import javax.inject.Inject

@AndroidEntryPoint
class SearchActivity : BaseActivity<ActivitySearchBinding>() {

	@Inject
	lateinit var coil: ImageLoader

	private val viewModel by viewModels<SearchViewModel>()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setContentView(ActivitySearchBinding.inflate(layoutInflater))

		viewBinding.composeView.setViewCompositionStrategy(
			ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
		)

		val actions = object : SearchResultsActions {
			override fun onBackClick() {
				dispatchNavigateUp()
			}

			override fun onSearchKindChanged(kind: SearchKind) {
				viewModel.setSearchKind(kind)
			}

			override fun onNovelScopeChanged(isNovel: Boolean) {
				viewModel.setNovelScope(isNovel)
			}

			override fun onPinnedOnlyChanged(enabled: Boolean) {
				viewModel.setPinnedOnly(enabled)
			}

			override fun onLocalOnlyChanged(enabled: Boolean) {
				viewModel.setLocalOnly(enabled)
			}

			override fun onClearFilters() {
				viewModel.clearFilters()
			}

			override fun onRetry() {
				viewModel.retryActiveScope()
			}

			override fun onSourceMoreClick(section: SearchResultsListModel) {
				if (section.listFilter == null) {
					router.openSearch(section.source, viewModel.query)
				} else {
					router.openList(section.source, section.listFilter, section.sortOrder)
				}
			}

			override fun onMangaClick(item: MangaListModel) {
				router.openDetails(item.toMangaWithOverride())
			}

			override fun onReadClick(manga: Manga) {
				router.openReader(manga)
			}

			override fun onShareSelected(ids: Set<Long>) {
				val items = viewModel.getItems(ids)
				if (items.isNotEmpty()) {
					ShareHelper(this@SearchActivity).shareMangaLinks(items)
				}
			}

			override fun onFavouriteSelected(ids: Set<Long>) {
				val items = viewModel.getItems(ids)
				if (items.isNotEmpty()) {
					router.showFavoriteDialog(items)
				}
			}

			override fun onSaveSelected(ids: Set<Long>) {
				val items = viewModel.getItems(ids)
				if (items.isNotEmpty()) {
					router.showDownloadDialog(items, viewBinding.composeView)
				}
			}
		}

		viewBinding.composeView.setContent {
			val kind by viewModel.kind.collectAsState()
			val isNovelScope by viewModel.novelScope.collectAsState()
			val pinnedOnly by viewModel.pinnedOnly.collectAsState()
			val localOnly by viewModel.localOnly.collectAsState()
			val gridScale by viewModel.gridScale.collectAsState()
			val isTitleTapToReadEnabled by viewModel.isTitleTapToReadEnabled.collectAsState()
			val mangaState by viewModel.mangaState.collectAsState()
			val novelState by viewModel.novelState.collectAsState()
			val rememberedActions = remember { actions }

			DropSauceTheme {
				SearchResultsScreen(
					query = viewModel.query,
					kind = kind,
					isNovelScope = isNovelScope,
					pinnedOnly = pinnedOnly,
					localOnly = localOnly,
					gridScale = gridScale,
					isTitleTapToReadEnabled = isTitleTapToReadEnabled,
					mangaState = mangaState,
					novelState = novelState,
					imageLoader = coil,
					actions = rememberedActions,
				)
			}
		}

		viewModel.onError.observeEvent(this, SnackbarErrorObserver(viewBinding.composeView, null))
	}

	// Let Compose consume systemBars & displayCutout insets directly.
	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat = insets
}
