package org.koitharu.kotatsu.favourites.ui.categories

import android.os.Bundle
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import androidx.activity.viewModels
import androidx.appcompat.view.ActionMode
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.model.FavouriteCategory
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.compose.CollapsingComposeActivity
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.list.ListSelectionController
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.toSet
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState
import javax.inject.Inject

@AndroidEntryPoint
class FavouriteCategoriesActivity :
	CollapsingComposeActivity(),
	CategoriesActions,
	ListSelectionController.Callback {

	@Inject
	lateinit var imageLoader: ImageLoader

	private val viewModel by viewModels<FavouritesCategoriesViewModel>()
	private lateinit var selectionController: ListSelectionController
	private val selectedIds = mutableStateOf(emptySet<Long>())

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		selectionController = ListSelectionController(
			appCompatDelegate = delegate,
			registryOwner = this,
			callback = this,
		)
		setPageContent { bottomInset ->
			val items by viewModel.content.collectAsStateWithLifecycle()
			CategoriesScreen(
				items = items,
				selectedIds = selectedIds.value,
				imageLoader = imageLoader,
				bottomInset = bottomInset,
				actions = this,
			)
		}
		viewModel.content.observe(this) { items ->
			if (selectionController.count > 0 && LoadingState !in items) {
				selectionController.retainAll(items.mapNotNullTo(HashSet()) { (it as? CategoryListModel)?.category?.id })
				selectionController.invalidate()
			}
		}
		viewModel.onError.observeEvent(this, SnackbarErrorObserver(viewBinding.composeView, null))
		viewModel.onCategoriesOrderReset.observeEvent(this) {
			Snackbar.make(viewBinding.composeView, R.string.category_order_reset, Snackbar.LENGTH_SHORT).show()
		}
	}

	override fun onCreateOptionsMenu(menu: Menu): Boolean {
		menuInflater.inflate(R.menu.opt_categories, menu)
		return super.onCreateOptionsMenu(menu)
	}

	override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
		R.id.action_categories_order -> {
			router.showCategoriesOrderSheet()
			true
		}

		R.id.action_default_category -> {
			router.showDefaultCategoryDialog()
			true
		}

		else -> super.onOptionsItemSelected(item)
	}

	override fun onCategoryClick(category: FavouriteCategory) {
		if (!toggleIfSelecting(category.id)) {
			router.openFavorites(category)
		}
	}

	override fun onCategoryLongClick(category: FavouriteCategory) {
		if (selectionController.startSelection(category.id)) {
			viewBinding.composeView.hapticFeedback(HapticEffect.LONG_PRESS)
		}
	}

	override fun onEditClick(category: FavouriteCategory) {
		if (!toggleIfSelecting(category.id)) {
			router.openFavoriteCategoryEdit(category.id)
		}
	}

	override fun onAllFavouritesClick() = router.openFavorites()

	override fun onShowAllFavouritesChange(isVisible: Boolean) = viewModel.setAllCategoriesVisible(isVisible)

	override fun onMangaSortClick() = router.showCategoriesSortSheet()

	override fun onCreateClick() = router.openFavoriteCategoryCreate()

	override fun onReorder(categories: List<ListModel>) = viewModel.saveOrder(categories)

	private fun toggleIfSelecting(id: Long): Boolean {
		if (!selectionController.onItemClick(id)) return false
		val isChecked = id in selectionController.peekCheckedIds()
		viewBinding.composeView.hapticFeedback(if (isChecked) HapticEffect.LIGHT_CLICK else HapticEffect.DESELECT)
		return true
	}

	override fun onSelectionChanged(controller: ListSelectionController, count: Int) {
		selectedIds.value = if (count == 0) emptySet() else controller.peekCheckedIds().toSet()
	}

	override fun onCreateActionMode(
		controller: ListSelectionController,
		menuInflater: MenuInflater,
		menu: Menu,
	): Boolean {
		menuInflater.inflate(R.menu.mode_category, menu)
		return true
	}

	override fun onPrepareActionMode(controller: ListSelectionController, mode: ActionMode?, menu: Menu): Boolean {
		val categories = viewModel.getCategories(controller.peekCheckedIds())
		menu.findItem(R.id.action_show)?.isVisible =
			categories.isNotEmpty() && categories.none { it.isVisibleInLibrary }
		menu.findItem(R.id.action_hide)?.isVisible =
			categories.isNotEmpty() && categories.all { it.isVisibleInLibrary }
		return super.onPrepareActionMode(controller, mode, menu)
	}

	override fun onActionItemClicked(controller: ListSelectionController, mode: ActionMode?, item: MenuItem): Boolean {
		return when (item.itemId) {
			R.id.action_show, R.id.action_hide -> {
				viewModel.setIsVisible(controller.snapshot(), item.itemId == R.id.action_show)
				mode?.finish()
				true
			}

			R.id.action_remove -> {
				confirmDeleteCategories(controller.snapshot(), mode)
				true
			}

			else -> false
		}
	}

	private fun confirmDeleteCategories(ids: Set<Long>, mode: ActionMode?) {
		showConfirmDialog(
			context = this,
			icon = R.drawable.ic_delete,
			title = getString(R.string.remove_category),
			message = getString(R.string.categories_delete_confirm),
			confirmLabel = getString(R.string.remove),
			destructive = true,
		) {
			viewModel.deleteCategories(ids)
			mode?.finish()
		}
	}
}
