package org.koitharu.kotatsu.main.ui

import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup.MarginLayoutParams
import androidx.activity.viewModels
import androidx.appcompat.view.ActionMode
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.graphics.Insets
import androidx.core.net.toUri
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.MenuProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import androidx.core.view.doOnLayout
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.animation.doOnEnd
import androidx.core.view.doOnPreDraw
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.view.updatePaddingRelative
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import coil3.ImageLoader
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.AppBarLayout.LayoutParams.SCROLL_FLAG_ENTER_ALWAYS
import com.google.android.material.appbar.AppBarLayout.LayoutParams.SCROLL_FLAG_NO_SCROLL
import com.google.android.material.appbar.AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL
import com.google.android.material.appbar.AppBarLayout.LayoutParams.SCROLL_FLAG_SNAP
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.BuildConfig
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.browser.AdListUpdateService
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.github.VersionId
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.NavItem
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.dialog.showTextInputDialog
import org.koitharu.kotatsu.core.ui.list.ListCheckpointView
import org.koitharu.kotatsu.core.ui.menu.MenuPopup
import org.koitharu.kotatsu.core.ui.util.FadingAppbarMediator
import org.koitharu.kotatsu.core.ui.util.RecyclerViewOwner
import org.koitharu.kotatsu.core.ui.util.StatusBarScrim
import org.koitharu.kotatsu.core.ui.widgets.SlidingBottomNavigationView
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.applySystemAnimatorScale
import org.koitharu.kotatsu.core.util.ext.consume
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.setOptionalIconsVisibleCompat
import org.koitharu.kotatsu.core.util.ext.start
import org.koitharu.kotatsu.databinding.ActivityMainBinding
import org.koitharu.kotatsu.details.service.MangaPrefetchService
import org.koitharu.kotatsu.favourites.ui.container.FavouritesContainerFragment
import org.koitharu.kotatsu.history.ui.HistoryListFragment
import org.koitharu.kotatsu.local.ui.LocalIndexUpdateService
import org.koitharu.kotatsu.local.ui.LocalStorageCleanupWorker
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner
import org.koitharu.kotatsu.main.ui.owners.BottomNavOwner
import org.koitharu.kotatsu.main.ui.owners.ListCheckpointOwner
import org.koitharu.kotatsu.main.ui.topbar.MainTopBanners
import org.koitharu.kotatsu.main.ui.topbar.MainTopBar
import org.koitharu.kotatsu.main.ui.welcome.OnboardingActivity
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.remotelist.ui.MangaSearchMenuProvider
import org.koitharu.kotatsu.scrobbling.discord.data.DiscordRepository
import org.koitharu.kotatsu.search.domain.SearchKind
import org.koitharu.kotatsu.search.domain.joinTagQuery
import org.koitharu.kotatsu.search.ui.suggestion.SearchOverlayActions
import org.koitharu.kotatsu.search.ui.suggestion.SearchOverlayScreen
import org.koitharu.kotatsu.search.ui.suggestion.SearchSuggestionViewModel
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import org.koitharu.kotatsu.settings.discord.startDiscordSignIn
import javax.inject.Inject
import kotlin.math.roundToInt

// a start whose process is younger than this is a cold one
private const val COLD_START_MAX_MS = 3000L
private const val KEY_SEARCH_OPEN = "search_open"

