package org.koitharu.kotatsu.search.ui.multi

import android.graphics.Rect as AndroidRect
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.LocalMangaSource
import org.koitharu.kotatsu.core.model.UnknownMangaSource
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.ui.compose.RollingNumber
import org.koitharu.kotatsu.core.ui.compose.topBarIconColor
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.ui.menu.MenuPopup
import org.koitharu.kotatsu.core.ui.util.RoundedTopShape
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.adjustPopupMenuIcons
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.core.util.ext.setOptionalIconsVisibleCompat
import org.koitharu.kotatsu.list.ui.compose.ExpressiveEmptyState
import org.koitharu.kotatsu.list.ui.compose.MangaGridCard
import org.koitharu.kotatsu.list.ui.compose.MangaItemActions
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.MangaGridModel
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.search.domain.SearchKind
import org.koitharu.kotatsu.search.domain.splitTagQuery
import org.koitharu.kotatsu.search.ui.SourceFavicon
import org.koitharu.kotatsu.search.ui.TonalActionItem
import org.koitharu.kotatsu.search.ui.TonalCircleIconButton
import org.koitharu.kotatsu.search.ui.TonalConnectedActionGroup
import org.koitharu.kotatsu.settings.compose.asHero
import kotlin.math.roundToInt

private val LongSetSaver = Saver<Set<Long>, LongArray>(
	save = { it.toLongArray() },
	restore = { it.toSet() },
)

@Stable
interface SearchResultsActions {
	fun onBackClick()
	fun onSearchKindChanged(kind: SearchKind)
	fun onNovelScopeChanged(isNovel: Boolean)
	fun onPinnedOnlyChanged(enabled: Boolean)
	fun onLocalOnlyChanged(enabled: Boolean)
	fun onClearFilters()
	fun onRetry()
	fun onSourceMoreClick(section: SearchResultsListModel)
	fun onMangaClick(item: MangaListModel)
	fun onReadClick(manga: Manga)
	fun onShareSelected(ids: Set<Long>)
	fun onFavouriteSelected(ids: Set<Long>)
	fun onSaveSelected(ids: Set<Long>)
}

