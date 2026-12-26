package org.koitharu.kotatsu.scrobbling.bulk

import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.MenuProvider
import androidx.core.view.updatePadding
import androidx.fragment.app.viewModels
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.google.android.material.appbar.AppBarLayout
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.MangaSource
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.list.PinnedHeader
import org.koitharu.kotatsu.core.ui.list.PinnedSection
import org.koitharu.kotatsu.core.ui.list.clipBelowPinnedHeader
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.list.fastscroll.ScrollbarBox
import org.koitharu.kotatsu.core.ui.list.rememberPinnedHeaderState
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.explore.ui.PagerSwitcherPill
import org.koitharu.kotatsu.main.ui.nav.rememberAnyDrawablePainter
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner
import org.koitharu.kotatsu.scrobbling.bulk.BulkTrackItem.LinkState
import org.koitharu.kotatsu.scrobbling.bulk.BulkTrackItem.Match
import org.koitharu.kotatsu.scrobbling.bulk.BulkTrackState.Phase
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import org.koitharu.kotatsu.scrobbling.common.ui.ScrobblerAuthHelper
import org.koitharu.kotatsu.scrobbling.common.ui.showUnlinkTrackerDialog
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import org.koitharu.kotatsu.settings.sources.migration.SourceDivider
import org.koitharu.kotatsu.settings.sources.migration.SourceSectionHeader
import javax.inject.Inject

/**
 * Settings > Services > Link your library: pick a tracker and categories, scan, tick, link.
 * Built like Migrate extensions; the scan and the linking run in [BulkTrackWorker].
 */
@AndroidEntryPoint
class BulkTrackFragment : BaseComposeSettingsFragment(R.string.bulk_track) {

	private val viewModel by viewModels<BulkTrackViewModel>()

	@Inject
	lateinit var imageLoader: ImageLoader

