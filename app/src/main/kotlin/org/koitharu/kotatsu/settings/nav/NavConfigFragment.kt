package org.koitharu.kotatsu.settings.nav

import android.view.View
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.viewModels
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.dialog.DialogCornerAction
import org.koitharu.kotatsu.core.ui.dialog.ExpressiveDialogCard
import org.koitharu.kotatsu.core.ui.dialog.ExpressiveOptionGroupItem
import org.koitharu.kotatsu.core.ui.dialog.showComposeDialog
import org.koitharu.kotatsu.main.ui.nav.rememberAnyDrawablePainter
import org.koitharu.kotatsu.settings.SettingsActivity
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment

@AndroidEntryPoint
class NavConfigFragment : BaseComposeSettingsFragment(R.string.main_screen_sections) {

	private val viewModel by viewModels<NavConfigViewModel>()

	@Composable
	override fun Content() {
		val listState = rememberLazyListState()
		LaunchedEffect(Unit) {
			(activity as? SettingsActivity)?.onPageShown(
				isScrolled = listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0,
			)
		}
		NavConfigScreen(
			viewModel = viewModel,
			listState = listState,
			isDetail = requireActivity().findViewById<View>(R.id.container_master) != null,
			onAddClick = ::showAddDialog,
		)
	}

	// Instant picker: tapping a section adds it, the same grouped rows as the app's other pickers.
	private fun showAddDialog() {
		val items = viewModel.availableItems
		showComposeDialog(requireContext()) { dismiss ->
			ExpressiveDialogCard(
				icon = painterResource(R.drawable.ic_add),
				title = stringResource(R.string.add),
				cornerAction = DialogCornerAction(
					icon = painterResource(R.drawable.ic_close),
					label = stringResource(android.R.string.cancel),
					onClick = dismiss,
				),
			) {
				items.forEachIndexed { index, item ->
					ExpressiveOptionGroupItem(
						index = index,
						count = items.size,
						onClick = {
							dismiss()
							viewModel.addItem(item)
						},
					) {
						Icon(
							// Same (unchecked) selector state as the section rows behind the popup.
							painter = rememberAnyDrawablePainter(item.icon),
							contentDescription = null,
							tint = MaterialTheme.colorScheme.onSurfaceVariant,
						)
						Spacer(Modifier.width(16.dp))
						Text(
							text = stringResource(item.title),
							style = MaterialTheme.typography.bodyLarge,
							modifier = Modifier.weight(1f),
						)
					}
				}
			}
		}
	}
}
