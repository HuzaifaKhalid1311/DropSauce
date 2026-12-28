package org.koitharu.kotatsu.settings

import org.koitharu.kotatsu.scrobbling.bulk.BulkTrackFragment
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.activity.BackEventCompat
import androidx.activity.addCallback
import androidx.activity.viewModels
import androidx.compose.runtime.mutableStateOf
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.doOnLayout
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePaddingRelative
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.commit
import androidx.fragment.app.commitNow
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.CollapsingToolbarLayout
import com.google.android.material.transition.MaterialSharedAxis
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.MangaSource
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.ui.widgets.FitTitleCollapsingToolbarLayout
import org.koitharu.kotatsu.core.util.ext.end
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.start
import org.koitharu.kotatsu.core.util.ext.bindExpandedSearchTitle
import org.koitharu.kotatsu.core.util.ext.textAndVisible
import android.widget.TextView
import org.koitharu.kotatsu.databinding.ActivitySettingsBinding
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner
import org.koitharu.kotatsu.settings.search.SettingsItem
import org.koitharu.kotatsu.settings.search.SettingsSearchFragment
import org.koitharu.kotatsu.settings.search.SettingsSearchViewModel
import org.koitharu.kotatsu.settings.sources.ExtensionsSettingsFragment
import org.koitharu.kotatsu.settings.sources.SourceSettingsFragment
import org.koitharu.kotatsu.settings.tracker.TrackerSettingsFragment
import org.koitharu.kotatsu.sync.SyncFeature

