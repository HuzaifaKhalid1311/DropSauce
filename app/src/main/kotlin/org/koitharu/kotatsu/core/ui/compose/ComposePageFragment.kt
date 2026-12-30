package org.koitharu.kotatsu.core.ui.compose

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.CallSuper
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import coil3.ImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.core.ui.BaseFragment
import org.koitharu.kotatsu.core.ui.list.SelectionController
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.consumeAll
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.systemBarsInsets
import org.koitharu.kotatsu.core.util.ext.toSet
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import javax.inject.Inject

/** What a page drawn edge to edge has to keep clear for the system bars and cutouts. */
@Immutable
class PageInsets(val start: Dp, val end: Dp, val bottom: Dp)

/** A page of the main screen drawn in Compose, with items that can be picked for the selection bar. */
abstract class ComposePageFragment :
	BaseFragment(),
	SelectionController.Callback {

	@Inject
	lateinit var coil: ImageLoader

	/** Null while the page has no view. */
	var pageHost: MovingContainerComposeHost? = null
		private set

	protected var selectionController: SelectionController? = null
		private set

	/** Compose's own scope: scroll animations need its frame clock. */
	protected var composeScope: CoroutineScope? = null
		private set

	/** Set by the pages drawn as a grid. */
	protected var lazyGridState: LazyGridState? = null

	protected val selectedIds = mutableStateOf(emptySet<Long>())
	protected val contentInsets = mutableStateOf(Insets.NONE)

	protected val selectedItemsIds: Set<Long>
		get() = selectionController?.snapshot().orEmpty()

	final override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = MovingContainerComposeHost(inflater.context).also { pageHost = it }

	final override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		onPageCreated(view as MovingContainerComposeHost, savedInstanceState)
	}

	@CallSuper
	protected open fun onPageCreated(host: MovingContainerComposeHost, savedInstanceState: Bundle?) {
		selectionController = SelectionController(selectionBar, registryOwner = this, callback = this)
	}

	@CallSuper
	override fun onDestroyView() {
		selectionController = null
		composeScope = null
		lazyGridState = null
		pageHost = null
		super.onDestroyView()
	}

	/** Back to the top (and re-expands a hidden top bar), for tab switches and reselecting its nav item. */
	fun scrollToTop(smooth: Boolean) {
		(activity as? AppBarOwner)?.appBar?.setExpanded(true, smooth)
		scrollContentToTop(composeScope ?: return, smooth)
	}

	protected open fun scrollContentToTop(scope: CoroutineScope, smooth: Boolean) {
		val state = lazyGridState ?: return
		scope.launch { state.scrollToTop(smooth) }
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val bars = insets.systemBarsInsets
		val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
		contentInsets.value = Insets.of(maxOf(bars.left, cutout.left), 0, maxOf(bars.right, cutout.right), bars.bottom)
		return insets.consumeAll(
			WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
		)
	}

	protected fun setPageContent(content: @Composable () -> Unit) {
		checkNotNull(pageHost).composeView.setContent {
			val scope = rememberCoroutineScope().also { composeScope = it }
			DisposableEffect(scope) {
				onDispose {
					if (composeScope === scope) composeScope = null
				}
			}
			DropSauceTheme(content)
		}
	}

	@Composable
	protected fun pageInsets(): PageInsets {
		val insets = contentInsets.value
		val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
		return with(LocalDensity.current) {
			PageInsets(
				start = (if (isRtl) insets.right else insets.left).toDp(),
				end = (if (isRtl) insets.left else insets.right).toDp(),
				bottom = insets.bottom.toDp(),
			)
		}
	}

	/** While selecting, a tap picks or drops the item. Returns false when it should open the item instead. */
	protected fun toggleSelection(id: Long): Boolean {
		val controller = selectionController ?: return true
		if (!controller.onItemClick(id)) return false
		val isChecked = id in controller.peekCheckedIds()
		view?.hapticFeedback(if (isChecked) HapticEffect.LIGHT_CLICK else HapticEffect.DESELECT)
		return true
	}

	protected fun startSelection(id: Long) {
		selectionController?.startSelection(id) ?: return
		view?.hapticFeedback(HapticEffect.LONG_PRESS)
	}

	@CallSuper
	override fun onSelectionChanged(controller: SelectionController, count: Int) {
		selectedIds.value = if (count == 0) emptySet() else controller.peekCheckedIds().toSet()
	}

	/** An entry of the selection bar that ends the selection once it is done. */
	internal fun selectionAction(@StringRes title: Int, @DrawableRes icon: Int, onPick: () -> Unit) =
		MenuAction(getString(title), icon) {
			onPick()
			selectionController?.clear()
		}
}

/** Animated from nearby, so a long list doesn't roll all the way up. */
suspend fun LazyGridState.scrollToTop(smooth: Boolean) {
	if (!smooth) {
		scrollToItem(0)
		return
	}
	if (firstVisibleItemIndex > 24) scrollToItem(24)
	animateScrollToItem(0)
}
