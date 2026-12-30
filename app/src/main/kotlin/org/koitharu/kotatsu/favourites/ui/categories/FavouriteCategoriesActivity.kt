package org.koitharu.kotatsu.favourites.ui.categories

import android.os.Bundle
import androidx.activity.viewModels
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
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
import org.koitharu.kotatsu.core.ui.list.SelectionController
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState
import javax.inject.Inject

@AndroidEntryPoint
class FavouriteCategoriesActivity :
	CollapsingComposeActivity(),
	CategoriesActions,
	SelectionController.Callback {

	@Inject
	lateinit var imageLoader: ImageLoader

	private val viewModel by viewModels<FavouritesCategoriesViewModel>()
	private lateinit var selectionController: SelectionController
	private val selectedIds = mutableStateOf(emptySet<Long>())

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		selectionController = SelectionController(selectionBar, registryOwner = this, callback = this)
		bar.addActions(this) {
			listOf(
				MenuAction(
					title = getString(R.string.category_order),
					icon = R.drawable.ic_categories_order,
					inBar = MenuAction.InBar.ALWAYS,
					onClick = router::showCategoriesOrderSheet,
				),
				MenuAction(
					title = getString(R.string.default_category),
					icon = R.drawable.ic_bolt,
					inBar = MenuAction.InBar.ALWAYS,
					onClick = router::showDefaultCategoryDialog,
				),
			)
		}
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
		viewModel.onError.observeEvent(this, SnackbarErrorObserver(composeView, null))
		viewModel.onCategoriesOrderReset.observeEvent(this) {
			Snackbar.make(composeView, R.string.category_order_reset, Snackbar.LENGTH_SHORT).show()
		}
	}

	override fun onCategoryClick(category: FavouriteCategory) {
		if (!toggleIfSelecting(category.id)) {
			router.openFavorites(category)
		}
	}

	override fun onCategoryLongClick(category: FavouriteCategory) {
		selectionController.startSelection(category.id)
		composeView.hapticFeedback(HapticEffect.LONG_PRESS)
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
		composeView.hapticFeedback(if (isChecked) HapticEffect.LIGHT_CLICK else HapticEffect.DESELECT)
		return true
	}

	override fun onSelectionChanged(controller: SelectionController, count: Int) {
		selectedIds.value = controller.snapshot()
	}

	override fun selectionActions(controller: SelectionController): List<MenuAction> {
		val categories = viewModel.getCategories(controller.peekCheckedIds())
		fun visibility(@StringRes title: Int, @DrawableRes icon: Int, isVisible: Boolean) = MenuAction(getString(title), icon) {
			viewModel.setIsVisible(controller.snapshot(), isVisible)
			controller.clear()
		}
		return buildList {
			if (categories.isNotEmpty() && categories.none { it.isVisibleInLibrary }) {
				add(visibility(R.string.show, R.drawable.ic_eye, isVisible = true))
			}
			if (categories.isNotEmpty() && categories.all { it.isVisibleInLibrary }) {
				add(visibility(R.string.hide, R.drawable.ic_eye_off, isVisible = false))
			}
			add(MenuAction(getString(R.string.remove), R.drawable.ic_delete, onClick = ::confirmDeleteCategories))
		}
	}

	private fun confirmDeleteCategories() {
		val ids = selectionController.snapshot()
		showConfirmDialog(
			context = this,
			icon = R.drawable.ic_delete,
			title = getString(R.string.remove_category),
			message = getString(R.string.categories_delete_confirm),
			confirmLabel = getString(R.string.remove),
			destructive = true,
		) {
			viewModel.deleteCategories(ids)
			selectionController.clear()
		}
	}
}
