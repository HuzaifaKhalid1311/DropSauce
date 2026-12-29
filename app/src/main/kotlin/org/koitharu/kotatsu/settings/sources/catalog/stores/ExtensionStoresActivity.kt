package org.koitharu.kotatsu.settings.sources.catalog.stores

import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.widget.Toast
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import coil3.ImageLoader
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.compose.CollapsingComposeActivity
import org.koitharu.kotatsu.core.ui.dialog.DialogCornerAction
import org.koitharu.kotatsu.core.ui.dialog.ExpressiveDialogCard
import org.koitharu.kotatsu.core.ui.dialog.showComposeDialog
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.settings.sources.catalog.ExtensionStoreState
import javax.inject.Inject

@AndroidEntryPoint
class ExtensionStoresActivity : CollapsingComposeActivity() {

	@Inject
	lateinit var imageLoader: ImageLoader

	private val viewModel by viewModels<ExtensionStoresViewModel>()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setPageContent { bottomInset ->
			ExtensionStoresScreen(
				viewModel = viewModel,
				imageLoader = imageLoader,
				bottomInset = bottomInset,
				onEdit = { showStoreDialog(it) },
				onRemove = ::confirmRemove,
				onOpenLink = ::openLink,
			)
		}
		// After a rotation the link was already handled.
		if (savedInstanceState == null) handleAddStoreIntent(intent)
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		setIntent(intent)
		handleAddStoreIntent(intent)
	}

	override fun onCreateOptionsMenu(menu: Menu): Boolean {
		menuInflater.inflate(R.menu.opt_extension_stores, menu)
		return true
	}

	override fun onOptionsItemSelected(item: MenuItem): Boolean {
		if (item.itemId == R.id.action_refresh) {
			lifecycleScope.launch { viewModel.retry() }
			return true
		}
		return super.onOptionsItemSelected(item)
	}

	private fun openLink(url: String) {
		if (!router.openExternalBrowser(url)) {
			Toast.makeText(this, R.string.operation_not_supported, Toast.LENGTH_SHORT).show()
		}
	}

	private fun showStoreDialog(existing: ExtensionStoreState?, initialUrl: String? = null) {
		showComposeDialog(this) { dismiss ->
			var url by remember { mutableStateOf(initialUrl ?: existing?.store?.indexUrl.orEmpty()) }
			var error by remember { mutableStateOf<String?>(null) }
			var isBusy by remember { mutableStateOf(false) }
			val submit: () -> Unit = {
				val value = url.trim()
				if (!value.startsWith("https://")) {
					error = getString(R.string.invalid_url)
				} else if (existing == null && viewModel.containsStoreUrl(value)) {
					error = getString(R.string.store_already_added)
				} else if (!isBusy) {
					isBusy = true
					lifecycleScope.launch {
						val result = if (existing == null) {
							viewModel.addStore(value)
						} else {
							viewModel.editStore(existing.store.id, value)
						}
						result.fold(
							onSuccess = { dismiss() },
							onFailure = {
								error = it.message ?: getString(R.string.extensions_repo_load_error)
								isBusy = false
							},
						)
					}
				}
			}
			ExpressiveDialogCard(
				icon = painterResource(R.drawable.ic_storefront),
				title = stringResource(if (existing == null) R.string.add_store else R.string.edit_store),
				message = stringResource(R.string.add_repo_message),
				cornerAction = DialogCornerAction(
					icon = painterResource(R.drawable.ic_check),
					label = stringResource(android.R.string.ok),
					enabled = !isBusy,
					onClick = submit,
				),
			) {
				OutlinedTextField(
					value = url,
					onValueChange = {
						url = it
						error = null
					},
					placeholder = {
						// Clear of the cursor, and one line so the field doesn't shrink once typing starts.
						Text(
							text = stringResource(R.string.add_repo_hint),
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
							modifier = Modifier.padding(start = 2.dp),
						)
					},
					isError = error != null,
					supportingText = error?.let { { Text(it) } },
					singleLine = true,
					keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
					keyboardActions = KeyboardActions(onDone = { submit() }),
					shape = RoundedCornerShape(16.dp),
					modifier = Modifier.fillMaxWidth(),
				)
			}
		}
	}

	private fun handleAddStoreIntent(intent: Intent?) {
		val data = intent?.data ?: return
		val isAddStore = when {
			data.scheme == "mihon" && data.host == "extension-store" -> true
			data.host == "add-repo" && data.scheme in setOf("kotatsu", "tachiyomi") -> true
			// lnreader.app's "Add to LNReader" button; the index it points at is sniffed as a plugin repo.
			data.scheme == "lnreader" && data.host == "repo" && data.path == "/add" -> true
			else -> false
		}
		if (!isAddStore) return
		val url = data.getQueryParameter("url")?.trim().orEmpty()
		if (!url.startsWith("https://")) {
			Toast.makeText(this, R.string.invalid_url, Toast.LENGTH_SHORT).show()
			return
		}
		if (viewModel.containsStoreUrl(url)) {
			Toast.makeText(this, R.string.store_already_added, Toast.LENGTH_LONG).show()
			return
		}
		showStoreDialog(existing = null, initialUrl = url)
	}

	private fun confirmRemove(item: ExtensionStoreState) {
		showConfirmDialog(
			context = this,
			icon = R.drawable.ic_delete,
			title = getString(R.string.remove_store),
			message = getString(R.string.remove_store_warning),
			confirmLabel = getString(R.string.remove),
			destructive = true,
		) {
			viewModel.removeStore(item.store.id)
		}
	}
}