@AndroidEntryPoint
class SettingsActivity :
	BaseActivity<ActivitySettingsBinding>(),
	AppBarOwner {

	override val appBar: AppBarLayout
		get() = viewBinding.appbar

	private val isMasterDetails
		get() = viewBinding.containerMaster != null

	private val viewModel: SettingsSearchViewModel by viewModels()
	internal val selectedSection = mutableStateOf<Class<out Fragment>?>(null)
	private var isPoppingBackStackForSection = false

	/** Whether the title was up in the top bar on each page of the back stack, to put it back there on return. */
	private val collapsedHeaders = ArrayList<Boolean>()
	private var isRecreated = false

	/** Null in the two-pane layout, where the title doesn't move. */
	private val headerTransition by lazy {
		findViewById<FitTitleCollapsingToolbarLayout>(R.id.collapsingToolbarLayout)?.let {
			SettingsHeaderTransition(appBar, it)
		}
	}
	private var isGoingBack = false
	private var titleBeforeBack: CharSequence? = null

	/** The search results share the app bar and move it, so this is how the page below them was. */
	private var collapsedBeforeSearch: Boolean? = null

	// A section picked on the rail has no phone back-stack entry after rotation.
	private val backToSections by lazy {
		onBackPressedDispatcher.addCallback(this, enabled = false) {
			isEnabled = false
			openDefaultFragment()
			appBar.setExpanded(true, false)
		}
	}

	override fun setTitle(title: CharSequence?) {
		super.setTitle(title)
		findViewById<CollapsingToolbarLayout>(R.id.collapsingToolbarLayout)?.title = title
	}

	override fun setTitle(titleId: Int) {
		setTitle(getText(titleId))
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setContentView(ActivitySettingsBinding.inflate(layoutInflater))
		setDisplayHomeAsUp(isEnabled = true, showUpAsClose = false)
		isRecreated = savedInstanceState != null
		savedInstanceState?.getBooleanArray(STATE_COLLAPSED_HEADERS)?.let { collapsedHeaders.addAll(it.asIterable()) }
		val fm = supportFragmentManager
		fm.addOnBackStackChangedListener(object : FragmentManager.OnBackStackChangedListener {
			override fun onBackStackChanged() = Unit

			// Called for each of the two pages, and for a back swipe as soon as it starts
			override fun onBackStackChangeStarted(fragment: Fragment, pop: Boolean) {
				if (!pop || isGoingBack) return
				isGoingBack = true
				titleBeforeBack = title
				headerTransition?.start()
			}

			override fun onBackStackChangeProgressed(backEventCompat: BackEventCompat) {
				if (isGoingBack) headerTransition?.setFraction(backEventCompat.progress)
			}

			override fun onBackStackChangeCommitted(fragment: Fragment, pop: Boolean) {
				if (!isGoingBack) return
				isGoingBack = false
				headerTransition?.finish(isCollapsed = collapsedHeaders.lastOrNull() == true)
				if (collapsedHeaders.isNotEmpty()) collapsedHeaders.removeAt(collapsedHeaders.lastIndex)
			}

			override fun onBackStackChangeCancelled() {
				if (!isGoingBack) return
				isGoingBack = false
				title = titleBeforeBack
				headerTransition?.cancel()
			}
		})
		val currentFragment = fm.findFragmentById(R.id.container)
		if (currentFragment == null || (isMasterDetails && currentFragment is RootSettingsFragment)) {
			openDefaultFragment()
		}
		val master = fm.findFragmentById(R.id.container_master)
		if (!isMasterDetails && master != null) fm.commitNow { remove(master) }
		if (isMasterDetails && master == null) {
			supportFragmentManager.commit {
				setReorderingAllowed(true)
				replace(R.id.container_master, RootSettingsFragment())
			}
		}
		if (isMasterDetails) {
			// Portrait pushes Root -> Section onto the back stack; in two-pane mode
			// Root is already on the left, so popping back to it should exit Settings.
			fm.addOnBackStackChangedListener {
				if (!isPoppingBackStackForSection && fm.findFragmentById(R.id.container) is RootSettingsFragment) {
					finish()
				}
			}
		} else if (intent.action == null) {
			fun updateBack() {
				backToSections.isEnabled = fm.backStackEntryCount == 0 &&
					fm.findFragmentById(R.id.container)?.let { it !is RootSettingsFragment } == true
			}
			updateBack()
			fm.addOnBackStackChangedListener { updateBack() }
		}
		viewModel.isSearchActive.observe(this, ::toggleSearchMode)
		viewModel.onNavigateToPreference.observeEvent(this, ::navigateToPreference)
		observeFoldHinge()
	}

	override fun onSaveInstanceState(outState: Bundle) {
		super.onSaveInstanceState(outState)
		outState.putBooleanArray(STATE_COLLAPSED_HEADERS, collapsedHeaders.toBooleanArray())
	}

	private fun isHeaderCollapsed() = headerTransition?.isCollapsed == true

	/** After a rotation or a theme change the app bar starts expanded, even over a scrolled page. */
	internal fun onPageShown(isScrolled: Boolean) {
		if (isRecreated && isScrolled) appBar.setExpanded(false, false)
		isRecreated = false
	}

	override fun dispatchNavigateUp() {
		if (!isMasterDetails && intent.action == null && backToSections.isEnabled) {
			backToSections.handleOnBackPressed()
		} else {
			super.dispatchNavigateUp()
		}
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
		val isTablet = viewBinding.containerMaster != null
		viewBinding.appbar.updatePaddingRelative(
			start = bars.start(v),
			top = bars.top,
			end = if (isTablet) 0 else bars.end(v),
		)
		viewBinding.textViewHeader?.updateLayoutParams<ViewGroup.MarginLayoutParams> {
			marginEnd = bars.end(v)
			topMargin = bars.top
		}
		return insets
	}

	/**
	 * While the search action view is expanded, Toolbar hides the CollapsingToolbarLayout's title
	 * anchor, so the CTL cannot draw the title even in the expanded position. Swap in a real
	 * TextView at the expanded title's exact position for the duration of the search.
	 */
	private fun applySearchTitleOverlay(isSearchActive: Boolean) {
		val ctl = findViewById<CollapsingToolbarLayout>(R.id.collapsingToolbarLayout) ?: return
		findViewById<TextView>(R.id.text_title_search)?.bindExpandedSearchTitle(ctl, ctl.title, isSearchActive)
	}

	fun setSectionTitle(title: CharSequence?) {
		if (!hasViewBinding()) return
		viewBinding.textViewHeader?.apply {
			textAndVisible = title
			selectedSection.value = supportFragmentManager.findFragmentById(R.id.container)?.javaClass
		} ?: setTitle(title ?: getString(R.string.settings))
	}

	fun openFragment(fragmentClass: Class<out Fragment>, args: Bundle?, isFromRoot: Boolean) {
		viewModel.discardSearch()
		val fm = supportFragmentManager
		if (isMasterDetails && isFromRoot && fm.backStackEntryCount > 0 && !fm.isStateSaved) {
			isPoppingBackStackForSection = true
			try {
				fm.popBackStackImmediate(null as String?, FragmentManager.POP_BACK_STACK_INCLUSIVE)
			} finally {
				isPoppingBackStackForSection = false
			}
		}
		val current = fm.findFragmentById(R.id.container)
		val hasFragment = current != null
		// M3 Expressive shared-axis (X) transitions. They are seekable androidx Transitions,
		// so the system predictive-back gesture animates them instead of a plain cross-fade.
		current?.apply {
			exitTransition = MaterialSharedAxis(MaterialSharedAxis.X, true)
			reenterTransition = MaterialSharedAxis(MaterialSharedAxis.X, false)
		}
		val fragment = fm.fragmentFactory.instantiate(classLoader, fragmentClass.name).apply {
			arguments = args
			enterTransition = MaterialSharedAxis(MaterialSharedAxis.X, true)
			returnTransition = MaterialSharedAxis(MaterialSharedAxis.X, false)
		}
		fm.commit {
			setReorderingAllowed(true)
			replace(R.id.container, fragment)
			if (!isMasterDetails || (hasFragment && !isFromRoot)) {
				addToBackStack(null)
				val depth = fm.backStackEntryCount
				while (collapsedHeaders.size > depth) collapsedHeaders.removeAt(collapsedHeaders.lastIndex)
				while (collapsedHeaders.size < depth) collapsedHeaders.add(false)
				collapsedHeaders.add(collapsedBeforeSearch ?: isHeaderCollapsed())
			}
		}
		// New sub-screens always start at the top.
		val header = headerTransition
		if (header != null && hasFragment && collapsedBeforeSearch == null) {
			header.start()
			fm.executePendingTransactions() // so that both animations start on the same frame
			header.finish(isCollapsed = false)
		} else {
			appBar.setExpanded(true, false)
		}
		collapsedBeforeSearch = null
	}

	private fun toggleSearchMode(isEnabled: Boolean) {
		if (isEnabled) {
			collapsedBeforeSearch = isHeaderCollapsed()
		} else {
			collapsedBeforeSearch?.let { appBar.setExpanded(!it, false) }
			// Not right away: opening a result ends the search too, and may only get here after this
			appBar.post { collapsedBeforeSearch = null }
		}
		applySearchTitleOverlay(isEnabled)
		if (isEnabled &&
			supportFragmentManager.findFragmentById(R.id.container_search) == null
		) {
			supportFragmentManager.commitNow {
				setReorderingAllowed(true)
				add(R.id.container_search, SettingsSearchFragment::class.java, null)
			}
		}
		val searchContainer = viewBinding.containerSearch
		searchContainer.animate().cancel()
		if (isEnabled) {
			if (!searchContainer.isVisible) {
				searchContainer.alpha = 0f
				searchContainer.isVisible = true
			}
			searchContainer.animate().alpha(1f).setDuration(220L).start()
		} else if (searchContainer.isVisible) {
			searchContainer.animate()
				.alpha(0f)
				.setDuration(180L)
				.withEndAction {
					searchContainer.isVisible = false
					searchContainer.alpha = 1f
				}
				.start()
		}
		if (!isEnabled) {
			invalidateOptionsMenu()
		}
	}

	private fun openDefaultFragment() {
		val fragment = when (intent?.action) {
			AppRouter.ACTION_READER -> ReaderSettingsFragment()
			AppRouter.ACTION_SUGGESTIONS -> SuggestionsSettingsFragment()
			AppRouter.ACTION_TRACKER -> TrackerSettingsFragment()
			AppRouter.ACTION_BULK_TRACK -> BulkTrackFragment()
			AppRouter.ACTION_SYNC -> SyncFeature.createSettingsFragment()
			AppRouter.ACTION_SOURCES -> ExtensionsSettingsFragment()
			AppRouter.ACTION_PROXY -> ProxySettingsFragment()
			AppRouter.ACTION_MANAGE_DOWNLOADS -> DownloadsSettingsFragment()
			AppRouter.ACTION_SOURCE -> SourceSettingsFragment.newInstance(
				MangaSource(intent.getStringExtra(AppRouter.KEY_SOURCE)),
			)

			else -> null
		} ?: if (isMasterDetails) AppearanceSettingsFragment() else RootSettingsFragment()
		supportFragmentManager.commit {
			setReorderingAllowed(true)
			replace(R.id.container, fragment)
		}
	}

	private fun navigateToPreference(item: SettingsItem) {
		openFragment(item.fragmentClass, null, true)
		// Ask the target Compose screen to flash the matching row once (matched by title).
		org.koitharu.kotatsu.settings.compose.SettingsSearchHighlight.request(item.title.toString())
	}

	private fun observeFoldHinge() {
		val spacer = viewBinding.foldHingeSpacer ?: return
		val master = viewBinding.containerMaster ?: return
		val original = ConstraintLayout.LayoutParams(master.layoutParams as ConstraintLayout.LayoutParams)
		lifecycleScope.launch {
			WindowInfoTracker.getOrCreate(this@SettingsActivity)
				.windowLayoutInfo(this@SettingsActivity)
				.collect { layoutInfo ->
					val hinge = layoutInfo.displayFeatures.filterIsInstance<FoldingFeature>()
						.firstOrNull { it.isSeparating && it.orientation == FoldingFeature.Orientation.VERTICAL }
						?.bounds
					viewBinding.root.doOnLayout { root ->
						spacer.isVisible = hinge != null && hinge.width() > 0
						spacer.updateLayoutParams { width = hinge?.width() ?: 0 }
						master.layoutParams = ConstraintLayout.LayoutParams(original).apply {
							if (hinge != null) {
								width = if (root.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
									root.width - hinge.right
								} else hinge.left
							}
						}
					}
				}
		}
	}

	private companion object {
		const val STATE_COLLAPSED_HEADERS = "collapsed_headers"
	}
}
