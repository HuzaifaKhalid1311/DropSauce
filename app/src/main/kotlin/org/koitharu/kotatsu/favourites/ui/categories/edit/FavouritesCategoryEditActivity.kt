package org.koitharu.kotatsu.favourites.ui.categories.edit

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.FavouriteCategory
import org.koitharu.kotatsu.core.ui.compose.CollapsingComposeActivity
import org.koitharu.kotatsu.core.ui.list.fastscroll.ScrollbarBox
import org.koitharu.kotatsu.core.ui.topbar.TopBarTextButton
import org.koitharu.kotatsu.core.ui.topbar.TopBarTitleStyle
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.getSerializableCompat
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.list.domain.ListSortOrder

/**
 * Create/edit a favourites category. The activity owns the window — top bar, Save button and the
 * form state — while [FavouritesCategoryEditScreen] renders everything below the top bar.
 */
@AndroidEntryPoint
class FavouritesCategoryEditActivity : CollapsingComposeActivity() {

	override val isListPage: Boolean
		get() = false

	private val viewModel by viewModels<FavouritesCategoryEditViewModel>()

	private val name = mutableStateOf("")
	// Lazy: the view model (and the default sort it holds) is only reachable once the activity is attached.
	private val sortOrder by lazy { mutableStateOf(viewModel.defaultSortOrder) }
	private val isTrackerEnabled = mutableStateOf(true)
	private val isDownloadEnabled = mutableStateOf(false)
	private val isShelfEnabled = mutableStateOf(true)
	private val error = mutableStateOf<String?>(null)
	private val canSave = mutableStateOf(false)

	/** The category loads asynchronously; seed the form from it once, never over user edits. */
	private var isSeeded = false

	/**
	 * What the form looked like when it opened, so Save can stay disabled until something actually
	 * differs. Re-read from the category on every emission — after a config change the form is
	 * restored from the bundle, but the baseline still has to come from the stored category.
	 */
	private lateinit var baseline: FormState

	override fun createBar() = createTopBar(
		navigationIcon = R.drawable.ic_close,
		isCollapsing = false,
		titleStyle = TopBarTitleStyle.TWO_LINES,
	)

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		baseline = FormState(sortOrder = viewModel.defaultSortOrder)
		bar.endContent = {
			TopBarTextButton(
				text = stringResource(R.string.save),
				isEnabled = canSave.value,
				modifier = Modifier.padding(horizontal = 10.dp),
				onClick = ::save,
			)
		}
		setPageContent { bottomInset ->
			val isLoading by viewModel.isLoading.collectAsState()
			val isTrackerSectionVisible by viewModel.isTrackerEnabled.collectAsState()

			val scrollState = rememberScrollState()
			ScrollbarBox(scrollState, bottomPadding = bottomInset + 24.dp) {
				FavouritesCategoryEditScreen(
					name = name.value,
					onNameChange = {
						name.value = it
						updateDoneButton()
					},
					sortOrder = sortOrder.value,
					onSortOrderChange = {
						sortOrder.value = it
						updateDoneButton()
					},
					isTrackerSectionVisible = isTrackerSectionVisible,
					isTrackerEnabled = isTrackerEnabled.value,
					onTrackerChange = {
						isTrackerEnabled.value = it
						updateDoneButton()
					},
					isDownloadEnabled = isDownloadEnabled.value,
					onDownloadChange = {
						isDownloadEnabled.value = it
						updateDoneButton()
					},
					isShelfEnabled = isShelfEnabled.value,
					onShelfChange = {
						isShelfEnabled.value = it
						updateDoneButton()
					},
					error = error.value,
					enabled = !isLoading,
					bottomInset = bottomInset,
					scrollState = scrollState,
				)
			}
		}

		viewModel.onSaved.observeEvent(this) { finishAfterTransition() }
		viewModel.category.observe(this, ::onCategoryChanged)
		viewModel.isLoading.observe(this) { updateDoneButton() }
		viewModel.onError.observeEvent(this) { e ->
			error.value = e.getDisplayMessage(resources)
		}
	}

	override fun onSaveInstanceState(outState: Bundle) {
		super.onSaveInstanceState(outState)
		outState.putString(KEY_NAME, name.value)
		outState.putSerializable(KEY_SORT_ORDER, sortOrder.value)
		outState.putBoolean(KEY_TRACKER, isTrackerEnabled.value)
		outState.putBoolean(KEY_DOWNLOAD, isDownloadEnabled.value)
		outState.putBoolean(KEY_SHELF, isShelfEnabled.value)
	}

	override fun onRestoreInstanceState(savedInstanceState: Bundle) {
		super.onRestoreInstanceState(savedInstanceState)
		name.value = savedInstanceState.getString(KEY_NAME).orEmpty()
		savedInstanceState.getSerializableCompat<ListSortOrder>(KEY_SORT_ORDER)?.let {
			sortOrder.value = it
		}
		isTrackerEnabled.value = savedInstanceState.getBoolean(KEY_TRACKER, true)
		isDownloadEnabled.value = savedInstanceState.getBoolean(KEY_DOWNLOAD, false)
		isShelfEnabled.value = savedInstanceState.getBoolean(KEY_SHELF, true)
		isSeeded = true
		updateDoneButton()
	}

	private fun save() = viewModel.save(
		title = name.value.trim(),
		sortOrder = sortOrder.value,
		isTrackerEnabled = isTrackerEnabled.value,
		// A category that is not tracked can never produce new chapters to download.
		isNewChaptersDownloadEnabled = isDownloadEnabled.value && isTrackerEnabled.value,
		isVisibleOnShelf = isShelfEnabled.value,
	)

	private fun onCategoryChanged(category: FavouriteCategory?) {
		setTitle(if (category == null) R.string.create_category else R.string.edit_category)
		if (category == null) {
			// The flow starts at null and only later emits the loaded category, so a null here is
			// "not loaded yet" — seeding from it would blank the form for good.
			return
		}
		baseline = FormState(
			name = category.title,
			sortOrder = category.order,
			isTrackerEnabled = category.isTrackingEnabled,
			isDownloadEnabled = category.isNewChaptersDownloadEnabled,
			isShelfEnabled = category.isVisibleInLibrary,
		)
		if (!isSeeded) {
			isSeeded = true
			name.value = baseline.name
			sortOrder.value = baseline.sortOrder
			isTrackerEnabled.value = baseline.isTrackerEnabled
			isDownloadEnabled.value = baseline.isDownloadEnabled
			isShelfEnabled.value = baseline.isShelfEnabled
		}
		updateDoneButton()
	}

	private fun currentFormState() = FormState(
		name = name.value.trim(),
		sortOrder = sortOrder.value,
		isTrackerEnabled = isTrackerEnabled.value,
		isDownloadEnabled = isDownloadEnabled.value,
		isShelfEnabled = isShelfEnabled.value,
	)

	private fun updateDoneButton() {
		canSave.value = name.value.isNotBlank() &&
			!viewModel.isLoading.value &&
			currentFormState() != baseline
	}

	/** Snapshot of the editable fields, compared by value to tell whether anything was changed. */
	private data class FormState(
		val name: String = "",
		val sortOrder: ListSortOrder,
		val isTrackerEnabled: Boolean = true,
		val isDownloadEnabled: Boolean = false,
		val isShelfEnabled: Boolean = true,
	)

	companion object {

		const val NO_ID = -1L
		private const val KEY_SORT_ORDER = "sort"
		private const val KEY_NAME = "name"
		private const val KEY_TRACKER = "tracker"
		private const val KEY_DOWNLOAD = "download"
		private const val KEY_SHELF = "shelf"
	}
}
