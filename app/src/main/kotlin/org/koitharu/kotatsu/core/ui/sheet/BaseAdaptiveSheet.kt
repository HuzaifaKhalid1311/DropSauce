package org.koitharu.kotatsu.core.ui.sheet

import android.app.Dialog
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams
import android.view.Window
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedDispatcher
import androidx.annotation.CallSuper
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDialog
import androidx.appcompat.app.AppCompatDialogFragment
import androidx.appcompat.view.ActionMode
import androidx.core.view.OnApplyWindowInsetsListener
import androidx.core.view.ViewCompat
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.viewbinding.ViewBinding
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.sidesheet.SideSheetDialog
import dagger.hilt.android.EntryPointAccessors
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.ExceptionResolver
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.ui.BaseActivityEntryPoint
import org.koitharu.kotatsu.core.ui.util.ActionModeDelegate
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import com.google.android.material.R as materialR

abstract class BaseAdaptiveSheet<B : ViewBinding> : AppCompatDialogFragment(),
	OnApplyWindowInsetsListener {

	private var waitingForDismissAllowingStateLoss = false
	private var isFitToContentsDisabled = false

	protected lateinit var exceptionResolver: ExceptionResolver
		private set

	var viewBinding: B? = null
		private set

	protected val behavior: AdaptiveSheetBehavior?
		get() = AdaptiveSheetBehavior.from(this)

	var actionModeDelegate: ActionModeDelegate? = null
		private set

	val isExpanded: Boolean
		get() = behavior?.state == AdaptiveSheetBehavior.STATE_EXPANDED

	val onBackPressedDispatcher: OnBackPressedDispatcher
		get() = (dialog as? ComponentDialog)?.onBackPressedDispatcher ?: requireActivity().onBackPressedDispatcher

	var isLocked = false
		private set
	private var lockCounter = 0

	override fun onAttach(context: Context) {
		super.onAttach(context)
		val entryPoint = EntryPointAccessors.fromApplication<BaseActivityEntryPoint>(context)
		exceptionResolver = entryPoint.exceptionResolverFactory.create(this)
	}

	final override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View {
		val binding = onCreateViewBinding(inflater, container)
		viewBinding = binding
		return binding.root
	}

	final override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		ViewCompat.setOnApplyWindowInsetsListener(view, this)
		val binding = requireViewBinding()
		if (actionModeDelegate == null) {
			actionModeDelegate = (activity as? BaseActivity<*>)?.actionModeDelegate
		}
		onViewBindingCreated(binding, savedInstanceState)
		// Sheets pad themselves for the navigation bar in onApplyWindowInsets, but the dialog window only
		// dispatches insets a frame or two after the show animation has already started — the sheet is
		// measured at the wrong height first and visibly snaps into place. Seed it from the host window,
		// which knows the insets already, so the first measure is the final one.
		ViewCompat.getRootWindowInsets(requireActivity().window.decorView)?.let { onApplyWindowInsets(view, it) }
	}

	@CallSuper
	override fun onStart() {
		super.onStart()
		// Children with an opaque background — such as the filter sheets' pinned button row — paint
		// right over the sheet's rounded corners and square them off, so clip them to its outline.
		val sheetView = dialog?.findViewById<View>(materialR.id.m3_side_sheet)
			?: dialog?.findViewById<View>(materialR.id.design_bottom_sheet)
		sheetView?.clipToOutline = true
	}

	override fun onDestroyView() {
		viewBinding = null
		actionModeDelegate = null
		super.onDestroyView()
	}

	override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
		val context = requireContext()
		val dialog = if (context.resources.getBoolean(R.bool.is_tablet)) {
			SideSheetDialogImpl(context, theme)
		} else {
			BottomSheetDialogImpl(context, theme)
		}
		// The contextual action bar must paint the sheet's own surface colour so it matches the sheet's
		// toolbar (the default window background would look like a mismatched slab). The exact colour
		// depends on the sheet style, so it's read from the live sheet view rather than guessed.
		actionModeDelegate = ActionModeDelegate(
			backgroundColorResolver = ::resolveSheetSurfaceColor,
			backPreviewTargetProvider = { view },
		).also {
			dialog.onBackPressedDispatcher.addCallback(it)
		}
		return dialog
	}

	// Reads the colour the sheet is actually drawn with (its MaterialShapeDrawable fill / solid colour)
	// so the contextual action bar can paint the exact same surface. Falls back to the window background
	// when the sheet view or its background can't be resolved (e.g. side sheets).
	private fun resolveSheetSurfaceColor(window: Window): Int {
		val sheetView = window.findViewById<View>(materialR.id.design_bottom_sheet)
		val color = when (val background = sheetView?.background) {
			is MaterialShapeDrawable -> background.fillColor?.defaultColor
			is ColorDrawable -> background.color
			else -> null
		}
		return color ?: window.context.getThemeColor(android.R.attr.colorBackground)
	}

	@CallSuper
	protected open fun dispatchSupportActionModeStarted(mode: ActionMode) {
		actionModeDelegate?.onSupportActionModeStarted(mode, dialog?.window)
	}

	@CallSuper
	protected open fun dispatchSupportActionModeFinished(mode: ActionMode) {
		actionModeDelegate?.onSupportActionModeFinished(mode, dialog?.window)
	}

	fun addSheetCallback(callback: AdaptiveSheetCallback, lifecycleOwner: LifecycleOwner): Boolean {
		val b = behavior ?: return false
		b.addCallback(callback)
		val rootView = dialog?.findViewById(materialR.id.design_bottom_sheet)
			?: dialog?.findViewById(materialR.id.coordinator)
			?: view
		if (rootView != null) {
			callback.onStateChanged(rootView, b.state)
		}
		lifecycleOwner.lifecycle.addObserver(CallbackRemoveObserver(b, callback))
		return true
	}

	protected abstract fun onCreateViewBinding(inflater: LayoutInflater, container: ViewGroup?): B

	protected open fun onViewBindingCreated(binding: B, savedInstanceState: Bundle?) = Unit

	fun startSupportActionMode(callback: ActionMode.Callback): ActionMode? {
		val delegate =
			(dialog as? AppCompatDialog)?.delegate ?: (activity as? AppCompatActivity)?.delegate ?: return null
		return delegate.startSupportActionMode(callback)
	}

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
			val rootView = dialog?.findViewById<View>(materialR.id.design_bottom_sheet)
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
		dialog?.findViewById<View>(materialR.id.design_bottom_sheet)?.updateLayoutParams {
			height = LayoutParams.MATCH_PARENT
		}
	}

	protected fun setHalfExpanded(ratio: Float = HALF_EXPANDED_RATIO) {
		val sheetDialog = dialog as? BottomSheetDialog ?: return
		view?.updateLayoutParams {
			height = LayoutParams.MATCH_PARENT
		}
		dialog?.findViewById<View>(materialR.id.design_bottom_sheet)?.updateLayoutParams {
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

	fun requireViewBinding(): B = checkNotNull(viewBinding) {
		"Fragment $this did not return a ViewBinding from onCreateView() or this was called before onCreateView()."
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

		override fun onSlide(sheet: View, slideOffset: Float) {}
	}

	private inner class SideSheetDialogImpl(context: Context, theme: Int) : SideSheetDialog(context, theme) {

		override fun onSupportActionModeStarted(mode: ActionMode?) {
			super.onSupportActionModeStarted(mode)
			if (mode != null) {
				dispatchSupportActionModeStarted(mode)
			}
		}

		override fun onSupportActionModeFinished(mode: ActionMode?) {
			super.onSupportActionModeFinished(mode)
			if (mode != null) {
				dispatchSupportActionModeFinished(mode)
			}
		}
	}

	private inner class BottomSheetDialogImpl(context: Context, theme: Int) : BottomSheetDialog(context, theme) {

		override fun onSupportActionModeStarted(mode: ActionMode?) {
			super.onSupportActionModeStarted(mode)
			if (mode != null) {
				dispatchSupportActionModeStarted(mode)
			}
		}

		override fun onSupportActionModeFinished(mode: ActionMode?) {
			super.onSupportActionModeFinished(mode)
			if (mode != null) {
				dispatchSupportActionModeFinished(mode)
			}
		}
	}

	private class CallbackRemoveObserver(
		private val behavior: AdaptiveSheetBehavior,
		private val callback: AdaptiveSheetCallback,
	) : DefaultLifecycleObserver {

		override fun onDestroy(owner: LifecycleOwner) {
			super.onDestroy(owner)
			owner.lifecycle.removeObserver(this)
			behavior.removeCallback(callback)
		}
	}

	protected companion object {
		const val HALF_EXPANDED_RATIO = 0.62f
	}
}
