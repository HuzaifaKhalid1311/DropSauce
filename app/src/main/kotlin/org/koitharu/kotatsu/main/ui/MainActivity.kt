package org.koitharu.kotatsu.main.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import androidx.activity.result.contract.ActivityResultContracts
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.MarginLayoutParams
import android.widget.LinearLayout
import androidx.activity.viewModels
import androidx.appcompat.view.ActionMode
import org.koitharu.kotatsu.core.ui.menu.MenuPopup
import androidx.core.graphics.Insets
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.MenuProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.TextViewCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.AppBarLayout.LayoutParams.SCROLL_FLAG_ENTER_ALWAYS
import com.google.android.material.appbar.AppBarLayout.LayoutParams.SCROLL_FLAG_NO_SCROLL
import com.google.android.material.appbar.AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL
import com.google.android.material.appbar.AppBarLayout.LayoutParams.SCROLL_FLAG_SNAP
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.search.SearchView
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.browser.AdListUpdateService
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.NavItem
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.ui.list.ListCheckpointView
import org.koitharu.kotatsu.core.ui.util.FadingAppbarMediator
import org.koitharu.kotatsu.core.ui.util.RecyclerViewOwner
import org.koitharu.kotatsu.core.ui.util.StatusBarScrim
import org.koitharu.kotatsu.core.ui.widgets.SlidingBottomNavigationView
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.applySystemAnimatorScale
import org.koitharu.kotatsu.core.util.ext.consume
import org.koitharu.kotatsu.core.util.ext.end
import org.koitharu.kotatsu.core.util.ext.getThemeColor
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
import org.koitharu.kotatsu.main.ui.welcome.OnboardingActivity
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.remotelist.ui.MangaSearchMenuProvider
import org.koitharu.kotatsu.search.ui.suggestion.SearchSuggestionListenerImpl
import org.koitharu.kotatsu.search.ui.suggestion.SearchSuggestionMenuProvider
import org.koitharu.kotatsu.search.ui.suggestion.SearchSuggestionViewModel
import org.koitharu.kotatsu.search.ui.suggestion.adapter.SearchSuggestionAdapter
import javax.inject.Inject

// a start whose process is younger than this is a cold one
private const val COLD_START_MAX_MS = 3000L

