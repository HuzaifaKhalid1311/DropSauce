package org.koitharu.kotatsu.reader.ui

import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.database.ContentObserver
import android.provider.Settings
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.annotation.AttrRes
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider
import kotlin.math.roundToInt
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ReaderControl
import org.koitharu.kotatsu.core.ui.util.SpringPopAnimator.Companion.FAST_SPATIAL_DAMPING
import org.koitharu.kotatsu.core.ui.util.SpringPopAnimator.Companion.FAST_SPATIAL_STIFFNESS
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.core.util.ext.hasVisibleChildren
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import org.koitharu.kotatsu.core.util.ext.isRtl
import org.koitharu.kotatsu.core.util.ext.setContentDescriptionAndTooltip
import org.koitharu.kotatsu.core.util.ext.setTooltipCompat
import org.koitharu.kotatsu.databinding.LayoutReaderActionsBinding
import org.koitharu.kotatsu.details.ui.pager.ChaptersPagesSheet
import org.koitharu.kotatsu.details.ui.pager.ChaptersPagesSheet.Companion.TAB_BOOKMARKS
import org.koitharu.kotatsu.details.ui.pager.ChaptersPagesSheet.Companion.TAB_PAGES
import org.koitharu.kotatsu.reader.ui.ReaderControlDelegate.OnInteractionListener
import javax.inject.Inject
import androidx.appcompat.R as appcompatR
import com.google.android.material.R as materialR

