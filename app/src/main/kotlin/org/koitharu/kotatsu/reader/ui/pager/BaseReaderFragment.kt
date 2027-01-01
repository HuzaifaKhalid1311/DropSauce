package org.koitharu.kotatsu.reader.ui.pager

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.CallSuper
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.activityViewModels
import androidx.viewbinding.ViewBinding
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import org.koitharu.kotatsu.core.prefs.ReaderAnimation
import org.koitharu.kotatsu.core.ui.BaseFragment
import org.koitharu.kotatsu.core.ui.widgets.ZoomControlListener
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.reader.ui.ReaderState
import org.koitharu.kotatsu.reader.ui.ReaderViewModel

abstract class BaseReaderFragment<B : ViewBinding> : BaseFragment(), ZoomControlListener {

	protected val viewModel by activityViewModels<ReaderViewModel>()

	protected var viewBinding: B? = null
		private set

	protected var readerAdapter: BaseReaderAdapter<*>? = null
		private set

	/**
	 * True while [onPagesChanged] is moving to a pending state. A freshly filled pager/list lays out
	 * at its first item before it gets there, and reporting that item as the current page would
	 * overwrite the reading position (and could load a neighbouring chapter) — so scroll/page
	 * listeners must not report while this is set. The explicit report after the jump still goes out.
	 */
	protected var isRestoringPosition = false
		private set

	final override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = onCreateViewBinding(inflater, container).also { viewBinding = it }.root

	final override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		onViewBindingCreated(requireViewBinding(), savedInstanceState)
	}

	protected fun requireViewBinding(): B = checkNotNull(viewBinding) {
		"Fragment $this did not return a ViewBinding from onCreateView() or this was called before onCreateView()."
	}

	protected abstract fun onCreateViewBinding(inflater: LayoutInflater, container: ViewGroup?): B

	@CallSuper
	protected open fun onViewBindingCreated(binding: B, savedInstanceState: Bundle?) {
		readerAdapter = onCreateAdapter()?.apply {
			chapterInfoProvider = viewModel::getChapterBreakInfo
		}
		viewModel.readerSettingsProducer
			.map { it.isChapterBlankPageEnabled }
			.distinctUntilChanged()
			.observe(viewLifecycleOwner) { enabled ->
				readerAdapter?.isChapterBlankPageEnabled = enabled
			}
		viewModel.readerSettingsProducer
			.map { it.background }
			.distinctUntilChanged()
			.drop(1)
			.observe(viewLifecycleOwner) {
				readerAdapter?.refreshChapterBreaks()
			}

		viewModel.content.observe(viewLifecycleOwner) {
			// Determine which state to use for restoring position:
			// - content.state: explicitly set state (e.g., after mode switch or chapter change)
			// - getCurrentState(): current reading position saved in SavedStateHandle
			val currentState = viewModel.getCurrentState()
			val pendingState = when {
				// If content.state is null and we have pages, use getCurrentState
				it.state == null
					&& it.pages.isNotEmpty()
					&& readerAdapter?.hasItems != true -> currentState

				// use currentState only if it matches the current pages (to avoid the error message)
				readerAdapter?.hasItems != true
					&& it.state != currentState
					&& currentState != null
					&& it.pages.any { page -> page.chapterId == currentState.chapterId } -> currentState

				// Otherwise, use content.state (normal flow, mode switch, chapter change)
				else -> it.state
			}
			isRestoringPosition = pendingState != null
			try {
				onPagesChanged(it.pages, pendingState)
			} finally {
				isRestoringPosition = false
			}
		}
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat = insets

	override fun onPause() {
		super.onPause()
		viewModel.saveCurrentState(getCurrentState())
	}

	override fun onDestroyView() {
		viewModel.saveCurrentState(getCurrentState())
		readerAdapter = null
		viewBinding = null
		super.onDestroyView()
	}

	protected fun requireAdapter() = checkNotNull(readerAdapter) {
		"Adapter was not created or already destroyed"
	}

	/**
	 * Waits until the jump to the restored page has been laid out. Reporting the page before that lets the
	 * viewmodel prepend a neighbouring chapter (instant when its pages are cached) while the jump is still
	 * pending: the list then lays out at the old raw position, showing the other chapter under this title.
	 */
	protected suspend fun View.awaitLayout() {
		if (isLaidOut && !isLayoutRequested) return
		suspendCancellableCoroutine { cont ->
			val listener = object : View.OnLayoutChangeListener {
				override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
					v.removeOnLayoutChangeListener(this)
					cont.resume(Unit)
				}
			}
			addOnLayoutChangeListener(listener)
			cont.invokeOnCancellation { removeOnLayoutChangeListener(listener) }
		}
	}

	protected fun bindPageCurl(layout: PageCurlLayout, onAnimationChanged: (ReaderAnimation) -> Unit) {
		viewModel.swipeFriction.observe(viewLifecycleOwner) { layout.swipeFriction = it }
		viewModel.readerSettingsProducer.map { it.background }.distinctUntilChanged()
			.observe(viewLifecycleOwner) { background ->
				val ctx = layout.context
				layout.readerBackgroundColor = (background.resolve(ctx) as? ColorDrawable)?.color
					?: if (background.isLight(ctx)) Color.WHITE else Color.BLACK
			}
		viewModel.pageAnimation.observe(viewLifecycleOwner) {
			layout.isCurlEnabled = it == ReaderAnimation.ADVANCED && layout.context.isAnimationsEnabled
			onAnimationChanged(it)
		}
	}

	protected fun isAnimationEnabled(): Boolean {
		return context?.isAnimationsEnabled == true && viewModel.pageAnimation.value != ReaderAnimation.NONE
	}

	abstract fun switchPageBy(delta: Int)

	abstract fun switchPageTo(position: Int, smooth: Boolean)

	open fun scrollBy(delta: Int, smooth: Boolean): Boolean = false

	/** The reader's spread button: show the current split page whole, or split again. */
	open fun toggleWholeSpread() = Unit

	abstract fun getCurrentState(): ReaderState?

	protected abstract fun onCreateAdapter(): BaseReaderAdapter<*>?

	protected abstract suspend fun onPagesChanged(pages: List<ReaderPage>, pendingState: ReaderState?)
}