	@Inject
	lateinit var scrobblerAuthHelper: ScrobblerAuthHelper

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = ComposeView(requireContext()).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		setContent {
			DropSauceTheme {
				val state by viewModel.state.collectAsStateWithLifecycle()
				val isInfoVisible by viewModel.isInfoVisible.collectAsStateWithLifecycle()
				BulkTrackScreen(
					state = state,
					isInfoVisible = isInfoVisible,
					imageLoader = imageLoader,
					actions = object : BulkTrackActions {
						override fun toggleCategory(id: Long) = viewModel.toggleCategory(id)
						override fun toggleAllCategories() = viewModel.toggleAllCategories()
						override fun pickTracker(service: ScrobblerService) = viewModel.selectService(service)

						override fun toggleItem(item: BulkTrackItem) {
							viewModel.toggleItem(item)
						}

						override fun openItem(item: BulkTrackItem) {
							viewModel.openItem(item)
						}

						override fun unlinkItem(item: BulkTrackItem, service: ScrobblerService) {
							showUnlinkTrackerDialog(requireContext(), service, removeByDefault = item.isNew) {
								viewModel.unlink(item, removeFromList = it)
							}
						}

						override fun primaryAction() = onPrimaryAction()
					},
				)
			}
		}
	}

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		// Same as Migrate extensions: keep the bottom button on screen while the appbar is expanded
		val appBar = (requireActivity() as AppBarOwner).appBar
		val offsetListener = AppBarLayout.OnOffsetChangedListener { bar, verticalOffset ->
			view.updatePadding(bottom = bar.totalScrollRange + verticalOffset)
			// Moved mid-layout (snapping back, the list resizing), the new padding would otherwise wait for the
			// next scroll, leaving the bottom button pushed partly off screen
			if (view.isInLayout) view.post { view.requestLayout() }
		}
		appBar.addOnOffsetChangedListener(offsetListener)
		viewLifecycleOwner.lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onResume(owner: LifecycleOwner) = viewModel.onResume()

			override fun onDestroy(owner: LifecycleOwner) = appBar.removeOnOffsetChangedListener(offsetListener)
		})
		viewModel.onOpenSheet.observeEvent(viewLifecycleOwner) { (manga, service) ->
			router.showScrobblingSelectorSheet(manga, service, isBulkPick = true)
		}
		viewModel.onError.observeEvent(viewLifecycleOwner) {
			Toast.makeText(requireContext(), it.getDisplayMessage(resources), Toast.LENGTH_LONG).show()
		}
		viewModel.onClose.observeEvent(viewLifecycleOwner) {
			// Opened from the finished notification it is the activity's only page
			if (!parentFragmentManager.popBackStackImmediate()) requireActivity().finish()
		}
		viewModel.state
			.map { !it.isLoading && !it.isSetup }
			.distinctUntilChanged()
			.observe(viewLifecycleOwner) { activity?.invalidateMenu() }
		addToolbarMenuProvider(object : MenuProvider {
			override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
				val current = viewModel.state.value
				if (!current.isLoading && !current.isSetup) {
					menu.add(Menu.NONE, MENU_CANCEL, Menu.NONE, R.string.bulk_track_reset).apply {
						setIcon(R.drawable.ic_bulk_cancel)
						setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
					}
				}
				menu.add(Menu.NONE, MENU_INFO, Menu.NONE, R.string.bulk_track_information).apply {
					setIcon(R.drawable.ic_info)
					setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
				}
			}

			override fun onMenuItemSelected(menuItem: MenuItem): Boolean = when (menuItem.itemId) {
				MENU_CANCEL -> {
					confirmReset()
					true
				}

				MENU_INFO -> {
					viewModel.toggleInfo()
					true
				}

				else -> false
			}
		})
	}

	private fun onPrimaryAction() {
		val state = viewModel.state.value
		val session = state.session
		when {
			state.isSetup -> viewModel.scan()
			state.isActive -> viewModel.cancel()
			session.phase == Phase.SCANNING || session.phase == Phase.LINKING -> {
				val service = state.sessionService
				if (service != null && state.trackers.none { it.service == service }) {
					signIn(service)
				} else {
					viewModel.resume()
				}
			}

			session.linkCount > 0 -> viewModel.link()
			else -> viewModel.finish()
		}
	}

	/** Only for a session whose tracker was signed out halfway: new sessions just list signed-in trackers. */
	private fun signIn(service: ScrobblerService) {
		val context = context ?: return
		showConfirmDialog(
			context = context,
			icon = if (service.isBitmapIcon) R.drawable.ic_sync else service.iconResId,
			title = context.getString(service.titleResId),
			message = context.getString(R.string.scrobbler_auth_intro, context.getString(service.titleResId)),
			confirmLabel = context.getString(R.string.sign_in),
		) {
			scrobblerAuthHelper.startAuth(context, service).onFailure {
				Toast.makeText(context, it.getDisplayMessage(resources), Toast.LENGTH_LONG).show()
			}
		}
	}

	private fun confirmReset() {
		val context = context ?: return
		showConfirmDialog(
			context = context,
			icon = R.drawable.ic_bulk_cancel,
			title = context.getString(R.string.bulk_track_reset_title),
			message = context.getString(R.string.bulk_track_reset_message),
			confirmLabel = context.getString(R.string.bulk_track_reset),
			destructive = true,
		) {
			viewModel.reset()
		}
	}

	private companion object {
		const val MENU_CANCEL = 0x42544A
		const val MENU_INFO = 0x42544B
	}
}

private interface BulkTrackActions {
	fun toggleCategory(id: Long)
	fun toggleAllCategories()
	fun pickTracker(service: ScrobblerService)
	fun toggleItem(item: BulkTrackItem)
	fun openItem(item: BulkTrackItem)
	fun unlinkItem(item: BulkTrackItem, service: ScrobblerService)
	fun primaryAction()
}

/** Ticked rows that still need linking, failed ones included so they get another go. */
private val BulkTrackState.linkCount: Int
	get() = items.count { it.isChecked && it.link != LinkState.LINKED }

@Composable
private fun BulkTrackScreen(
	state: BulkTrackUiState,
	isInfoVisible: Boolean,
	imageLoader: ImageLoader,
	actions: BulkTrackActions,
) {
	Column(modifier = Modifier.fillMaxSize()) {
		AnimatedVisibility(visible = isInfoVisible) {
			Column {
				Text(
					text = stringResource(R.string.bulk_track_info),
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
				)
				HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
			}
		}
		Box(
			modifier = Modifier
				.fillMaxWidth()
				.weight(1f),
		) {
			when {
				state.isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
					LoadingIndicator()
				}

				state.isSetup -> SetupPage(state, actions)
				else -> ResultsPage(state, imageLoader, actions)
			}
		}
		if (!state.isLoading) {
			BottomBar(state, actions)
		}
	}
}