@AndroidEntryPoint
class ReaderActionsView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
	@AttrRes defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr),
	View.OnClickListener,
	SharedPreferences.OnSharedPreferenceChangeListener,
	Slider.OnChangeListener,
	Slider.OnSliderTouchListener, View.OnLongClickListener {

	@Inject
	lateinit var settings: AppSettings

	private val binding = LayoutReaderActionsBinding.inflate(LayoutInflater.from(context), this)
	private val rotationObserver = object : ContentObserver(handler) {
		override fun onChange(selfChange: Boolean) {
			post {
				updateRotationButton()
			}
		}
	}
	private var isSliderChanged = false
	private var isSliderTracking = false
	private var lastSliderStep = 0
	private var scrubPreview: PageScrubPreview? = null

	// M3 Expressive's default spatial spring: the thumb glides to its page and lands with a little bounce.
	private val sliderGlide = SpringAnimation(
		binding.slider,
		object : FloatPropertyCompat<Slider>("value") {
			override fun getValue(slider: Slider) = slider.value

			override fun setValue(slider: Slider, value: Float) {
				slider.value = value.coerceIn(slider.valueFrom, slider.valueTo)
			}
		},
	).setSpring(SpringForce().setStiffness(380f).setDampingRatio(0.8f))

	// The whole slider swells a little while it's held
	private val sliderSwell = SpringAnimation(binding.slider, DynamicAnimation.SCALE_Y)
		.setSpring(SpringForce().setStiffness(FAST_SPATIAL_STIFFNESS).setDampingRatio(FAST_SPATIAL_DAMPING))
	private val slots = ArrayList<FrameLayout>(8)

	var isSliderEnabled: Boolean
		get() = binding.slider.isEnabled
		set(value) {
			binding.slider.isEnabled = value
			binding.slider.setThumbVisible(value)
			if (!value) {
				// A disabled slider never reports the end of a drag
				isSliderTracking = false
				swellSlider(1f)
			}
		}

	var isNextEnabled: Boolean = true
		set(value) {
			field = value
			updateChapterButtons()
		}

	var isPrevEnabled: Boolean = true
		set(value) {
			field = value
			updateChapterButtons()
		}

	// Right-to-left reading: the left arrow goes to the next chapter
	private var isChapterButtonsSwapped = false

	var isBookmarkAdded: Boolean = false
		set(value) {
			if (field != value) {
				field = value
				updateBookmarkButton()
			}
		}

	// Novels: the bookmark slot becomes "highlight", which arms a tap-a-sentence pick
	var isHighlightMode: Boolean = false
		set(value) {
			if (field != value) {
				field = value
				updateBookmarkButton()
			}
		}

	var isHighlightPicking: Boolean = false
		set(value) {
			if (field != value) {
				field = value
				updateBookmarkButton()
			}
		}

	var listener: OnInteractionListener? = null

	// EPUB: the slider is a smooth in-chapter scrollbar - no tick stops, no label, live seeking
	var isSliderSmooth: Boolean = false
		set(value) {
			if (field != value) {
				field = value
				updateSliderTicks()
				updateSliderLabel()
			}
		}

	/**
	 * Whether the current chapter can back the slider with page thumbnails. When it can, the
	 * thumbnail carries the page number itself, so Material's floating value label would only be a
	 * second chip fighting for the same spot above the thumb.
	 */
	var isScrubPreviewEnabled: Boolean = false
		set(value) {
			if (field != value) {
				field = value
				if (!value) {
					scrubPreview?.dismiss()
				}
				updateSliderLabel()
			}
		}

	init {
		orientation = HORIZONTAL
		gravity = Gravity.CENTER_VERTICAL
		binding.buttonNext.initAction()
		binding.buttonPrev.initAction()
		binding.buttonSave.initAction()
		binding.buttonOptions.initAction()
		binding.buttonScreenRotation.initAction()
		binding.buttonPagesThumbs.initAction()
		binding.buttonTimer.initAction()
		binding.buttonBookmark.initAction()
		binding.buttonBrowser.initAction()
		binding.buttonShare.initAction()
		binding.buttonCrop.initAction()
		binding.slider.setLabelFormatter(PageLabelFormatter())
		binding.slider.addOnChangeListener(this)
		binding.slider.addOnSliderTouchListener(this)
		updateControlsVisibility()
		updatePagesSheetButton()
		updateRotationButton()
	}

	override fun onAttachedToWindow() {
		super.onAttachedToWindow()
		settings.subscribe(this)
		context.contentResolver.registerContentObserver(
			Settings.System.CONTENT_URI, true, rotationObserver,
		)
	}

	override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
		super.onWindowFocusChanged(hasWindowFocus)
		if (!hasWindowFocus) {
			// A drag interrupted by a call/notification never gets its onStopTrackingTouch.
			isSliderTracking = false
			swellSlider(1f)
			scrubPreview?.dismiss()
		}
	}

	override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
		super.onLayout(changed, l, t, r, b)
		updateSliderTicks()
	}

	override fun onDetachedFromWindow() {
		sliderGlide.cancel()
		sliderSwell.cancel()
		settings.unsubscribe(this)
		context.contentResolver.unregisterContentObserver(rotationObserver)
		scrubPreview?.dismiss()
		super.onDetachedFromWindow()
	}

	override fun onClick(v: View) {
		v.hapticFeedback(HapticEffect.LIGHT_CLICK)
		when (v.id) {
			R.id.button_prev -> listener?.switchChapterBy(if (isChapterButtonsSwapped) 1 else -1)
			R.id.button_next -> listener?.switchChapterBy(if (isChapterButtonsSwapped) -1 else 1)
			R.id.button_save -> listener?.onSavePageClick()
			R.id.button_timer -> listener?.onScrollTimerClick()
			R.id.button_pages_thumbs -> AppRouter.from(this)?.showChapterPagesSheet()
			R.id.button_screen_rotation -> listener?.toggleScreenOrientation()
			R.id.button_options -> listener?.openMenu()
			R.id.button_bookmark -> listener?.onBookmarkClick()
			R.id.button_browser -> listener?.onOpenInBrowserClick()
			R.id.button_share -> listener?.onSharePageClick()
			R.id.button_crop -> listener?.onToggleCropClick()
		}
	}

	override fun onLongClick(v: View): Boolean = when (v.id) {
		R.id.button_bookmark -> AppRouter.from(this)
			?.showChapterPagesSheet(ChaptersPagesSheet.TAB_BOOKMARKS)

		R.id.button_options -> AppRouter.from(this)?.openReaderSettings()
		else -> null
	} != null

	override fun onValueChange(slider: Slider, value: Float, fromUser: Boolean) {
		if (fromUser) {
			if (isSliderSmooth) {
				listener?.switchPageTo(value.toInt())
			} else if (isSliderTracking) {
				isSliderChanged = true
				// A single light tick per page the thumb crosses, so scrubbing feels like
				// stepping through pages. No heavier grab/release cues — keep it subtle.
				val step = value.roundToInt()
				if (step != lastSliderStep) {
					lastSliderStep = step
					slider.hapticFeedback(HapticEffect.LIGHT_TICK)
				}
				showScrubPreview(step)
			} else {
				listener?.switchPageTo(value.roundToInt())
			}
		}
	}

	override fun onStartTrackingTouch(slider: Slider) {
		sliderGlide.cancel()
		swellSlider(1.12f)
		if (!isSliderTracking) {
			isSliderChanged = false
			isSliderTracking = true
			lastSliderStep = slider.value.roundToInt()
		}
		showScrubPreview(slider.value.roundToInt())
	}

	override fun onStopTrackingTouch(slider: Slider) {
		isSliderTracking = false
		swellSlider(1f)
		scrubPreview?.hide()
		if (isSliderSmooth) return
		// The thumb follows the finger freely, then settles on the nearest page
		val page = slider.value.roundToInt()
		glideSliderTo(page.toFloat())
		if (isSliderChanged) {
			listener?.switchPageTo(page)
		}
	}

	private fun swellSlider(scale: Float) {
		if (context.isAnimationsEnabled) sliderSwell.animateToFinalPosition(scale) else binding.slider.scaleY = 1f
	}

	private fun glideSliderTo(value: Float) {
		val slider = binding.slider
		if (slider.value == value && !sliderGlide.isRunning) return
		if (isShown && slider.trackWidth > 0 && context.isAnimationsEnabled) {
			// Half a pixel, in pages
			sliderGlide.minimumVisibleChange = (slider.valueTo - slider.valueFrom) / slider.trackWidth / 2f
			sliderGlide.animateToFinalPosition(value)
		} else {
			sliderGlide.cancel()
			slider.value = value
		}
	}

	/** A stop for every page, if there's room, without the thumb snapping to them like `stepSize` makes it. */
	private fun updateSliderTicks() {
		val slider = binding.slider
		val pages = (slider.valueTo - slider.valueFrom).toInt() + 1
		val maxTicks = slider.trackWidth / resources.getDimensionPixelSize(materialR.dimen.mtrl_slider_tick_min_spacing) + 1
		slider.continuousModeTickCount = if (isSliderSmooth) 0 else minOf(pages, maxTicks).takeIf { it > 1 } ?: 0
	}

	private fun showScrubPreview(index: Int) {
		if (!isScrubPreviewEnabled) {
			return
		}
		val page = listener?.getPageAt(index) ?: return
		val preview = scrubPreview ?: PageScrubPreview(binding.slider).also { scrubPreview = it }
		preview.show(page)
	}

	private fun updateSliderLabel() {
		binding.slider.labelBehavior = if (isSliderSmooth || isScrubPreviewEnabled) {
			LabelFormatter.LABEL_GONE
		} else {
			LabelFormatter.LABEL_FLOATING
		}
	}

	override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
		when (key) {
			AppSettings.KEY_READER_CONTROLS -> updateControlsVisibility()
			AppSettings.KEY_PAGES_TAB,
			AppSettings.KEY_DETAILS_TAB,
			AppSettings.KEY_DETAILS_LAST_TAB -> updatePagesSheetButton()
		}
	}

	fun setSliderValue(value: Int, max: Int) {
		val slider = binding.slider
		val isSameRange = slider.valueTo == max.toFloat()
		if (!isSameRange) {
			slider.valueTo = max.toFloat()
			updateSliderTicks()
		}
		val newValue = value.toFloat().coerceIn(slider.valueFrom, slider.valueTo)
		when {
			// Don't fight the user's thumb
			isSliderTracking -> slider.value = slider.value.coerceAtMost(slider.valueTo)
			isSameRange && !isSliderSmooth -> glideSliderTo(newValue)
			else -> {
				sliderGlide.cancel()
				slider.value = newValue
			}
		}
	}

	fun setSliderReversed(reversed: Boolean) {
		binding.slider.isRtl = reversed != isRtl
		if (isChapterButtonsSwapped != reversed) {
			isChapterButtonsSwapped = reversed
			updateChapterButtons()
		}
	}

	private fun updateChapterButtons() {
		val swapped = isChapterButtonsSwapped
		binding.buttonPrev.isEnabled = if (swapped) isNextEnabled else isPrevEnabled
		binding.buttonNext.isEnabled = if (swapped) isPrevEnabled else isNextEnabled
		binding.buttonPrev.setContentDescriptionAndTooltip(if (swapped) R.string.next_chapter else R.string.prev_chapter)
		binding.buttonNext.setContentDescriptionAndTooltip(if (swapped) R.string.prev_chapter else R.string.next_chapter)
	}

	/** The browser button needs an online copy of the title; without one it stays in place but dimmed. */
	var isBrowserEnabled: Boolean
		get() = binding.buttonBrowser.isEnabled
		set(value) {
			binding.buttonBrowser.isEnabled = value
		}

	/** Sharing and cropping work on page images, so they are dimmed for books. */
	fun setPageTools(isEnabled: Boolean, isCropActive: Boolean) {
		binding.buttonShare.isEnabled = isEnabled
		binding.buttonCrop.isEnabled = isEnabled
		// The default tint is the one that dims with the button, a plain colour doesn't.
		binding.buttonCrop.iconTint = if (isCropActive || !isEnabled) {
			context.getColorStateList(R.color.reader_toolbar_icon)
		} else {
			ColorStateList.valueOf(context.getThemeColor(materialR.attr.colorOnSurfaceVariant))
		}
	}

	fun setTimerActive(isActive: Boolean) {
		binding.buttonTimer.iconTint = ColorStateList.valueOf(
			context.getThemeColor(
				if (isActive) appcompatR.attr.colorPrimary else materialR.attr.colorOnSurfaceVariant,
			),
		)
	}

	private fun updateControlsVisibility() {
		val controls = settings.readerControls
		val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
		binding.buttonPrev.isVisible = ReaderControl.PREV_CHAPTER in controls
		binding.buttonNext.isVisible = ReaderControl.NEXT_CHAPTER in controls
		binding.buttonPagesThumbs.isVisible = ReaderControl.PAGES_SHEET in controls
		binding.buttonScreenRotation.isVisible = ReaderControl.SCREEN_ROTATION in controls
		binding.buttonSave.isVisible = ReaderControl.SAVE_PAGE in controls
		binding.buttonTimer.isVisible = ReaderControl.TIMER in controls
		binding.buttonBookmark.isVisible = ReaderControl.BOOKMARK in controls
		binding.buttonBrowser.isVisible = ReaderControl.OPEN_IN_BROWSER in controls
		binding.buttonShare.isVisible = ReaderControl.SHARE_PAGE in controls
		binding.buttonCrop.isVisible = ReaderControl.CROP_PAGES in controls
		binding.buttonOptions.isVisible = isLandscape
		binding.slider.isVisible = ReaderControl.SLIDER in controls
		// bringChildToFront moves a child to the end of the child list, so walking the ordered
		// list left to right leaves the children in exactly that order. Options stays pinned last.
		for (control in controls) {
			bringChildToFront(control.view())
		}
		bringChildToFront(binding.buttonOptions.slot())
		adjustLayoutParams()
	}

	/** The direct child of this LinearLayout that hosts the given control. */
	private fun ReaderControl.view(): View = when (this) {
		ReaderControl.PREV_CHAPTER -> binding.buttonPrev.slot()
		ReaderControl.NEXT_CHAPTER -> binding.buttonNext.slot()
		ReaderControl.SLIDER -> binding.slider
		ReaderControl.PAGES_SHEET -> binding.buttonPagesThumbs.slot()
		ReaderControl.SCREEN_ROTATION -> binding.buttonScreenRotation.slot()
		ReaderControl.SAVE_PAGE -> binding.buttonSave.slot()
		ReaderControl.TIMER -> binding.buttonTimer.slot()
		ReaderControl.BOOKMARK -> binding.buttonBookmark.slot()
		ReaderControl.OPEN_IN_BROWSER -> binding.buttonBrowser.slot()
		ReaderControl.SHARE_PAGE -> binding.buttonShare.slot()
		ReaderControl.CROP_PAGES -> binding.buttonCrop.slot()
	}

	private fun View.slot(): View = parent as View

	private fun updatePagesSheetButton() {
		val button = binding.buttonPagesThumbs
		val tab = settings.defaultDetailsTab
		button.setIconResource(when (tab) {
			TAB_PAGES -> R.drawable.ic_grid
			TAB_BOOKMARKS -> R.drawable.ic_bookmark
			else -> R.drawable.ic_list
		})
		button.setContentDescriptionAndTooltip(
			when (tab) {
				TAB_PAGES -> R.string.pages
				TAB_BOOKMARKS -> R.string.bookmarks
				else -> R.string.chapters
			},
		)
	}

	private fun updateBookmarkButton() {
		val button = binding.buttonBookmark
		if (isHighlightMode) {
			button.setIconResource(
				if (isHighlightPicking) R.drawable.ic_ink_highlighter_filled else R.drawable.ic_ink_highlighter,
			)
			button.setContentDescriptionAndTooltip(R.string.highlight)
			return
		}
		button.setIconResource(
			if (isBookmarkAdded) R.drawable.ic_bookmark_added else R.drawable.ic_bookmark,
		)
		button.setContentDescriptionAndTooltip(
			if (isBookmarkAdded) R.string.bookmark_remove else R.string.bookmark_add,
		)
	}

	// The toolbar and its settings preview share the same target width. Reserve
	// space for scrubbing even with every button enabled.
	override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
		val density = resources.displayMetrics.density
		val slider = binding.slider.isVisible
		val margins = slots.sumOf { (it.layoutParams as LayoutParams).let { p -> p.leftMargin + p.rightMargin } }
		val maxSlot = (48 * density).roundToInt()
		val scrubWidth = if (slider) (112 * density).roundToInt() else 0
		val desired = maxOf((400 * density).roundToInt(), slots.size * maxSlot + margins + scrubWidth) +
			paddingLeft + paddingRight
		val width = resolveSize(desired, widthMeasureSpec)
		if (slider && slots.isNotEmpty()) {
			val available = width - paddingLeft - paddingRight - margins - (88 * density).roundToInt()
			val size = (available / slots.size).coerceIn((24 * density).roundToInt(), maxSlot)
			for (slot in slots) (slot.layoutParams as LayoutParams).width = size
		}
		super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
	}

	private fun adjustLayoutParams() {
		slots.clear()
		val isSliderVisible = binding.slider.isVisible
		repeat(childCount) { i ->
			val child = getChildAt(i)
			if (child is FrameLayout) {
				child.isVisible = child.hasVisibleChildren
				if (child.isVisible) slots.add(child)
				child.updateLayoutParams<LayoutParams> {
					width = if (isSliderVisible) LayoutParams.WRAP_CONTENT else 0
					weight = if (isSliderVisible) 0f else 1f
				}
			}
		}
	}

	private fun updateRotationButton() {
		val button = binding.buttonScreenRotation
		when {
			!button.isVisible -> return
			isAutoRotationEnabled() -> {
				button.setContentDescriptionAndTooltip(R.string.lock_screen_rotation)
				button.setIconResource(R.drawable.ic_screen_rotation_lock)
			}

			else -> {
				button.setContentDescriptionAndTooltip(R.string.rotate_screen)
				button.setIconResource(R.drawable.ic_screen_rotation)
			}
		}
	}

	private fun Button.initAction() {
		setOnClickListener(this@ReaderActionsView)
		if (id != R.id.button_timer) setOnLongClickListener(this@ReaderActionsView)
		setTooltipCompat(contentDescription)
	}

	private fun isAutoRotationEnabled(): Boolean = Settings.System.getInt(
		context.contentResolver,
		Settings.System.ACCELEROMETER_ROTATION,
		0,
	) == 1

	private fun Slider.setThumbVisible(visible: Boolean) {
		thumbWidth = if (visible) {
			resources.getDimensionPixelSize(materialR.dimen.m3_comp_slider_active_handle_width)
		} else {
			0
		}
		thumbHeight = if (visible) {
			resources.getDimensionPixelSize(materialR.dimen.m3_comp_slider_active_handle_height)
		} else {
			0
		}
	}
}