@AndroidEntryPoint
class MainActivity : BaseActivity<ActivityMainBinding>(), AppBarOwner, BottomNavOwner, ListCheckpointOwner,
	View.OnClickListener,
	MainNavigationDelegate.OnFragmentChangedListener,
	View.OnLayoutChangeListener,
	SearchView.TransitionListener {

	@Inject
	lateinit var settings: AppSettings

	private val viewModel by viewModels<MainViewModel>()
	private val searchSuggestionViewModel by viewModels<SearchSuggestionViewModel>()
	private lateinit var navigationDelegate: MainNavigationDelegate
	private lateinit var fadingAppbarMediator: FadingAppbarMediator
	private val overflowMenuProviders = mutableListOf<OverflowMenuProviderEntry>()
	private var isSearchFullyShown = false
	private var mainFabModeKey: String? = null
	private var lastBottomInset = 0
	private val shrinkFabRunnable = Runnable { viewBinding.fab?.shrink() }
	private var navSystemBarBottom: Int = 0
	private var barBlur: BarBlur? = null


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
		setSupportActionBar(viewBinding.searchBar)
		// Place the search icon inline, right before the hint, and centre the whole group.
		viewBinding.searchBar.textView.apply {
			gravity = android.view.Gravity.CENTER
			includeFontPadding = false
			setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
			// Tint here rather than in ic_search.xml: that drawable is shared with the epub reader's
			// search field, which is not a top-bar control and must keep its own colour.
			val topBarIconTint = ColorStateList.valueOf(context.getThemeColor(R.attr.colorTopBarIcon))
			TextViewCompat.setCompoundDrawableTintList(this, topBarIconTint)
			// The hint sits directly beside that icon, so it takes the same colour rather than the
			// search bar style's default, which would leave the pair mismatched.
			setHintTextColor(topBarIconTint)
			compoundDrawablePadding = resources.getDimensionPixelOffset(R.dimen.margin_small)
		}

		viewBinding.statusBarScrim.background = StatusBarScrim.drawable(this)

		viewBinding.fab?.setOnClickListener(this)
		viewBinding.navRail?.headerView?.findViewById<View>(R.id.railFab)?.setOnClickListener(this)
		viewBinding.bottomNav?.setOnContinueClickListener { viewModel.openLastReader() }
		viewBinding.bottomNav?.setOnContinueLongClickListener { viewModel.openLastDetails() }
		viewBinding.buttonOverflow.setOnClickListener(this::showMainOverflowMenu)
		viewBinding.buttonSettings.setOnClickListener {
			router.openSettings()
		}
		viewBinding.buttonUpdate.setOnClickListener { router.openAppUpdate(autoDownload = true) }
		viewBinding.buttonUpdateDismiss.setOnClickListener {
			viewModel.appUpdate.value?.let { settings.dismissedUpdateVersion = it.name }
			viewBinding.layoutUpdatePrompt.isVisible = false
		}
		viewBinding.buttonIncognitoDisable.setOnClickListener { viewModel.setIncognitoMode(false) }
		fadingAppbarMediator =
			FadingAppbarMediator(viewBinding.appbar, viewBinding.layoutSearch)

		navigationDelegate = MainNavigationDelegate(
			navBar = checkNotNull(bottomNav ?: viewBinding.navRail),
			fragmentManager = supportFragmentManager,
			settings = settings,
		)
		navigationDelegate.addOnFragmentChangedListener(this)
		navigationDelegate.onExploreReselected = {
			if (isSearchFullyShown) {
				viewBinding.searchView.hide()
			} else if (!viewBinding.searchView.isShowing) {
				viewBinding.searchView.show()
			}
		}
		navigationDelegate.onCreate(this, savedInstanceState)
		viewBinding.textViewTitle?.let { tv ->
			navigationDelegate.observeTitle().observe(this) { tv.text = it }
		}

		addMainOverflowMenuProvider(MainMenuProvider(viewModel))

		val exitCallback = ExitCallback(this, viewBinding.container)
		onBackPressedDispatcher.addCallback(exitCallback)
		onBackPressedDispatcher.addCallback(navigationDelegate)

		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !resources.getBoolean(R.bool.is_predictive_back_enabled)) {
			val legacySearchCallback = SearchViewLegacyBackCallback(viewBinding.searchView)
			viewBinding.searchView.addTransitionListener(legacySearchCallback)
			onBackPressedDispatcher.addCallback(legacySearchCallback)
		}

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
		viewModel.appUpdate.observe(this) { update ->
			// The dot stays for as long as the update does; only the bubble honours the dismissal.
			viewBinding.badgeSettingsUpdate.visibility = if (update != null) View.VISIBLE else View.GONE
			viewBinding.layoutUpdatePrompt.isVisible =
				update != null && update.name != settings.dismissedUpdateVersion
		}
		viewModel.isBottomNavPinned.observe(this, ::setNavbarPinned)
		searchSuggestionViewModel.isIncognitoModeEnabled.observe(this, this::onIncognitoModeChanged)
		viewBinding.bottomNav?.addOnLayoutChangeListener(this)
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			barBlur = BarBlur(viewBinding.container, viewBinding.bottomNav, ::resolveBottomBlurFactor)
		}
		settings.observe(AppSettings.KEY_BAR_BLUR).observe(this) { onBarBlurChanged() }
		setupContainerInsetsListener()
		viewBinding.searchView.addTransitionListener(this)
		viewBinding.searchView.addTransitionListener(exitCallback)
		observeFoldHinge()
		initSearch()
	}

	override fun onRestoreInstanceState(savedInstanceState: Bundle) {
		super.onRestoreInstanceState(savedInstanceState)
		isSearchFullyShown = viewBinding.searchView.isShowing
		adjustSearchUI(viewBinding.searchView.isShowing)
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
		if (!viewBinding.searchView.isShowing) {
			viewBinding.searchView.show()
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

	private fun showMainOverflowMenu(anchor: View) {
		val providers = overflowMenuProviders
			.filter { it.isActive }
			.map { it.provider }
		val popup = MenuPopup(anchor)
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
		navSystemBarBottom = barsInsets.bottom
		val searchBarDefaultMargin = resources.getDimensionPixelOffset(R.dimen.search_bar_margin_horizontal)
		viewBinding.layoutSearch.updateLayoutParams<MarginLayoutParams> {
			marginEnd = searchBarDefaultMargin + barsInsets.end(v)
			marginStart = if (viewBinding.navRail != null) {
				searchBarDefaultMargin
			} else {
				searchBarDefaultMargin + barsInsets.start(v)
			}
		}
		viewBinding.bottomNav?.updatePadding(
			left = barsInsets.left,
			right = barsInsets.right,
			bottom = barsInsets.bottom,
		)
		viewBinding.navRail?.updateLayoutParams<MarginLayoutParams> {
			marginStart = barsInsets.start(v)
			topMargin = barsInsets.top
			bottomMargin = barsInsets.bottom
		}
		updateCheckpointMargin(barsInsets.bottom)
		// No status bar to protect when it is hidden (the inset can still be non-zero on
		// cutout devices), so the scrim would just be a stray band at the top.
		val statusBarZone = if (settings.isStatusBarHidden) {
			0
		} else {
			(barsInsets.top * StatusBarScrim.HEIGHT_FACTOR).roundToInt()
		}
		viewBinding.statusBarScrim.updateLayoutParams { height = statusBarZone }
		barBlur?.statusBarZone = statusBarZone.toFloat()
		updateContainerBottomMargin()
		// The rail sits at the start edge, so nothing next to it needs the start insets. The cutout one
		// too: SearchView pads its back button by it, a gap in landscape with the camera on that side.
		val hasRail = viewBinding.navRail != null
		return insets.consume(v, typeMask, start = hasRail)
			.consume(v, WindowInsetsCompat.Type.displayCutout(), start = hasRail)
			.also { handleSearchSuggestionsInsets(it) }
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

	override fun onStateChanged(
		searchView: SearchView,
		previousState: SearchView.TransitionState,
		newState: SearchView.TransitionState,
	) {
		val wasOpened = previousState >= SearchView.TransitionState.SHOWING
		val isOpened = newState >= SearchView.TransitionState.SHOWING
		if (isOpened != wasOpened) {
			adjustSearchUI(isOpened)
			if (!isOpened) {
				searchSuggestionViewModel.clearTags()
			}
		}
		isSearchFullyShown = (newState == SearchView.TransitionState.SHOWN)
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

	private fun onOpenReader(manga: Manga) {
		val fab = viewBinding.fab ?: viewBinding.navRail?.headerView
		router.openReader(manga, fab)
	}

	private fun onFeedCounterChanged(counter: Int) {
		navigationDelegate.setCounter(NavItem.FEED, counter)
	}

	private fun onIncognitoModeChanged(isIncognito: Boolean) {
		var options = viewBinding.searchView.getEditText().imeOptions
		options = if (isIncognito) {
			options or EditorInfoCompat.IME_FLAG_NO_PERSONALIZED_LEARNING
		} else {
			options and EditorInfoCompat.IME_FLAG_NO_PERSONALIZED_LEARNING.inv()
		}
		viewBinding.searchView.getEditText().imeOptions = options
		viewBinding.layoutIncognito.isVisible = isIncognito
		invalidateOptionsMenu()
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
		isSearchOpened: Boolean = viewBinding.searchView.isShowing,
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

	private fun handleSearchSuggestionsInsets(insets: WindowInsetsCompat) {
		val typeMask = WindowInsetsCompat.Type.ime() or WindowInsetsCompat.Type.systemBars()
		val barsInsets = insets.getInsets(typeMask)
		// Add a gap between the active search field and the content below it (filter chips / suggestions).
		val topGap = resources.getDimensionPixelOffset(R.dimen.list_spacing_large)
		viewBinding.recyclerViewSearch.setPadding(barsInsets.left, topGap, barsInsets.right, barsInsets.bottom)
	}

	private fun initSearch() {
		val listener = SearchSuggestionListenerImpl(router, viewBinding.searchView, searchSuggestionViewModel)
		val adapter = SearchSuggestionAdapter(listener)
		viewBinding.searchView.toolbar.addMenuProvider(
			SearchSuggestionMenuProvider(this, searchSuggestionViewModel),
		)
		viewBinding.searchView.editText.addTextChangedListener(listener)
		viewBinding.recyclerViewSearch.adapter = adapter
		viewBinding.searchView.editText.setOnEditorActionListener(listener)

		viewBinding.searchView.observeState()
			.map { if (it >= SearchView.TransitionState.SHOWING) SearchView.TransitionState.SHOWING else it }
			.distinctUntilChanged()
			.flatMapLatest { state ->
				when {
					state >= SearchView.TransitionState.SHOWING -> searchSuggestionViewModel.suggestion
					// Emptied once fully closed, so reopening never flashes the last list (ticked genres and all).
					state == SearchView.TransitionState.HIDDEN -> flowOf(emptyList())
					else -> emptyFlow()
				}
			}.observe(this, adapter)
		// Tapping the bar goes back to a text search: the ticked genres are dropped.
		viewBinding.searchView.editText.setOnTouchListener { _, event ->
			if (event.actionMasked == MotionEvent.ACTION_UP) {
				searchSuggestionViewModel.clearTags()
			}
			false
		}
		searchSuggestionViewModel.onError.observeEvent(
			this,
			SnackbarErrorObserver(viewBinding.recyclerViewSearch, null),
		)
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
		val blur = barBlur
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
		val spacer = viewBinding.foldHingeSpacer ?: return
		lifecycleScope.launch {
			WindowInfoTracker.getOrCreate(this@MainActivity)
				.windowLayoutInfo(this@MainActivity)
				.collect { layoutInfo ->
					val hingeWidth = layoutInfo.displayFeatures
						.filterIsInstance<FoldingFeature>()
						.firstOrNull { it.isSeparating && it.orientation == FoldingFeature.Orientation.VERTICAL }
						?.bounds
						?.width()
						?: 0
					spacer.isVisible = hingeWidth > 0
					spacer.updateLayoutParams<LinearLayout.LayoutParams> {
						width = hingeWidth
					}
				}
		}
	}

	private fun SearchView.observeState() = callbackFlow {
		val listener = SearchView.TransitionListener { _, _, state ->
			trySendBlocking(state)
		}
		addTransitionListener(listener)
		awaitClose { removeTransitionListener(listener) }
	}

	private companion object {

		private const val FAB_SHRINK_DELAY_MS = 1500L
		private const val ACTION_MODE_TOP_BAR_FADE_DURATION_MS = 150L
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
