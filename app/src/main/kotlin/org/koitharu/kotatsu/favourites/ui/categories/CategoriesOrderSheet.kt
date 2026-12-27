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
import org.koitharu.kotatsu.favourites.domain.model.CategoriesOrder
import org.koitharu.kotatsu.list.ui.sort.SortOrderSheet
import org.koitharu.kotatsu.list.ui.sort.SortRow

/** Order of the favourite categories themselves, opened from the categories manager. */
@AndroidEntryPoint
class CategoriesOrderSheet : SortOrderSheet() {

	private val viewModel by viewModels<CategoriesOrderViewModel>()

	override fun onViewBindingCreated(binding: SheetSortOrderBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		binding.headerBar.setTitle(R.string.category_order)
	}

	@Composable
	override fun Content() {
		val current by viewModel.order.collectAsState()
		Column(modifier = Modifier.padding(vertical = 8.dp)) {
			CategoriesOrder.Type.entries.forEach { type ->
				SortRow(
					title = stringResource(type.titleResId),
					isSelected = current.type == type,
					isAscending = current.isAscending,
					hasDirection = type != CategoriesOrder.Type.RANDOM,
					onClick = { viewModel.onTypeClick(type) },
				)
			}
		}
	}
}
