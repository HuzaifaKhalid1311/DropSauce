package org.koitharu.kotatsu.filter.ui.mihon

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.viewModels
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.withCreationCallback
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.model.titleRes
import org.koitharu.kotatsu.core.ui.sheet.BaseAdaptiveSheet
import org.koitharu.kotatsu.core.ui.sheet.SheetContentPadding
import org.koitharu.kotatsu.core.util.ext.consume
import org.koitharu.kotatsu.databinding.SheetSortOrderBinding
import org.koitharu.kotatsu.filter.ui.FilterCoordinator
import org.koitharu.kotatsu.list.ui.sort.SortRow
import org.koitharu.kotatsu.parsers.model.SortOrder
import org.koitharu.kotatsu.settings.compose.DropSauceTheme

/** The compact sort picker: the in-app listings (Popular/Latest) plus the source's own sort options. */
@AndroidEntryPoint
class MihonSortSheet : BaseAdaptiveSheet<SheetSortOrderBinding>() {

	private val viewModel by viewModels<MihonSortViewModel>(
		extrasProducer = {
			defaultViewModelCreationExtras.withCreationCallback<MihonSortViewModel.Factory> { factory ->
				factory.create(FilterCoordinator.require(this))
			}
		},
	)

	override fun onCreateViewBinding(
		inflater: LayoutInflater,
		container: ViewGroup?,
	) = SheetSortOrderBinding.inflate(inflater, container, false)

	override fun onViewBindingCreated(binding: SheetSortOrderBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		binding.composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		binding.composeView.setContent {
			DropSauceTheme {
				Content()
			}
		}
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val typeMask = WindowInsetsCompat.Type.systemBars()
		viewBinding?.scrollView?.updatePadding(
			bottom = insets.getInsets(typeMask).bottom,
		)
		return insets.consume(v, typeMask, bottom = true)
	}

	@Composable
	private fun Content() {
		val sortState by viewModel.state.collectAsState()
		val isExpanded by viewModel.isSourceSectionExpanded.collectAsState()
		val state = sortState ?: return
		Column(modifier = Modifier.padding(vertical = 8.dp)) {
			state.inAppOptions.forEach { order ->
				// "Latest" reads better than the library-wide "Updated" for a source's own listing.
				val isLatest = viewModel.isDynamicFilter && order == SortOrder.UPDATED
				SortRow(
					title = stringResource(if (isLatest) R.string.latest else order.titleRes),
					isSelected = order == state.inAppSelected,
					isAscending = true,
					hasDirection = false,
					icon = when {
						isLatest -> R.drawable.ic_sort_latest
						viewModel.isDynamicFilter && order == SortOrder.POPULARITY -> R.drawable.ic_sort_popular
						else -> 0
					},
					onClick = { viewModel.onInAppClick(order) },
				)
			}
			val source = state.source ?: return@Column
			SectionHeader(isExpanded = isExpanded, onClick = viewModel::onSectionClick)
			AnimatedVisibility(visible = isExpanded) {
				Column(modifier = Modifier.padding(start = 16.dp)) {
					source.options.forEachIndexed { index, title ->
						SortRow(
							title = title,
							isSelected = index == source.selectedIndex,
							isAscending = source.isAscending,
							hasDirection = source.supportsDirection,
							onClick = { viewModel.onSourceClick(index) },
						)
					}
				}
			}
		}
	}

	@Composable
	private fun SectionHeader(isExpanded: Boolean, onClick: () -> Unit) {
		HorizontalDivider(Modifier.padding(horizontal = SheetContentPadding, vertical = 8.dp))
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = SheetContentPadding)
				.heightIn(min = 52.dp)
				.clip(RoundedCornerShape(16.dp))
				.clickable(
					onClickLabel = stringResource(if (isExpanded) R.string.collapse else R.string.expand),
					onClick = onClick,
				)
				.padding(horizontal = 8.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(
				text = stringResource(R.string.sort_section_source),
				style = MaterialTheme.typography.titleSmall,
				color = MaterialTheme.colorScheme.primary,
				modifier = Modifier.weight(1f),
			)
			Icon(
				painter = painterResource(R.drawable.ic_expand_more),
				contentDescription = null,
				tint = MaterialTheme.colorScheme.primary,
				modifier = Modifier
					.size(24.dp)
					.rotate(animateFloatAsState(if (isExpanded) 180f else 0f, label = "sortSection").value),
			)
		}
	}
}
