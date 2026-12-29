package org.koitharu.kotatsu.favourites.ui.list

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.observeGridScale
import org.koitharu.kotatsu.core.prefs.observeTitleTapToRead
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.core.ui.util.ReversibleAction
import org.koitharu.kotatsu.core.util.ext.MutableEventFlow
import org.koitharu.kotatsu.core.util.ext.call
import org.koitharu.kotatsu.favourites.ui.list.FavouritesListFragment.Companion.NO_ID
import javax.inject.Inject

@HiltViewModel
class FavouritesListViewModel @Inject constructor(
	savedStateHandle: SavedStateHandle,
	settings: AppSettings,
	controllerFactory: FavouritesPageController.Factory,
) : BaseViewModel() {

	val onActionDone = MutableEventFlow<ReversibleAction>()

	val page = controllerFactory.create(
		categoryId = savedStateHandle[AppRouter.KEY_ID] ?: NO_ID,
		parentScope = viewModelScope,
		callbacks = object : FavouritesPageController.Callbacks {
			override fun onActionDone(action: ReversibleAction) = onActionDone.call(action)
			override fun onError(error: Throwable) = errorEvent.call(error)
		},
	)

	val gridScale = settings.observeGridScale(viewModelScope + Dispatchers.Default)

	val isTitleTapToReadEnabled = settings.observeTitleTapToRead(viewModelScope + Dispatchers.Default)
}
