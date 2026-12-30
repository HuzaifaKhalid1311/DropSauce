package org.koitharu.kotatsu.reader.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider
import android.view.ViewPropertyAnimator
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.isGone
import androidx.core.view.isVisible
import kotlinx.coroutines.delay
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.util.ext.getAnimationDuration
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import com.google.android.material.R as materialR

private const val TOAST_CORNER_DP = 16
private const val TOAST_ALPHA = 0.6f

/** The small message near the bottom of the reader (chapter name, "Loading…", pick hints), shown in [host]. */
class ReaderToast(private val host: ComposeView) {

	private val context = host.context
	private var message by mutableStateOf<String?>(null)
	private var currentAnimator: ViewPropertyAnimator? = null
	private var isTemporary = false

	val isShowingTemporary: Boolean
		get() = isTemporary && host.isVisible

	private val hideRunnable = Runnable {
		isTemporary = false
		hideImpl()
	}

	init {
		// The host's elevation keeps the message above everything; its shadow needs the pill's outline.
		host.outlineProvider = object : ViewOutlineProvider() {
			override fun getOutline(view: View, outline: Outline) {
				val radius = TOAST_CORNER_DP * view.resources.displayMetrics.density
				outline.setRoundRect(0, 0, view.width, view.height, radius)
				outline.alpha = TOAST_ALPHA
			}
		}
		host.addOnAttachStateChangeListener(
			object : View.OnAttachStateChangeListener {
				override fun onViewAttachedToWindow(v: View) = Unit

				override fun onViewDetachedFromWindow(v: View) {
					host.removeCallbacks(hideRunnable)
					isTemporary = false
				}
			},
		)
		host.setContent {
			message?.let { DropSauceTheme { ToastContent(it) } }
		}
	}

	fun show(@StringRes messageId: Int) {
		host.removeCallbacks(hideRunnable)
		isTemporary = false
		message = context.getString(messageId)
		showImpl()
	}

	fun showTemporary(text: String, duration: Long) {
		host.removeCallbacks(hideRunnable)
		isTemporary = true
		message = text
		showImpl()
		host.postDelayed(hideRunnable, duration)
	}

	fun hide() {
		host.removeCallbacks(hideRunnable)
		isTemporary = false
		hideImpl()
	}

	/** Hides only persistent status messages (e.g. "Loading…"), leaving an active chapter popup intact. */
	fun hidePersistent() {
		if (!isTemporary) {
			hide()
		}
	}

	private fun showImpl() {
		currentAnimator?.cancel()
		if (!context.isAnimationsEnabled) {
			currentAnimator = null
			host.alpha = 1f
			host.translationY = 0f
			host.isVisible = true
			return
		}
		val wasHidden = !host.isVisible || host.alpha < 0.05f
		if (wasHidden) {
			host.alpha = 0f
			host.translationY = host.resources.displayMetrics.density * 8f
		}
		host.isVisible = true
		currentAnimator = host.animate()
			.alpha(1f)
			.translationY(0f)
			.setInterpolator(DecelerateInterpolator())
			.setDuration(context.getAnimationDuration(R.integer.config_shorterAnimTime))
			.setListener(null)
	}

	private fun hideImpl() {
		currentAnimator?.cancel()
		if (!context.isAnimationsEnabled) {
			currentAnimator = null
			host.translationY = 0f
			host.isGone = true
			return
		}
		currentAnimator = host.animate()
			.alpha(0f)
			.translationY(host.resources.displayMetrics.density * 4f)
			.setInterpolator(AccelerateInterpolator())
			.setDuration(context.getAnimationDuration(R.integer.config_shorterAnimTime))
			.setListener(
				object : AnimatorListenerAdapter() {
					override fun onAnimationEnd(animation: Animator) {
						host.translationY = 0f
						host.isGone = true
					}
				},
			)
	}
}

@Composable
private fun ToastContent(text: String) {
	Text(
		text = text,
		// Always dark, whatever the theme: it lies on the page.
		color = colorResource(materialR.color.m3_sys_color_dark_on_surface),
		style = MaterialTheme.typography.titleSmall.likeTextView(),
		textAlign = TextAlign.Center,
		maxLines = 2,
		overflow = TextOverflow.Ellipsis,
		modifier = Modifier
			.background(colorResource(R.color.dim), RoundedCornerShape(TOAST_CORNER_DP.dp))
			.padding(horizontal = 18.dp, vertical = 11.dp),
	)
}

/** The card shown until the first pages arrive. Its host fades in and out. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ReaderLoadingCard(isShown: Boolean) {
	// Inside a hidden host the indicator would keep animating forever: it goes once the host has faded out.
	var isSpinning by remember { mutableStateOf(isShown) }
	val context = LocalContext.current
	LaunchedEffect(isShown) {
		if (!isShown) delay(context.getAnimationDuration(android.R.integer.config_mediumAnimTime))
		isSpinning = isShown
	}
	Column(
		modifier = Modifier
			.background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp))
			.padding(16.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
	) {
		if (isShown || isSpinning) {
			val description = stringResource(materialR.string.m3_loading_indicator_content_description)
			ContainedLoadingIndicator(Modifier.semantics { contentDescription = description })
		} else {
			Spacer(Modifier.size(48.dp))
		}
		Text(
			text = stringResource(R.string.loading_),
			style = MaterialTheme.typography.titleMedium.likeTextView(),
			modifier = Modifier.padding(top = 10.dp),
		)
	}
}

/** Same weight, line box and line breaks as the TextViews these messages used to be. */
private fun TextStyle.likeTextView() = copy(
	fontWeight = FontWeight.Normal,
	platformStyle = PlatformTextStyle(includeFontPadding = true),
	lineBreak = LineBreak(LineBreak.Strategy.HighQuality, LineBreak.Strictness.Default, LineBreak.WordBreak.Default),
)
