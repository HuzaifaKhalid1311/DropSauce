package org.koitharu.kotatsu.core.ui

import android.content.Context
import android.os.Bundle
import android.view.View
import androidx.annotation.CallSuper
import androidx.core.view.OnApplyWindowInsetsListener
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import dagger.hilt.android.EntryPointAccessors
import org.koitharu.kotatsu.core.exceptions.resolve.ExceptionResolver
import org.koitharu.kotatsu.core.ui.topbar.SelectionBarHost
import org.koitharu.kotatsu.core.util.ext.withHiddenStatusBar

abstract class BaseFragment :
	OnApplyWindowInsetsListener,
	Fragment() {

	protected lateinit var exceptionResolver: ExceptionResolver
		private set

	protected val selectionBar: SelectionBarHost
		get() = (requireActivity() as BaseActivity).selectionBar

	private lateinit var entryPoint: BaseActivityEntryPoint

	override fun onAttach(context: Context) {
		super.onAttach(context)
		entryPoint = EntryPointAccessors.fromApplication<BaseActivityEntryPoint>(context)
		exceptionResolver = entryPoint.exceptionResolverFactory.create(this)
	}

	@CallSuper
	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
			onApplyWindowInsets(v, if (entryPoint.settings.isStatusBarHidden) insets.withHiddenStatusBar() else insets)
		}
	}
}
