package org.koitharu.kotatsu.settings.search

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.ui.util.RoundedTopShape
import org.koitharu.kotatsu.core.util.ext.getThemeDrawable
import org.koitharu.kotatsu.list.ui.compose.ExpressiveEmptyState
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.settings.compose.CategoryPalette
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import org.koitharu.kotatsu.settings.compose.SettingsIconBubble

@AndroidEntryPoint
class SettingsSearchFragment : Fragment() {

	private val viewModel: SettingsSearchViewModel by activityViewModels()

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = ComposeView(requireContext()).apply {
		// Hides the page below
		background = requireContext().getThemeDrawable(android.R.attr.windowBackground)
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
private fun SearchResults(results: List<SettingsSearchResult>, onClick: (SettingsItem) -> Unit) {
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
		.add(WindowInsets(top = 8.dp, bottom = 8.dp))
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
			// No keys: every search starts from the top again, so the rows on screen are simply reused
			items(results) { SearchResultRow(it, onClick) }
		}
		val motion = MaterialTheme.motionScheme
		AnimatedVisibility(
			visible = results.isEmpty(),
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

/** Lines up with the rows of the settings home, and has the icon of the page it's on there. */
@Composable
private fun SearchResultRow(result: SettingsSearchResult, onClick: (SettingsItem) -> Unit) {
	val item = result.item
	val colors = MaterialTheme.colorScheme
	Row(
		modifier = Modifier
			.padding(start = ListMarginStart, end = ListMarginEnd)
			.fillMaxWidth()
			.clip(RoundedCornerShape(24.dp))
			.clickable { onClick(item) }
			.padding(horizontal = 12.dp, vertical = 8.dp),
		horizontalArrangement = Arrangement.spacedBy(14.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		SettingsIconBubble(item.section.iconRes, CategoryPalette.forKey(item.section.paletteKey))
		Column(Modifier.weight(1f)) {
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
			Text(
				text = item.breadcrumbs.joinToString(stringResource(R.string.breadcrumbs_separator)),
				style = MaterialTheme.typography.bodySmall,
				color = colors.onSurfaceVariant,
			)
		}
	}
}
