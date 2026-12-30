package org.koitharu.kotatsu.reader.ui

import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.AbstractComposeView
import org.koitharu.kotatsu.settings.compose.DropSauceTheme

/** Hosts one floating control of the reader. Nothing is composed until the control is first shown. */
class ReaderControlView(context: Context, attrs: AttributeSet?) : AbstractComposeView(context, attrs) {

	private var content: @Composable () -> Unit = {}

	// A hidden view is never measured, and measuring is what composes it otherwise.
	override val shouldCreateCompositionOnAttachedToWindow: Boolean
		get() = false

	/** Call it before the control is shown. */
	fun setContent(content: @Composable () -> Unit) {
		this.content = content
	}

	@Composable
	override fun Content() = DropSauceTheme(content)

	// A touch the content has no use for must not fall through to the page.
	@SuppressLint("ClickableViewAccessibility")
	override fun onTouchEvent(event: MotionEvent) = true
}