@Composable
private fun SetupPage(state: BulkTrackUiState, actions: BulkTrackActions) {
	val categoriesIndex = 1 + state.trackers.size.coerceAtLeast(1)
	val sectionHeader = @Composable { index: Int, topPadding: Dp ->
		if (index == categoriesIndex) {
			SourceSectionHeader(
				title = stringResource(R.string.categories),
				isChecked = state.categories.isNotEmpty() &&
					state.selectedCategories.containsAll(state.categories.map { it.id }),
				onToggle = actions::toggleAllCategories,
				topPadding = topPadding,
			)
		} else {
			SourceSectionHeader(title = stringResource(R.string.tracking), topPadding = topPadding)
		}
	}
	val listState = rememberLazyListState()
	val pinnedHeader = rememberPinnedHeaderState(
		listState,
		listOf(PinnedSection(0), PinnedSection(categoriesIndex, topGap = 8.dp)),
	)
	Box(Modifier.fillMaxSize().nestedScroll(rememberNestedScrollInteropConnection())) {
		LazyColumn(
			state = listState,
			modifier = Modifier.fillMaxSize().clipBelowPinnedHeader(pinnedHeader, radius = 0.dp),
		) {
			// The tracker list is short, so it goes first: a long category list can't push it out of sight
			item { sectionHeader(0, 8.dp) }
			if (state.trackers.isEmpty()) {
				item {
					Text(
						text = stringResource(R.string.bulk_track_no_trackers),
						style = MaterialTheme.typography.bodyMedium,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
					)
				}
			}
			items(state.trackers, key = { it.service.id }) { tracker ->
				SetupRow(
					title = stringResource(tracker.service.titleResId),
					subtitle = if (tracker.toLink == 0) {
						stringResource(R.string.bulk_track_all_linked)
					} else {
						pluralStringResource(R.plurals.bulk_track_to_link, tracker.toLink, tracker.toLink)
					},
					icon = tracker.service,
					onClick = { actions.pickTracker(tracker.service) },
				) {
					RadioButton(selected = tracker.service == state.selectedService, onClick = null)
				}
				SourceDivider()
			}
			item { sectionHeader(categoriesIndex, 16.dp) }
			items(state.categories, key = { it.id }) { category ->
				SetupRow(
					title = category.title,
					subtitle = pluralStringResource(R.plurals.bulk_track_titles, category.count, category.count),
					onClick = { actions.toggleCategory(category.id) },
				) {
					Checkbox(checked = category.id in state.selectedCategories, onCheckedChange = null)
				}
				SourceDivider()
			}
			item { Spacer(Modifier.height(12.dp)) }
		}
		PinnedHeader(pinnedHeader) { index -> sectionHeader(index, 8.dp) }
		val context = LocalContext.current
		ComposeFastScroller(
			listState = listState,
			sectionTitleAt = { context.getString(if (it >= categoriesIndex) R.string.categories else R.string.tracking) },
			pinnedHeader = pinnedHeader,
		)
	}
}

