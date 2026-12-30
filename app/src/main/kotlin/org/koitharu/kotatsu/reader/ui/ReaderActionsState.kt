package org.koitharu.kotatsu.reader.ui

import android.content.SharedPreferences
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.AndroidUiDispatcher
import coil3.ImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.os.NetworkState
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ReaderControl
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import org.koitharu.kotatsu.details.ui.pager.ChaptersPagesSheet.Companion.TAB_BOOKMARKS
import org.koitharu.kotatsu.reader.ui.ReaderControlDelegate.OnInteractionListener
import org.koitharu.kotatsu.reader.ui.pager.ReaderPage
import kotlin.math.abs
import kotlin.math.roundToInt

/** What [ReaderActions] shows and does. [host] is the view it's drawn in. */
@Stable
class ReaderActionsState(
	private val host: View,
	private val settings: AppSettings,
	val imageLoader: ImageLoader? = null,
	val networkState: NetworkState? = null,
) {

	var listener: OnInteractionListener? = null

	var controls by mutableStateOf(settings.readerControls)
		private set
	var pagesTab by mutableIntStateOf(settings.defaultDetailsTab)
		private set
	var isAutoRotationEnabled by mutableStateOf(readAutoRotation())
		private set

	var isNextEnabled by mutableStateOf(true)
	var isPrevEnabled by mutableStateOf(true)
	var isBookmarkAdded by mutableStateOf(false)

	/** Novels: the bookmark slot becomes "highlight", which arms a tap-a-sentence pick. */
	var isHighlightMode by mutableStateOf(false)
	var isHighlightPicking by mutableStateOf(false)

	/** The browser button needs an online copy of the title; without one it stays in place but dimmed. */
	var isBrowserEnabled by mutableStateOf(true)
	var isPageToolsEnabled by mutableStateOf(true)
		private set

	// Both lit until told otherwise, which is how the settings preview shows them
	var isCropActive by mutableStateOf(true)
		private set
	var isTimerAccented by mutableStateOf(true)
		private set

	/** Right-to-left reading: the slider is mirrored and the left arrow goes to the next chapter. */
	var isReversed by mutableStateOf(false)
		private set

	/** EPUB: the slider is a smooth in-chapter scrollbar - no tick stops, no label, live seeking. */
	var isSliderSmooth by mutableStateOf(false)

	var sliderValue by mutableFloatStateOf(0f)
		private set
	var sliderMax by mutableFloatStateOf(1f)
		private set

	/** A drag that counts: it ends early when the window loses focus or the slider is turned off. */
	var isSliderTracking by mutableStateOf(false)
		private set

	/** A finger is on the slider. */
	var isSliderPressed by mutableStateOf(false)

	/** In pixels, from the layout. */
	var trackWidth = 0f

	private var isSliderChanged = false
	private var lastSliderStep = 0
	private val scope = CoroutineScope(AndroidUiDispatcher.Main)
	private var glideJob: Job? = null
	private var glideVelocity = 0f

	private var isSliderEnabledState by mutableStateOf(true)
	var isSliderEnabled: Boolean
		get() = isSliderEnabledState
		set(value) {
			isSliderEnabledState = value
			// A disabled slider never reports the end of a drag
			if (!value) isSliderTracking = false
		}

	/** The page under the thumb while scrubbing, kept until its preview is gone. */
	var scrubPage by mutableStateOf<ReaderPage?>(null)
		private set
	var isScrubbing by mutableStateOf(false)
		private set
	var scrubValue by mutableFloatStateOf(0f)
		private set

	private var isScrubPreviewEnabledState by mutableStateOf(false)

	/**
	 * Whether the current chapter can back the slider with page thumbnails. When it can, the
	 * thumbnail carries the page number itself, so the floating value label would only be a
	 * second chip fighting for the same spot above the thumb.
	 */
	var isScrubPreviewEnabled: Boolean
		get() = isScrubPreviewEnabledState
		set(value) {
			isScrubPreviewEnabledState = value
			if (!value) dismissScrubPreview()
		}

	// The preferences only keep a weak reference to it
	private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
		when (key) {
			AppSettings.KEY_READER_CONTROLS -> controls = settings.readerControls
			AppSettings.KEY_PAGES_TAB,
			AppSettings.KEY_DETAILS_TAB,
			AppSettings.KEY_DETAILS_LAST_TAB -> pagesTab = settings.defaultDetailsTab
		}
	}

	private val rotationObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
		override fun onChange(selfChange: Boolean) {
			isAutoRotationEnabled = readAutoRotation()
		}
	}

	fun connect() {
		settings.subscribe(settingsListener)
		host.context.contentResolver.registerContentObserver(
			Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION), false, rotationObserver,
		)
	}

	fun disconnect() {
		glideJob?.cancel()
		settings.unsubscribe(settingsListener)
		host.context.contentResolver.unregisterContentObserver(rotationObserver)
		dismissScrubPreview()
	}

	fun onClick(control: ReaderControl) {
		host.hapticFeedback(HapticEffect.LIGHT_CLICK)
		when (control) {
			ReaderControl.PREV_CHAPTER -> listener?.switchChapterBy(if (isReversed) 1 else -1)
			ReaderControl.NEXT_CHAPTER -> listener?.switchChapterBy(if (isReversed) -1 else 1)
			ReaderControl.SLIDER -> Unit
			ReaderControl.PAGES_SHEET -> AppRouter.from(host)?.showChapterPagesSheet()
			ReaderControl.SCREEN_ROTATION -> listener?.toggleScreenOrientation()
			ReaderControl.SAVE_PAGE -> listener?.onSavePageClick()
			ReaderControl.TIMER -> listener?.onScrollTimerClick()
			ReaderControl.BOOKMARK -> listener?.onBookmarkClick()
			ReaderControl.OPEN_IN_BROWSER -> listener?.onOpenInBrowserClick()
			ReaderControl.SHARE_PAGE -> listener?.onSharePageClick()
			ReaderControl.CROP_PAGES -> listener?.onToggleCropClick()
		}
	}

	fun onOptionsClick() {
		host.hapticFeedback(HapticEffect.LIGHT_CLICK)
		listener?.openMenu()
	}

	fun openBookmarks() {
		AppRouter.from(host)?.showChapterPagesSheet(TAB_BOOKMARKS)
	}

	fun openReaderSettings() {
		AppRouter.from(host)?.openReaderSettings()
	}

	/** Sharing and cropping work on page images, so they are dimmed for books. */
	fun setPageTools(isEnabled: Boolean, isCropActive: Boolean) {
		isPageToolsEnabled = isEnabled
		this.isCropActive = isCropActive
	}

	fun setTimerActive(isActive: Boolean) {
		isTimerAccented = isActive
	}

	fun setSliderReversed(reversed: Boolean) {
		isReversed = reversed
	}

	fun setSliderValue(value: Int, max: Int) {
		val isSameRange = sliderMax == max.toFloat()
		sliderMax = max.toFloat()
		val newValue = value.toFloat().coerceIn(0f, sliderMax)
		when {
			// Don't fight the user's thumb
			isSliderTracking -> sliderValue = sliderValue.coerceAtMost(sliderMax)
			isSameRange && !isSliderSmooth -> glideSliderTo(newValue)
			else -> {
				glideJob?.cancel()
				sliderValue = newValue
			}
		}
	}

	/** The thumb was moved by a finger, a key or TalkBack. */
	fun onSliderMoved(value: Float) {
		if (abs(value - sliderValue) < 0.0001f) return
		glideJob?.cancel()
		sliderValue = value.coerceIn(0f, sliderMax)
		if (isSliderSmooth) {
			listener?.switchPageTo(sliderValue.toInt())
		} else if (isSliderTracking) {
			isSliderChanged = true
			// A single light tick per page the thumb crosses, so scrubbing feels like
			// stepping through pages. No heavier grab/release cues — keep it subtle.
			val step = sliderValue.roundToInt()
			if (step != lastSliderStep) {
				lastSliderStep = step
				host.hapticFeedback(HapticEffect.LIGHT_TICK)
			}
			showScrubPreview(step)
		} else {
			listener?.switchPageTo(sliderValue.roundToInt())
		}
	}

	fun onSliderDragStart() {
		glideJob?.cancel()
		isSliderChanged = false
		isSliderTracking = true
		lastSliderStep = sliderValue.roundToInt()
		showScrubPreview(lastSliderStep)
	}

	fun onSliderDragEnd() {
		isSliderTracking = false
		isScrubbing = false
		if (isSliderSmooth) return
		// The thumb follows the finger freely, then settles on the nearest page
		val page = sliderValue.roundToInt()
		glideSliderTo(page.toFloat())
		if (isSliderChanged) {
			listener?.switchPageTo(page)
		}
	}

	/** A drag interrupted by a call or notification may never get its end. */
	fun onWindowFocusLost() {
		isSliderTracking = false
		dismissScrubPreview()
	}

	fun dismissScrubPreview() {
		isScrubbing = false
		scrubPage = null
	}

	private fun showScrubPreview(index: Int) {
		if (!isScrubPreviewEnabled) return
		val page = listener?.getPageAt(index) ?: return
		if (scrubPage?.id != page.id || scrubPage?.index != page.index) scrubPage = page
		scrubValue = sliderValue
		isScrubbing = true
	}

	/** M3 Expressive's default spatial spring: the thumb glides to its page and lands with a little bounce. */
	private fun glideSliderTo(value: Float) {
		val isGliding = glideJob?.isActive == true
		if (sliderValue == value && !isGliding) return
		glideJob?.cancel()
		if (!host.isShown || trackWidth <= 0f || !host.context.isAnimationsEnabled) {
			sliderValue = value
			return
		}
		val velocity = if (isGliding) glideVelocity else 0f
		// Half a pixel, in pages
		val threshold = sliderMax / trackWidth / 2f
		glideJob = scope.launch {
			animate(sliderValue, value, velocity, spring(0.8f, 380f, threshold)) { current, speed ->
				sliderValue = current.coerceIn(0f, sliderMax)
				glideVelocity = speed
			}
		}
	}

	private fun readAutoRotation() = Settings.System.getInt(
		host.context.contentResolver,
		Settings.System.ACCELEROMETER_ROTATION,
		0,
	) == 1
}
