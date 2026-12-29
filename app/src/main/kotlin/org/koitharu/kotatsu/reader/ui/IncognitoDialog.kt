package org.koitharu.kotatsu.reader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.FragmentActivity
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.dialog.DialogButtonSpec
import org.koitharu.kotatsu.core.ui.dialog.DialogCornerAction
import org.koitharu.kotatsu.core.ui.dialog.ExpressiveButtonGrid
import org.koitharu.kotatsu.core.ui.dialog.ExpressiveChoiceRow
import org.koitharu.kotatsu.core.ui.dialog.ExpressiveDialogCard
import org.koitharu.kotatsu.core.ui.dialog.showComposeDialog

/**
 * M3 Expressive replacement for the reader's "incognito mode" prompt. Choose to read in incognito,
 * disable it, or cancel; an optional "don't ask again" persists the choice. Cancelling (button, back
 * or outside tap) runs [onCancel] — the reader closes, matching the old dialog.
 */
fun showIncognitoModeDialog(
	activity: FragmentActivity,
	onResult: (incognito: Boolean, dontAskAgain: Boolean) -> Unit,
	onCancel: () -> Unit,
) {
	showComposeDialog(activity, cancelable = true, onCancel = onCancel) { dismiss ->
		IncognitoContent(
			onResult = { incognito, dontAskAgain ->
				dismiss()
				onResult(incognito, dontAskAgain)
			},
			onCancel = {
				dismiss()
				onCancel()
			},
		)
	}
}

@Composable
private fun IncognitoContent(
	onResult: (incognito: Boolean, dontAskAgain: Boolean) -> Unit,
	onCancel: () -> Unit,
) {
	var dontAskAgain by remember { mutableStateOf(false) }
	ExpressiveDialogCard(
		icon = painterResource(R.drawable.ic_incognito),
		title = stringResource(R.string.incognito_mode),
		message = stringResource(R.string.incognito_mode_hint_nsfw),
		cornerAction = DialogCornerAction(
			icon = painterResource(R.drawable.ic_close),
			label = stringResource(android.R.string.cancel),
			onClick = onCancel,
		),
		footer = {
			ExpressiveButtonGrid(
				buttons = listOf(
					DialogButtonSpec(
						label = stringResource(R.string.incognito),
						icon = painterResource(R.drawable.ic_incognito),
						primary = true,
						onClick = { onResult(true, dontAskAgain) },
					),
					DialogButtonSpec(
						label = stringResource(R.string.disable),
						primary = false,
						onClick = { onResult(false, dontAskAgain) },
					),
				),
			)
		},
	) {
		ExpressiveChoiceRow(
			index = 0,
			count = 1,
			text = stringResource(R.string.dont_ask_again),
			isSelected = dontAskAgain,
			isMulti = true,
			onClick = { dontAskAgain = !dontAskAgain },
		)
	}
}
