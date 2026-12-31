package org.koitharu.kotatsu.scrobbling.common.ui.selector

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.list.fastscroll.ScrollbarBox
import org.koitharu.kotatsu.core.ui.sheet.SheetContentPadding
import org.koitharu.kotatsu.core.ui.sheet.rememberSheetScrollConnection
import org.koitharu.kotatsu.details.ui.pager.SheetEmptyState
import org.koitharu.kotatsu.favourites.ui.container.FavouriteTabModel
import org.koitharu.kotatsu.favourites.ui.container.FavouritesCategoryTabStrip
import org.koitharu.kotatsu.list.ui.compose.ExpressiveErrorState
import org.koitharu.kotatsu.list.ui.compose.MangaListFooter
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ErrorFooter
import org.koitharu.kotatsu.list.ui.model.ErrorState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.main.ui.nav.rememberAnyDrawablePainter
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerManga
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerMangaType
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import org.koitharu.kotatsu.scrobbling.common.ui.trackerEntryInfo
import org.koitharu.kotatsu.search.ui.multi.SearchScopeButtonGroup

private const val MIN_QUERY_LENGTH = 3
private const val LOAD_MORE_OFFSET = 4

private val RowShape = RoundedCornerShape(20.dp)

/**
 * Picks the one entry of a tracker that is this title. The tracker tabs and the confirm button stay at the
 * top, where they are in reach however far up the sheet is pulled.
 */
@Composable
internal fun ScrobblingSelectorContent(
	viewModel: ScrobblingSelectorViewModel,
	imageLoader: ImageLoader,
	bottomInset: Dp,
	closeSearch: Flow<Unit>,
	onSearchFocusChanged: (Boolean) -> Unit,
	onTabReselected: () -> Unit,
	onRetry: (Throwable) -> Unit,
	modifier: Modifier = Modifier,
) {
	val content by viewModel.content.collectAsStateWithLifecycle()
	val selected by viewModel.selectedManga.collectAsStateWithLifecycle()
	val trackerIndex by viewModel.selectedScrobblerIndex.collectAsStateWithLifecycle()
	val typeIndex by viewModel.selectedTypeIndex.collectAsStateWithLifecycle()
	val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
	// Not saved here: the view model knows the tracker, two memories could disagree
	val pagerState = remember {
		PagerState(currentPage = viewModel.selectedScrobblerIndex.value) {
			viewModel.availableScrobblers.size.coerceAtLeast(1)
		}
	}
	val scrollToTop = remember { MutableSharedFlow<Unit>(extraBufferCapacity = 1) }
	val searchFocus = remember { FocusRequester() }

	Column(
		modifier = modifier
			.fillMaxSize()
			.nestedScroll(rememberSheetScrollConnection()),
	) {
		// Nothing to scroll here, but it lets the sheet be dragged by this part too
		Column(
			modifier = Modifier
				.verticalScroll(rememberScrollState())
				.padding(bottom = 8.dp),
		) {
			Row(
				modifier = Modifier.padding(end = SheetContentPadding),
				verticalAlignment = Alignment.CenterVertically,
			) {
				if (viewModel.isBulkPick) {
					BulkTitle(
						title = viewModel.manga.title,
						service = viewModel.availableScrobblers.firstOrNull()?.scrobblerService,
						modifier = Modifier.weight(1f),
					)
				} else {
					TrackerTabs(
						services = viewModel.availableScrobblers.map { it.scrobblerService },
						pagerState = pagerState,
						enabled = !isLoading,
						onSelect = { index, reselected ->
							if (reselected) {
								onTabReselected()
								scrollToTop.tryEmit(Unit)
							} else {
								viewModel.setScrobblerIndex(index)
							}
						},
						modifier = Modifier.weight(1f),
					)
				}
				Spacer(Modifier.width(8.dp))
				Button(
					onClick = viewModel::onDoneClick,
					// Never links an earlier pick that isn't on screen, like after a search without results
					enabled = selected != null && !isLoading && content.first() is ScrobblerManga,
				) {
					if (isLoading) {
						CircularProgressIndicator(
							color = LocalContentColor.current,
							strokeWidth = 2.dp,
							modifier = Modifier.size(18.dp),
						)
						Spacer(Modifier.width(8.dp))
					}
					Text(stringResource(R.string.done))
				}
			}
			Spacer(Modifier.height(4.dp))
			SearchAndType(
				viewModel = viewModel,
				isNovel = typeIndex == ScrobblerMangaType.NOVEL.ordinal,
				enabled = !isLoading,
				focusRequester = searchFocus,
				closeSearch = closeSearch,
				onSearchFocusChanged = onSearchFocusChanged,
			)
		}
		HorizontalPager(
			state = pagerState,
			userScrollEnabled = false,
			modifier = Modifier.weight(1f),
		) { page ->
			// The page sliding away has already lost its results to the new tracker
			val state = if (page == trackerIndex) content.first() else LoadingState
			when (state) {
				is LoadingState -> MessagePage(bottomInset) {
					LoadingIndicator(Modifier.padding(top = 24.dp))
				}

				is EmptyState -> MessagePage(bottomInset) {
					SheetEmptyState(
						iconRes = state.icon,
						title = stringResource(state.textPrimary),
						subtitle = stringResource(state.textSecondary),
					)
					FilledTonalButton(onClick = { searchFocus.requestFocus() }) {
						Text(stringResource(state.actionStringRes))
					}
				}

				is ErrorState -> MessagePage(bottomInset) {
					ExpressiveErrorState(state, onRetryClick = { onRetry(state.exception) })
				}

				// More pages only add to the end, so another first entry means another list
				else -> key((state as? ScrobblerManga)?.id) {
					ResultList(
						content = content,
						selected = selected,
						imageLoader = imageLoader,
						bottomInset = bottomInset,
						scrollToTop = scrollToTop,
						onSelect = { viewModel.selectItem(page, it) },
						onLoadMore = viewModel::loadNextPage,
						onRetry = onRetry,
					)
				}
			}
		}
	}
}

