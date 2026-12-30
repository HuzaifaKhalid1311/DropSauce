package org.koitharu.kotatsu.search.ui

import android.graphics.Rect
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePaddingRelative
import androidx.fragment.app.Fragment
import androidx.fragment.app.commit
import androidx.fragment.app.commitNow
import com.google.android.material.appbar.AppBarLayout
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.LocalMangaSource
import org.koitharu.kotatsu.core.model.MangaSource
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.model.isNsfw
import org.koitharu.kotatsu.core.model.parcelable.ParcelableManga
import org.koitharu.kotatsu.core.model.parcelable.ParcelableMangaListFilter
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.ui.menu.showMenu
import org.koitharu.kotatsu.core.ui.model.titleRes
import org.koitharu.kotatsu.core.ui.topbar.TopBarTitleStyle
import org.koitharu.kotatsu.core.ui.topbar.showTopBar
import org.koitharu.kotatsu.core.util.ext.buildBundle
import org.koitharu.kotatsu.core.util.ext.consumeSystemBarsInsets
import org.koitharu.kotatsu.core.util.ext.end
import org.koitharu.kotatsu.core.util.ext.getParcelableExtraCompat
import org.koitharu.kotatsu.core.util.ext.getSerializableExtraCompat
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.start
import org.koitharu.kotatsu.databinding.ActivityMangaListBinding
import org.koitharu.kotatsu.explore.data.MangaSourcesRepository
import org.koitharu.kotatsu.explore.data.ResolvedSource
import org.koitharu.kotatsu.filter.ui.FilterCoordinator
import org.koitharu.kotatsu.mihon.MihonFilterMapper
import org.koitharu.kotatsu.list.ui.preview.PreviewFragment
import org.koitharu.kotatsu.local.ui.LocalListFragment
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaListFilter
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.model.SortOrder
import org.koitharu.kotatsu.remotelist.ui.RemoteListFragment

