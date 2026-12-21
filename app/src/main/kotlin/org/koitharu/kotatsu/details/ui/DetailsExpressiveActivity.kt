package org.koitharu.kotatsu.details.ui

import android.app.assist.AssistContent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.fragment.app.commitNow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.map
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.ReaderIntent
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.os.AppShortcutManager
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.util.MenuInvalidator
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.favourites.ui.categories.select.DefaultCategoryDialog
import org.koitharu.kotatsu.core.util.ext.toUriOrNull
import org.koitharu.kotatsu.parsers.util.nullIfEmpty
import org.koitharu.kotatsu.databinding.ActivityDetailsExpressiveBinding
import org.koitharu.kotatsu.details.service.MangaPrefetchService
import org.koitharu.kotatsu.details.ui.model.ChapterListItem
import org.koitharu.kotatsu.details.ui.pager.ChaptersPagesSheet
import org.koitharu.kotatsu.details.ui.pager.ChaptersPagesSheet.Companion.detailsSheetSurfaceColor
import org.koitharu.kotatsu.download.ui.worker.DownloadStartedObserver
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.settings.compose.rememberBooleanPref
import org.koitharu.kotatsu.settings.compose.rememberDetailsBackdropBlurPref
import coil3.ImageLoader
import javax.inject.Inject
import org.koitharu.kotatsu.core.model.isNsfw
import com.google.android.material.R as materialR
import kotlin.math.roundToInt

/**
 * Brand-new Material 3 Expressive details screen, rendered entirely with Jetpack Compose. It shares
 * [DetailsViewModel] and the [org.koitharu.kotatsu.details.ui.pager.ChaptersPagesSheet] bottom sheet
 * with the legacy [DetailsActivity], but lays everything out fresh: a frosted cover backdrop, an
 * oversized rounded poster, playful stat pills, and large tactile cards.
 */
