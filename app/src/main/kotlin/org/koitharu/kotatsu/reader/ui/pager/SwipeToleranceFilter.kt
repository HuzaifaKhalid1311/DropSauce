package org.koitharu.kotatsu.reader.ui.pager

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import org.koitharu.kotatsu.core.prefs.SwipeTolerance
import kotlin.math.abs

/**
 * Filters single-finger gestures before a scrolling view sees them, so small accidental thumb movements
 * don't turn a page or scroll. For each gesture it decides once:
 *  - the finger moved across the scrolling axis first: the rest of the gesture can't scroll;
 *  - the finger moved along the scrolling axis far enough: the view follows it, after a dead zone.
 * Until it decides, the view sees a finger that hasn't moved along its axis.
 */
class SwipeToleranceFilter(
	context: Context,
	/** Dead zone in dp, on top of the system touch slop, for [SwipeTolerance.RELAXED] and [SwipeTolerance.STRICT]. */
	private val relaxedDeadZone: Float,
	private val strictDeadZone: Float,
) {

	/** [SwipeTolerance.DEFAULT] leaves every event untouched. */
	var tolerance = SwipeTolerance.DEFAULT

	private val slop = ViewConfiguration.get(context).scaledTouchSlop
	private val density = context.resources.displayMetrics.density

	private var isActive = false
	private var state = State.UNDECIDED
	private var downX = 0f
	private var downY = 0f

	/**
	 * Runs [dispatch] with [ev] shifted so the view sees the filtered gesture; [ev] is restored afterwards.
	 * [isBypassed] is asked at the start of each gesture; true leaves that gesture untouched.
	 */
	inline fun filter(
		ev: MotionEvent,
		vertical: Boolean,
		isBypassed: () -> Boolean,
		dispatch: (MotionEvent) -> Boolean,
	): Boolean {
		if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
			begin(ev, tolerance != SwipeTolerance.DEFAULT && !isBypassed())
		}
		val shift = shiftFor(ev, vertical)
		if (shift == 0f) return dispatch(ev)
		val dx = if (vertical) 0f else -shift
		val dy = if (vertical) -shift else 0f
		ev.offsetLocation(dx, dy)
		try {
			return dispatch(ev)
		} finally {
			ev.offsetLocation(-dx, -dy)
		}
	}

	fun begin(ev: MotionEvent, active: Boolean) {
		isActive = active
		state = State.UNDECIDED
		downX = ev.x
		downY = ev.y
	}

	/** How far along the scrolling axis the view must not see the finger having moved. */
	fun shiftFor(ev: MotionEvent, vertical: Boolean): Float {
		if (ev.actionMasked == MotionEvent.ACTION_POINTER_DOWN) isActive = false // pinch and other multi-finger gestures stay untouched
		if (!isActive || ev.pointerCount != 1) return 0f
		val along = if (vertical) ev.y - downY else ev.x - downX
		val across = if (vertical) ev.x - downX else ev.y - downY
		val limit = deadZone()
		if (state == State.UNDECIDED && ev.actionMasked == MotionEvent.ACTION_MOVE) {
			state = when {
				abs(across) > slop && abs(across) * acrossWeight() > abs(along) -> State.LOCKED
				abs(along) > limit -> State.FREE
				else -> State.UNDECIDED
			}
		}
		return if (state == State.FREE) along.coerceIn(-limit, limit) else along
	}

	private fun deadZone() = density * when (tolerance) {
		SwipeTolerance.RELAXED -> relaxedDeadZone
		SwipeTolerance.STRICT -> strictDeadZone
		SwipeTolerance.DEFAULT -> 0f
	}

	/** Across-axis movement counts this many times against along-axis movement when telling the two apart. */
	private fun acrossWeight() = if (tolerance == SwipeTolerance.STRICT) 2f else 1f

	private enum class State { UNDECIDED, LOCKED, FREE }
}
