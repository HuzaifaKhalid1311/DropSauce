package org.koitharu.kotatsu.settings.override

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.result.ActivityResultCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.core.text.parseAsHtml
import coil3.ImageLoader
import kotlinx.coroutines.flow.filterNotNull
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.core.ui.compose.CollapsingComposeActivity
import org.koitharu.kotatsu.core.ui.list.fastscroll.ScrollbarBox
import org.koitharu.kotatsu.core.ui.dialog.showTextInputDialog
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.ui.topbar.TopBarTextButton
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.isHttpUrl
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.tryLaunch
import org.koitharu.kotatsu.picker.ui.PageImagePickContract
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingInfo
import javax.inject.Inject

/**
 * Hosts [OverrideEditScreen]. The activity owns only the window: the top bar with its Save action,
 * the system pickers a cover can come from, and the typed text, which lives here so Save can read
 * it without the screen having to push every keystroke into the view model.
 */
@AndroidEntryPoint
class OverrideConfigActivity : CollapsingComposeActivity(), ActivityResultCallback<Uri?> {

	override val isListPage: Boolean
		get() = false

	@Inject
	lateinit var coil: ImageLoader

	private val viewModel: OverrideConfigViewModel by viewModels()

	private val isImportSheetShown = mutableStateOf(false)
	private val titleText = mutableStateOf<String?>(null)
	private val descriptionText = mutableStateOf<String?>(null)
	private val errorText = mutableStateOf<String?>(null)

	private val pickCoverFileLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument(), this)
	private val pickPageLauncher = registerForActivityResult(PageImagePickContract(), this)

	// The photo picker grants temporary read access (no persistable permission), which lasts long
	// enough for the cover to be copied into app storage when the override is saved.
	private val pickCoverGalleryLauncher = registerForActivityResult(
		ActivityResultContracts.PickVisualMedia(),
	) { uri ->
		if (uri != null) {
			viewModel.updateCover(uri.toString())
		}
	}

	override fun createBar() = createTopBar(navigationIcon = R.drawable.ic_close)

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setTitle(R.string.edit)
		bar.addActions(this) { listOf(importButton()) }
		bar.endContent = {
			TopBarTextButton(
				stringResource(R.string.save),
				modifier = Modifier.padding(start = 10.dp),
				icon = R.drawable.ic_check,
				onClick = ::save,
			)
		}
		setPageContent { bottomInset ->
			val data by viewModel.data.collectAsState()
			val isLoading by viewModel.isLoading.collectAsState()
			data?.let { (manga, override) ->
				val scrollState = rememberScrollState()
				ScrollbarBox(
					state = scrollState,
					bottomPadding = bottomInset + 24.dp,
					topTitle = manga.title,
				) { sections ->
					OverrideEditScreen(
						sections = sections,
						manga = manga,
						coverUrl = override.coverUrl,
						title = titleText.value.orEmpty(),
						description = descriptionText.value.orEmpty(),
						originalDescription = remember(manga) {
							manga.description?.parseAsHtml()?.toString()?.trim()
						},
						isLoading = isLoading,
						error = errorText.value,
						bottomInset = bottomInset,
						scrollState = scrollState,
						imageLoader = coil,
						onTitleChange = { titleText.value = it },
						onDescriptionChange = { descriptionText.value = it },
						onCoverPick = ::onCoverPick,
						onCoverReset = { viewModel.updateCover(null) },
					)
				}
				val trackers by viewModel.trackers.collectAsState()
				if (isImportSheetShown.value) {
					TrackerImportSheet(
						manga = manga,
						trackers = trackers,
						imageLoader = coil,
						onImport = { tracker, fields ->
							applyImport(tracker, fields)
							isImportSheetShown.value = false
						},
						onDismiss = { isImportSheetShown.value = false },
					)
				}
			}
		}
		// Seed the fields from the stored override once; a later re-emission must never overwrite
		// what is being typed.
		viewModel.data.filterNotNull().observe(this) { (_, override) ->
			if (titleText.value == null) {
				titleText.value = override.title.orEmpty()
				descriptionText.value = override.description.orEmpty()
			}
		}
		viewModel.onSaved.observeEvent(this) {
			setResult(RESULT_OK)
			finish()
		}
		viewModel.onError.observeEvent(this) { errorText.value = it.getDisplayMessage(resources) }
		viewModel.trackers.observe(this) { bar.invalidate() }
	}

	private fun importButton() = MenuAction(
		title = getString(R.string.import_from_tracker),
		icon = R.drawable.ic_fetch_details,
		inBar = MenuAction.InBar.ALWAYS,
		// Greyed out while there is nothing to import from, but still tappable, so a tap can say
		// why instead of doing nothing.
		isDimmed = viewModel.trackers.value.isEmpty(),
	) {
		if (viewModel.trackers.value.isEmpty()) {
			Snackbar.make(composeView, R.string.import_from_tracker_empty, Snackbar.LENGTH_SHORT).show()
		} else {
			isImportSheetShown.value = true
		}
	}

	/** Fills the editor with the tracker's values; saving them stays the user's call. */
	private fun applyImport(tracker: ScrobblingInfo, fields: Set<ImportField>) {
		if (ImportField.COVER in fields) {
			viewModel.updateCover(tracker.coverUrl)
		}
		if (ImportField.TITLE in fields) {
			titleText.value = tracker.title
		}
		if (ImportField.DESCRIPTION in fields) {
			descriptionText.value = tracker.description?.toString().orEmpty()
		}
	}

	private fun save() {
		errorText.value = null
		viewModel.save(
			title = titleText.value?.trim(),
			description = descriptionText.value?.trim(),
		)
	}

	override fun onActivityResult(result: Uri?) {
		if (result != null) {
			if (result.host?.startsWith(packageName) != true) {
				contentResolver.takePersistableUriPermission(result, Intent.FLAG_GRANT_READ_URI_PERMISSION)
			}
			viewModel.updateCover(result.toString())
		}
	}

	private fun onCoverPick(source: CoverSource) {
		when (source) {
			CoverSource.GALLERY -> if (
				!pickCoverGalleryLauncher.tryLaunch(
					PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
				)
			) {
				showNotSupported()
			}

			CoverSource.FILE -> if (!pickCoverFileLauncher.tryLaunch(arrayOf("image/*"))) {
				showNotSupported()
			}

			CoverSource.PAGE -> pickPageLauncher.launch(viewModel.data.value?.first)

			CoverSource.URL -> showCoverUrlDialog()
		}
	}

	private fun showNotSupported() {
		Snackbar.make(composeView, R.string.operation_not_supported, Snackbar.LENGTH_SHORT).show()
	}

	private fun showCoverUrlDialog() {
		showTextInputDialog(
			context = this,
			icon = R.drawable.ic_images,
			title = getString(R.string.pick_cover_url),
			initialValue = viewModel.data.value?.second?.coverUrl?.takeIf { it.isHttpUrl() }.orEmpty(),
			hint = getString(R.string.url),
			keyboardType = KeyboardType.Uri,
			isValid = { true },
		) { text ->
			val url = text.trim()
			if (url.isHttpUrl()) {
				viewModel.updateCover(url)
			} else {
				Snackbar.make(composeView, R.string.invalid_url, Snackbar.LENGTH_SHORT).show()
			}
		}
	}
}
