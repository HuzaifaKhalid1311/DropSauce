package org.koitharu.kotatsu.core.ui.list.fastscroll

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.TypedArray
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.util.AttributeSet
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RelativeLayout
import androidx.annotation.AttrRes
import androidx.annotation.ColorInt
import androidx.annotation.DimenRes
import androidx.annotation.Px
import androidx.annotation.StyleableRes
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentContainerView
import androidx.core.content.withStyledAttributes
import androidx.core.view.GravityCompat
import androidx.core.view.ancestors
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.util.SpringPopAnimator
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.core.util.ext.isLayoutReversed
import org.koitharu.kotatsu.databinding.FastScrollerBinding
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.appcompat.R as appcompatR
import com.google.android.material.R as materialR

private const val SCROLLBAR_HIDE_DELAY = 1000L
private const val TRACK_SNAP_RANGE = 5

/** Section ticks closer together than this merge into one, so flicking through hundreds of chapters doesn't buzz. */
private const val SECTION_TICK_INTERVAL_MS = 80L

internal fun fastScrollerConstraintTargetId(
	isRecyclerViewSibling: Boolean,
	recyclerViewId: Int,
): Int = if (isRecyclerViewSibling) recyclerViewId else ConstraintLayout.LayoutParams.PARENT_ID

@Suppress("MemberVisibilityCanBePrivate", "unused")
class FastScroller @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
	@AttrRes defStyleAttr: Int = R.attr.fastScrollerStyle,
) : LinearLayout(context, attrs, defStyleAttr) {

	enum class BubbleSize(@DimenRes val heightId: Int, @DimenRes val textSizeId: Int, @DimenRes val paddingId: Int) {
		NORMAL(R.dimen.fastscroll_bubble_height, R.dimen.fastscroll_bubble_text_size, R.dimen.fastscroll_bubble_padding),
		SMALL(
			R.dimen.fastscroll_bubble_height_small,
			R.dimen.fastscroll_bubble_text_size_small,
			R.dimen.fastscroll_bubble_padding_small,
		)
	}

	private val binding = FastScrollerBinding.inflate(LayoutInflater.from(context), this)

	private val scrollbarPaddingEnd = context.resources.getDimension(R.dimen.fastscroll_scrollbar_padding_end)

	@ColorInt
	private var bubbleColor = 0

	@ColorInt
	private var handleColor = 0

	private var bubbleHeight = 0
	private var handleHeight = 0
	// Visible list area inside this view. Applied by offsetting the thumb/bubble, never via padding or
	// layout: a relayout on every frame fights CoordinatorLayout's app bar and makes it jump.
	private var insetTop = 0
	private var insetBottom = 0
	private val viewHeight: Int
		get() = height - paddingTop - paddingBottom - insetTop - insetBottom
	private var offset = 0
	private var hideScrollbar = true
	private var showBubble = true
	private var showBubbleAlways = false
	private var isTrackTouchEnabled = false
	private var isTrackingThumb = false
	private var isDraggingThumb = false
	private var downY = 0f
	private var grabOffsetInThumb = 0f
	private var bubbleSize = BubbleSize.SMALL
	private var bubbleImage: Drawable? = null
	private val handleImage = FastScrollThumbDrawable(
		thinWidth = resources.getDimension(R.dimen.fastscroll_handle_width),
		thickWidth = resources.getDimension(R.dimen.fastscroll_handle_width_grabbed),
		height = resources.getDimensionPixelSize(R.dimen.fastscroll_handle_height),
	)
	private var trackImage: Drawable? = null
	private var recyclerView: RecyclerView? = null
	// True when we added this scroller to a parent ourselves (RecyclerView is a layout root with no
	// sibling container). Such a parent is often shared/outlives the RecyclerView (e.g. an Activity's
	// CoordinatorLayout hosting a FragmentContainerView), so we must remove ourselves on detach or the
	// scroller lingers over later content. When declared in XML the parent owns us — don't touch it.
	private var wasAddedToParent = false
	private val scrollbarAnimator = ScrollbarAnimator(binding.scrollbar, scrollbarPaddingEnd)
	private val bubbleAnimator = SpringPopAnimator(binding.bubble, hiddenScale = 0.5f)
	private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

	/** Section under the thumb during the current drag; null until the first one is known. */
	private var dragSectionText: String? = null
	private var lastSectionTickAt = 0L

	private var fastScrollListener: FastScrollListener? = null
	private var sectionIndexer: SectionIndexer? = null

	private val locationBuf = IntArray(2)

	// The scroller often lives in a container larger than the list (e.g. the Activity's
	// CoordinatorLayout that also holds the app bar), so every frame its track is fitted to the
	// list's visible content area. This keeps it off the top bar and follows the bar as it slides.
	private val boundsTracker = ViewTreeObserver.OnPreDrawListener { fitToRecyclerView() }

	private val scrollbarHider = Runnable {
		hideBubble()
		hideScrollbar()
	}

	private val scrollListener: RecyclerView.OnScrollListener = object : RecyclerView.OnScrollListener() {
		override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
			if (!binding.thumb.isSelected && isEnabled) {
				val y = recyclerView.scrollProportion
				setViewPositions(y)

				if (showBubbleAlways) {
					val targetPos = getRecyclerViewTargetPosition(y)
					sectionIndexer?.let { bindBubble(it.getSectionText(recyclerView.context, targetPos)) }
				}
			}
		}

		override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
			super.onScrollStateChanged(recyclerView, newState)

			if (isEnabled) {
				when (newState) {
					RecyclerView.SCROLL_STATE_DRAGGING -> {
						handler.removeCallbacks(scrollbarHider)
						showScrollbar()
						if (showBubbleAlways && sectionIndexer != null) showBubble()
					}

					RecyclerView.SCROLL_STATE_IDLE -> if (hideScrollbar && !binding.thumb.isSelected) {
						handler.postDelayed(scrollbarHider, SCROLLBAR_HIDE_DELAY)
					}
				}
			}
		}
	}

	private val RecyclerView.scrollProportion: Float
		get() {
			val rangeDiff = computeVerticalScrollRange() - computeVerticalScrollExtent()
			val proportion = computeVerticalScrollOffset() / if (rangeDiff > 0) rangeDiff.toFloat() else 1f
			return viewHeight * proportion
		}

	val isScrollbarVisible: Boolean
		get() = binding.scrollbar.isVisible

	init {
		clipChildren = false
		orientation = HORIZONTAL

		@ColorInt var bubbleColor = context.getThemeColor(appcompatR.attr.colorControlNormal, Color.DKGRAY)
		@ColorInt var handleColor = bubbleColor
		@ColorInt var trackColor = context.getThemeColor(materialR.attr.colorOutline, Color.LTGRAY)
		@ColorInt var textColor = context.getThemeColor(android.R.attr.textColorPrimaryInverse, Color.WHITE)

		var showTrack = false

		context.withStyledAttributes(attrs, R.styleable.FastScrollRecyclerView, defStyleAttr) {
			bubbleColor = getColor(R.styleable.FastScrollRecyclerView_bubbleColor, bubbleColor)
			handleColor = getColor(R.styleable.FastScrollRecyclerView_thumbColor, handleColor)
			trackColor = getColor(R.styleable.FastScrollRecyclerView_trackColor, trackColor)
			textColor = getColor(R.styleable.FastScrollRecyclerView_bubbleTextColor, textColor)
			hideScrollbar = getBoolean(R.styleable.FastScrollRecyclerView_hideScrollbar, hideScrollbar)
			showBubble = getBoolean(R.styleable.FastScrollRecyclerView_showBubble, showBubble)
			showBubbleAlways = getBoolean(R.styleable.FastScrollRecyclerView_showBubbleAlways, showBubbleAlways)
			showTrack = getBoolean(R.styleable.FastScrollRecyclerView_showTrack, showTrack)
			bubbleSize = getBubbleSize(R.styleable.FastScrollRecyclerView_bubbleSize, bubbleSize)
			val textSize = getDimension(R.styleable.FastScrollRecyclerView_bubbleTextSize, bubbleSize.textSize)
			binding.bubble.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize)
			offset = getDimensionPixelOffset(R.styleable.FastScrollRecyclerView_scrollerOffset, offset)
		}

		setTrackColor(trackColor)
		setHandleColor(handleColor)
		setBubbleColor(bubbleColor)
		setBubbleTextColor(textColor)
		setHideScrollbar(hideScrollbar)
		setBubbleVisible(showBubble, showBubbleAlways)
		setTrackVisible(showTrack)
		binding.thumb.setImageDrawable(handleImage)

		// A circle for one letter, a pill for words
		with(binding.bubble) {
			val bubbleSizePx = resources.getDimensionPixelSize(bubbleSize.heightId)
			minHeight = bubbleSizePx
			minWidth = bubbleSizePx
			val padding = resources.getDimensionPixelSize(bubbleSize.paddingId)
			setPadding(padding, 0, padding, 0)
			// Grows out of the thumb it is attached to
			addOnLayoutChangeListener { v, left, top, right, bottom, _, _, _, _ ->
				v.pivotX = if (v.layoutDirection == View.LAYOUT_DIRECTION_RTL) 0f else (right - left).toFloat()
				v.pivotY = (bottom - top) / 2f
			}
		}
	}

	private fun fitToRecyclerView(): Boolean {
		val rv = recyclerView ?: return true
		// A squeezed parent (e.g. a RelativeLayout shorter than the row the list sits below) can lay
		// the scroller out with a negative height; there is no track to fit then.
		if (height <= 0 || !rv.isAttachedToWindow) return true
		rv.getLocationInWindow(locationBuf)
		val rvTop = locationBuf[1]
		getLocationInWindow(locationBuf)
		val top = rvTop - locationBuf[1]
		val newTop = (top + rv.paddingTop).coerceIn(0, height)
		// Keep the thumb above the main screen's floating nav pill instead of sliding under it
		val navBar = ancestors.firstNotNullOfOrNull { (it as? View)?.getTag(R.id.tag_bottom_nav_overlap) as? Int } ?: 0
		val navInset = navBar - (rootView.height - locationBuf[1] - height)
		val newBottom = maxOf(height - top - rv.height + rv.paddingBottom, navInset).coerceIn(0, height - newTop)
		if (newTop != insetTop || newBottom != insetBottom) {
			insetTop = newTop
			insetBottom = newBottom
			if (!binding.thumb.isSelected) setViewPositions(rv.scrollProportion)
		}
		return true
	}

	@SuppressLint("ClickableViewAccessibility")
	override fun onTouchEvent(event: MotionEvent): Boolean {
		val setYPositions: () -> Unit = {
			val y = (event.y - grabOffsetInThumb + handleHeight / 2f) - paddingTop - insetTop
			setViewPositions(y)
			setRecyclerViewPosition(y)
		}

		when (event.actionMasked) {
			MotionEvent.ACTION_DOWN -> {
				if (!isScrollbarVisible || event.x.toInt() !in binding.scrollbar.left..binding.scrollbar.right) {
					return false
				}
				if (!isTrackTouchEnabled && !event.isInThumbDragBounds()) {
					return false
				}

				isTrackingThumb = true
				isDraggingThumb = false
				downY = event.y
				grabOffsetInThumb = (event.y - (binding.scrollbar.top + binding.thumb.y))
					.coerceIn(0f, handleHeight.toFloat())
				return true
			}

			MotionEvent.ACTION_MOVE -> {
				if (!isTrackingThumb) {
					return false
				}
				if (!isDraggingThumb) {
					if (abs(event.y - downY) < touchSlop * 0.5f) {
						return true
					}
					isDraggingThumb = true
					requestDisallowInterceptTouchEvent(true)
					setHandleSelected(true)
					dragSectionText = null
					performHapticFeedback(
						if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
							HapticFeedbackConstants.GESTURE_START
						} else {
							HapticFeedbackConstants.VIRTUAL_KEY
						},
					)
					handler.removeCallbacks(scrollbarHider)
					showScrollbar()
					fastScrollListener?.onFastScrollStart(this)
				}
				setYPositions()
				return true
			}

			MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
				val wasDragging = isDraggingThumb
				isTrackingThumb = false
				isDraggingThumb = false
				if (!wasDragging) {
					return false
				}
				requestDisallowInterceptTouchEvent(false)
				setHandleSelected(false)

				if (hideScrollbar) handler.postDelayed(scrollbarHider, SCROLLBAR_HIDE_DELAY)
				if (!showBubbleAlways) hideBubble()

				fastScrollListener?.onFastScrollStop(this)

				return true
			}
		}

		return super.onTouchEvent(event)
	}

	private fun MotionEvent.isInThumbDragBounds(): Boolean {
		val thumbTop = binding.scrollbar.top + binding.thumb.y - touchSlop
		val thumbBottom = thumbTop + binding.thumb.height + touchSlop * 2
		return y in thumbTop..thumbBottom
	}

	/**
	 * Set the enabled state of this view.
	 *
	 * @param enabled True if this view is enabled, false otherwise
	 */
	override fun setEnabled(enabled: Boolean) {
		super.setEnabled(enabled)
		isVisible = enabled
	}

	/**
	 * Set the [ViewGroup.LayoutParams] associated with this view. These supply
	 * parameters to the *parent* of this view specifying how it should be arranged.
	 *
	 * @param params The [ViewGroup.LayoutParams] for this view, cannot be null
	 */
	@Suppress("RemoveRedundantQualifierName")
	override fun setLayoutParams(params: ViewGroup.LayoutParams) {
		params.width = LayoutParams.WRAP_CONTENT
		super.setLayoutParams(params)
	}

	/**
	 * Set the [ViewGroup.LayoutParams] associated with this view. These supply
	 * parameters to the *parent* of this view specifying how it should be arranged.
	 *
	 * @param viewGroup The parent [ViewGroup] for this view, cannot be null
	 */
	fun setLayoutParams(viewGroup: ViewGroup) {
		val recyclerViewId = recyclerView?.id ?: NO_ID
		val offsetTop = resources.getDimensionPixelSize(R.dimen.fastscroll_scrollbar_margin_top)
		val offsetBottom = resources.getDimensionPixelSize(R.dimen.fastscroll_scrollbar_margin_bottom)

		require(recyclerViewId != NO_ID) { "RecyclerView must have a view ID" }

		when (viewGroup) {
			is ConstraintLayout -> {
				val targetId = fastScrollerConstraintTargetId(
					isRecyclerViewSibling = recyclerView?.parent === viewGroup,
					recyclerViewId = recyclerViewId,
				)
				updateLayoutParams<ConstraintLayout.LayoutParams> {
					height = 0
					topToTop = targetId
					bottomToBottom = targetId
					endToEnd = targetId
					marginStart = offset
					marginEnd = offset
					topMargin = offsetTop
					bottomMargin = offsetBottom
				}
			}

			is CoordinatorLayout -> updateLayoutParams<CoordinatorLayout.LayoutParams> {
				height = LayoutParams.MATCH_PARENT
				gravity = GravityCompat.END
				marginStart = offset
				marginEnd = offset
				topMargin = offsetTop
				bottomMargin = offsetBottom
			}

			is FrameLayout -> updateLayoutParams<FrameLayout.LayoutParams> {
				height = LayoutParams.MATCH_PARENT
				gravity = GravityCompat.END
				marginStart = offset
				marginEnd = offset
				topMargin = offsetTop
				bottomMargin = offsetBottom
			}

			is RelativeLayout -> updateLayoutParams<RelativeLayout.LayoutParams> {
				height = 0
				addRule(RelativeLayout.ALIGN_TOP, recyclerViewId)
				addRule(RelativeLayout.ALIGN_BOTTOM, recyclerViewId)
				addRule(RelativeLayout.ALIGN_END, recyclerViewId)
				marginStart = offset
				marginEnd = offset
				topMargin = offsetTop
				bottomMargin = offsetBottom
			}

			else -> throw IllegalArgumentException("Parent ViewGroup must be a ConstraintLayout, CoordinatorLayout, FrameLayout, or RelativeLayout")
		}

		updateViewHeights()
	}

	/**
	 * Set the [RecyclerView] associated with this [FastScroller]. This allows the
	 * FastScroller to set its layout parameters and listen for scroll changes.
	 *
	 * @param recyclerView The [RecyclerView] to attach, cannot be null
	 * @see detachRecyclerView
	 */
	fun attachRecyclerView(recyclerView: RecyclerView) {
		if (this.recyclerView != null) {
			detachRecyclerView()
		}
		// FastScroller anchors its layout params against the RecyclerView's id; a root
		// RecyclerView in a layout may have none (NO_ID). Assign one instead of crashing.
		if (recyclerView.id == NO_ID) {
			recyclerView.id = generateViewId()
		}
		this.recyclerView = recyclerView

		if (parent is ViewGroup) {
			setLayoutParams(parent as ViewGroup)
		} else {
			val viewGroup = findValidParent(recyclerView)
			if (viewGroup != null) {
				viewGroup.addView(this)
				wasAddedToParent = true
				setLayoutParams(viewGroup)
			}
		}

		recyclerView.addOnScrollListener(scrollListener)
		recyclerView.viewTreeObserver.addOnPreDrawListener(boundsTracker)

		// set initial positions for bubble and thumb
		post { setViewPositions(this.recyclerView?.scrollProportion ?: 0f) }
	}

	/**
	 * Clears references to the attached [RecyclerView] and stops listening for scroll changes.
	 *
	 * @see attachRecyclerView
	 */
	fun detachRecyclerView() {
		recyclerView?.removeOnScrollListener(scrollListener)
		recyclerView?.viewTreeObserver?.removeOnPreDrawListener(boundsTracker)
		recyclerView = null
		if (wasAddedToParent) {
			wasAddedToParent = false
			// Defer removal: detach often fires mid-window-teardown (dispatchDetachedFromWindow), where
			// mutating the parent's child list synchronously corrupts the iteration and crashes. Posting
			// runs it after teardown; the recyclerView==null guard skips removal if we've re-attached.
			(parent as? ViewGroup)?.let { p ->
				p.post { if (recyclerView == null && this.parent === p) p.removeView(this) }
			}
		}
	}

	/**
	 * Set a new [FastScrollListener] that will listen to fast scroll events.
	 *
	 * @param fastScrollListener The new [FastScrollListener] to set, or null to set none
	 */
	fun setFastScrollListener(fastScrollListener: FastScrollListener?) {
		this.fastScrollListener = fastScrollListener
	}

	/**
	 * Set a new [SectionIndexer] that provides section text for this [FastScroller].
	 *
	 * @param sectionIndexer The new [SectionIndexer] to set, or null to set none
	 */
	fun setSectionIndexer(sectionIndexer: SectionIndexer?) {
		this.sectionIndexer = sectionIndexer
	}

	/**
	 * Hide the scrollbar when not scrolling.
	 *
	 * @param hideScrollbar True to hide the scrollbar, false to show
	 */
	fun setHideScrollbar(hideScrollbar: Boolean) {
		if (this.hideScrollbar != hideScrollbar) {
			this.hideScrollbar = hideScrollbar
			binding.scrollbar.isGone = hideScrollbar
		}
	}

	fun setTrackTouchEnabled(isEnabled: Boolean) {
		isTrackTouchEnabled = isEnabled
	}

	/**
	 * Show the scroll track while scrolling.
	 *
	 * @param visible True to show scroll track, false to hide
	 */
	fun setTrackVisible(visible: Boolean) {
		binding.track.isVisible = visible
	}

	/**
	 * Set the color of the scroll track.
	 *
	 * @param color The color for the scroll track
	 */
	fun setTrackColor(@ColorInt color: Int) {
		if (trackImage == null) {
			trackImage = ContextCompat.getDrawable(context, R.drawable.fastscroll_track)
		}

		trackImage?.let {
			it.setTint(color)
			binding.track.setImageDrawable(it)
		}
	}

	/**
	 * Set the color of the scroll thumb.
	 *
	 * @param color The color for the scroll thumb
	 */
	fun setHandleColor(@ColorInt color: Int) {
		handleColor = color
		if (!binding.thumb.isSelected) {
			handleImage.setTint(color)
		}
	}

	/**
	 * Show the section bubble while scrolling.
	 *
	 * @param visible True to show the bubble, false to hide
	 * @param always  True to always show the bubble, false to only show on thumb touch
	 */
	@JvmOverloads
	fun setBubbleVisible(visible: Boolean, always: Boolean = false) {
		showBubble = visible
		showBubbleAlways = visible && always
	}

	/**
	 * Set the background color of the section bubble.
	 *
	 * @param color The background color for the section bubble
	 */
	fun setBubbleColor(@ColorInt color: Int) {
		bubbleColor = color

		if (bubbleImage == null) {
			bubbleImage = ContextCompat.getDrawable(context, R.drawable.fastscroll_bubble)
		}

		bubbleImage?.let {
			it.setTint(bubbleColor)
			binding.bubble.background = it
		}
	}

	/**
	 * Set the text color of the section bubble.
	 *
	 * @param color The text color for the section bubble
	 */
	fun setBubbleTextColor(@ColorInt color: Int) = binding.bubble.setTextColor(color)

	private fun getScrollProportion(y: Float) = when {
		binding.thumb.y <= insetTop -> 0f
		binding.thumb.y - insetTop + handleHeight >= viewHeight - TRACK_SNAP_RANGE -> 1f
		else -> (y / viewHeight.toFloat()).coerceIn(0f, 1f)
	}

	private fun getRecyclerViewTargetPosition(y: Float) = recyclerView?.let { recyclerView ->
		val itemCount = recyclerView.adapter?.itemCount ?: 0
		var scrolledItemCount = (getScrollProportion(y) * itemCount).roundToInt()

		if (recyclerView.layoutManager.isLayoutReversed) {
			scrolledItemCount = itemCount - scrolledItemCount
		}

		if (itemCount > 0) scrolledItemCount.coerceIn(0, itemCount - 1) else 0
	} ?: 0

	private fun setRecyclerViewPosition(y: Float) {
		val recyclerView = recyclerView ?: return
		val layoutManager = recyclerView.layoutManager ?: return
		val targetPos = getRecyclerViewTargetPosition(y)
		if (layoutManager is LinearLayoutManager) {
			// Follow the thumb pixel by pixel: scrollToPosition() only moved the list once the target
			// item (or grid row) left the screen, so dragging scrolled in chunks.
			val range = recyclerView.computeVerticalScrollRange()
			val target = getScrollProportion(y) * (range - recyclerView.computeVerticalScrollExtent())
			val delta = (target - recyclerView.computeVerticalScrollOffset()).roundToInt()
			val itemCount = recyclerView.adapter?.itemCount ?: 0
			if (abs(delta) <= recyclerView.height * 2 || range <= 0 || itemCount == 0) {
				recyclerView.scrollBy(0, delta)
			} else {
				// Far away: jump there rather than lay out every item in between
				val pos = (target / range * itemCount).toInt().coerceIn(0, itemCount - 1)
				layoutManager.scrollToPositionWithOffset(
					if (layoutManager.reverseLayout) itemCount - 1 - pos else pos,
					0,
				)
			}
		} else {
			layoutManager.scrollToPosition(targetPos)
		}
		if (showBubble) sectionIndexer?.let { bindBubble(it.getSectionText(context, targetPos)) }
	}

	private fun setViewPositions(y: Float) {
		bubbleHeight = binding.bubble.measuredHeight
		handleHeight = binding.thumb.measuredHeight

		if (viewHeight >= handleHeight) {
			binding.thumb.y = insetTop + (y - handleHeight / 2).coerceIn(0f, viewHeight - handleHeight.toFloat())
		}

		if (showBubble && viewHeight >= bubbleHeight) {
			// Centred on the thumb, so the label reads as part of the handle being held
			val thumbCenter = binding.scrollbar.top + binding.thumb.y + handleHeight / 2f
			binding.bubble.y = (thumbCenter - bubbleHeight / 2f)
				.coerceIn(insetTop.toFloat(), (insetTop + viewHeight - bubbleHeight).toFloat())
		}
	}

	private fun updateViewHeights() {
		val measureSpec = MeasureSpec.makeMeasureSpec(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
		binding.bubble.measure(measureSpec, measureSpec)
		bubbleHeight = binding.bubble.measuredHeight
		binding.thumb.measure(measureSpec, measureSpec)
		handleHeight = binding.thumb.measuredHeight
	}

	private fun showBubble() {
		bubbleAnimator.show()
	}

	private fun hideBubble() {
		bubbleAnimator.hide()
	}

	private fun showScrollbar() {
		if (recyclerView?.run { canScrollVertically(1) || canScrollVertically(-1) } == true) {
			scrollbarAnimator.show()
		}
	}

	private fun hideScrollbar() {
		scrollbarAnimator.hide()
	}

	private fun setHandleSelected(selected: Boolean) {
		binding.thumb.isSelected = selected
		handleImage.setTint(if (selected) bubbleColor else handleColor)
		handleImage.setGrabbed(selected)
	}

	private fun TypedArray.getBubbleSize(@StyleableRes index: Int, defaultValue: BubbleSize): BubbleSize {
		val ordinal = getInt(index, -1)
		return BubbleSize.entries.getOrNull(ordinal) ?: defaultValue
	}

	private fun findValidParent(view: View): ViewGroup? = view.ancestors.firstNotNullOfOrNull { p ->
		// FragmentContainerView extends FrameLayout but throws for non-fragment children
		if (p !is FragmentContainerView &&
			(p is FrameLayout || p is ConstraintLayout || p is CoordinatorLayout || p is RelativeLayout)
		) {
			p
		} else {
			null
		}
	}

	private fun bindBubble(text: CharSequence?) {
		if (text.isNullOrEmpty()) {
			hideBubble()
			return
		}
		if (binding.thumb.isSelected) {
			// A light tick each time a new section passes under the thumb
			val section = text.toString()
			val now = SystemClock.uptimeMillis()
			if (dragSectionText != null && section != dragSectionText && now - lastSectionTickAt >= SECTION_TICK_INTERVAL_MS) {
				lastSectionTickAt = now
				performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
			}
			dragSectionText = section
		}
		binding.bubble.text = text
		showBubble()
	}

	private val BubbleSize.textSize
		@Px get() = resources.getDimension(textSizeId)

	interface FastScrollListener {

		fun onFastScrollStart(fastScroller: FastScroller)

		fun onFastScrollStop(fastScroller: FastScroller)
	}

	interface SectionIndexer {

		fun getSectionText(context: Context, position: Int): CharSequence?
	}
}