@Composable
private fun TrackerTabs(
	services: List<ScrobblerService>,
	pagerState: PagerState,
	enabled: Boolean,
	onSelect: (index: Int, reselected: Boolean) -> Unit,
	modifier: Modifier = Modifier,
) {
	val resources = LocalResources.current
	FavouritesCategoryTabStrip(
		tabs = remember(services, resources) {
			services.map { FavouriteTabModel(it.id.toLong(), resources.getString(it.titleResId)) }
		},
		pagerState = pagerState,
		isSelecting = !enabled,
		onTabSelected = onSelect,
		tabLeading = { index -> TrackerIcon(services[index], isSelected = index == pagerState.currentPage) },
		modifier = modifier,
	)
}

/** Link your library works on one tracker: what is being linked, and where, takes the tabs' place. */
@Composable
private fun BulkTitle(title: String, service: ScrobblerService?, modifier: Modifier = Modifier) {
	Row(
		modifier = modifier.padding(start = 16.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		if (service != null) TrackerIcon(service, size = 24.dp)
		Text(
			text = title,
			style = MaterialTheme.typography.titleSmall,
			color = MaterialTheme.colorScheme.onSurface,
			maxLines = 2,
			overflow = TextOverflow.Ellipsis,
		)
	}
}

@Composable
private fun TrackerIcon(service: ScrobblerService, isSelected: Boolean = false, size: Dp = 18.dp) {
	Icon(
		// Not painterResource: Shikimori's logo is a <bitmap> drawable, which it can't load
		painter = rememberAnyDrawablePainter(service.iconResId),
		contentDescription = null,
		tint = when {
			// A colour logo would turn into a flat blob if tinted
			service.isBitmapIcon -> Color.Unspecified
			isSelected -> MaterialTheme.colorScheme.primary
			else -> MaterialTheme.colorScheme.onSurfaceVariant
		},
		modifier = Modifier.size(size),
	)
}

@Composable
private fun SearchAndType(
	viewModel: ScrobblingSelectorViewModel,
	isNovel: Boolean,
	enabled: Boolean,
	focusRequester: FocusRequester,
	closeSearch: Flow<Unit>,
	onSearchFocusChanged: (Boolean) -> Unit,
) {
	val searchField = @Composable { modifier: Modifier ->
		SearchField(
			currentQuery = viewModel::searchQuery,
			enabled = enabled,
			focusRequester = focusRequester,
			closeSearch = closeSearch,
			onFocusChanged = onSearchFocusChanged,
			onSearch = viewModel::search,
			modifier = modifier,
		)
	}
	val typeSwitch = @Composable {
		SearchScopeButtonGroup(
			isNovelScope = isNovel,
			enabled = enabled,
			onScopeSelected = { novel ->
				viewModel.setTypeIndex((if (novel) ScrobblerMangaType.NOVEL else ScrobblerMangaType.MANGA).ordinal)
			},
		)
	}
	// A phone on its side has no height to spare, the results need it
	if (LocalConfiguration.current.screenHeightDp < 480) {
		Row(
			modifier = Modifier.padding(horizontal = SheetContentPadding),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(8.dp),
		) {
			searchField(Modifier.weight(1f))
			typeSwitch()
		}
	} else {
		Column(
			modifier = Modifier.padding(horizontal = SheetContentPadding),
			verticalArrangement = Arrangement.spacedBy(8.dp),
		) {
			searchField(Modifier.fillMaxWidth())
			typeSwitch()
		}
	}
}

/** Shows what the results are for; an edit that isn't sent is dropped when the field is left. */
@Composable
private fun SearchField(
	currentQuery: () -> String,
	enabled: Boolean,
	focusRequester: FocusRequester,
	closeSearch: Flow<Unit>,
	onFocusChanged: (Boolean) -> Unit,
	onSearch: (String) -> Unit,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	val focusManager = LocalFocusManager.current
	val keyboard = LocalSoftwareKeyboardController.current
	// The cursor stays at the start while unfocused, or a long title would be scrolled to its end
	var value by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(currentQuery())) }
	var isFocused by remember { mutableStateOf(false) }
	LaunchedEffect(closeSearch) {
		closeSearch.collect { focusManager.clearFocus() }
	}
	TextField(
		value = value,
		onValueChange = { value = it },
		enabled = enabled,
		singleLine = true,
		shape = CircleShape,
		textStyle = MaterialTheme.typography.bodyLarge,
		placeholder = { Text(stringResource(R.string.search), maxLines = 1) },
		leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
		trailingIcon = if (isFocused) {
			{
				IconButton(
					onClick = {
						if (value.text.isEmpty()) focusManager.clearFocus() else value = TextFieldValue()
					},
				) {
					Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.clear))
				}
			}
		} else {
			null
		},
		keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
		keyboardActions = KeyboardActions(
			onSearch = {
				if (value.text.length < MIN_QUERY_LENGTH) {
					keyboard?.hide()
				} else {
					onSearch(value.text)
					focusManager.clearFocus()
				}
			},
		),
		colors = TextFieldDefaults.colors(
			focusedContainerColor = colors.surfaceContainerHigh,
			unfocusedContainerColor = colors.surfaceContainerHigh,
			disabledContainerColor = colors.surfaceContainerHigh,
			focusedIndicatorColor = Color.Transparent,
			unfocusedIndicatorColor = Color.Transparent,
			disabledIndicatorColor = Color.Transparent,
		),
		modifier = modifier
			.focusRequester(focusRequester)
			.onFocusChanged {
				if (it.isFocused != isFocused) {
					isFocused = it.isFocused
					value = if (isFocused) {
						value.copy(selection = TextRange(value.text.length))
					} else {
						TextFieldValue(currentQuery())
					}
					onFocusChanged(isFocused)
				}
			},
	)
}