/**
 * Global multi-source search results screen in Compose:
 * - Familiar DropSauce tonal top bar: Back button + Query title + "Search results" subtitle + 3-dot filter menu
 * - M3 Expressive connected Manga / Novels button group paired with the live `Searching n/n` status pill
 * - Source sections reusing DropSauce's shared Compose [MangaGridCard] cover view
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SearchResultsScreen(
	query: String,
	kind: SearchKind,
	isNovelScope: Boolean,
	pinnedOnly: Boolean,
	localOnly: Boolean,
	gridScale: Float,
	isTitleTapToReadEnabled: Boolean,
	mangaState: SearchScopeState,
	novelState: SearchScopeState,
	imageLoader: ImageLoader,
	actions: SearchResultsActions,
) {
	val colors = MaterialTheme.colorScheme
	val haptic = rememberHapticEffect()
	val hostView = LocalView.current

	var selectedIds by rememberSaveable(stateSaver = LongSetSaver) { mutableStateOf(emptySet()) }
	val isSelecting = selectedIds.isNotEmpty()

	// Clear selection when filters change, without wiping restored selection across rotation.
	val searchKey = remember(query, kind, pinnedOnly, localOnly) {
		"$query\u0000${kind.name}\u0000$pinnedOnly\u0000$localOnly"
	}
	var lastSearchKey by rememberSaveable { mutableStateOf(searchKey) }
	LaunchedEffect(searchKey) {
		if (searchKey != lastSearchKey) {
			lastSearchKey = searchKey
			if (selectedIds.isNotEmpty()) {
				selectedIds = emptySet()
			}
		}
	}

	BackHandler(enabled = isSelecting) {
		selectedIds = emptySet()
	}

	val mangaListState = rememberLazyListState()
	val novelListState = rememberLazyListState()
	val activeState = if (isNovelScope) novelState else mangaState
	val hasActiveFilters = pinnedOnly || localOnly || kind != SearchKind.SIMPLE

	val safeInsets = WindowInsets.systemBars
		.union(WindowInsets.displayCutout)
		.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)

	val formattedTitle = when (kind) {
		SearchKind.SIMPLE,
		SearchKind.TITLE -> query

		SearchKind.AUTHOR -> stringResource(
			R.string.inline_preference_pattern,
			stringResource(R.string.author),
			query,
		)

		SearchKind.TAG -> stringResource(
			R.string.inline_preference_pattern,
			stringResource(if (splitTagQuery(query).size > 1) R.string.genres else R.string.genre),
			query,
		)
	}

	Column(
		modifier = Modifier
			.fillMaxSize()
			.background(colors.background)
			.windowInsetsPadding(safeInsets),
	) {
		// 1. Top bar: cross-fades cleanly between classic Title+3-dot bar and Selection Action Bar.
		val motion = MaterialTheme.motionScheme
		AnimatedContent(
			targetState = isSelecting,
			transitionSpec = {
				(fadeIn(motion.fastEffectsSpec()) +
					slideInVertically(motion.fastSpatialSpec()) { -it / 4 }) togetherWith
					(fadeOut(motion.fastEffectsSpec()) +
						slideOutVertically(motion.fastSpatialSpec()) { -it / 4 })
			},
			label = "searchResultsTopBar",
		) { selecting ->
			if (selecting) {
				SelectionTopBar(
					count = selectedIds.size,
					onClearSelection = {
						haptic(HapticEffect.LIGHT_CLICK)
						selectedIds = emptySet()
					},
					onFavourite = {
						haptic(HapticEffect.CONFIRM)
						actions.onFavouriteSelected(selectedIds)
						selectedIds = emptySet()
					},
					onSave = {
						haptic(HapticEffect.CONFIRM)
						actions.onSaveSelected(selectedIds)
						selectedIds = emptySet()
					},
					onShare = {
						haptic(HapticEffect.CONFIRM)
						actions.onShareSelected(selectedIds)
						selectedIds = emptySet()
					},
				)
			} else {
				SearchResultsTopBar(
					title = formattedTitle,
					hasActiveFilters = hasActiveFilters,
					onBackClick = {
						haptic(HapticEffect.LIGHT_CLICK)
						actions.onBackClick()
					},
					onMenuClick = { anchorBounds ->
						haptic(HapticEffect.LIGHT_CLICK)
						showSearchFilterMenu(
							anchorView = hostView,
							anchorBounds = anchorBounds.takeUnless { it.isEmpty },
							kind = kind,
							pinnedOnly = pinnedOnly,
							localOnly = localOnly,
							onKindSelected = actions::onSearchKindChanged,
							onPinnedOnlyChanged = actions::onPinnedOnlyChanged,
							onLocalOnlyChanged = actions::onLocalOnlyChanged,
						)
					},
				)
			}
		}

		// 2. Scope switcher (Manga / Novels connected button group) + live "Searching n/n" / result count pill.
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 8.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.SpaceBetween,
		) {
			SearchScopeButtonGroup(
				isNovelScope = isNovelScope,
				enabled = !isSelecting,
				onScopeSelected = actions::onNovelScopeChanged,
				modifier = Modifier.weight(1f, fill = false),
			)
			Spacer(Modifier.width(8.dp))
			SearchStatusPill(state = activeState)
		}

		// 3. Results list (Manga or Novels — switched cleanly via button group, no swipe gesture).
		BoxWithConstraints(
			modifier = Modifier
				.weight(1f)
				.fillMaxWidth(),
		) {
			val isWide = maxWidth >= 600.dp
			val baseCardWidth = if (isWide) 114.dp else 100.dp
			val cardWidth = (baseCardWidth * gridScale).coerceIn(84.dp, 136.dp)
			val isCompactCover = cardWidth < 106.dp
			val bottomInsetDp = WindowInsets.systemBars.asPaddingValues().calculateBottomPadding()

			val itemActions = remember(isSelecting, selectedIds, actions) {
				object : MangaItemActions {
					override fun onItemClick(item: MangaListModel) {
						if (isSelecting) {
							val isChecked = item.id !in selectedIds
							haptic(if (isChecked) HapticEffect.LIGHT_CLICK else HapticEffect.DESELECT)
							selectedIds = if (isChecked) selectedIds + item.id else selectedIds - item.id
						} else {
							actions.onMangaClick(item)
						}
					}

					override fun onItemLongClick(item: MangaListModel) {
						haptic(HapticEffect.LONG_PRESS)
						selectedIds = if (item.id in selectedIds) selectedIds - item.id else selectedIds + item.id
					}

					override fun onReadClick(manga: Manga) {
						if (isSelecting) {
							val isChecked = manga.id !in selectedIds
							haptic(if (isChecked) HapticEffect.LIGHT_CLICK else HapticEffect.DESELECT)
							selectedIds = if (isChecked) selectedIds + manga.id else selectedIds - manga.id
						} else {
							actions.onReadClick(manga)
						}
					}
				}
			}

			AnimatedContent(
				targetState = isNovelScope,
				transitionSpec = {
					fadeIn(motion.fastEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
				},
				label = "searchScopeContent",
				modifier = Modifier
					.fillMaxSize()
					.clip(RoundedTopShape(radius = 24.dp, inset = 0.dp)),
			) { novel ->
				val pageState = if (novel) novelState else mangaState
				SearchResultsPage(
					listState = if (novel) novelListState else mangaListState,
					state = pageState,
					hasActiveFilters = pinnedOnly || localOnly,
					cardWidth = cardWidth,
					isCompactCover = isCompactCover,
					selectedIds = selectedIds,
					isSelecting = isSelecting,
					isTitleTapToReadEnabled = isTitleTapToReadEnabled,
					bottomInset = bottomInsetDp,
					imageLoader = imageLoader,
					itemActions = itemActions,
					onClearFilters = actions::onClearFilters,
					onRetry = actions::onRetry,
					onSourceMoreClick = actions::onSourceMoreClick,
				)
			}
		}
	}
}

@Composable
private fun SearchResultsTopBar(
	title: String,
	hasActiveFilters: Boolean,
	onBackClick: () -> Unit,
	onMenuClick: (AndroidRect) -> Unit,
) {
	val colors = MaterialTheme.colorScheme
	val menuCoordsHolder = remember { arrayOf<LayoutCoordinates?>(null) }

	Row(
		modifier = Modifier
			.fillMaxWidth()
			.padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 6.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		TonalCircleIconButton(
			icon = R.drawable.ic_arrow_back,
			contentDescription = R.string.close,
			onClick = onBackClick,
		)

		Column(
			modifier = Modifier.weight(1f),
			verticalArrangement = Arrangement.Center,
		) {
			Text(
				text = title,
				style = MaterialTheme.typography.titleLarge.asHero(),
				color = colors.onSurface,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
			Text(
				text = stringResource(R.string.search_results),
				style = MaterialTheme.typography.bodySmall,
				color = colors.onSurfaceVariant,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
		}

		Box(
			modifier = Modifier.onGloballyPositioned { menuCoordsHolder[0] = it },
		) {
			TonalCircleIconButton(
				icon = R.drawable.ic_more_vert,
				contentDescription = R.string.more_options,
				contentColor = if (hasActiveFilters) colors.primary else topBarIconColor(),
				onClick = {
					val coords = menuCoordsHolder[0]
					val bounds = if (coords != null && coords.isAttached) {
						val pos = coords.positionInWindow()
						AndroidRect(
							pos.x.roundToInt(),
							pos.y.roundToInt(),
							(pos.x + coords.size.width).roundToInt(),
							(pos.y + coords.size.height).roundToInt(),
						)
					} else {
						AndroidRect()
					}
					onMenuClick(bounds)
				},
			)
			androidx.compose.animation.AnimatedVisibility(
				visible = hasActiveFilters,
				enter = scaleIn(MaterialTheme.motionScheme.fastSpatialSpec()) + fadeIn(),
				exit = scaleOut(MaterialTheme.motionScheme.fastSpatialSpec()) + fadeOut(),
				modifier = Modifier
					.align(Alignment.TopEnd)
					.padding(top = 6.dp, end = 6.dp),
			) {
				Box(
					modifier = Modifier
						.size(9.dp)
						.background(colors.primary, CircleShape),
				)
			}
		}
	}
}

@Composable
private fun SelectionTopBar(
	count: Int,
	onClearSelection: () -> Unit,
	onFavourite: () -> Unit,
	onSave: () -> Unit,
	onShare: () -> Unit,
) {
	val actions = remember(onFavourite, onSave, onShare) {
		listOf(
			TonalActionItem(R.drawable.ic_heart_outline, R.string.add_to_favourites, onFavourite),
			TonalActionItem(R.drawable.ic_save, R.string.save, onSave),
			TonalActionItem(R.drawable.ic_share, R.string.share, onShare),
		)
	}
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 6.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		TonalCircleIconButton(
			icon = R.drawable.ic_close,
			contentDescription = R.string.close,
			onClick = onClearSelection,
		)
		RollingNumber(
			value = count,
			text = count.toString(),
			style = MaterialTheme.typography.titleLarge.asHero(tabularNumbers = true),
			color = MaterialTheme.colorScheme.onSurface,
			modifier = Modifier.weight(1f),
		)
		TonalConnectedActionGroup(actions = actions)
	}
}

private fun showSearchFilterMenu(
	anchorView: View,
	anchorBounds: AndroidRect?,
	kind: SearchKind,
	pinnedOnly: Boolean,
	localOnly: Boolean,
	onKindSelected: (SearchKind) -> Unit,
	onPinnedOnlyChanged: (Boolean) -> Unit,
	onLocalOnlyChanged: (Boolean) -> Unit,
) {
	val popup = MenuPopup(anchorView, anchorBounds)
	popup.inflate(R.menu.popup_search_kind)
	popup.setForceShowIcon(true)
	val menu = popup.menu
	menu.setOptionalIconsVisibleCompat(true)
	menu.adjustPopupMenuIcons(anchorView.resources)
	menu.findItem(
		when (kind) {
			SearchKind.SIMPLE -> R.id.action_kind_simple
			SearchKind.TITLE -> R.id.action_kind_title
			SearchKind.AUTHOR -> R.id.action_kind_author
			SearchKind.TAG -> R.id.action_kind_tag
		},
	)?.isChecked = true
	menu.findItem(R.id.action_filter_pinned_only)?.run {
		isChecked = pinnedOnly
		// Pinned sources are not searched at all in local-only mode.
		isEnabled = !localOnly
	}
	menu.findItem(R.id.action_filter_local_only)?.isChecked = localOnly
	popup.setOnMenuItemClickListener { item ->
		when (item.itemId) {
			R.id.action_filter_pinned_only -> {
				onPinnedOnlyChanged(!pinnedOnly)
				true
			}

			R.id.action_filter_local_only -> {
				onLocalOnlyChanged(!localOnly)
				true
			}

			R.id.action_kind_simple -> {
				onKindSelected(SearchKind.SIMPLE)
				true
			}

			R.id.action_kind_title -> {
				onKindSelected(SearchKind.TITLE)
				true
			}

			R.id.action_kind_author -> {
				onKindSelected(SearchKind.AUTHOR)
				true
			}

			R.id.action_kind_tag -> {
				onKindSelected(SearchKind.TAG)
				true
			}

			else -> false
		}
	}
	popup.show()
}

/**
 * Single-select M3 Expressive connected button group matching Settings > Extensions > Default browse order.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SearchScopeButtonGroup(
	isNovelScope: Boolean,
	enabled: Boolean,
	onScopeSelected: (Boolean) -> Unit,
	modifier: Modifier = Modifier,
) {
	val haptic = rememberHapticEffect()
	val labels = listOf(
		stringResource(R.string.store_kind_manga),
		stringResource(R.string.store_kind_novel),
	)
	val selectedIndex = if (isNovelScope) 1 else 0

	Row(
		modifier = modifier,
		horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
		verticalAlignment = Alignment.CenterVertically,
	) {
		labels.forEachIndexed { index, label ->
			val isSelected = index == selectedIndex
			ToggleButton(
				checked = isSelected,
				onCheckedChange = {
					if (!isSelected) {
						haptic(HapticEffect.TOGGLE_ON)
						onScopeSelected(index == 1)
					}
				},
				enabled = enabled,
				modifier = Modifier.height(40.dp),
				shapes = if (index == 0) {
					ButtonGroupDefaults.connectedLeadingButtonShapes()
				} else {
					ButtonGroupDefaults.connectedTrailingButtonShapes()
				},
				colors = ToggleButtonDefaults.colors(
					containerColor = MaterialTheme.colorScheme.surfaceVariant,
					contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
				),
				contentPadding = PaddingValues(horizontal = 14.dp),
			) {
				androidx.compose.animation.AnimatedVisibility(
					visible = isSelected,
					enter = fadeIn() + expandHorizontally(),
					exit = fadeOut() + shrinkHorizontally(),
				) {
					Icon(
						painter = painterResource(R.drawable.ic_check),
						contentDescription = null,
						modifier = Modifier
							.padding(end = 6.dp)
							.size(ToggleButtonDefaults.IconSize),
					)
				}
				Text(
					text = label,
					style = MaterialTheme.typography.labelLarge,
					fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
		}
	}
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SearchStatusPill(
	state: SearchScopeState,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	val showPill = state.isSearching || (state.hasSearched && state.totalResultCount > 0)
	AnimatedVisibility(
		visible = showPill,
		enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()) +
			scaleIn(MaterialTheme.motionScheme.fastSpatialSpec(), initialScale = 0.9f),
		exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) +
			scaleOut(MaterialTheme.motionScheme.fastSpatialSpec(), targetScale = 0.9f),
		modifier = modifier,
	) {
		Surface(
			shape = CircleShape,
			color = if (state.isSearching) colors.secondaryContainer else colors.surfaceContainerHigh,
			modifier = Modifier.height(34.dp),
		) {
			Row(
				modifier = Modifier.padding(horizontal = 12.dp),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(6.dp),
			) {
				if (state.isSearching) {
					LoadingIndicator(
						color = colors.onSecondaryContainer,
						modifier = Modifier.size(18.dp),
					)
					val text = if (state.totalSources > 0) {
						stringResource(R.string.search_progress, state.completedSources, state.totalSources)
					} else {
						stringResource(R.string.search)
					}
					Text(
						text = text,
						style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
						fontWeight = FontWeight.SemiBold,
						color = colors.onSecondaryContainer,
						maxLines = 1,
						softWrap = false,
					)
				} else {
					Text(
						text = pluralStringResource(
							R.plurals.search_results_total,
							state.totalResultCount,
							state.totalResultCount,
						),
						style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
						fontWeight = FontWeight.SemiBold,
						color = colors.onSurfaceVariant,
						maxLines = 1,
						softWrap = false,
					)
				}
			}
		}
	}
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SearchResultsPage(
	listState: LazyListState,
	state: SearchScopeState,
	hasActiveFilters: Boolean,
	cardWidth: Dp,
	isCompactCover: Boolean,
	selectedIds: Set<Long>,
	isSelecting: Boolean,
	isTitleTapToReadEnabled: Boolean,
	bottomInset: Dp,
	imageLoader: ImageLoader,
	itemActions: MangaItemActions,
	onClearFilters: () -> Unit,
	onRetry: () -> Unit,
	onSourceMoreClick: (SearchResultsListModel) -> Unit,
) {
	val colors = MaterialTheme.colorScheme

	when {
		state.isEmpty && (state.isSearching || !state.hasSearched) -> {
			Box(
				modifier = Modifier
					.fillMaxSize()
					.padding(bottom = bottomInset + 48.dp),
				contentAlignment = Alignment.Center,
			) {
				Column(
					horizontalAlignment = Alignment.CenterHorizontally,
					verticalArrangement = Arrangement.spacedBy(12.dp),
				) {
					LoadingIndicator()
					if (state.totalSources > 0) {
						Text(
							text = stringResource(
								R.string.search_progress,
								state.completedSources,
								state.totalSources,
							),
							style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
							color = colors.onSurfaceVariant,
						)
					}
				}
			}
		}

		state.isEmpty -> {
			BoxWithConstraints(
				modifier = Modifier
					.fillMaxSize()
					.padding(bottom = bottomInset),
			) {
				val emptyMinHeight = if (state.failedSources.isNotEmpty()) {
					(maxHeight - 88.dp).coerceAtLeast(240.dp)
				} else {
					maxHeight
				}
				Column(
					modifier = Modifier
						.fillMaxSize()
						.verticalScroll(rememberScrollState()),
					horizontalAlignment = Alignment.CenterHorizontally,
				) {
					Box(
						modifier = Modifier
							.fillMaxWidth()
							.heightIn(min = emptyMinHeight),
						contentAlignment = Alignment.Center,
					) {
						ExpressiveEmptyState(
							state = EmptyState(
								icon = R.drawable.ic_empty_common,
								textPrimary = R.string.nothing_found,
								textSecondary = R.string.text_search_holder_secondary,
								actionStringRes = if (hasActiveFilters) R.string.clear_filters else R.string.retry,
							),
							onActionClick = if (hasActiveFilters) onClearFilters else onRetry,
							modifier = Modifier.fillMaxWidth(),
						)
					}
					if (state.failedSources.isNotEmpty()) {
						SearchFailedSourcesFooter(
							failedSources = state.failedSources,
							onSourceClick = { source ->
								onSourceMoreClick(SearchResultsListModel(0, source, null, null, emptyList(), null))
							},
							modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
						)
					}
				}
			}
		}

		else -> {
			LazyColumn(
				state = listState,
				modifier = Modifier.fillMaxSize(),
				contentPadding = PaddingValues(top = 4.dp, bottom = bottomInset + 20.dp),
				verticalArrangement = Arrangement.spacedBy(10.dp),
			) {
				items(
					items = state.exactSections,
					key = { section -> "exact_${section.source.name}_${section.titleResId}" },
				) { section ->
					SearchSourceSection(
						section = section,
						cardWidth = cardWidth,
						isCompactCover = isCompactCover,
						selectedIds = selectedIds,
						isSelecting = isSelecting,
						isTitleTapToReadEnabled = isTitleTapToReadEnabled,
						imageLoader = imageLoader,
						itemActions = itemActions,
						onMoreClick = { onSourceMoreClick(section) },
						modifier = Modifier.animateItem(),
					)
				}

				if (state.fallbackSections.isNotEmpty()) {
					item(key = "genre_fallback_header") {
						GenreFallbackBanner(
							modifier = Modifier
								.padding(start = ListMarginStart, end = ListMarginEnd)
								.animateItem(),
						)
					}
					items(
						items = state.fallbackSections,
						key = { section -> "fallback_${section.source.name}_${section.titleResId}" },
					) { section ->
						SearchSourceSection(
							section = section,
							cardWidth = cardWidth,
							isCompactCover = isCompactCover,
							selectedIds = selectedIds,
							isSelecting = isSelecting,
							isTitleTapToReadEnabled = isTitleTapToReadEnabled,
							imageLoader = imageLoader,
							itemActions = itemActions,
							onMoreClick = { onSourceMoreClick(section) },
							modifier = Modifier.animateItem(),
						)
					}
				}

				if (!state.isSearching && state.hasSearched && state.failedSources.isNotEmpty()) {
					item(key = "failed_sources_footer") {
						SearchFailedSourcesFooter(
							failedSources = state.failedSources,
							onSourceClick = { source ->
								onSourceMoreClick(SearchResultsListModel(0, source, null, null, emptyList(), null))
							},
							modifier = Modifier
								.padding(start = ListMarginStart, end = ListMarginEnd, top = 8.dp, bottom = 8.dp)
								.animateItem(),
						)
					}
				}
			}
			val context = LocalContext.current
			ComposeFastScroller(
				listState = listState,
				sectionTitleAt = { index ->
					// The genre banner sits between the two groups.
					val section = state.exactSections.getOrNull(index)
						?: state.fallbackSections.getOrNull((index - state.exactSections.size - 1).coerceAtLeast(0))
					section?.getTitle(context)
				},
				topContentPadding = 4.dp,
			)
		}
	}
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SearchFailedSourcesFooter(
	failedSources: List<org.koitharu.kotatsu.parsers.model.MangaSource>,
	onSourceClick: (org.koitharu.kotatsu.parsers.model.MangaSource) -> Unit,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val haptic = rememberHapticEffect()
	var expanded by rememberSaveable { mutableStateOf(false) }
	val chevronRotation by animateFloatAsState(
		targetValue = if (expanded) 180f else 0f,
		animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
		label = "failedChevron",
	)
	Column(
		modifier = modifier.fillMaxWidth(),
		horizontalAlignment = Alignment.CenterHorizontally,
	) {
		Surface(
			shape = RoundedCornerShape(20.dp),
			color = colors.surfaceContainer,
			modifier = Modifier.fillMaxWidth(),
		) {
			Column(modifier = Modifier.fillMaxWidth()) {
				Row(
					modifier = Modifier
						.fillMaxWidth()
						.clickable {
							haptic(HapticEffect.LIGHT_CLICK)
							expanded = !expanded
						}
						.padding(horizontal = 16.dp, vertical = 12.dp),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(10.dp),
				) {
					Icon(
						painter = painterResource(R.drawable.ic_alert_outline),
						contentDescription = null,
						tint = colors.error,
						modifier = Modifier.size(18.dp),
					)
					Text(
						text = stringResource(R.string.search_sources_failed, failedSources.size),
						style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
						color = colors.onSurfaceVariant,
						modifier = Modifier.weight(1f),
					)
					Icon(
						painter = painterResource(R.drawable.ic_expand_more),
						contentDescription = null,
						tint = colors.onSurfaceVariant,
						modifier = Modifier
							.size(20.dp)
							.rotate(chevronRotation),
					)
				}
				AnimatedVisibility(
					visible = expanded,
					enter = expandVertically(MaterialTheme.motionScheme.fastSpatialSpec()) + fadeIn(),
					exit = shrinkVertically(MaterialTheme.motionScheme.fastSpatialSpec()) + fadeOut(),
				) {
					Column(
						modifier = Modifier
							.fillMaxWidth()
							.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
						verticalArrangement = Arrangement.spacedBy(10.dp),
					) {
						Text(
							text = stringResource(R.string.search_sources_failed_hint),
							style = MaterialTheme.typography.bodySmall,
							color = colors.onSurfaceVariant,
						)
						FlowRow(
							modifier = Modifier.fillMaxWidth(),
							horizontalArrangement = Arrangement.spacedBy(8.dp),
							verticalArrangement = Arrangement.spacedBy(8.dp),
						) {
							failedSources.forEach { source ->
								val title = remember(context, source) { source.getTitle(context) }
								Surface(
									shape = RoundedCornerShape(12.dp),
									color = colors.surfaceContainerHigh,
									modifier = Modifier
										.clip(RoundedCornerShape(12.dp))
										.clickable {
											haptic(HapticEffect.LIGHT_CLICK)
											onSourceClick(source)
										},
								) {
									Text(
										text = title,
										style = MaterialTheme.typography.labelMedium,
										color = colors.onSurface,
										maxLines = 1,
										overflow = TextOverflow.Ellipsis,
										modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
									)
								}
							}
						}
					}
				}
			}
		}
	}
}

@Composable
private fun SearchSourceSection(
	section: SearchResultsListModel,
	cardWidth: Dp,
	isCompactCover: Boolean,
	selectedIds: Set<Long>,
	isSelecting: Boolean,
	isTitleTapToReadEnabled: Boolean,
	imageLoader: ImageLoader,
	itemActions: MangaItemActions,
	onMoreClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val density = LocalDensity.current
	val title = remember(context, section.source, section.titleResId) { section.getTitle(context) }
	val canOpenMore = section.source !== UnknownMangaSource
	val coverWidthPx = with(density) { cardWidth.roundToPx() }

	Column(modifier = modifier.fillMaxWidth()) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.then(
					if (canOpenMore) {
						Modifier.clickable(onClick = onMoreClick)
					} else {
						Modifier
					},
				)
				.padding(start = ListMarginStart, end = ListMarginEnd, top = 2.dp, bottom = 2.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			SectionLeadingIcon(
				section = section,
				imageLoader = imageLoader,
			)
			Spacer(Modifier.width(8.dp))
			Row(
				modifier = Modifier.weight(1f),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Text(
					text = title,
					style = MaterialTheme.typography.titleSmall,
					fontWeight = FontWeight.SemiBold,
					color = colors.onSurface,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier.weight(1f, fill = false),
				)
				Spacer(Modifier.width(6.dp))
				Text(
					text = section.list.size.toString(),
					style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
					fontWeight = FontWeight.SemiBold,
					color = colors.onSurfaceVariant,
					modifier = Modifier
						.background(colors.surfaceContainerHigh, CircleShape)
						.padding(horizontal = 6.dp, vertical = 1.dp),
				)
			}
			if (canOpenMore) {
				Spacer(Modifier.width(8.dp))
				Row(
					modifier = Modifier
						.height(32.dp)
						.clip(CircleShape)
						.clickable(onClick = onMoreClick)
						.padding(start = 8.dp, end = 2.dp),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(2.dp),
				) {
					Text(
						text = stringResource(R.string.show_all),
						style = MaterialTheme.typography.labelSmall,
						fontWeight = FontWeight.SemiBold,
						color = colors.primary,
						maxLines = 1,
						softWrap = false,
					)
					Icon(
						painter = painterResource(R.drawable.ic_chevron_right),
						contentDescription = null,
						tint = colors.primary,
						modifier = Modifier.size(15.dp),
					)
				}
			}
		}

		Spacer(Modifier.height(4.dp))

		LazyRow(
			modifier = Modifier.fillMaxWidth(),
			contentPadding = PaddingValues(start = ListMarginStart, end = ListMarginEnd),
			horizontalArrangement = Arrangement.spacedBy(8.dp),
		) {
			items(
				items = section.list,
				key = { "${section.source.name}_${section.titleResId}_${it.id}" },
			) { item ->
				val gridItem = item as? MangaGridModel ?: return@items
				MangaGridCard(
					host = null,
					item = gridItem,
					coverWidthPx = coverWidthPx,
					isCompact = isCompactCover,
					isSelected = item.id in selectedIds,
					isSelecting = isSelecting,
					canDrag = false,
					isTitleTapToReadEnabled = isTitleTapToReadEnabled,
					imageLoader = imageLoader,
					actions = itemActions,
					modifier = Modifier.width(cardWidth),
				)
			}
		}
	}
}

@Composable
private fun SectionLeadingIcon(
	section: SearchResultsListModel,
	imageLoader: ImageLoader,
) {
	val colors = MaterialTheme.colorScheme
	when {
		section.titleResId == R.string.favourites -> {
			Box(
				modifier = Modifier
					.size(24.dp)
					.background(colors.primaryContainer, RoundedCornerShape(8.dp)),
				contentAlignment = Alignment.Center,
			) {
				Icon(
					painter = painterResource(R.drawable.ic_heart),
					contentDescription = null,
					tint = colors.onPrimaryContainer,
					modifier = Modifier.size(14.dp),
				)
			}
		}

		section.titleResId == R.string.history -> {
			Box(
				modifier = Modifier
					.size(24.dp)
					.background(colors.secondaryContainer, RoundedCornerShape(8.dp)),
				contentAlignment = Alignment.Center,
			) {
				Icon(
					painter = painterResource(R.drawable.ic_history),
					contentDescription = null,
					tint = colors.onSecondaryContainer,
					modifier = Modifier.size(14.dp),
				)
			}
		}

		section.source == LocalMangaSource -> {
			Box(
				modifier = Modifier
					.size(24.dp)
					.background(colors.tertiaryContainer, RoundedCornerShape(8.dp)),
				contentAlignment = Alignment.Center,
			) {
				Icon(
					painter = painterResource(R.drawable.ic_storage),
					contentDescription = null,
					tint = colors.onTertiaryContainer,
					modifier = Modifier.size(14.dp),
				)
			}
		}

		else -> {
			SourceFavicon(
				source = section.source,
				imageLoader = imageLoader,
				shape = RoundedCornerShape(8.dp),
				modifier = Modifier.size(24.dp),
			)
		}
	}
}

@Composable
private fun GenreFallbackBanner(modifier: Modifier = Modifier) {
	val colors = MaterialTheme.colorScheme
	Surface(
		shape = RoundedCornerShape(18.dp),
		color = colors.surfaceContainerHigh,
		modifier = modifier.fillMaxWidth(),
	) {
		Row(
			modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			Icon(
				painter = painterResource(R.drawable.ic_search_kind_genre),
				contentDescription = null,
				tint = colors.primary,
				modifier = Modifier.size(18.dp),
			)
			Text(
				text = stringResource(R.string.genre_text_search_results),
				style = MaterialTheme.typography.bodySmall,
				color = colors.onSurfaceVariant,
			)
		}
	}
}