@AndroidEntryPoint
class MangaListActivity :
	BaseActivity(),
	AppBarOwner,
	FilterCoordinator.Owner {

	private lateinit var viewBinding: ActivityMangaListBinding

	override val appBar: AppBarLayout
		get() = viewBinding.appbar

	override val filterCoordinator: FilterCoordinator
		get() = checkNotNull(findFilterOwner()) {
			"Cannot find FilterCoordinator.Owner fragment in ${supportFragmentManager.fragments}"
		}.filterCoordinator

	@javax.inject.Inject
	lateinit var sourcesRepository: MangaSourcesRepository

	private lateinit var source: MangaSource

	/** The active language's native name, shown after the title. */
	private var activeLanguageName by mutableStateOf<String?>(null)

	/** Null until the list knows how it is sorted. */
	private var sortButton by mutableStateOf<SortButtonState?>(null)

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		viewBinding = ActivityMangaListBinding.inflate(layoutInflater)
		setContentView(viewBinding.root)
		val filter = intent.getParcelableExtraCompat<ParcelableMangaListFilter>(AppRouter.KEY_FILTER)?.filter
		val sortOrder = intent.getSerializableExtraCompat<SortOrder>(AppRouter.KEY_SORT_ORDER)
		// Collapse multi-language sources to their active variant so the screen always reflects the
		// language chosen in source settings, even if it was opened via a different variant.
		val resolved = sourcesRepository.resolveActiveSource(MangaSource(intent.getStringExtra(AppRouter.KEY_SOURCE)))
		source = resolved.source
		activeLanguageName = resolved.languageSubtitle
		title = source.getTitle(this)
		val bar = createTopBar(titleStyle = TopBarTitleStyle.TWO_LINES)
		bar.expandedContent = {
			MangaListTitleButtons(
				bar = bar,
				language = activeLanguageName,
				sort = sortButton,
				onLanguageClick = ::showLanguageMenu,
				onSortClick = { router.showSortSheet() },
			)
		}
		appBar.showTopBar(bar)
		initList(source, filter, sortOrder)
	}

	override fun onResume() {
		super.onResume()
		// If the active language was changed in source settings, reload the list in place for the new
		// variant so the user doesn't have to back out to Explore and reopen the extension.
		val resolved = sourcesRepository.resolveActiveSource(source)
		if (resolved.source.name != source.name) {
			switchTo(resolved)
		}
	}

	/**
	 * Replaces the list with a fresh fragment for [newSource]. A plain
	 * recreate() can't be used here: the FragmentManager would restore the previous source's list
	 * fragment, so only the title would change while the content stayed on the old language.
	 */
	private fun reloadList(newSource: MangaSource) {
		selectionBar.finish()
		hidePreview()
		supportFragmentManager.commit {
			setReorderingAllowed(true)
			replace(R.id.container, RemoteListFragment.newInstance(newSource))
			runOnCommit { findFilterOwner()?.let { initFilter(it) } }
		}
	}

	private fun switchTo(resolved: ResolvedSource) {
		source = resolved.source
		activeLanguageName = resolved.languageSubtitle
		title = source.getTitle(this)
		reloadList(source)
	}

	override fun isNsfwContent(): Flow<Boolean> =
		flowOf(MangaSource(intent.getStringExtra(AppRouter.KEY_SOURCE)).isNsfw())

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val barsInsets = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
		viewBinding.cardSide?.updateLayoutParams<ViewGroup.MarginLayoutParams> {
			marginEnd = barsInsets.end(v) + resources.getDimensionPixelOffset(R.dimen.side_card_offset)
			topMargin = barsInsets.top + resources.getDimensionPixelOffset(R.dimen.grid_spacing_outer_double)
			bottomMargin = barsInsets.bottom + resources.getDimensionPixelOffset(R.dimen.side_card_offset)
		}
		// The collapsing appbar is pinned (exitUntilCollapsed), so it owns the status bar area via
		// top padding, same as the Downloads screen.
		// The side card only appears while previewing; whenever it's away the list spans the full width,
		// so the top bar has to carry the end inset itself.
		viewBinding.appbar.updatePaddingRelative(
			end = if (viewBinding.cardSide?.isVisible != true) barsInsets.end(v) else 0,
			start = barsInsets.start(v),
			top = barsInsets.top,
		)
		return insets.consumeSystemBarsInsets(v, end = true)
	}

	private fun showLanguageMenu(anchor: View, bounds: Rect) {
		val variants = sourcesRepository.getLanguageVariants(source)
		if (variants.size <= 1) return
		showMenu(anchor, bounds, preferBelow = true) {
			variants.map { variant ->
				MenuAction(
					title = variant.languageDisplayName,
					trailingIcon = if (variant.name == source.name) R.drawable.ic_check else 0,
				) {
					if (variant.name != source.name) {
						switchTo(sourcesRepository.setActiveLanguage(source, variant.language))
					}
				}
			}
		}
	}

	fun showPreview(manga: Manga): Boolean = setSideFragment(
		PreviewFragment::class.java,
		buildBundle(1) {
			putParcelable(AppRouter.KEY_MANGA, ParcelableManga(manga))
		},
	)

	/**
	 * Empties the side card and hides it, giving the list the full width back. The card is only for
	 * previews now — the filter opens as a sheet from the top bar, so nothing stays docked there.
	 */
	fun hidePreview() {
		val card = viewBinding.cardSide ?: return
		supportFragmentManager.findFragmentById(R.id.container_side)?.let { fragment ->
			supportFragmentManager.commit {
				setReorderingAllowed(true)
				remove(fragment)
			}
		}
		card.isVisible = false
		// The top bar's end inset depends on whether the card is showing.
		ViewCompat.requestApplyInsets(viewBinding.root)
	}

	private fun initList(source: MangaSource, filter: MangaListFilter?, sortOrder: SortOrder?) {
		val fm = supportFragmentManager
		val existingFragment = fm.findFragmentById(R.id.container)
		fm.findFragmentById(R.id.container_side)?.let { preview ->
			val card = viewBinding.cardSide
			if (card != null) card.isVisible = true else fm.commitNow { remove(preview) }
		}
		if (existingFragment is RemoteListFragment &&
			existingFragment.arguments?.getString(RemoteListFragment.ARG_SOURCE) != source.name
		) {
			// The language can change while this activity is being recreated in the background.
			reloadList(source)
		} else if (existingFragment is FilterCoordinator.Owner) {
			initFilter(existingFragment)
		} else {
			fm.commit {
				setReorderingAllowed(true)
				val fragment = if (source == LocalMangaSource) {
					LocalListFragment()
				} else {
					RemoteListFragment.newInstance(source)
				}
				if (filter != null || sortOrder != null) {
					fragment.arguments = (fragment.arguments ?: Bundle()).apply {
						putBoolean(RemoteListFragment.ARG_PRESET_FILTER, true)
					}
				}
				replace(R.id.container, fragment)
				runOnCommit { initFilter(fragment) }
				if (filter != null || sortOrder != null) {
					runOnCommit(ApplyFilterRunnable(fragment, filter, sortOrder))
				}
			}
		}
	}

	private fun initFilter(filterOwner: FilterCoordinator.Owner) {
		val filter = filterOwner.filterCoordinator
		val isDynamic = filter.isDynamicFilter
		filter.observe().observe(this) { snapshot ->
			if (isDynamic) {
				// A server-side sort lives inside the Mihon FilterList (encoded as a "srt@" tag) and
				// wins over the in-app Popular/Latest listing; only non-sort tags count towards the
				// "filter applied" badge. The icon says which of the two kinds is active.
				val sortTag = snapshot.listFilter.tags.firstOrNull { it.key.startsWith(MihonFilterMapper.SORT_KEY_PREFIX) }
				val hasBadge = snapshot.listFilter.tags.any { !it.key.startsWith(MihonFilterMapper.SORT_KEY_PREFIX) }
				sortButton = when {
					sortTag != null -> SortButtonState(sortTag.title.substringAfter(": "), R.drawable.ic_sort, hasBadge)
					snapshot.sortOrder == SortOrder.UPDATED ->
						SortButtonState(getString(R.string.latest), R.drawable.ic_sort_latest, hasBadge)
					else -> SortButtonState(getString(R.string.popular), R.drawable.ic_sort_popular, hasBadge)
				}
			} else {
				sortButton = SortButtonState(
					title = getString(snapshot.sortOrder.titleRes),
					icon = R.drawable.ic_sort,
					hasBadge = snapshot.listFilter.hasNonSearchOptions(),
				)
			}
		}
	}

	private fun findFilterOwner(): FilterCoordinator.Owner? {
		return supportFragmentManager.findFragmentById(R.id.container) as? FilterCoordinator.Owner
	}

	private fun setSideFragment(cls: Class<out Fragment>, args: Bundle?) = if (viewBinding.containerSide != null) {
		supportFragmentManager.commit {
			setReorderingAllowed(true)
			replace(R.id.container_side, cls, args)
		}
		viewBinding.cardSide?.isVisible = true
		ViewCompat.requestApplyInsets(viewBinding.root)
		true
	} else {
		false
	}

	private class ApplyFilterRunnable(
		private val filterOwner: FilterCoordinator.Owner,
		private val filter: MangaListFilter?,
		private val sortOrder: SortOrder?,
	) : Runnable {

		override fun run() {
			if (sortOrder != null) {
				filterOwner.filterCoordinator.setSortOrder(sortOrder)
			}
			if (filter != null) {
				filterOwner.filterCoordinator.setAdjusted(filter)
			}
		}
	}
}