@AndroidEntryPoint
class MainActivity : BaseActivity<ActivityMainBinding>(), AppBarOwner, BottomNavOwner, ListCheckpointOwner,
	View.OnClickListener,
	MainNavigationDelegate.OnFragmentChangedListener,
	View.OnLayoutChangeListener {

	@Inject
	lateinit var settings: AppSettings

	@Inject
	lateinit var coil: ImageLoader

	@Inject
	lateinit var discordRepository: DiscordRepository

	private val viewModel by viewModels<MainViewModel>()
	private val searchSuggestionViewModel by viewModels<SearchSuggestionViewModel>()
	private lateinit var navigationDelegate: MainNavigationDelegate
	private lateinit var fadingAppbarMediator: FadingAppbarMediator
	private val overflowMenuProviders = mutableListOf<OverflowMenuProviderEntry>()
	private val isSearchOpen = MutableStateFlow(false)
	private var mainFabModeKey: String? = null
	private var lastBottomInset = 0
	private val shrinkFabRunnable = Runnable { viewBinding.fab?.shrink() }
	private var navSystemBarBottom: Int = 0
	private var barBlur: BarBlur? = null
	private var lastStatusBarZone: Int = 0
	private var railSyncAnimator: ValueAnimator? = null

	private val topBarLeftInsetPx = mutableIntStateOf(0)
	private val topBarRightInsetPx = mutableIntStateOf(0)
	private val overlayLeftInsetPx = mutableIntStateOf(0)
	private val overlayRightInsetPx = mutableIntStateOf(0)
	private val currentTabTitle = mutableStateOf("")
	private val hasAppUpdate = mutableStateOf(false)
	private val showUpdatePrompt = mutableStateOf(false)
	private val showWhatsNew = mutableStateOf(false)
	private var latestSearchPillBounds = Rect()
	private val openSearchAnchorBounds = mutableStateOf(Rect())
	private val isSearchOverlayActive = mutableStateOf(false)
	private val searchScopeTab = mutableStateOf<NavItem?>(null)

	override val appBar: AppBarLayout
		get() = viewBinding.appbar

	override val bottomNav: SlidingBottomNavigationView?
		get() = viewBinding.bottomNav

	override val snackbarAnchor: View?
		get() = viewBinding.snackbarAnchor

	override val listCheckpointButton: ListCheckpointView
		get() = viewBinding.buttonCheckpoint

	override fun onCreate(savedInstanceState: Bundle?) {
		val splash = installSplashScreen()
		super.onCreate(savedInstanceState)
		// Colours the splash of the next launch (older versions always draw the manifest's splash theme);
		// the system stores it, so keep the binder call off the main thread
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			val splashTheme = settings.colorScheme.splashThemeResId
			lifecycleScope.launch(Dispatchers.Default) { splashScreen.setSplashScreenTheme(splashTheme) }
		}
		if (!settings.isOnboardingCompleted) {
			startActivity(Intent(this, OnboardingActivity::class.java))
			finish()
			return
		}
		setContentView(ActivityMainBinding.inflate(layoutInflater))
		// Android 12+ plays the intro and then fades the splash out itself, so a fast start would cut the intro off.
		// Only a fresh launch at the task root comes with a splash; recreations and in-app starts have none to wait for.
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && savedInstanceState == null && isTaskRoot) {
			val now = SystemClock.uptimeMillis()
			// a cold start's splash went up with the process, a warm one (process already running) just now
			val introStart = Process.getStartUptimeMillis().takeIf { now - it < COLD_START_MAX_MS } ?: now
			val introEnd = introStart + resources.getInteger(R.integer.splash_screen_duration)
			splash.setKeepOnScreenCondition { SystemClock.uptimeMillis() < introEnd }
		}

		viewBinding.statusBarScrim.background = StatusBarScrim.drawable(this)

		viewBinding.fab?.setOnClickListener(this)
		viewBinding.navRail?.headerView?.findViewById<View>(R.id.railFab)?.apply {
			setOnClickListener(this@MainActivity)
			setOnLongClickListener {
				viewModel.openLastDetails()
				true
			}
		}
		viewBinding.bottomNav?.setOnContinueClickListener { viewModel.openLastReader() }
		viewBinding.bottomNav?.setOnContinueLongClickListener { viewModel.openLastDetails() }
		fadingAppbarMediator = FadingAppbarMediator(viewBinding.appbar, viewBinding.layoutSearch)

		navigationDelegate = MainNavigationDelegate(
			navBar = checkNotNull(bottomNav ?: viewBinding.navRail),
			fragmentManager = supportFragmentManager,
			settings = settings,
		)
		navigationDelegate.onNavRailExpandedChanged = { startNavRailBodySync() }
		viewBinding.navRail?.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
			if (railSyncAnimator?.isRunning != true) {
				syncMainContentRailMargin(right - left)
			}
		}
		navigationDelegate.addOnFragmentChangedListener(this)
		navigationDelegate.observeTitle().observe(this) { title ->
			currentTabTitle.value = title?.toString().orEmpty()
		}
		navigationDelegate.onExploreReselected = {
			if (isSearchOpen.value) {
				closeSearch()
			} else {
				openSearch()
			}
		}
		navigationDelegate.onCreate(this, savedInstanceState)

		addMainOverflowMenuProvider(MainMenuProvider(viewModel))

		val exitCallback = ExitCallback(this, viewBinding.container, isSearchOpen)
		onBackPressedDispatcher.addCallback(exitCallback)
		onBackPressedDispatcher.addCallback(navigationDelegate)

		if (savedInstanceState == null) {
			onFirstStart()
		}

		viewModel.onOpenReader.observeEvent(this, this::onOpenReader)
		viewModel.onOpenLastDetails.observeEvent(this) { router.openDetails(it) }
		viewModel.onError.observeEvent(this, SnackbarErrorObserver(viewBinding.container, null))
		viewModel.isLoading.observe(this, this::onLoadingStateChanged)
		viewModel.isResumeEnabled.observe(this, this::onResumeEnabledChanged)
		settings.observe(AppSettings.KEY_NAV_LEGACY).observe(this) { adjustFabVisibility() }
		viewModel.feedCounter.observe(this, ::onFeedCounterChanged)
		viewModel.hasExtensionUpdates.observe(this) { hasUpdates ->
			navigationDelegate.setCounter(NavItem.EXPLORE, if (hasUpdates) -1 else 0)
		}
		showWhatsNew.value = settings.lastSeenVersion.let {
			it == null || VersionId(BuildConfig.VERSION_NAME) > VersionId(it)
		}
		viewModel.appUpdate.observe(this) { update ->
			// The dot stays for as long as the update does; only the bubble honours the dismissal.
			hasAppUpdate.value = update != null
			showUpdatePrompt.value = update != null && viewModel.shouldPromptUpdate(update)
		}
		viewModel.isBottomNavPinned.observe(this, ::setNavbarPinned)
		viewBinding.bottomNav?.addOnLayoutChangeListener(this)
		settings.observe(AppSettings.KEY_BAR_BLUR).observe(this) { onBarBlurChanged() }
		setupContainerInsetsListener()
		setupTopBarCompose()
		setupSearchOverlayCompose()
		observeFoldHinge()

		if (savedInstanceState?.getBoolean(KEY_SEARCH_OPEN, false) == true) {
			openSearch()
		}
	}

	override fun onDestroy() {
		railSyncAnimator?.cancel()
		railSyncAnimator = null
		super.onDestroy()
	}

	override fun onSaveInstanceState(outState: Bundle) {
		super.onSaveInstanceState(outState)
		outState.putBoolean(KEY_SEARCH_OPEN, isSearchOpen.value)
	}

	override fun onRestoreInstanceState(savedInstanceState: Bundle) {
		super.onRestoreInstanceState(savedInstanceState)
		navigationDelegate.syncSelectedItem()
	}

	override fun onFragmentChanged(
		fragment: Fragment,
		fromUser: Boolean,
		transition: MainNavigationDelegate.TabTransition,
	) {
		adjustFabVisibility(topFragment = fragment)
		adjustAppbar(topFragment = fragment, transition = transition)
		barBlur?.invalidate()
		if (fromUser) {
			actionModeDelegate.finishActionMode()
			viewBinding.appbar.setExpanded(true)
		}
	}

	override fun onSupportNavigateUp(): Boolean {
		if (!isSearchOpen.value) {
			openSearch()
		}
		return true
	}

	override fun addMenuProvider(provider: MenuProvider, owner: LifecycleOwner, state: Lifecycle.State) {
		if (provider !is MangaSearchMenuProvider) { // do not duplicate search menu item
			addMainOverflowMenuProvider(provider, owner, state)
		}
	}

	override fun onClick(v: View) {
		when (v.id) {
			R.id.fab, R.id.railFab -> {
				v.hapticFeedback(HapticEffect.CONFIRM)
				viewModel.openLastReader()
			}
		}
	}

	private fun setupTopBarCompose() {
		val isWide = viewBinding.navRail != null
		viewBinding.layoutSearch.setViewCompositionStrategy(
			ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
		)
		viewBinding.layoutSearch.setContent {
			val density = LocalDensity.current
			val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
			val leftDp = with(density) { topBarLeftInsetPx.intValue.toDp() }
			val rightDp = with(density) { topBarRightInsetPx.intValue.toDp() }
			val startDp = if (isRtl) rightDp else leftDp
			val endDp = if (isRtl) leftDp else rightDp

			DropSauceTheme {
				MainTopBar(
					isWide = isWide,
					tabTitle = currentTabTitle.value,
					hasAppUpdate = hasAppUpdate.value,
					hideSearchPill = isSearchOverlayActive.value,
					startInset = startDp,
					endInset = endDp,
					onSettingsClick = { router.openSettings() },
					onSearchClick = { bounds -> openSearch(bounds) },
					onOverflowClick = { bounds ->
						showMainOverflowMenu(viewBinding.layoutSearch, bounds.takeUnless { it.isEmpty })
					},
					onSearchPillBoundsChanged = { bounds -> latestSearchPillBounds = bounds },
				)
			}
		}

		viewBinding.topBanners.setViewCompositionStrategy(
			ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
		)
		viewBinding.topBanners.setContent {
			val density = LocalDensity.current
			val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
			val leftDp = with(density) { topBarLeftInsetPx.intValue.toDp() }
			val rightDp = with(density) { topBarRightInsetPx.intValue.toDp() }
			val startDp = if (isRtl) rightDp else leftDp
			val endDp = if (isRtl) leftDp else rightDp
			val isIncognito by viewModel.isIncognitoModeEnabled.collectAsStateWithLifecycle()

			DropSauceTheme {
				MainTopBanners(
					showUpdatePrompt = showUpdatePrompt.value,
					showWhatsNew = showWhatsNew.value,
					showIncognitoBanner = isIncognito,
					startInset = startDp,
					endInset = endDp,
					onUpdateClick = { router.openAppUpdate(autoDownload = true) },
					onUpdateDismissClick = {
						viewModel.appUpdate.value?.let { settings.dismissedUpdateVersion = it.name }
						showUpdatePrompt.value = false
					},
					onWhatsNewClick = {
						val since = settings.lastSeenVersion.orEmpty()
						dismissWhatsNew()
						router.openWhatsNew(since)
					},
					onWhatsNewDismissClick = ::dismissWhatsNew,
					onDisableIncognitoClick = { viewModel.setIncognitoMode(false) },
				)
			}
		}
	}

	private fun dismissWhatsNew() {
		settings.lastSeenVersion = BuildConfig.VERSION_NAME
		showWhatsNew.value = false
	}

	private fun setupSearchOverlayCompose() {
		viewBinding.searchOverlay.setViewCompositionStrategy(
			ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
		)
		val overlayActions = object : SearchOverlayActions {
			override fun onQueryChanged(query: String) {
				searchSuggestionViewModel.onQueryChanged(query)
			}

			override fun onSubmitQuery(query: String, kind: SearchKind) {
				val trimmed = query.trim()
				if (trimmed.isEmpty()) return
				router.openSearch(trimmed, kind)
				if (kind != SearchKind.TAG) {
					searchSuggestionViewModel.saveQuery(trimmed)
				}
				// Deliberately left open: coming back from results lands on the search screen again.
			}

			override fun onOpenLink(url: String) {
				router.openDetails(url.toUri())
			}

			override fun onRemoveQuery(query: String) {
				searchSuggestionViewModel.deleteQuery(query)
			}

			override fun onClearHistoryClick() {
				showConfirmDialog(
					context = this@MainActivity,
					icon = R.drawable.ic_clear_all,
					title = getString(R.string.clear_search_history),
					message = getString(R.string.text_clear_search_history_prompt),
					confirmLabel = getString(R.string.clear),
					destructive = true,
				) {
					searchSuggestionViewModel.clearSearchHistory()
				}
			}

			override fun onMangaClick(manga: Manga) {
				router.openDetails(manga)
			}

			override fun onToggleTag(tag: String) {
				searchSuggestionViewModel.toggleTag(tag)
			}

			override fun onRemoveTagClick(tag: String) {
				showConfirmDialog(
					context = this@MainActivity,
					icon = R.drawable.ic_delete,
					title = tag,
					message = getString(R.string.remove_quick_genre_message),
					confirmLabel = getString(R.string.remove),
					destructive = true,
				) {
					searchSuggestionViewModel.removeQuickTag(tag)
				}
			}

			override fun onAddTagClick() {
				showTextInputDialog(
					context = this@MainActivity,
					icon = R.drawable.ic_quick_tag_add,
					title = getString(R.string.add_quick_genre),
					hint = getString(R.string.genre),
					onConfirm = searchSuggestionViewModel::addQuickTag,
				)
			}

			override fun onClearTags() {
				searchSuggestionViewModel.clearTags()
			}

			override fun onSearchSelectedTags() {
				val genres = searchSuggestionViewModel.selectedTags.value
				if (genres.isNotEmpty()) {
					router.openSearch(joinTagQuery(genres), SearchKind.TAG)
				}
			}

			override fun onSourceClick(source: MangaSource) {
				router.openList(source, null, null)
			}

			override fun onSourceSettingsClick(source: MangaSource) {
				router.openSourceSettings(source)
			}

			override fun onSourceHideClick(source: MangaSource) {
				searchSuggestionViewModel.hideSourceSuggestion(source)
			}

			override fun onOpenFinished() {
				if (isSearchOpen.value) {
					adjustSearchUI(isOpened = true)
				}
			}

			override fun onScopeClick(tab: NavItem) = with(searchSuggestionViewModel.scope) {
				value = tab.takeIf { value != it }
			}

			override fun onCloseRequest() {
				closeSearch()
			}

			override fun onCloseFinished() {
				if (!isSearchOpen.value) {
					isSearchOverlayActive.value = false
					viewBinding.searchOverlay.isVisible = false
					searchSuggestionViewModel.onQueryChanged("")
					searchSuggestionViewModel.clearTags()
					searchSuggestionViewModel.scope.value = null
					adjustSearchUI(isOpened = false)
				}
			}
		}

		viewBinding.searchOverlay.setContent {
			val density = LocalDensity.current
			val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
			val leftDp = with(density) { overlayLeftInsetPx.intValue.toDp() }
			val rightDp = with(density) { overlayRightInsetPx.intValue.toDp() }
			val startDp = if (isRtl) rightDp else leftDp
			val endDp = if (isRtl) leftDp else rightDp

			val open by isSearchOpen.collectAsState()
			val query by searchSuggestionViewModel.query.collectAsStateWithLifecycle()
			val emptyUiState by searchSuggestionViewModel.emptyOverlayState.collectAsStateWithLifecycle()
			val typingUiState by searchSuggestionViewModel.typingOverlayState.collectAsStateWithLifecycle()
			val scope by searchSuggestionViewModel.scope.collectAsStateWithLifecycle()
			val scopedResults by searchSuggestionViewModel.scopedResults.collectAsStateWithLifecycle()
			val isIncognito by viewModel.isIncognitoModeEnabled.collectAsStateWithLifecycle()
			val anchorBounds = openSearchAnchorBounds.value
			val rememberedActions = remember { overlayActions }

			DropSauceTheme {
				SearchOverlayScreen(
					isOpen = open,
					query = query,
					emptyUiState = emptyUiState,
					typingUiState = typingUiState,
					scopeTab = searchScopeTab.value,
					searchScope = scope,
					scopedResults = scopedResults,
					isIncognito = isIncognito,
					anchorBoundsInWindow = anchorBounds,
					startInset = startDp,
					endInset = endDp,
					imageLoader = coil,
					actions = rememberedActions,
					onMorphVisibleChanged = { visible -> isSearchOverlayActive.value = visible },
				)
			}
		}

		searchSuggestionViewModel.onError.observeEvent(
			this,
			SnackbarErrorObserver(viewBinding.container, null),
		)
	}

	private fun openSearch(pillBounds: Rect? = null) {
		val bounds = pillBounds?.takeUnless { it.isEmpty } ?: latestSearchPillBounds
		openSearchAnchorBounds.value = Rect(bounds)
		val wasClosing = !isSearchOpen.value && viewBinding.searchOverlay.isVisible
		if (wasClosing) {
			searchSuggestionViewModel.onQueryChanged("")
			searchSuggestionViewModel.clearTags()
			searchSuggestionViewModel.scope.value = null
		}
		viewBinding.searchOverlay.isVisible = true
		if (!isSearchOpen.value) {
			searchScopeTab.value = when (navigationDelegate.primaryFragment) {
				is FavouritesContainerFragment -> NavItem.FAVORITES
				is HistoryListFragment -> NavItem.HISTORY
				else -> null
			}
			isSearchOpen.value = true
		}
	}

	private fun closeSearch() {
		if (!isSearchOpen.value) return
		isSearchOpen.value = false
	}

	private fun addMainOverflowMenuProvider(
		provider: MenuProvider,
		owner: LifecycleOwner? = null,
		state: Lifecycle.State = Lifecycle.State.CREATED,
	) {
		val entry = OverflowMenuProviderEntry(provider, owner, state)
		overflowMenuProviders += entry
		owner?.lifecycle?.addObserver(
			LifecycleEventObserver { _, event ->
				if (event == Lifecycle.Event.ON_DESTROY) {
					overflowMenuProviders -= entry
				}
			},
		)
	}

	private fun showMainOverflowMenu(anchor: View, anchorBounds: Rect? = null) {
		val providers = overflowMenuProviders
			.filter { it.isActive }
			.map { it.provider }
		val popup = MenuPopup(anchor, anchorBounds)
		val menu = popup.menu
		providers.forEach { it.onCreateMenu(menu, popup.menuInflater) }
		providers.forEach { it.onPrepareMenu(menu) }
		if (!menu.hasVisibleItems()) {
			return
		}
		menu.setOptionalIconsVisibleCompat(true)
		popup.setForceShowIcon(true)
		popup.setOnMenuItemClickListener { item ->
			providers.any { it.onMenuItemSelected(item) }
		}
		popup.setOnDismissListener {
			providers.forEach { it.onMenuClosed(menu) }
		}
		popup.show()
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val typeMask = WindowInsetsCompat.Type.systemBars()
		val barsInsets = insets.getInsets(typeMask)
		val cutoutInsets = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
		navSystemBarBottom = barsInsets.bottom
		val hasRail = viewBinding.navRail != null
		val isRtl = v.layoutDirection == View.LAYOUT_DIRECTION_RTL
		val rawLeft = maxOf(barsInsets.left, cutoutInsets.left)
		val rawRight = maxOf(barsInsets.right, cutoutInsets.right)
		overlayLeftInsetPx.intValue = rawLeft
		overlayRightInsetPx.intValue = rawRight
		topBarLeftInsetPx.intValue = if (hasRail && !isRtl) 0 else rawLeft
		topBarRightInsetPx.intValue = if (hasRail && isRtl) 0 else rawRight

		viewBinding.bottomNav?.updatePadding(
			left = barsInsets.left,
			right = barsInsets.right,
			bottom = barsInsets.bottom,
		)
		val railStartInset = maxOf(barsInsets.start(v), cutoutInsets.start(v))
		viewBinding.navRail?.let { rail ->
			rail.updatePaddingRelative(
				start = railStartInset,
				top = barsInsets.top,
				bottom = barsInsets.bottom,
			)
			if (railSyncAnimator?.isRunning != true && rail.width > 0) {
				syncMainContentRailMargin(rail.width)
			}
		}
		updateCheckpointMargin(barsInsets.bottom)
		// No status bar to protect when it is hidden (the inset can still be non-zero on
		// cutout devices), so the scrim would just be a stray band at the top.
		val statusBarZone = if (settings.isStatusBarHidden) {
			0
		} else {
			(barsInsets.top * StatusBarScrim.HEIGHT_FACTOR).roundToInt()
		}
		lastStatusBarZone = statusBarZone
		viewBinding.statusBarScrim.updateLayoutParams { height = statusBarZone }
		barBlur?.statusBarZone = statusBarZone.toFloat()
		updateContainerBottomMargin()
		// The rail sits at the start edge, so nothing next to it needs the start insets (system bars or cutout).
		return insets.consume(v, typeMask, start = hasRail)
			.consume(v, WindowInsetsCompat.Type.displayCutout(), start = hasRail)
	}

	override fun onLayoutChange(
		v: View?,
		left: Int,
		top: Int,
		right: Int,
		bottom: Int,
		oldLeft: Int,
		oldTop: Int,
		oldRight: Int,
		oldBottom: Int,
	) {
		if (top != oldTop || bottom != oldBottom) {
			updateContainerBottomMargin()
			updateCheckpointMargin()
			if (settings.isNavBarPinned && !settings.isLegacyNavigationBar) {
				ViewCompat.requestApplyInsets(viewBinding.container)
			}
		}
	}

	override fun onSupportActionModeStarted(mode: ActionMode) {
		super.onSupportActionModeStarted(mode)
		adjustFabVisibility()
		bottomNav?.hide()
		viewBinding.layoutSearch.fadeOutForActionMode()
		updateContainerBottomMargin()
	}

	override fun onSupportActionModeFinished(mode: ActionMode) {
		super.onSupportActionModeFinished(mode)
		adjustFabVisibility()
		bottomNav?.show()
		actionModeDelegate.runAfterActionModeExit {
			viewBinding.layoutSearch.fadeInAfterActionMode()
			updateContainerBottomMargin()
		}
	}

	/**
	 * Tracks [NavigationRailView]'s 500ms ChangeBounds width transition frame-by-frame during
	 * Choreographer's animation pass (registered in doOnPreDraw, right after TransitionManager
	 * starts its own animator) so mainContent resizes in exact 1:1 lockstep with the rail edge
	 * on the same vsync without clipping or blank gaps.
	 */
	private fun startNavRailBodySync() {
		val rail = viewBinding.navRail ?: return
		railSyncAnimator?.cancel()
		rail.doOnPreDraw {
			railSyncAnimator?.cancel()
			railSyncAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
				duration = RAIL_SYNC_DURATION_MS
				addUpdateListener { syncMainContentRailMargin(rail.width) }
				doOnEnd { syncMainContentRailMargin(rail.width) }
				start()
			}
		}
	}

	private fun syncMainContentRailMargin(railWidth: Int) {
		val content = viewBinding.mainContent ?: return
		if (railWidth <= 0) return
		val lp = content.layoutParams as? MarginLayoutParams ?: return
		if (lp.marginStart != railWidth) {
			if (content.isInLayout) {
				content.post { syncMainContentRailMargin(viewBinding.navRail?.width ?: railWidth) }
				return
			}
			lp.marginStart = railWidth
			content.layoutParams = lp
		}
	}

	private fun onOpenReader(manga: Manga) {
		val fab = viewBinding.fab ?: viewBinding.navRail?.headerView
		router.openReader(manga, fab)
	}

	private fun onFeedCounterChanged(counter: Int) {
		navigationDelegate.setCounter(NavItem.FEED, counter)
	}

	private fun onLoadingStateChanged(isLoading: Boolean) {
		adjustFabVisibility()
	}

	private fun onResumeEnabledChanged(isEnabled: Boolean) {
		adjustFabVisibility(isResumeEnabled = isEnabled)
	}

	private fun onFirstStart() {
		lifecycleScope.launch(Dispatchers.Main) { // not a default `Main.immediate` dispatcher
			withContext(Dispatchers.Default) {
				LocalStorageCleanupWorker.enqueue(applicationContext)
			}
			withResumed {
				try {
					MangaPrefetchService.prefetchLast(this@MainActivity)
					startService(Intent(this@MainActivity, LocalIndexUpdateService::class.java))
					if (settings.isAdBlockEnabled) {
						startService(Intent(this@MainActivity, AdListUpdateService::class.java))
					}
				} catch (e: IllegalStateException) {
					// BackgroundServiceStartNotAllowedException if AMS hasn't completed process state transition
					e.printStackTraceDebug()
				}
				if (settings.consumeDiscordSignInNotice()) {
					showConfirmDialog(
						context = this@MainActivity,
						icon = R.drawable.ic_discord,
						title = getString(R.string.discord),
						message = getString(R.string.discord_sign_in_again),
						confirmLabel = getString(R.string.discord_sign_in),
					) {
						startDiscordSignIn(this@MainActivity, discordRepository)
					}
				}
			}
		}
	}

	// The appbar keeps fitsSystemWindows=false on every tab: the WindowInsetHolder child provides the
	// status bar clearance. Toggling fitsSystemWindows per-tab (as Favourites used to) left AppBarLayout
	// with a stale pinned-inset region and scroll range after switching, randomly locking it expanded.
	private fun adjustAppbar(topFragment: Fragment, transition: MainNavigationDelegate.TabTransition) {
		if (topFragment is FavouritesContainerFragment) {
			fadingAppbarMediator.bind()
			topFragment.showTabsInAppBar(transition)
		} else {
			fadingAppbarMediator.unbind()
			val favourites = supportFragmentManager
				.findFragmentByTag(FavouritesContainerFragment::class.java.name)
			(favourites as? FavouritesContainerFragment)?.hideTabsFromAppBar(transition)
		}
	}

	private fun adjustFabVisibility(
		isResumeEnabled: Boolean = viewModel.isResumeEnabled.value,
		topFragment: Fragment? = navigationDelegate.primaryFragment,
		isSearchOpened: Boolean = isSearchOpen.value,
	) {
		val fragment = if (topFragment?.isAdded == true) {
			topFragment
		} else {
			navigationDelegate.primaryFragment
		}
		// When the modern floating bar is shown, the "continue reading" action lives on it as a
		// standalone circular button (handled below), so it must never appear as a FAB. The nav rail
		// (landscape, tablets) carries it in its header on every tab, like the floating bar does. Only
		// the legacy bottom bar keeps a FAB, inside the history tab, where it doesn't cover other lists.
		val useFloatingContinue = viewBinding.bottomNav != null && !settings.isLegacyNavigationBar
		if (!useFloatingContinue && isResumeEnabled && !actionModeDelegate.isActionModeStarted &&
			!isSearchOpened && (viewBinding.navRail != null || fragment is HistoryListFragment)
		) {
			showMainFab("continue", ::configureContinueFab)
		} else {
			hideMainFab()
		}
		viewBinding.bottomNav?.setContinueVisible(useFloatingContinue && isResumeEnabled)
	}

	private fun showMainFab(
		modeKey: String,
		configure: (ExtendedFloatingActionButton) -> Unit,
	) {
		navigationDelegate.navRailHeader?.railFab?.let { railFab ->
			configure(railFab)
			railFab.isVisible = true
		}
		val fab = viewBinding.fab ?: run {
			mainFabModeKey = modeKey
			return
		}
		configure(fab)
		val isModeChanged = mainFabModeKey != modeKey
		mainFabModeKey = modeKey
		if (!fab.isVisible || isModeChanged) {
			fab.show()
			if (viewBinding.buttonCheckpoint.isShowing) {
				// The "where you left off" pill sits in the same band - stay icon-sized so they fit.
				fab.shrink()
			} else {
				// Show the full label, then collapse to just the icon after a short delay every time the
				// owning page is (re)opened.
				fab.extend()
				fab.removeCallbacks(shrinkFabRunnable)
				fab.postDelayed(shrinkFabRunnable, FAB_SHRINK_DELAY_MS)
			}
		}
	}

	private fun hideMainFab() {
		navigationDelegate.navRailHeader?.railFab?.isVisible = false
		mainFabModeKey = null
		val fab = viewBinding.fab ?: return
		if (fab.isVisible) {
			fab.removeCallbacks(shrinkFabRunnable)
			fab.hide()
		}
	}

	private fun configureContinueFab(fab: ExtendedFloatingActionButton) {
		fab.setText(R.string._continue)
		fab.setIconResource(R.drawable.ic_read)
		fab.isEnabled = !viewModel.isLoading.value
	}

	private fun adjustSearchUI(isOpened: Boolean) {
		// Pinned nav must stay non-scrolling after the search closes (e.g. returning from search results).
		val appBarScrollFlags = if (isOpened) {
			SCROLL_FLAG_NO_SCROLL
		} else if (settings.isNavBarPinned) {
			SCROLL_FLAG_ENTER_ALWAYS or SCROLL_FLAG_SNAP
		} else {
			SCROLL_FLAG_SCROLL or SCROLL_FLAG_ENTER_ALWAYS or SCROLL_FLAG_SNAP
		}
		viewBinding.insetsHolder.updateLayoutParams<AppBarLayout.LayoutParams> {
			scrollFlags = appBarScrollFlags
		}
		if (isOpened) {
			viewBinding.buttonCheckpoint.hide()
		}
		adjustFabVisibility(isSearchOpened = isOpened)
		bottomNav?.showOrHide(!isOpened)
		updateContainerBottomMargin()
	}

	private fun setNavbarPinned(isPinned: Boolean) {
		val bottomNavBar = viewBinding.bottomNav
		bottomNavBar?.isPinned = isPinned
		for (view in viewBinding.appbar.children) {
			val lp = view.layoutParams as? AppBarLayout.LayoutParams ?: continue
			val scrollFlags = if (isPinned) {
				lp.scrollFlags and SCROLL_FLAG_SCROLL.inv()
			} else {
				lp.scrollFlags or SCROLL_FLAG_SCROLL
			}
			if (scrollFlags != lp.scrollFlags) {
				lp.scrollFlags = scrollFlags
				view.layoutParams = lp
			}
		}
		updateContainerBottomMargin()
		// Re-dispatch window insets so child fragments update their RecyclerView bottom padding.
		ViewCompat.requestApplyInsets(viewBinding.container)
	}

	private fun setupContainerInsetsListener() {
		// When the nav bar is pinned, augment the bottom system-bar inset dispatched to child
		// fragments by the pill's visual height. Fragment RecyclerViews apply this as bottom
		// padding, so the last row can always be scrolled fully into view above the bar — without
		// adding a container margin that would break the edge-to-edge look of the gesture area.
		ViewCompat.setOnApplyWindowInsetsListener(viewBinding.container) { _, windowInsets ->
			val extraBottom = if (settings.isNavBarPinned && !settings.isLegacyNavigationBar) {
				((viewBinding.bottomNav?.height ?: 0) - navSystemBarBottom).coerceAtLeast(0)
			} else {
				0
			}
			if (extraBottom == 0) {
				windowInsets
			} else {
				val type = WindowInsetsCompat.Type.systemBars()
				val current = windowInsets.getInsets(type)
				WindowInsetsCompat.Builder(windowInsets)
					.setInsets(
						type,
						Insets.of(current.left, current.top, current.right, current.bottom + extraBottom),
					)
					.build()
			}
		}
	}

	/**
	 * Lifts the "jump back" pill clear of the floating navigation bar. Anchoring it to the bar
	 * instead only centred it on the bar's top edge, leaving half the pill hidden behind it.
	 */
	private fun updateCheckpointMargin(bottomInset: Int = lastBottomInset) {
		lastBottomInset = bottomInset
		val navHeight = viewBinding.bottomNav?.let { it.height - it.paddingBottom } ?: 0
		val gap = if (viewBinding.bottomNav != null) 0 else resources.getDimensionPixelOffset(R.dimen.margin_small)
		viewBinding.buttonCheckpoint.updateLayoutParams<MarginLayoutParams> {
			bottomMargin = bottomInset + navHeight + gap
		}
		viewBinding.snackbarAnchor?.updateLayoutParams<MarginLayoutParams> {
			bottomMargin = viewBinding.bottomNav?.height ?: 0
		}
	}

	private fun onBarBlurChanged() {
		val blur = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && settings.isBarBlurEnabled) {
			barBlur ?: BarBlur(viewBinding.container, viewBinding.bottomNav, ::resolveBottomBlurFactor).also {
				it.statusBarZone = lastStatusBarZone.toFloat()
				barBlur = it
			}
		} else {
			barBlur
		}
		blur?.isEnabled = settings.isBarBlurEnabled
		// The blur brings its own status bar fade; the plain scrim is the fallback.
		viewBinding.statusBarScrim.isVisible = blur?.isEnabled != true
	}

	private fun resolveBottomBlurFactor(screenBottomInContainer: Float, barOverlap: Float): Float {
		val fragment = navigationDelegate.primaryFragment ?: return 1f
		if (fragment is BottomBlurFactorProvider) {
			return fragment.getBottomBlurFactor(screenBottomInContainer, barOverlap)
		}
		val recyclerView = (fragment as? RecyclerViewOwner)?.recyclerView ?: return 1f
		return recyclerView.bottomBlurFactor(viewBinding.container, screenBottomInContainer, barOverlap)
	}

	private fun updateContainerBottomMargin() {
		// The bottom navigation bar is a floating pill. Content fills the full height *behind* it
		// so the bar looks floating — the container never gets a bottom margin for the nav bar.
		// Extra scrollable space when pinned is handled by augmenting window insets dispatched to
		// child fragments (see the container insets listener set up in onCreate).
		with(viewBinding.container) {
			val params = layoutParams as MarginLayoutParams
			if (params.bottomMargin != 0) {
				params.bottomMargin = 0
				layoutParams = params
			}
		}
	}

	private fun View.fadeOutForActionMode() {
		animate().cancel()
		isInvisible = false
		animate()
			.alpha(0f)
			.setDuration(ACTION_MODE_TOP_BAR_FADE_DURATION_MS)
			.applySystemAnimatorScale(context)
			.withEndAction {
				isInvisible = true
				alpha = 0f
			}
			.start()
	}

	private fun View.fadeInAfterActionMode() {
		animate().cancel()
		val targetAlpha = fadingAppbarMediator.targetAlpha
		alpha = 0f
		isInvisible = false
		animate()
			.alpha(targetAlpha)
			.setDuration(ACTION_MODE_TOP_BAR_FADE_DURATION_MS)
			.applySystemAnimatorScale(context)
			.withEndAction {
				alpha = targetAlpha
			}
			.start()
	}

	private fun observeFoldHinge() {
		if (viewBinding.navRail == null) return
		lifecycleScope.launch {
			WindowInfoTracker.getOrCreate(this@MainActivity)
				.windowLayoutInfo(this@MainActivity)
				.collect { layoutInfo ->
					val hinge = layoutInfo.displayFeatures.filterIsInstance<FoldingFeature>()
						.firstOrNull { it.isSeparating && it.orientation == FoldingFeature.Orientation.VERTICAL }
						?.bounds?.takeIf { it.width() > 0 }
					// A continuous home list cannot draw through an opaque hinge.
					val root = viewBinding.root
					root.doOnLayout {
						when {
							hinge == null -> root.updatePadding(left = 0, right = 0)
							hinge.left < root.width - hinge.right -> root.updatePadding(left = hinge.right, right = 0)
							else -> root.updatePadding(left = 0, right = root.width - hinge.left)
						}
					}
				}
		}
	}

	private companion object {

		private const val FAB_SHRINK_DELAY_MS = 1500L
		private const val ACTION_MODE_TOP_BAR_FADE_DURATION_MS = 150L
		private const val RAIL_SYNC_DURATION_MS = 560L
	}
}

private data class OverflowMenuProviderEntry(
	val provider: MenuProvider,
	val owner: LifecycleOwner?,
	val minState: Lifecycle.State,
) {

	val isActive: Boolean
		get() = owner?.lifecycle?.currentState?.isAtLeast(minState) ?: true
}
