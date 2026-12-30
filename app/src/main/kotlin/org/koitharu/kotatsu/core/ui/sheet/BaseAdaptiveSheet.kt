package org.koitharu.kotatsu.core.ui.sheet

import android.app.Dialog
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams
import android.view.ViewTreeObserver
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedDispatcher
import androidx.annotation.CallSuper
import androidx.appcompat.app.AppCompatDialogFragment
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.OnApplyWindowInsetsListener
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.sidesheet.SideSheetDialog
import dagger.hilt.android.EntryPointAccessors
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.ExceptionResolver
import org.koitharu.kotatsu.core.ui.BaseActivityEntryPoint
import org.koitharu.kotatsu.core.util.ext.consumeSystemBarsInsets
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.core.util.ext.systemBarsInsets
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import com.google.android.material.R as materialR

/** A sheet that rises from the bottom on phones and comes in from the side on tablets. */
abstract class BaseAdaptiveSheet : AppCompatDialogFragment(), OnApplyWindowInsetsListener, AdaptiveSheetCallback {

	private var waitingForDismissAllowingStateLoss = false
	private var isFitToContentsDisabled = false

	protected lateinit var exceptionResolver: ExceptionResolver
		private set

	private var cachedBehavior: AdaptiveSheetBehavior? = null

	protected val behavior: AdaptiveSheetBehavior?
		get() = cachedBehavior ?: AdaptiveSheetBehavior.from(dialog)?.also { cachedBehavior = it }

	/** The moving view of a bottom sheet. */
	protected val bottomSheet: View?
		get() = dialog?.findViewById(materialR.id.design_bottom_sheet)

	val isExpanded: Boolean
		get() = behavior?.state == AdaptiveSheetBehavior.STATE_EXPANDED

	val onBackPressedDispatcher: OnBackPressedDispatcher
		get() = (dialog as? ComponentDialog)?.onBackPressedDispatcher ?: requireActivity().onBackPressedDispatcher

	var isLocked = false
		private set
	private var lockCounter = 0

	/** Shown on a side sheet only, a bottom sheet has a handle there. 0 leaves both out. */
	protected open val titleRes: Int
		get() = 0

	/** Space around the pill of the handle. */
	protected open val handlePadding: PaddingValues
		get() = PaddingValues(vertical = 22.dp)

	/** Height of the whole handle as long as it hasn't melted away. */
	protected val handleHeight: Dp
		get() = handlePadding.calculateTopPadding() + DragHandleThickness + handlePadding.calculateBottomPadding()

	/** Whether the handle melts away on the way to full screen. Only then is [onSheetMoved] called. */
	protected open val isHandleCollapsible: Boolean
		get() = false

	private var handleCollapse by mutableFloatStateOf(0f)

	/** Height of the navigation bar, which the content has to keep clear of itself. */
	protected var bottomInset by mutableIntStateOf(0)
		private set

	private var movingSheet: View? = null

	// Sheet callbacks alone don't cover every frame the sheet moves in (first layout, settling), and Compose
	// would only notice what changed in the next frame.
	private val beforeDraw = ViewTreeObserver.OnPreDrawListener {
		behavior?.let { settleHandle(it.state) }
		movingSheet?.let(::onSheetMoved)
		Snapshot.sendApplyNotifications()
		true
	}

	override fun onAttach(context: Context) {
		super.onAttach(context)
		val entryPoint = EntryPointAccessors.fromApplication<BaseActivityEntryPoint>(context)
		exceptionResolver = entryPoint.exceptionResolverFactory.create(this)
	}

	final override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = SheetHostView(inflater.context)

