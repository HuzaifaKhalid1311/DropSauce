package org.koitharu.kotatsu.filter.ui.tags

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.sheet.SheetContentPadding
import org.koitharu.kotatsu.core.ui.sheet.rememberSheetScrollConnection
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.filter.ui.model.TagCatalogItem
import org.koitharu.kotatsu.list.ui.compose.ExpressiveErrorState
import org.koitharu.kotatsu.list.ui.model.ErrorFooter
import org.koitharu.kotatsu.list.ui.model.ErrorState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.search.ui.SearchBarPillHeight

/** Lines the rows' tick boxes and names up with the search field's icon and text. */
private val RowPadding = SheetContentPadding + 16.dp

/** A search field above every genre of the source, as the tick-box rows of the extension filter sheet. */
@Composable
internal fun TagsCatalogContent(
	content: List<ListModel>,
	initialQuery: String,
	isExcluded: Boolean,
	isMultiChoice: Boolean,
	insets: Insets,
	isScrollbarEnabled: Boolean,
	onQueryChange: (String) -> Unit,
	onSearchFocusChange: (Boolean) -> Unit,
	onTagClick: (TagCatalogItem) -> Unit,
	modifier: Modifier = Modifier,
) {
	val density = LocalDensity.current
	val listState = rememberLazyListState()
	var query by rememberSaveable { mutableStateOf(initialQuery) }
	LaunchedEffect(query) { onQueryChange(query) }
	Column(
		modifier = modifier
			.fillMaxSize()
			.nestedScroll(rememberSheetScrollConnection())
			.absolutePadding(
				left = with(density) { insets.left.toDp() },
				right = with(density) { insets.right.toDp() },
			),
	) {
		TagSearchField(
			query = query,
			onQueryChange = {
				if (it != query) {
					query = it
					listState.requestScrollToItem(0)
				}
			},
			modifier = Modifier
				// Nothing to scroll here, it only passes the drag on so the sheet can be pulled by the field too.
				.scrollable(rememberScrollableState { 0f }, Orientation.Vertical)
				.padding(horizontal = SheetContentPadding)
				.onFocusChanged { onSearchFocusChange(it.hasFocus) },
		)
		Box(modifier = Modifier.weight(1f)) {
			LazyColumn(
				state = listState,
				modifier = Modifier.fillMaxSize(),
				contentPadding = PaddingValues(
					top = 8.dp,
					bottom = with(density) { insets.bottom.toDp() } + 8.dp,
				),
			) {
				if (content.all { it is ErrorFooter }) {
					item {
						Text(
							text = stringResource(R.string.nothing_found),
							style = MaterialTheme.typography.bodyLarge,
							color = MaterialTheme.colorScheme.onSurfaceVariant,
							textAlign = TextAlign.Center,
							modifier = Modifier
								.fillMaxWidth()
								.padding(horizontal = RowPadding, vertical = 48.dp),
						)
					}
				}
				// No item keys: with them the list would hold on to its first row and end up scrolled
				// down whenever a cleared search puts other genres above it.
				items(content.size, contentType = { content[it]::class }) { index ->
					when (val item = content[index]) {
						is TagCatalogItem -> key(item.tag.title) {
							TagRow(item, isExcluded, isMultiChoice, onClick = { onTagClick(item) })
						}

						is LoadingState -> Box(
							modifier = Modifier.fillParentMaxSize(),
							contentAlignment = Alignment.Center,
						) {
							LoadingIndicator()
						}

						is ErrorState -> ExpressiveErrorState(item, modifier = Modifier.fillParentMaxSize())

						is ErrorFooter -> Text(
							text = item.exception.getDisplayMessage(LocalContext.current.resources),
							style = MaterialTheme.typography.bodyMedium,
							color = MaterialTheme.colorScheme.error,
							modifier = Modifier.padding(horizontal = RowPadding, vertical = 12.dp),
						)
					}
				}
			}
			ComposeFastScroller(
				listState = listState,
				sectionTitleAt = { (content.getOrNull(it) as? TagCatalogItem)?.tag?.title?.take(1)?.uppercase() },
				topContentPadding = 8.dp,
				enabled = isScrollbarEnabled,
			)
		}
	}
}

/** The main screen's search pill, one tone above the sheet like its other fields. */
@Composable
private fun TagSearchField(
	query: String,
	onQueryChange: (String) -> Unit,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	val focusManager = LocalFocusManager.current
	BasicTextField(
		value = query,
		onValueChange = onQueryChange,
		singleLine = true,
		textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
		cursorBrush = SolidColor(colors.primary),
		keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
		keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
		modifier = modifier.fillMaxWidth(),
	) { textField ->
		Row(
			modifier = Modifier
				.clip(CircleShape)
				.background(colors.surfaceContainerHigh)
				.heightIn(min = SearchBarPillHeight)
				.padding(start = 16.dp, end = 4.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Icon(
				painter = painterResource(R.drawable.ic_search),
				contentDescription = null,
				tint = colors.onSurfaceVariant,
				modifier = Modifier.size(24.dp),
			)
			Spacer(Modifier.width(16.dp))
			Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
				if (query.isEmpty()) {
					Text(
						text = stringResource(R.string.genres_search_hint),
						style = MaterialTheme.typography.bodyLarge,
						color = colors.onSurfaceVariant,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
					)
				}
				textField()
			}
			AnimatedVisibility(
				visible = query.isNotEmpty(),
				enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec()),
				exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec()),
			) {
				IconButton(onClick = { onQueryChange("") }) {
					Icon(
						painter = painterResource(R.drawable.ic_close),
						contentDescription = stringResource(R.string.clear),
						tint = colors.onSurfaceVariant,
						modifier = Modifier.size(20.dp),
					)
				}
			}
		}
	}
}

@Composable
private fun TagRow(
	item: TagCatalogItem,
	isExcluded: Boolean,
	isMultiChoice: Boolean,
	onClick: () -> Unit,
) {
	val colors = MaterialTheme.colorScheme
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.heightIn(min = 52.dp)
			// Not selectable(): tapping the only picked genre again unpicks it.
			.toggleable(
				value = item.isChecked,
				role = if (isMultiChoice) Role.Checkbox else Role.RadioButton,
				onValueChange = { onClick() },
			)
			.padding(horizontal = RowPadding, vertical = 4.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		when {
			isExcluded -> Icon(
				painter = painterResource(
					if (item.isChecked) R.drawable.ic_filter_tri_exclude else R.drawable.ic_filter_tri_ignore,
				),
				contentDescription = null,
				tint = if (item.isChecked) colors.primary else colors.onSurfaceVariant,
				modifier = Modifier.size(24.dp),
			)

			isMultiChoice -> Checkbox(checked = item.isChecked, onCheckedChange = null)
			else -> RadioButton(selected = item.isChecked, onClick = null)
		}
		Spacer(Modifier.width(16.dp))
		Text(
			text = item.tag.title,
			style = MaterialTheme.typography.bodyLarge,
			fontWeight = if (item.isChecked) FontWeight.Medium else FontWeight.Normal,
			color = if (item.isChecked) colors.primary else colors.onSurface,
			modifier = Modifier.weight(1f),
		)
	}
}
