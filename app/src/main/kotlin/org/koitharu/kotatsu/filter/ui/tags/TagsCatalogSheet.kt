package org.koitharu.kotatsu.filter.ui.tags

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.withCreationCallback
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.ui.sheet.AdaptiveSheetBehavior
import org.koitharu.kotatsu.core.ui.sheet.AdaptiveSheetCallback
import org.koitharu.kotatsu.core.ui.sheet.BaseAdaptiveSheet
import org.koitharu.kotatsu.core.util.ext.consumeAll
import org.koitharu.kotatsu.databinding.SheetTagsBinding
import org.koitharu.kotatsu.filter.ui.FilterCoordinator
import org.koitharu.kotatsu.settings.compose.DropSauceTheme

@AndroidEntryPoint
class TagsCatalogSheet : BaseAdaptiveSheet<SheetTagsBinding>(), AdaptiveSheetCallback {

	private val viewModel by viewModels<TagsCatalogViewModel>(
		extrasProducer = {
			defaultViewModelCreationExtras.withCreationCallback<TagsCatalogViewModel.Factory> { factory ->
				factory.create(
					filter = FilterCoordinator.require(this),
					isExcludeTag = requireArguments().getBoolean(AppRouter.KEY_EXCLUDE),
				)
			}
		},
	)

	private var contentInsets by mutableStateOf(Insets.NONE)
	private var isScrollbarEnabled by mutableStateOf(false)

	override fun onCreateViewBinding(inflater: LayoutInflater, container: ViewGroup?): SheetTagsBinding {
		return SheetTagsBinding.inflate(inflater, container, false)
	}

	override fun onViewBindingCreated(binding: SheetTagsBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		binding.headerBar.setTitle(if (viewModel.isExcluded) R.string.genres_exclude else R.string.genres)
		// The sheet covers the main screen's bottom bar, so the scrollbar needn't keep clear of it.
		binding.root.setTag(R.id.tag_bottom_nav_overlap, 0)
		binding.composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		binding.composeView.setContent {
			DropSauceTheme {
				val content by viewModel.content.collectAsStateWithLifecycle()
				TagsCatalogContent(
					content = content,
					initialQuery = viewModel.searchQuery.value,
					isExcluded = viewModel.isExcluded,
					isMultiChoice = viewModel.isMultiChoice,
					insets = contentInsets,
					isScrollbarEnabled = isScrollbarEnabled,
					onQueryChange = { viewModel.searchQuery.value = it },
					onSearchFocusChange = ::onSearchFocusChange,
					onTagClick = { viewModel.handleTagClick(it.tag, it.isChecked) },
				)
			}
		}
		addSheetCallback(this, viewLifecycleOwner)
		disableFitToContents()
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val typeMask = WindowInsetsCompat.Type.systemBars()
		val bars = insets.getInsets(typeMask)
		val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
		contentInsets = Insets.of(bars.left, 0, bars.right, maxOf(bars.bottom, keyboard.bottom))
		return insets.consumeAll(typeMask)
	}

	override fun onStateChanged(sheet: View, newState: Int) {
		isScrollbarEnabled = newState == AdaptiveSheetBehavior.STATE_EXPANDED
	}

	private fun onSearchFocusChange(hasFocus: Boolean) {
		// Compose also reports the field's first, unfocused state.
		if (hasFocus != isLocked) {
			setExpanded(
				isExpanded = hasFocus || isExpanded,
				isLocked = hasFocus,
			)
		}
	}
}