/** Starts at the top rather than in the middle, which is below the screen while the sheet is half open. */
@Composable
private fun MessagePage(bottomInset: Dp, content: @Composable ColumnScope.() -> Unit) {
	Column(
		modifier = Modifier
			.fillMaxSize()
			.verticalScroll(rememberScrollState())
			.padding(bottom = bottomInset + 16.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
		content = content,
	)
}

@Composable
private fun ResultList(
	content: List<ListModel>,
	selected: ScrobblerManga?,
	imageLoader: ImageLoader,
	bottomInset: Dp,
	scrollToTop: Flow<Unit>,
	onSelect: (ScrobblerManga) -> Unit,
	onLoadMore: () -> Unit,
	onRetry: (Throwable) -> Unit,
) {
	val results = remember(content) { content.filterIsInstance<ScrobblerManga>() }
	// What was picked before a new search, or is linked but far down the results, is still what Done links
	val pickedElsewhere = remember { selected?.takeIf { pick -> results.none { it.id == pick.id } } }
	val entries = remember(results) { (listOfNotNull(pickedElsewhere) + results).distinctBy { it.id } }
	val footer = content.last().takeUnless { it is ScrobblerManga }
	val listState = rememberLazyListState(
		// Opens on the picked entry, with the one before it in view
		initialFirstVisibleItemIndex = remember {
			(entries.indexOfFirst { it.id == selected?.id } - 1).coerceAtLeast(0)
		},
	)
	LaunchedEffect(listState, entries) {
		snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
			.collect { if (it >= entries.size - LOAD_MORE_OFFSET) onLoadMore() }
	}
	LaunchedEffect(listState, scrollToTop) {
		scrollToTop.collect { listState.animateScrollToItem(0) }
	}
	ScrollbarBox(listState, sectionTitleAt = { entries.getOrNull(it)?.name }) {
		LazyColumn(
			state = listState,
			contentPadding = PaddingValues(bottom = bottomInset + 16.dp),
			verticalArrangement = Arrangement.spacedBy(2.dp),
			modifier = Modifier
				.fillMaxSize()
				.padding(horizontal = SheetContentPadding)
				.clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
				.selectableGroup(),
		) {
			items(entries, key = { it.id }, contentType = { "entry" }) { entry ->
				EntryRow(
					entry = entry,
					isSelected = entry.id == selected?.id,
					imageLoader = imageLoader,
					onClick = { onSelect(entry) },
				)
			}
			if (footer != null) {
				item(key = "footer", contentType = "footer") {
					MangaListFooter(
						footer = footer,
						onRetryClick = { (footer as? ErrorFooter)?.let { onRetry(it.exception) } },
						onButtonClick = {},
					)
				}
			}
		}
	}
}

/** Everything that tells near-identical entries apart: the cover, the whole name, the other name, kind, year, chapters. */
@Composable
private fun EntryRow(entry: ScrobblerManga, isSelected: Boolean, imageLoader: ImageLoader, onClick: () -> Unit) {
	val colors = MaterialTheme.colorScheme
	val container by animateColorAsState(
		targetValue = if (isSelected) colors.secondaryContainer else colors.secondaryContainer.copy(alpha = 0f),
		animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
		label = "entryContainer",
	)
	val outline by animateColorAsState(
		targetValue = if (isSelected) colors.primary else colors.primary.copy(alpha = 0f),
		animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
		label = "entryOutline",
	)
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.clip(RowShape)
			.background(container)
			.border(2.dp, outline, RowShape)
			.selectable(selected = isSelected, role = Role.RadioButton, onClick = onClick)
			.padding(10.dp),
		horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		AsyncImage(
			model = entry.cover,
			imageLoader = imageLoader,
			contentDescription = null,
			contentScale = ContentScale.Crop,
			modifier = Modifier
				.size(60.dp, 84.dp)
				.clip(RoundedCornerShape(12.dp))
				.background(colors.surfaceContainerHighest),
		)
		Column(
			modifier = Modifier.weight(1f),
			verticalArrangement = Arrangement.spacedBy(2.dp),
		) {
			Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
				Text(
					text = entry.name,
					style = MaterialTheme.typography.titleSmall,
					color = colors.onSurface,
					// Seasons, spin-offs and editions often differ only at the end of the name
					maxLines = 3,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier.weight(1f, fill = false),
				)
				if (entry.isBestMatch) {
					Image(painterResource(R.drawable.ic_star_small), contentDescription = null)
				}
			}
			entry.altName?.takeIf { it.isNotBlank() && it != entry.name }?.let {
				Text(
					text = it,
					style = MaterialTheme.typography.bodySmall,
					color = colors.onSurfaceVariant,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
			trackerEntryInfo(LocalResources.current, entry.kind, entry.year, entry.chapters)?.let {
				Text(
					text = it,
					style = MaterialTheme.typography.bodySmall,
					color = colors.onSurfaceVariant,
					maxLines = 2,
					overflow = TextOverflow.Ellipsis,
				)
			}
		}
		RadioButton(
			selected = isSelected,
			onClick = null,
			modifier = Modifier
				.align(Alignment.CenterVertically)
				.padding(end = 6.dp),
		)
	}
}
