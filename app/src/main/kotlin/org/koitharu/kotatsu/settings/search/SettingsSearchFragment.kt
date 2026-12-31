package org.koitharu.kotatsu.settings.search

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.ui.util.RoundedTopShape
import org.koitharu.kotatsu.list.ui.compose.ExpressiveEmptyState
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.main.ui.nav.rememberAnyDrawablePainter
import org.koitharu.kotatsu.settings.SettingsSection
import org.koitharu.kotatsu.settings.compose.CategoryPalette
import org.koitharu.kotatsu.settings.compose.DropSauceTheme

private val CardOuterCorner = 24.dp
private val CardInnerCorner = 4.dp

@AndroidEntryPoint
class SettingsSearchFragment : Fragment() {

	private val viewModel: SettingsSearchViewModel by activityViewModels()

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = ComposeView(requireContext()).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		setContent {
			DropSauceTheme {
				val results by viewModel.content.collectAsStateWithLifecycle()
				results?.let { SearchResults(it, viewModel::navigateToPreference) }
			}
		}
	}
}

@Composable
private fun SearchResults(results: SettingsSearchResults, onClick: (SettingsItem) -> Unit) {
	val listState = rememberLazyListState()
	val shown = remember { arrayOf(results) }
	SideEffect {
		if (shown[0] !== results) {
			shown[0] = results
			listState.requestScrollToItem(0)
		}
	}
	val contentPadding = WindowInsets.safeDrawing
		.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
		.add(WindowInsets(top = 8.dp, bottom = 16.dp))
		.asPaddingValues()
	Box(
		Modifier
			.fillMaxSize()
			.nestedScroll(rememberNestedScrollInteropConnection()),
	) {
		LazyColumn(
			state = listState,
			contentPadding = contentPadding,
			modifier = Modifier
				.fillMaxSize()
				.clip(RoundedTopShape(24.dp, ListMarginStart, ListMarginEnd)),
		) {
			results.primaryGroups.forEachIndexed { groupIndex, group ->
				item {
					CategoryHeading(
						section = group.section,
						topPadding = if (groupIndex == 0) 4.dp else 16.dp,
					)
				}
				itemsIndexed(group.results) { index, result ->
					SearchResultCard(
						result = result,
						location = result.item.breadcrumbs.drop(1),
						shape = groupItemShape(index, group.results.size),
						onClick = onClick,
					)
					if (index < group.results.lastIndex) {
						Spacer(Modifier.height(2.dp))
					}
				}
			}

			if (results.otherMatches.isNotEmpty()) {
				item {
					OtherMatchesHeading(
						topPadding = if (results.primaryGroups.isEmpty()) 4.dp else 20.dp,
					)
				}
				itemsIndexed(results.otherMatches) { index, result ->
					SearchResultCard(
						result = result,
						location = result.item.breadcrumbs,
						shape = groupItemShape(index, results.otherMatches.size),
						onClick = onClick,
					)
					if (index < results.otherMatches.lastIndex) {
						Spacer(Modifier.height(2.dp))
					}
				}
			}
		}
		val motion = MaterialTheme.motionScheme
		AnimatedVisibility(
			visible = results.isEmpty,
			enter = fadeIn(motion.fastEffectsSpec()),
			exit = fadeOut(motion.fastEffectsSpec()),
		) {
			ExpressiveEmptyState(
				state = EmptyState(
					icon = R.drawable.ic_empty_common,
					textPrimary = R.string.nothing_found,
					textSecondary = R.string.text_search_holder_secondary,
					actionStringRes = 0,
				),
				onActionClick = {},
				modifier = Modifier
					.fillMaxSize()
					.verticalScroll(rememberScrollState())
					.padding(contentPadding),
			)
		}
	}
}

@Composable
private fun CategoryHeading(
	section: SettingsSection,
	topPadding: androidx.compose.ui.unit.Dp,
) {
	val iconColors = CategoryPalette.forKey(section.paletteKey)
	Row(
		modifier = Modifier
			.padding(
				start = ListMarginStart + 8.dp,
				end = ListMarginEnd + 8.dp,
				top = topPadding,
				bottom = 8.dp,
			)
			.fillMaxWidth(),
		horizontalArrangement = Arrangement.spacedBy(10.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Box(
			modifier = Modifier
				.size(28.dp)
				.clip(CircleShape)
				.background(iconColors.container),
			contentAlignment = Alignment.Center,
		) {
			Image(
				painter = rememberAnyDrawablePainter(section.iconRes),
				contentDescription = null,
				modifier = Modifier.size(16.dp),
				colorFilter = ColorFilter.tint(iconColors.onContainer),
			)
		}
		Text(
			text = stringResource(section.titleRes),
			style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
			fontWeight = FontWeight.SemiBold,
			color = MaterialTheme.colorScheme.primary,
		)
	}
}

@Composable
private fun OtherMatchesHeading(topPadding: androidx.compose.ui.unit.Dp) {
	Text(
		text = stringResource(R.string.other_matches),
		style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
		fontWeight = FontWeight.SemiBold,
		color = MaterialTheme.colorScheme.onSurfaceVariant,
		modifier = Modifier
			.padding(
				start = ListMarginStart + 12.dp,
				end = ListMarginEnd + 12.dp,
				top = topPadding,
				bottom = 8.dp,
			)
			.fillMaxWidth(),
	)
}

@Composable
private fun SearchResultCard(
	result: SettingsSearchResult,
	location: List<String>,
	shape: Shape,
	onClick: (SettingsItem) -> Unit,
) {
	val item = result.item
	val colors = MaterialTheme.colorScheme
	val separator = stringResource(R.string.breadcrumbs_separator)
	val locationText = remember(location, separator) { location.joinToString(separator) }
	Surface(
		modifier = Modifier
			.padding(start = ListMarginStart, end = ListMarginEnd)
			.fillMaxWidth(),
		shape = shape,
		color = colors.surfaceContainer,
		contentColor = colors.onSurface,
	) {
		Column(
			modifier = Modifier
				.clickable { onClick(item) }
				.padding(horizontal = 16.dp, vertical = 12.dp),
			verticalArrangement = Arrangement.spacedBy(2.dp),
		) {
			Text(
				text = buildAnnotatedString {
					append(item.title)
					result.titleMatches.forEach {
						addStyle(SpanStyle(color = colors.primary, fontWeight = FontWeight.Bold), it.first, it.last + 1)
					}
				},
				style = MaterialTheme.typography.titleMedium,
				color = colors.onSurface,
			)
			if (locationText.isNotEmpty()) {
				Text(
					text = locationText,
					style = MaterialTheme.typography.bodySmall,
					color = colors.onSurfaceVariant,
				)
			}
		}
	}
}

private fun groupItemShape(index: Int, count: Int): Shape = when {
	count <= 1 -> RoundedCornerShape(CardOuterCorner)
	index == 0 -> RoundedCornerShape(
		topStart = CardOuterCorner,
		topEnd = CardOuterCorner,
		bottomStart = CardInnerCorner,
		bottomEnd = CardInnerCorner,
	)
	index == count - 1 -> RoundedCornerShape(
		topStart = CardInnerCorner,
		topEnd = CardInnerCorner,
		bottomStart = CardOuterCorner,
		bottomEnd = CardOuterCorner,
	)
	else -> RoundedCornerShape(CardInnerCorner)
}
