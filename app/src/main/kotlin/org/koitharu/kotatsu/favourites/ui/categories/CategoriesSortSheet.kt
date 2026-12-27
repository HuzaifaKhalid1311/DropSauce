package org.koitharu.kotatsu.favourites.ui.categories

import android.os.Bundle
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.viewModels
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.databinding.SheetSortOrderBinding
import org.koitharu.kotatsu.list.ui.sort.SortOrderSheet
import org.koitharu.kotatsu.list.ui.sort.SortRow

/** Manga sort for every category and the "All favorites" tab, opened from the categories manager. */
@AndroidEntryPoint
class CategoriesSortSheet : SortOrderSheet() {

	private val viewModel by viewModels<CategoriesSortViewModel>()

	override fun onViewBindingCreated(binding: SheetSortOrderBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		binding.headerBar.setTitle(R.string.default_category_sort)
	}

	@Composable
	override fun Content() {
		val current by viewModel.sortOrder.collectAsState()
		Column(modifier = Modifier.padding(vertical = 8.dp)) {
			viewModel.types.forEach { type ->
				SortRow(
					title = stringResource(type.titleResId),
					isSelected = current.type == type,
					isAscending = current.isAscending,
					onClick = { viewModel.onTypeClick(type) },
				)
			}
		}
	}
}