@AndroidEntryPoint
class DetailsExpressiveActivity :
	BaseActivity<ActivityDetailsExpressiveBinding>() {

	@Inject lateinit var coil: ImageLoader
	@Inject lateinit var settings: AppSettings
	@Inject lateinit var shortcutManager: AppShortcutManager

	private val viewModel: DetailsViewModel by viewModels()

	/** The quick-add button asked for a default category; the title is added once one is picked. */
	private var isQuickFavouritePending = false
	private lateinit var menuProvider: DetailsMenuProvider

	/** Where the chapters popup's top edge opens, on screen (px); NaN until laid out. */
	var chaptersSheetTop = Float.NaN
		private set

	private val topInset = mutableIntStateOf(0)
	private val bottomInset = mutableIntStateOf(0)
	private var isDarkTheme = false

	// Pull-to-refresh is only allowed when the content is scrolled to the top, so the gesture never
	// fires mid-scroll. The chapters list now lives in a modal sheet, so it can't interfere here.
	private var contentAtTop = true

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setContentView(ActivityDetailsExpressiveBinding.inflate(layoutInflater))
		WindowCompat.setDecorFitsSystemWindows(window, false)
		isDarkTheme = ColorUtils.calculateLuminance(getThemeColor(android.R.attr.colorBackground)) <= 0.5
		WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = !isDarkTheme
		setDisplayHomeAsUp(isEnabled = true, showUpAsClose = false)
		supportActionBar?.setDisplayShowTitleEnabled(false)
		setupChaptersPane()
		setupContent()
		setupSwipeRefresh()

		menuProvider = DetailsMenuProvider(
			activity = this,
			viewModel = viewModel,
			snackbarHost = viewBinding.composeView,
			appShortcutManager = shortcutManager,
		)
		addMenuProvider(menuProvider)

		val menuInvalidator = MenuInvalidator(this)
		viewModel.isStatsAvailable.observe(this, Lifecycle.State.STARTED, menuInvalidator)
		viewModel.remoteManga.observe(this, Lifecycle.State.STARTED, menuInvalidator)
		viewModel.mangaDetails.observe(this, Lifecycle.State.STARTED) {
			it?.let { d -> title = d.toManga().title }
			invalidateOptionsMenu()
		}
		viewModel.onTrackingProgressSynced.observeEvent(this) { chapter ->
			Toast.makeText(
				this,
				getString(R.string.tracking_progress_synced, chapter),
				Toast.LENGTH_SHORT,
			).show()
		}
		viewModel.onActionDone
			.filterNot { router.isChapterPagesSheetShown() }
			.observeEvent(this, ReversibleActionObserver(viewBinding.composeView))
		viewModel.onError
			.filterNot { router.isChapterPagesSheetShown() }
			.observeEvent(
				this,
				DetailsErrorObserver(
					activity = this,
					snackbarHost = viewBinding.composeView,
					bottomSheet = null,
					viewModel = viewModel,
					resolver = exceptionResolver,
				),
			)
		viewModel.onMangaRemoved.observeEvent(this) { finishAfterTransition() }
		viewModel.onPdfConverted.observeEvent(this) { book ->
			if (book == null) {
				Snackbar.make(viewBinding.composeView, R.string.convert_to_epub_no_text, Snackbar.LENGTH_LONG).show()
			} else {
				showConfirmDialog(
					context = this,
					icon = R.drawable.ic_delete,
					title = getString(R.string.convert_to_epub_remove_pdf),
					message = getString(R.string.convert_to_epub_remove_pdf_message),
					confirmLabel = getString(R.string.remove_pdf),
					destructive = true,
					secondaryLabel = getString(R.string.keep_both),
					onSecondary = { router.openDetails(book) },
					onCancel = { router.openDetails(book) },
				) {
					router.openDetails(book)
					viewModel.deleteLocal() // finishes this screen once the PDF is gone
				}
			}
		}
		viewModel.onQuickFavouriteBlocked.observeEvent(this) { hasCategories ->
			if (hasCategories) {
				// First use: ask for the default category, then finish the add.
				isQuickFavouritePending = true
				router.showDefaultCategoryDialog()
			} else {
				viewModel.getMangaOrNull()?.let { router.showFavoriteDialog(it, null) }
			}
		}
		supportFragmentManager.setFragmentResultListener(DefaultCategoryDialog.REQUEST_KEY, this) { _, _ ->
			if (isQuickFavouritePending) {
				isQuickFavouritePending = false
				viewModel.quickFavourite()
			}
		}
		viewModel.onDownloadStarted
			.filterNot { router.isChapterPagesSheetShown() }
			.observeEvent(this, DownloadStartedObserver(viewBinding.composeView))
		viewModel.chapters.observe(this, Lifecycle.State.STARTED, PrefetchObserver(this, viewModel::getSourceMangaOrNull))
	}

	override fun onProvideAssistContent(outContent: AssistContent) {
		super.onProvideAssistContent(outContent)
		viewModel.getMangaOrNull()?.publicUrl?.toUriOrNull()?.let { outContent.webUri = it }
	}

	override fun isNsfwContent(): Flow<Boolean> =
		viewModel.manga.map { it?.isNsfw() == true }

	private fun setupContent() {
		val actions = DetailsExpressiveActions(
			onCoverClick = { manga ->
				val url = viewModel.coverUrl.value ?: return@DetailsExpressiveActions
				router.openImage(url = url, source = manga.source, manga = manga)
			},
			onTitleClick = { title ->
				router.showMangaTitleDialog(
					title.nullIfEmpty() ?: return@DetailsExpressiveActions,
					viewModel.getMangaOrNull()?.source ?: return@DetailsExpressiveActions,
				)
			},
			onSourceClick = { manga -> router.openList(manga.source, null, null) },
			onLocalClick = { manga -> router.showLocalInfoDialog(manga) },
			onFavoriteClick = { manga -> router.showFavoriteDialog(manga, null) },
			onQuickFavoriteClick = viewModel::quickFavourite,
			onAuthorClick = { author ->
				router.showAuthorDialog(author, viewModel.getMangaOrNull()?.source ?: return@DetailsExpressiveActions)
			},
			onTagClick = { tag -> router.showTagDialog(tag) },
			onScrobblingMore = {
				router.showScrobblingSelectorSheet(
					manga = viewModel.getMangaOrNull() ?: return@DetailsExpressiveActions,
					scrobblerService = viewModel.scrobblingInfo.value.firstOrNull()?.scrobbler,
				)
			},
			onScrobblingCardClick = { index -> router.showScrobblingInfoSheet(index) },
			onRelatedMore = { manga -> router.openRelated(manga) },
			onRelatedClick = { manga -> router.openDetails(manga) },
			onReadClick = { openReader(isIncognitoMode = false) },
			onIncognitoClick = { openReader(isIncognitoMode = true) },
			onForgetHistoryClick = { viewModel.removeFromHistory() },
			// The two-pane layout always shows the chapters, so there's nothing to open.
			onChaptersClick = if (viewBinding.containerChapters == null) {
				{ router.showChapterPagesSheet() }
			} else {
				null
			},
			onChaptersSheetAnchorMoved = { chaptersSheetTop = it },
		)
		val hasSharedBackdrop = viewBinding.composeViewBackdrop != null
		viewBinding.composeViewBackdrop?.apply {
			setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
			setContent {
				org.koitharu.kotatsu.settings.compose.DropSauceTheme {
					val details by viewModel.mangaDetails.collectAsStateWithLifecycle()
					val coverRefreshes by viewModel.coverRefreshes.collectAsStateWithLifecycle()
					val backdropUrl by viewModel.backdropUrl.collectAsStateWithLifecycle()
					val isBackdropEnabled by rememberBooleanPref(AppSettings.KEY_DETAILS_BACKDROP, true)
					val backdropBlurAmount by rememberDetailsBackdropBlurPref(AppSettings.KEY_DETAILS_BACKDROP_BLUR_AMOUNT, 2)
					val surface = MaterialTheme.colorScheme.surface
					Box(
						modifier = Modifier
							.fillMaxSize()
							.background(surface),
					) {
						if (isBackdropEnabled && backdropUrl != null) {
							ExpressiveBackdrop(
								url = backdropUrl!!,
								coverRefreshes = coverRefreshes,
								manga = details?.toManga(),
								imageLoader = coil,
								surface = surface,
								blurAmount = backdropBlurAmount,
							)
						}
					}
				}
			}
		}

		viewBinding.composeView.setViewCompositionStrategy(
			ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
		)
		viewBinding.composeView.setContent {
			org.koitharu.kotatsu.settings.compose.DropSauceTheme {
				val density = androidx.compose.ui.platform.LocalDensity.current
				val details by viewModel.mangaDetails.collectAsStateWithLifecycle()
				val history by viewModel.historyInfo.collectAsStateWithLifecycle()
				val loading by viewModel.isLoading.collectAsStateWithLifecycle()
				val favs by viewModel.favouriteCategories.collectAsStateWithLifecycle()
				val scrob by viewModel.scrobblingInfo.collectAsStateWithLifecycle()
				val related by viewModel.relatedManga.collectAsStateWithLifecycle()
				val localSize by viewModel.localSize.collectAsStateWithLifecycle()
				val srcTitle by viewModel.cachedSourceTitle.collectAsStateWithLifecycle()
				val coverUrl by viewModel.coverUrl.collectAsStateWithLifecycle()
				val coverRefreshes by viewModel.coverRefreshes.collectAsStateWithLifecycle()
				val backdropUrl by viewModel.backdropUrl.collectAsStateWithLifecycle()
				val tags by viewModel.tags.collectAsStateWithLifecycle()
				val favLabel = favs.takeIf { it.isNotEmpty() }?.joinToString { it.title }

				val isBackdropEnabled by rememberBooleanPref(AppSettings.KEY_DETAILS_BACKDROP, true)
				val backdropBlurAmount by rememberDetailsBackdropBlurPref(AppSettings.KEY_DETAILS_BACKDROP_BLUR_AMOUNT, 2)

				DetailsExpressiveScreen(
					details = details,
					tags = tags,
					historyInfo = history,
					isLoading = loading,
					favouriteCount = favs.size,
					favouriteLabel = favLabel,
					scrobblings = scrob,
					related = related,
					localSize = localSize,
					sourceTitle = srcTitle,
					imageLoader = coil,
					coverUrl = coverUrl,
					coverRefreshes = coverRefreshes,
					backdropUrl = backdropUrl,
					isBackdropEnabled = isBackdropEnabled,
					backdropBlurAmount = backdropBlurAmount,
					showBackdrop = !hasSharedBackdrop,
					style = settings.detailsUiMode,
					topInset = with(density) { topInset.intValue.toDp() },
					bottomContentPadding = with(density) { bottomInset.intValue.toDp() },
					onScroll = ::onContentScroll,
					actions = actions,
				)
			}
		}
	}

	// Transfer the open sheet when the window gains or loses the chapters pane.
	private fun setupChaptersPane() {
		val fm = supportFragmentManager
		val pane = fm.findFragmentByTag(TAG_CHAPTERS_PANE)
		val popup = fm.fragments.filterIsInstance<ChaptersPagesSheet>().firstOrNull { it !== pane }
		val container = viewBinding.containerChapters
		if (container == null) {
			if (pane == null) return
			val reopen = pane.arguments?.getBoolean(RETURN_TO_SHEET) == true || viewModel.chaptersQuery.value.isNotEmpty()
			val state = if (reopen) fm.saveFragmentInstanceState(pane) else null
			fm.commitNow { remove(pane) }
			if (reopen && popup == null) {
				ChaptersPagesSheet().apply {
					setInitialSavedState(state)
					show(fm, javaClass.name)
				}
			}
			return
		}
		styleFloatingChaptersSidebar(container)
		if (pane != null && popup == null) return
		val replacement = ChaptersPagesSheet()
		if (popup != null) {
			replacement.setInitialSavedState(fm.saveFragmentInstanceState(popup))
			replacement.arguments = Bundle().apply { putBoolean(RETURN_TO_SHEET, true) }
		}
		fm.commitNow {
			if (popup != null) remove(popup)
			if (pane != null) remove(pane)
			add(R.id.container_chapters, replacement, TAG_CHAPTERS_PANE)
		}
	}

	private fun styleFloatingChaptersSidebar(container: View) {
		val density = resources.displayMetrics.density
		val radius = density * 28f
		val strokePx = (density * 1f).roundToInt().coerceAtLeast(1)
		val fillColor = detailsSheetSurfaceColor()
		val borderColor = ColorUtils.setAlphaComponent(getThemeColor(materialR.attr.colorOutlineVariant), 115)
		container.background = GradientDrawable().apply {
			shape = GradientDrawable.RECTANGLE
			cornerRadius = radius
			setColor(fillColor)
		}
		container.foreground = GradientDrawable().apply {
			shape = GradientDrawable.RECTANGLE
			cornerRadius = radius
			setColor(Color.TRANSPARENT)
			setStroke(strokePx, borderColor)
		}
		container.clipToOutline = true
	}

	private fun setupSwipeRefresh() {
		val swipeRefresh = viewBinding.swipeRefreshLayout
		swipeRefresh.setOnRefreshListener { viewModel.reload() }
		viewModel.isLoading.observe(this, Lifecycle.State.STARTED) { swipeRefresh.isRefreshing = it }
		updateSwipeRefreshEnabled()
	}

	private fun updateSwipeRefreshEnabled() {
		viewBinding.swipeRefreshLayout.isEnabled = contentAtTop
	}

	// Opens the reader for the current/first chapter, mirroring the read button's behaviour: it bails
	// out with a hint if the last-read chapter is no longer available, and surfaces a toast when an
	// incognito session is started so the mode change is obvious.
	private fun openReader(isIncognitoMode: Boolean) {
		val manga = viewModel.getMangaOrNull() ?: return
		if (viewModel.historyInfo.value.isChapterMissing) {
			Snackbar.make(viewBinding.composeView, R.string.chapter_is_missing, Snackbar.LENGTH_SHORT).show()
			return
		}
		val intentBuilder = ReaderIntent.Builder(this)
			.manga(manga)
			.branch(viewModel.selectedBranchValue)
		if (isIncognitoMode) {
			intentBuilder.incognito()
		}
		router.openReader(intentBuilder.build())
		if (isIncognitoMode) {
			Toast.makeText(this, R.string.incognito_mode, Toast.LENGTH_SHORT).show()
		}
	}

	// The back button (top-left) and the action (overflow) pill (top-right) both stay pinned/floating
	// at all times, regardless of scroll position. No surface scrim fades in and the toolbar title
	// stays hidden, so the bar never turns into a solid bar on scroll. We only track whether the
	// content is at the top so pull-to-refresh is enabled only there.
	private fun onContentScroll(scrollY: Int) {
		contentAtTop = scrollY <= 0
		updateSwipeRefreshEnabled()
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
		val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
		topInset.intValue = bars.top
		bottomInset.intValue = bars.bottom
		val rtl = v.layoutDirection == View.LAYOUT_DIRECTION_RTL
		val split = viewBinding.containerChapters != null
		val left = if (split && rtl) 0 else safe.left
		val right = if (split && !rtl) 0 else safe.right
		viewBinding.swipeRefreshLayout.updatePadding(left = left, right = right)
		viewBinding.appbar.updatePadding(left = left, right = right, top = bars.top)
		viewBinding.containerChapters?.let { sidebar ->
			val gapPx = (resources.displayMetrics.density * 14f).roundToInt()
			val endSafe = if (rtl) safe.left else safe.right
			sidebar.updateLayoutParams<ViewGroup.MarginLayoutParams> {
				topMargin = bars.top + gapPx
				bottomMargin = bars.bottom + gapPx
				marginStart = gapPx / 2
				marginEnd = endSafe + gapPx
			}
		}
		// Match the rest of the app: rest the refresh indicator just under the status bar (the same
		// offset the old details screen used), not pushed down below the whole top bar.
		viewBinding.swipeRefreshLayout.setProgressViewOffset(false, bars.top, bars.top + 180)
		return insets
	}

	private companion object {
		const val TAG_CHAPTERS_PANE = "chapters_pane"
		const val RETURN_TO_SHEET = "return_to_sheet"
	}

	private class PrefetchObserver(
		private val context: android.content.Context,
		private val manga: () -> Manga?,
	) : kotlinx.coroutines.flow.FlowCollector<List<ChapterListItem>?> {
		private var isCalled = false
		override suspend fun emit(value: List<ChapterListItem>?) {
			if (value.isNullOrEmpty() || isCalled) return
			val manga = manga() ?: return
			isCalled = true
			val item = value.find { it.isCurrent } ?: value.first()
			MangaPrefetchService.prefetchPages(context, manga, item.chapter)
		}
	}
}