	final override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		ViewCompat.setOnApplyWindowInsetsListener(view, this)
		onSheetCreated(savedInstanceState)
		val host = view as SheetHostView
		host.composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		host.composeView.setContent {
			DropSauceTheme {
				CompositionLocalProvider(LocalSheetScrollTarget provides host.scrollTarget) {
					Column {
						Header()
						Box(modifier = Modifier.fillMaxWidth(), propagateMinConstraints = true) {
							Content()
						}
					}
				}
			}
		}
		behavior?.let {
			it.addCallback(this)
			onStateChanged(bottomSheet ?: view, it.state)
		}
		// Sheets pad themselves for the navigation bar in onApplyWindowInsets, but the dialog window only
		// dispatches insets a frame or two after the show animation has already started — the sheet is
		// measured at the wrong height first and visibly snaps into place. Seed it from the host window,
		// which knows the insets already, so the first measure is the final one.
		ViewCompat.getRootWindowInsets(requireActivity().window.decorView)?.let { onApplyWindowInsets(view, it) }
	}

	@CallSuper
	override fun onStart() {
		super.onStart()
		val bottomSheet = bottomSheet
		// Children with an opaque background — such as the filter sheets' pinned button row — paint
		// right over the sheet's rounded corners and square them off, so clip them to its outline.
		(dialog?.findViewById(materialR.id.m3_side_sheet) ?: bottomSheet)?.clipToOutline = true
		if (isHandleCollapsible && bottomSheet != null) {
			movingSheet = bottomSheet
			bottomSheet.viewTreeObserver.addOnPreDrawListener(beforeDraw)
		}
	}

	@CallSuper
	override fun onStop() {
		movingSheet?.viewTreeObserver?.removeOnPreDrawListener(beforeDraw)
		movingSheet = null
		super.onStop()
	}

	override fun onDestroyView() {
		cachedBehavior?.removeCallback(this)
		cachedBehavior = null
		super.onDestroyView()
	}

	override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
		val context = requireContext()
		return if (context.resources.getBoolean(R.bool.is_tablet)) {
			SideSheetDialog(context, theme)
		} else {
			BottomSheetDialog(context, theme)
		}
	}

	/** The colour the sheet is actually drawn with, as its style decides it. */
	protected fun sheetSurfaceColor(sheet: View?): Int {
		val color = when (val background = sheet?.background) {
			is MaterialShapeDrawable -> background.fillColor?.defaultColor
			is ColorDrawable -> background.color
			else -> null
		}
		return color ?: requireContext().getThemeColor(android.R.attr.colorBackground)
	}

	/** Runs before the content is composed for the first time. */
	protected open fun onSheetCreated(savedInstanceState: Bundle?) = Unit

	/** Everything below the handle or title. */
	@Composable
	protected abstract fun Content()

	@Composable
	private fun Header() {
		if (titleRes == 0) return
		when (val behavior = behavior) {
			is AdaptiveSheetBehavior.Bottom -> Box(Modifier.moveSheetByWheel(behavior)) {
				SheetDragHandle(
					behavior = (dialog as? BottomSheetDialog ?: return@Box).behavior,
					sheet = bottomSheet ?: return@Box,
					padding = handlePadding,
					height = handleHeight,
					collapse = { handleCollapse },
				)
			}

			is AdaptiveSheetBehavior.Side -> SideSheetHeader(
				title = stringResource(titleRes),
				onClose = { behavior.state = AdaptiveSheetBehavior.STATE_HIDDEN },
				modifier = Modifier.moveSheetByWheel(behavior),
			)

			null -> Unit
		}
	}

	/** Marks the part of the sheet whose drags belong to the lists in it, see [SheetHostView]. */
	protected fun Modifier.sheetScrollArea() = onGloballyPositioned {
		val top = it.positionInRoot().y.toInt()
		(view as? SheetHostView)?.setScrollArea(top, top + it.size.height)
	}

	/**
	 * Content that scrolls as a whole and takes the sheet along from its top. A hairline shows where it goes on.
	 * [endSpace] is left free below it and is only read in layout, so it may change with every frame of a drag.
	 */
	@Composable
	protected fun ScrollingContent(
		modifier: Modifier = Modifier,
		hasBottomLine: Boolean = false,
		endSpace: Density.() -> Int = { bottomInset },
		content: @Composable ColumnScope.() -> Unit,
	) {
		val scrollState = rememberScrollState()
		val lineColor = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.12f)
		Column(
			modifier = modifier
				.fillMaxWidth()
				.sheetScrollArea()
				.nestedScroll(rememberSheetScrollConnection())
				.scrollLines(scrollState, lineColor, hasBottomLine)
				.verticalScroll(scrollState)
				.layout { measurable, constraints ->
					val placeable = measurable.measure(constraints.copy(minHeight = 0))
					// Short content fills the view without becoming scrollable
					val height = maxOf(placeable.height + endSpace(), constraints.minHeight)
					layout(placeable.width, height) { placeable.place(0, 0) }
				},
			content = content,
		)
	}

	private fun Modifier.scrollLines(state: ScrollState, color: Color, hasBottomLine: Boolean) = drawWithContent {
		drawContent()
		val line = Size(size.width, 1.dp.roundToPx().toFloat())
		if (state.canScrollBackward) {
			drawRect(color, size = line)
		}
		if (hasBottomLine && state.canScrollForward) {
			drawRect(color, topLeft = Offset(0f, size.height - line.height), size = line)
		}
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		bottomInset = insets.systemBarsInsets.bottom
		return insets.consumeSystemBarsInsets(v, bottom = true)
	}

	@CallSuper
	override fun onStateChanged(sheet: View, newState: Int) = settleHandle(newState)

	// For moves the code makes: a drag takes the handle along in onSlide.
	private fun settleHandle(state: Int) {
		if (state != AdaptiveSheetBehavior.STATE_DRAGGING && state != AdaptiveSheetBehavior.STATE_SETTLING) {
			handleCollapse = if (isHandleCollapsible && state == AdaptiveSheetBehavior.STATE_EXPANDED) 1f else 0f
		}
	}

	@CallSuper
	override fun onSlide(sheet: View, slideOffset: Float) {
		if (isHandleCollapsible) {
			// Over the top stretch of the drag, so reaching full screen is one motion.
			handleCollapse = ((slideOffset - HANDLE_COLLAPSE_START) / (1f - HANDLE_COLLAPSE_START)).coerceIn(0f, 1f)
			movingSheet?.let(::onSheetMoved)
		}
	}

	/** Called with every move of a bottom sheet, in time for the same frame. */
	protected open fun onSheetMoved(sheet: View) = Unit

	protected fun setExpanded(isExpanded: Boolean, isLocked: Boolean) {
		this.isLocked = isLocked
		if (!isLocked) {
			lockCounter = 0
		}
		val b = behavior ?: return
		if (b is AdaptiveSheetBehavior.Bottom) {
			val targetFitToContents = !isFitToContentsDisabled && !isExpanded
			if (b.isFitToContents != targetFitToContents) {
				b.isFitToContents = targetFitToContents
			}
			val targetHeight = if (isFitToContentsDisabled || isExpanded) {
				LayoutParams.MATCH_PARENT
			} else {
				LayoutParams.WRAP_CONTENT
			}
			val rootView = bottomSheet
			if (rootView != null && rootView.layoutParams.height != targetHeight) {
				rootView.updateLayoutParams { height = targetHeight }
			}
		}
		if (isExpanded && b.state != BottomSheetBehavior.STATE_EXPANDED) {
			b.state = BottomSheetBehavior.STATE_EXPANDED
		}
		b.isDraggable = !isLocked
	}

	protected fun disableFitToContents() {
		isFitToContentsDisabled = true
		val b = behavior as? AdaptiveSheetBehavior.Bottom ?: return
		b.isFitToContents = false
		bottomSheet?.updateLayoutParams {
			height = LayoutParams.MATCH_PARENT
		}
	}

	protected fun setHalfExpanded(ratio: Float = HALF_EXPANDED_RATIO) {
		val sheetDialog = dialog as? BottomSheetDialog ?: return
		view?.updateLayoutParams {
			height = LayoutParams.MATCH_PARENT
		}
		bottomSheet?.updateLayoutParams {
			height = LayoutParams.MATCH_PARENT
		}
		sheetDialog.behavior.apply {
			isFitToContents = false
			isHideable = true
			// Keep the sheet natively draggable (don't set isDraggable = false): direct drags on the
			// header/empty areas move the sheet while nested list scrolls stay independent. Disabling it
			// would force the header-bar manual-drag fallback, which can't be grabbed from the body.
			setDraggableOnNestedScroll(false)
			skipCollapsed = true
			halfExpandedRatio = ratio
			state = BottomSheetBehavior.STATE_HALF_EXPANDED
		}
	}

	@CallSuper
	open fun expandAndLock() {
		lockCounter++
		setExpanded(isExpanded = true, isLocked = true)
	}

	@CallSuper
	open fun unlock() {
		lockCounter--
		if (lockCounter <= 0) {
			setExpanded(isExpanded, false)
		}
	}

	override fun dismiss() {
		if (!tryDismissWithAnimation(false)) {
			super.dismiss()
		}
	}

	override fun dismissAllowingStateLoss() {
		if (!tryDismissWithAnimation(true)) {
			super.dismissAllowingStateLoss()
		}
	}

	/** Skips the slide-out, for when nobody can see it - e.g. another screen already covers this one. */
	fun dismissWithoutAnimation() {
		dialog?.window?.apply {
			setWindowAnimations(0)
			decorView.visibility = View.GONE
		}
		super.dismissAllowingStateLoss()
	}

	/**
	 * Tries to dismiss the dialog fragment with the bottom sheet animation. Returns true if possible,
	 * false otherwise.
	 */
	private fun tryDismissWithAnimation(allowingStateLoss: Boolean): Boolean {
		val shouldDismissWithAnimation = when (val dialog = dialog) {
			is BottomSheetDialog -> dialog.dismissWithAnimation
			is SideSheetDialog -> dialog.isDismissWithSheetAnimationEnabled
			else -> false
		}
		val behavior = behavior ?: return false
		return if (shouldDismissWithAnimation && behavior.isHideable) {
			dismissWithAnimation(behavior, allowingStateLoss)
			true
		} else {
			false
		}
	}

	private fun dismissWithAnimation(behavior: AdaptiveSheetBehavior, allowingStateLoss: Boolean) {
		waitingForDismissAllowingStateLoss = allowingStateLoss
		if (behavior.state == AdaptiveSheetBehavior.STATE_HIDDEN) {
			dismissAfterAnimation()
		} else {
			behavior.addCallback(SheetDismissCallback())
			behavior.state = AdaptiveSheetBehavior.STATE_HIDDEN
		}
	}

	private fun dismissAfterAnimation() {
		if (waitingForDismissAllowingStateLoss) {
			super.dismissAllowingStateLoss()
		} else {
			super.dismiss()
		}
	}

	private inner class SheetDismissCallback : AdaptiveSheetCallback {
		override fun onStateChanged(sheet: View, newState: Int) {
			if (newState == BottomSheetBehavior.STATE_HIDDEN) {
				dismissAfterAnimation()
			}
		}
	}

	protected companion object {
		const val HALF_EXPANDED_RATIO = 0.62f
		private const val HANDLE_COLLAPSE_START = 0.65f
	}
}