@Composable
private fun SetupRow(
	title: String,
	subtitle: String,
	onClick: () -> Unit,
	icon: ScrobblerService? = null,
	trailing: @Composable () -> Unit,
) {
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.heightIn(min = 64.dp)
			.clickable(onClick = onClick)
			.padding(start = 24.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		if (icon != null) {
			Icon(
				// Not painterResource: Shikimori's logo is a <bitmap> drawable, which it can't load
				painter = rememberAnyDrawablePainter(icon.iconResId),
				contentDescription = null,
				// A colour logo would turn into a flat blob if tinted
				tint = if (icon.isBitmapIcon) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant,
				modifier = Modifier.size(28.dp),
			)
			Spacer(Modifier.width(16.dp))
		}
		Column(modifier = Modifier.weight(1f)) {
			Text(
				text = title,
				style = MaterialTheme.typography.bodyLarge,
				color = MaterialTheme.colorScheme.onSurface,
			)
			Text(
				text = subtitle,
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
		Spacer(Modifier.width(8.dp))
		trailing()
	}
}

@Composable
private fun ResultsPage(state: BulkTrackUiState, imageLoader: ImageLoader, actions: BulkTrackActions) {
	val session = state.session
	val service = state.sessionService ?: return
	val needsYou = session.items.filterNot { it.isDone }
	val matched = session.items.filter { it.isDone }
	val pagerState = rememberPagerState { 2 }
	Column(modifier = Modifier.fillMaxSize()) {
		StatusHeader(state, service)
		Box(
			modifier = Modifier
				.fillMaxWidth()
				.padding(vertical = 8.dp),
			contentAlignment = Alignment.Center,
		) {
			PagerSwitcherPill(
				titles = listOf(
					stringResource(R.string.bulk_track_tab_needs_you),
					stringResource(R.string.bulk_track_tab_matched),
				),
				counts = listOf(needsYou.size, matched.size),
				pagerState = pagerState,
			)
		}
		HorizontalPager(
			state = pagerState,
			modifier = Modifier
				.fillMaxWidth()
				.weight(1f),
		) { page ->
			val items = if (page == 0) needsYou else matched
			if (items.isEmpty()) {
				Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
					Text(
						text = stringResource(
							if (page == 0) R.string.bulk_track_nothing_needs_you else R.string.bulk_track_nothing_matched,
						),
						style = MaterialTheme.typography.bodyMedium,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
				}
			} else {
				val listState = rememberLazyListState()
				ScrollbarBox(listState, sectionTitleAt = { items.getOrNull(it)?.title }) {
					LazyColumn(
						state = listState,
						modifier = Modifier
							.fillMaxSize()
							.nestedScroll(rememberNestedScrollInteropConnection()),
					) {
						items(items, key = { it.mangaId }) { item ->
							ResultRow(
								item = item,
								imageLoader = imageLoader,
								isLocked = state.isLinking,
								onClick = { actions.openItem(item) },
								onToggle = { actions.toggleItem(item) },
								onUnlink = { actions.unlinkItem(item, service) },
							)
							// Full width: the rows start with a cover, not an icon to indent past
							HorizontalDivider(
								modifier = Modifier.padding(horizontal = 16.dp),
								color = MaterialTheme.colorScheme.outlineVariant,
							)
						}
						item { Spacer(Modifier.height(12.dp)) }
					}
				}
			}
		}
	}
}

/** Which tracker, which step and how far along — the one place the run's progress is shown. */
@Composable
private fun StatusHeader(state: BulkTrackUiState, service: ScrobblerService) {
	val session = state.session
	val progress = session.progress()
	val isRunning = session.phase == Phase.SCANNING || session.phase == Phase.LINKING
	Column {
		Column(modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 12.dp)) {
			Text(
				text = stringResource(service.titleResId),
				style = MaterialTheme.typography.titleMedium,
				color = MaterialTheme.colorScheme.onSurface,
			)
			Spacer(Modifier.height(2.dp))
			Text(
				text = when {
					isRunning && !state.isActive -> stringResource(R.string.bulk_track_paused)
					session.phase == Phase.SCANNING ->
						stringResource(R.string.bulk_track_scanning_progress, progress.done, progress.total)

					session.phase == Phase.LINKING ->
						stringResource(R.string.bulk_track_linking_progress, progress.done, progress.total)

					session.phase == Phase.DONE -> {
						val linked = session.items.count { it.link == LinkState.LINKED }
						pluralStringResource(R.plurals.bulk_track_linked, linked, linked)
					}

					else -> stringResource(R.string.bulk_track_ready)
				},
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
			if (isRunning) {
				Spacer(Modifier.height(10.dp))
				LinearProgressIndicator(
					progress = { if (progress.total == 0) 0f else progress.done.toFloat() / progress.total },
					modifier = Modifier.fillMaxWidth(),
				)
			}
		}
		HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
	}
}

/** Library title → tracker entry, each a cover with its name under it, and what is up with the pair. */
@Composable
private fun ResultRow(
	item: BulkTrackItem,
	imageLoader: ImageLoader,
	isLocked: Boolean,
	onClick: () -> Unit,
	onToggle: () -> Unit,
	onUnlink: () -> Unit,
) {
	val context = LocalContext.current
	val choice = item.choice
	val isLinked = item.link == LinkState.LINKED
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.clickable(enabled = !isLocked, onClick = onClick)
			.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
	) {
		EntrySide(
			cover = remember(item.coverUrl, item.source) {
				ImageRequest.Builder(context)
					.data(item.coverUrl)
					.mangaSourceExtra(MangaSource(item.source))
					.build()
			},
			title = item.title,
			imageLoader = imageLoader,
			modifier = Modifier.weight(1f),
		)
		Icon(
			painter = painterResource(if (choice == null) R.drawable.ic_link_off else R.drawable.ic_link),
			contentDescription = null,
			tint = if (isLinked || item.isChecked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
			modifier = Modifier
				// Centred on the covers
				.padding(top = (COVER_HEIGHT - 18.dp) / 2, start = 4.dp, end = 4.dp)
				.size(18.dp),
		)
		EntrySide(
			cover = choice?.cover,
			title = choice?.name,
			imageLoader = imageLoader,
			isTracker = true,
			status = when {
				isLinked -> stringResource(R.string.bulk_track_linked_state)
				item.link == LinkState.FAILED -> stringResource(R.string.bulk_track_link_failed)
				item.match == Match.NOT_FOUND -> stringResource(R.string.bulk_track_not_found)
				item.match == Match.ERROR -> stringResource(R.string.bulk_track_error)
				item.match == Match.DUPLICATE -> stringResource(R.string.bulk_track_duplicate, item.duplicateOf.orEmpty())
				else -> null
			},
			statusColor = when {
				isLinked -> colorResource(R.color.common_green)
				item.link == LinkState.FAILED || item.match == Match.DUPLICATE -> MaterialTheme.colorScheme.error
				else -> MaterialTheme.colorScheme.onSurfaceVariant
			},
			modifier = Modifier.weight(1f),
		)
		Box(
			modifier = Modifier
				.align(Alignment.CenterVertically)
				.size(48.dp),
			contentAlignment = Alignment.Center,
		) {
			when {
				isLinked -> IconButton(onClick = onUnlink, enabled = !isLocked) {
					Icon(
						painter = painterResource(R.drawable.ic_link_off),
						contentDescription = stringResource(R.string.unlink),
					)
				}

				choice != null -> Checkbox(checked = item.isChecked, onCheckedChange = { onToggle() }, enabled = !isLocked)
			}
		}
	}
}

/** A cover with its name under it; with no [title], an empty slot that says "nothing here yet" without words. */
@Composable
private fun EntrySide(
	cover: Any?,
	title: String?,
	imageLoader: ImageLoader,
	modifier: Modifier = Modifier,
	isTracker: Boolean = false,
	status: String? = null,
	statusColor: Color = Color.Unspecified,
) {
	Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
		val coverModifier = Modifier
			.width(COVER_WIDTH)
			.height(COVER_HEIGHT)
			.clip(RoundedCornerShape(6.dp))
			.background(MaterialTheme.colorScheme.surfaceContainerHighest)
		if (title != null) {
			AsyncImage(
				model = cover,
				imageLoader = imageLoader,
				contentDescription = null,
				contentScale = ContentScale.Crop,
				modifier = coverModifier,
			)
		} else {
			Box(coverModifier)
		}
		if (title != null) {
			Spacer(Modifier.height(4.dp))
			Text(
				text = title,
				style = MaterialTheme.typography.bodySmall,
				color = if (isTracker) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
				textAlign = TextAlign.Center,
				maxLines = 2,
				overflow = TextOverflow.Ellipsis,
			)
		}
		if (status != null) {
			Text(
				text = status,
				style = MaterialTheme.typography.labelSmall,
				color = statusColor,
				textAlign = TextAlign.Center,
				maxLines = 2,
				overflow = TextOverflow.Ellipsis,
			)
		}
	}
}

private val COVER_WIDTH = 40.dp
private val COVER_HEIGHT = 56.dp

@Composable
private fun BottomBar(state: BulkTrackUiState, actions: BulkTrackActions) {
	val session = state.session
	val isStop = !state.isSetup && state.isActive
	val linkCount = session.linkCount
	val label = when {
		state.isSetup -> stringResource(R.string.bulk_track_scan)
		isStop -> stringResource(android.R.string.cancel)
		session.phase == Phase.SCANNING -> stringResource(R.string.bulk_track_continue_scan)
		session.phase == Phase.LINKING -> stringResource(R.string.bulk_track_continue_link)
		linkCount > 0 -> pluralStringResource(R.plurals.bulk_track_link_button, linkCount, linkCount)
		else -> stringResource(R.string.done)
	}
	val isEnabled = !state.isSetup || (state.selectedTracker?.toLink ?: 0) > 0
	Surface(
		tonalElevation = 3.dp,
		shadowElevation = 6.dp,
		color = MaterialTheme.colorScheme.surfaceContainer,
	) {
		Column(modifier = Modifier.navigationBarsPadding()) {
			HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
			Button(
				onClick = actions::primaryAction,
				enabled = isEnabled,
				colors = if (isStop) {
					ButtonDefaults.buttonColors(
						containerColor = MaterialTheme.colorScheme.error,
						contentColor = MaterialTheme.colorScheme.onError,
					)
				} else {
					ButtonDefaults.buttonColors()
				},
				modifier = Modifier
					.fillMaxWidth()
					.padding(horizontal = 16.dp, vertical = 12.dp)
					.height(52.dp),
			) {
				Text(label)
			}
		}
	}
}
