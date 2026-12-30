package org.koitharu.kotatsu.reader.ui.pager

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.isVisible
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.ExceptionResolver
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import org.koitharu.kotatsu.core.util.ext.isSerializable
import org.koitharu.kotatsu.parsers.util.ifZero
import org.koitharu.kotatsu.reader.ui.ReaderErrorContent
import org.koitharu.kotatsu.reader.ui.pager.vm.PageState
import org.koitharu.kotatsu.reader.ui.withFontPadding
import org.koitharu.kotatsu.settings.compose.DropSauceTheme

private const val PROGRESS_MODE_DELAY = 500L

/** Pages from the cache are usually shown before this, so nothing is composed for them. */
private const val LOADING_DELAY = 100L

/** The ring is flat near its ends. */
private val RingAmplitude: (Float) -> Float = { if (it in 0.1f..0.9f) 1f else 0f }

/**
 * What a page shows over its image: number, loading and error. Its holder writes here, [view] draws it.
 * [view] is gone and has no content while there is only the image to see. It keeps the default
 * composition strategy: the composition lives on in the list's pool and is reused by the next page.
 */
@Stable
class PageInfo(
	private val view: ComposeView,
	private val onRetry: () -> Unit,
	private val onCopy: () -> Unit,
) {

	var number by mutableStateOf("")
	var isNumberAtStart by mutableStateOf(false)
	var numberMargin by mutableIntStateOf(view.resources.getDimensionPixelOffset(R.dimen.margin_small))
	private var isNumberShown by mutableStateOf(false)

	private var isLoadingShown by mutableStateOf(false)
	private var status by mutableIntStateOf(0)
	private var error by mutableStateOf<PageError?>(null)

	// A new holder shows the endless indicator right away, only later pages wait for the decision
	private var isProgressShown by mutableStateOf(true)
	private var isIndeterminate by mutableStateOf(true)
	private var progress by mutableIntStateOf(0)

	private var isLoading = false
	private var isLoadingDue = false
	private var isProgressPending = false
	private var latestProgress = -1
	private var hasContent = false

	private val showLoadingRunnable = Runnable {
		isLoadingDue = true
		refresh()
	}

	/**
	 * Decides the progress indicator's mode once per page, a moment after loading starts: real
	 * download progress when the server reported a content length by then, indeterminate otherwise.
	 * The mode is never changed while the indicator is on screen: the swap looks like the progress
	 * rewinding and starting over.
	 */
	private val showProgressRunnable = Runnable {
		isProgressPending = false
		if (!isProgressShown) {
			isIndeterminate = latestProgress !in 0..100
		}
		if (latestProgress in 0..100) {
			progress = latestProgress
		}
		isProgressShown = true
		refresh()
	}

	fun setNumberVisible(isVisible: Boolean) {
		isNumberShown = isVisible
		refresh()
	}

	/** [isHeld]: a still of the page covers the reload, so there is no loading to show. */
	fun show(state: PageState, isHeld: Boolean) {
		error = (state as? PageState.Error)?.let { PageError(it.error) }
		status = when (state) {
			is PageState.Converting -> R.string.processing_
			is PageState.Loaded -> R.string.preparing_
			else -> 0
		}
		latestProgress = (state as? PageState.Loading)?.progress ?: -1
		setLoading(state != PageState.Empty && !state.isFinalState() && !isHeld)
		when (state) {
			is PageState.Error -> hideProgress()
			is PageState.Loading -> updateProgress()
			else -> Unit
		}
		refresh()
	}

	/** The holder leaves its page. */
	fun recycle() {
		hideProgress()
		setLoading(false)
		refresh()
	}

	private fun setLoading(value: Boolean) {
		if (isLoading == value) return
		isLoading = value
		isLoadingDue = false
		view.removeCallbacks(showLoadingRunnable)
		if (value) {
			view.postDelayed(showLoadingRunnable, LOADING_DELAY)
		}
	}

	private fun updateProgress() {
		when {
			isProgressPending -> Unit // mode not decided yet, the runnable picks up the latest value
			!isProgressShown -> {
				isProgressPending = true
				view.postDelayed(showProgressRunnable, PROGRESS_MODE_DELAY)
			}

			latestProgress in 0..100 -> progress = latestProgress
		}
	}

	private fun hideProgress() {
		view.removeCallbacks(showProgressRunnable)
		isProgressPending = false
		isProgressShown = false
	}

	private fun refresh() {
		isLoadingShown = isLoadingDue && (isProgressShown || status != 0)
		val isShown = isLoadingShown || isNumberShown || error != null
		if (isShown && !hasContent) {
			hasContent = true
			view.setContent {
				DropSauceTheme { Content() }
			}
		}
		view.isVisible = isShown
	}

	@Composable
	private fun Content() = Box(contentAlignment = Alignment.Center) {
		if (isNumberShown) {
			Number(Modifier.align(if (isNumberAtStart) Alignment.BottomStart else Alignment.BottomEnd))
		}
		if (isLoadingShown) {
			Loading()
		}
		error?.let {
			ReaderErrorContent(
				message = it.message,
				icon = R.drawable.ic_error_large,
				retryText = it.retryText,
				onRetry = onRetry,
				modifier = Modifier
					.padding(horizontal = 56.dp)
					.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
					.padding(16.dp),
				onCopy = onCopy.takeIf { _ -> it.canCopy },
			)
		}
	}

	@Composable
	private fun Number(modifier: Modifier) {
		val context = LocalContext.current
		val color = remember(context) { Color(context.getThemeColor(android.R.attr.textColorTertiary)) }
		Text(
			text = number,
			modifier = modifier.padding(with(LocalDensity.current) { numberMargin.toDp() }),
			color = color,
			maxLines = 1,
			style = MaterialTheme.typography.bodyMedium.withFontPadding(),
		)
	}

	@Composable
	private fun Loading() = Column(horizontalAlignment = Alignment.CenterHorizontally) {
		// The indicator keeps its place while it's hidden
		Box(Modifier.padding(bottom = 8.dp).size(48.dp)) {
			if (isProgressShown) {
				ProgressRing()
			}
		}
		if (status != 0) {
			Text(
				text = stringResource(status),
				modifier = Modifier
					.background(MaterialTheme.colorScheme.background.copy(alpha = 0.4f), RoundedCornerShape(4.dp))
					.padding(4.dp),
				style = MaterialTheme.typography.bodyLarge.withFontPadding(),
			)
		}
	}

	@Composable
	private fun ProgressRing() {
		val context = LocalContext.current
		// With the system's animations off, a moving wave would restart on every frame and jump around
		val waveSpeed = remember { if (context.isAnimationsEnabled) 20.dp else 0.dp }
		if (isIndeterminate) {
			CircularWavyProgressIndicator(waveSpeed = waveSpeed)
			return
		}
		val fraction = remember { Animatable(Snapshot.withoutReadObservation { progress } / 100f) }
		LaunchedEffect(Unit) {
			snapshotFlow { progress }.collect {
				launch { fraction.animateTo(it / 100f, spring(stiffness = 50f, visibilityThreshold = 0.002f)) }
			}
		}
		CircularWavyProgressIndicator(
			progress = { fraction.value },
			amplitude = RingAmplitude,
			waveSpeed = waveSpeed,
		)
	}

	private inner class PageError(error: Throwable) {
		val message = error.getDisplayMessage(view.resources)

		@StringRes
		val retryText = ExceptionResolver.getResolveStringId(error).ifZero { R.string.try_again }
		val canCopy = error.isSerializable()
	}
}
