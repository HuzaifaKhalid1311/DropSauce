package org.koitharu.kotatsu.reader.ui.epub

import android.content.Intent
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Build
import android.widget.Magnifier
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.Toast
import org.json.JSONObject
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.logs.breadcrumb
import org.koitharu.kotatsu.core.util.ext.copyToClipboard
import androidx.appcompat.widget.AppCompatTextView
import android.view.ContextThemeWrapper
import kotlin.math.roundToInt
import kotlin.math.hypot

/**
 * App-owned handles and action mode, independent of Chromium's popup windows.
 * JS owns the range; Android owns finger hit testing and toolbar placement.
 * Only one range query is in flight and the newest drag position wins.
 */
internal class PublisherManagedSelection(private val web: PublisherHtmlView) : Drawable() {
	private data class Handle(val x: Float, val top: Float, val bottom: Float, val rtl: Boolean)
	private data class Centre(val x: Float, val y: Float, val anchor: Handle)
	private data class Geometry(val start: Handle, val end: Handle, val area: RectF)
	private data class Drag(val x: Float, val y: Float)
	private val density = web.resources.displayMetrics.density
	private val handle = epubSelectionHandle(web.resources, AppCompatTextView(
		ContextThemeWrapper(web.context, R.style.ThemeOverlay_Kotatsu_EpubSelectableText)
	).highlightColor)
	private val radius = handle.intrinsicWidth / 2f
	private val reach = 24f * density
	private val origin = IntArray(2)
	private val parentOrigin = IntArray(2)
	private var host: View? = null
	private var geometry: Geometry? = null
	private var selection: PublisherHtmlTextSelection? = null
	private var mode: ActionMode? = null
	private var id = 0
	private var pending = false
	private var inFlight = false
	private var visualSide = 0
	private var grabOffset = Drag(0f, 0f)
	private var side = 0
	private var dragPointer = -1
	private var queued: Drag? = null
	private var releasePending = false
	private var biasX = 0f
	private var biasY = 0f
	private var initialFinger: Drag? = null
	private var ending = false
	private var dragQueries = 0
	private var coalesced = 0
	private var startedAt = 0L
	private var scrollLower = 0
	private var scrollUpper = 0
	private var lastFinger: Drag? = null
	private var edgeScrollPosted = false
	private var magnifier: Magnifier? = null
	private val refreshMagnifier = Runnable {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) magnifier?.update()
	}

	@Suppress("DEPRECATION")
	private fun showMagnifier(point: Drag) {
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !web.isAttachedToWindow || !web.hasWindowFocus()) return
		val lens = magnifier ?: Magnifier(web).also { magnifier = it }
		lens.show(
			(point.x - biasX).coerceIn(0f, web.width.toFloat()),
			(point.y - biasY).coerceIn(0f, web.height.toFloat()),
		)
	}

	fun dismissMagnifier() {
		web.removeCallbacks(refreshMagnifier)
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
			magnifier?.dismiss()
			magnifier = null
		}
	}
	private val edgeScroll = object : Runnable {
		override fun run() {
			edgeScrollPosted = false
			val point = lastFinger ?: return
			if (!active || pending || side == 0 || releasePending || !web.canScrollManagedSelection()) return
			val edge = 40f*density
			val penetration = when {
				point.y < edge -> -((edge-point.y)/edge).coerceIn(0f,1f)
				point.y > web.height-edge -> ((point.y-web.height+edge)/edge).coerceIn(0f,1f)
				else -> 0f
			}
			if (penetration == 0f) return
			if (!inFlight) {
				val delta = (penetration*12f*density).toInt()
				if (delta == 0 || !web.scrollManagedSelectionBy(delta,scrollLower,scrollUpper)) return
				queued = Drag(point.x-biasX,point.y-biasY)
				drain()
			}
			scheduleEdgeScroll()
		}
	}

	private fun scheduleEdgeScroll() {
		if (!edgeScrollPosted && web.canScrollManagedSelection() && side != 0 && !releasePending) {
			edgeScrollPosted = true
			web.postOnAnimation(edgeScroll)
		}
	}

	private fun stopDragFeedback() {
		dismissMagnifier()
		web.removeCallbacks(edgeScroll)
		edgeScrollPosted = false
	}
	val active: Boolean get() = pending || selection != null
	val dragging: Boolean get() = side != 0 || releasePending

	fun begin(rawX: Float, rawY: Float): Boolean {
		if (active) clear()
		if (!web.isShown || !web.hasStablePosition || web.width <= 0 ||
			web.scaleX != 1f || web.scaleY != 1f || web.supportsTextDecorations != true) return false
		val point = local(rawX, rawY)
		if (point.x !in 0f..web.width.toFloat() || point.y !in 0f..web.height.toFloat()) return false
		web.prepareManagedSelection()
		val ticket = ++id
		pending = true
		side = END
		visualSide = END
		grabOffset = Drag(0f, 0f)
		initialFinger = point
		biasX = 0f
		biasY = 0f
		dragQueries = 0
		coalesced = 0
		startedAt = android.os.SystemClock.uptimeMillis()
		web.managedSelectionQuery("begin", ticket, END, point.x, point.y) { value ->
			if (ticket != id || !pending) return@managedSelectionQuery
			pending = false
			if (!accept(value)) {
				clear()
				return@managedSelectionQuery
			}
			breadcrumb("HtmlReader") { "managed selection start chapter=${selection?.chapter} elapsedMs=${android.os.SystemClock.uptimeMillis()-startedAt}" }
			if (queued != null) drain() else if (releasePending || side == 0) finishDrag()
			else if (initialFinger != null) showActions()
			scheduleEdgeScroll()
		}
		return true
	}

	private fun local(rawX: Float, rawY: Float): Drag {
		web.getLocationOnScreen(origin)
		return Drag(rawX-origin[0], rawY-origin[1])
	}

	private fun centre(h: Handle, end: Boolean): Centre {
		// Android anchors start/end handles at 3/4 and 1/4 of their width.
		val offset = if (end != h.rtl) radius / 2 else -radius / 2
		val x = (h.x + offset).coerceIn(radius, (web.width - radius).coerceAtLeast(radius))
		val y = if (h.bottom + handle.intrinsicHeight <= web.height) h.bottom + radius else h.top - radius
		return Centre(x, y.coerceIn(radius, (web.height - radius).coerceAtLeast(radius)), h)
	}
	private fun visible(h: Handle) = h.bottom >= 0f && h.top <= web.height && h.x >= -radius && h.x <= web.width+radius

	private fun hit(point: Drag): Int {
		val g = geometry ?: return 0
		val candidates = listOf(START to centre(g.start,false), END to centre(g.end,true))
		return candidates.filter { visible(it.second.anchor) }.map { (side,c) ->
			side to minOf(hypot(point.x-c.x,point.y-c.y), hypot(point.x-c.anchor.x,point.y-c.anchor.bottom)+radius)
		}.filter { it.second <= reach }.minByOrNull { it.second }?.first ?: 0
	}

	/** Screen-space dispatch runs before the reader's tap/zoom gestures. */
	fun onTouch(event: MotionEvent): Boolean {
		if (!active && !dragging) return false
		when(event.actionMasked) {
			MotionEvent.ACTION_DOWN -> {
				if (!active || pending) return false
				if (releasePending) return true
				val point = local(event.rawX,event.rawY)
				val handle = hit(point)
				if (handle == 0) return false
				val g = geometry ?: return false
				val c = if (handle == START) centre(g.start,false) else centre(g.end,true)
				side = handle
				visualSide = handle
				grabOffset = Drag(point.x - c.x, point.y - c.y)
				dragPointer = event.getPointerId(0)
				initialFinger = null
				releasePending = false
				// Keep the finger-to-glyph offset constant, rather than jumping
				// to the line beneath a handle drawn below its character.
				biasX = point.x-c.anchor.x
				biasY = point.y-(c.anchor.top+c.anchor.bottom)/2f
				showMagnifier(point)
				mode?.hide(3000L)
				web.parent?.requestDisallowInterceptTouchEvent(true)
				return true
			}
			MotionEvent.ACTION_MOVE -> {
				if (side == 0) return false
				if (releasePending) return true
				if (dragPointer >= 0 && event.findPointerIndex(dragPointer) != 0) return true
				val point = local(event.rawX,event.rawY)
				initialFinger?.let {
					if (hypot(point.x-it.x,point.y-it.y) < ViewConfiguration.get(web.context).scaledTouchSlop) return true
					initialFinger = null
					mode?.hide(3000L)
				}
				if (queued != null || inFlight) coalesced++
				lastFinger = point
				showMagnifier(point)
				invalidateSelf()
				queued = Drag(point.x-biasX,point.y-biasY)
				drain()
				scheduleEdgeScroll()
				return true
			}
			MotionEvent.ACTION_POINTER_DOWN -> return side != 0
			MotionEvent.ACTION_POINTER_UP -> {
				if (side == 0) return false
				if (dragPointer == event.getPointerId(event.actionIndex)) {
					releasePending = true
					stopDragFeedback()
					dragPointer = -1
					if (!pending && !inFlight && queued == null) finishDrag() else drain()
				}
				return true
			}
			MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
				if (side == 0 && !releasePending) return false
				if (event.actionMasked == MotionEvent.ACTION_UP && lastFinger != null && !releasePending) {
					val point = local(event.rawX,event.rawY)
					if (point != lastFinger) queued = Drag(point.x - biasX, point.y - biasY)
				}
				releasePending = true
				stopDragFeedback()
				initialFinger = null
				dragPointer = -1
				if (event.actionMasked == MotionEvent.ACTION_CANCEL) queued = null
				if (!pending && !inFlight && queued == null) finishDrag() else drain()
				return true
			}
		}
		return side != 0
	}

	private fun drain() {
		if (pending || inFlight || side == 0 || selection == null) return
		val point = queued ?: run { if (releasePending) finishDrag(); return }
		queued = null
		inFlight = true
		val ticket = id
		val handle = side
		dragQueries++
		web.managedSelectionQuery("drag",ticket,handle,point.x,point.y) { value ->
			if (ticket != id) return@managedSelectionQuery
			inFlight = false
			if (value != null) accept(value)
			// At the edge the content can scroll while the finger stays still.
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && magnifier != null) {
				web.removeCallbacks(refreshMagnifier)
				web.postOnAnimation(refreshMagnifier)
			}
			if (queued != null) drain() else if (releasePending) finishDrag()
		}
	}

	private fun finishDrag() {
		if (pending || inFlight || selection == null) return
		side = 0
		lastFinger = null
		invalidateSelf()
		stopDragFeedback()
		releasePending = false
		initialFinger = null
		dragPointer = -1
		web.parent?.requestDisallowInterceptTouchEvent(false)
		val ticket = id
		inFlight = true
		web.managedSelectionQuery("end",ticket,0,0f,0f) { value ->
			if (ticket != id) return@managedSelectionQuery
			inFlight = false
			if (value != null) accept(value)
			breadcrumb("HtmlReader") { "managed selection drag chapter=${selection?.chapter} queries=$dragQueries coalesced=$coalesced" }
			showActions()
		}
	}

	fun viewportChanged() {
		if (!active || pending || inFlight || dragging) return
		val ticket = id
		inFlight = true
		web.managedSelectionQuery("state",ticket,0,0f,0f) { value ->
			if (ticket != id) return@managedSelectionQuery
			inFlight = false
			if (!accept(value)) clear()
			else {
				mode?.invalidateContentRect()
				if (queued != null) drain() else if (releasePending) finishDrag()
			}
		}
	}

	private fun accept(value: JSONObject?): Boolean {
		if (value == null) return false
		val selected = web.managedSelectionValue(value) ?: return false
		val width = value.optDouble("viewportWidth",0.0)
		if (width <= 0 || !width.isFinite()) return false
		val scale = (web.width/width).toFloat()
		val handles = value.optJSONObject("handles") ?: return false
		fun read(name: String): Handle? {
			val h = handles.optJSONObject(name) ?: return null
			val x = (h.optDouble("x")*scale).toFloat()
			val top = (h.optDouble("top")*scale).toFloat()
			val bottom = (h.optDouble("bottom")*scale).toFloat()
			if (!x.isFinite() || !top.isFinite() || !bottom.isFinite()) return null
			return Handle(x,top,bottom,h.optBoolean("rtl"))
		}
		val start = read("start") ?: return false
		val end = read("end") ?: return false
		val area = value.optJSONObject("bounds") ?: return false
		val bounds = RectF((area.optDouble("left")*scale).toFloat(),(area.optDouble("top")*scale).toFloat(),
			(area.optDouble("right")*scale).toFloat(),(area.optDouble("bottom")*scale).toFloat())
		if (!bounds.left.isFinite() || !bounds.right.isFinite() || !bounds.top.isFinite() || !bounds.bottom.isFinite()) return false
		scrollLower = (value.optDouble("scrollMin",0.0)*scale).toInt().coerceAtLeast(0)
		scrollUpper = (value.optDouble("scrollMax",0.0)*scale).toInt().coerceAtLeast(scrollLower)
		selection = selected
		geometry = Geometry(start,end,bounds)
		val movingSide = value.optInt("movingSide")
		if (movingSide == START || movingSide == END) visualSide = movingSide
		val parent = web.parent as? View ?: return false
		if (host !== parent) {
			host?.overlay?.remove(this)
			host = parent
			parent.overlay.add(this)
		}
		setBounds(0,0,parent.width,parent.height)
		invalidateSelf()
		return true
	}

	override fun draw(canvas: Canvas) {
		val g = geometry ?: return
		val parent = host ?: return
		web.getLocationOnScreen(origin)
		parent.getLocationOnScreen(parentOrigin)
		val saved = canvas.save()
		canvas.translate((origin[0]-parentOrigin[0]).toFloat(),(origin[1]-parentOrigin[1]).toFloat())
		canvas.clipRect(0f,0f,web.width.toFloat(),web.height.toFloat())
		for ((h,end) in listOf(g.start to false,g.end to true)) {
			val endpoint = if (end) END else START
			val finger = if (endpoint == visualSide) lastFinger else null
			if (finger == null && !visible(h)) continue
			val c = if (finger == null) centre(h,end) else Centre(finger.x - grabOffset.x, finger.y - grabOffset.y, h)
			val left = (c.x - radius).roundToInt()
			val top = (c.y - radius).roundToInt()
			handle.setBounds(left, top, left + handle.intrinsicWidth, top + handle.intrinsicHeight)
			handle.draw(canvas)
		}
		canvas.restoreToCount(saved)
	}
	override fun setAlpha(alpha: Int) { handle.alpha = alpha }
	override fun setColorFilter(colorFilter: ColorFilter?) { handle.colorFilter = colorFilter }
	@Suppress("DEPRECATION")
	override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

	private fun showActions() {
		if (selection == null || releasePending || side != 0 && initialFinger == null) return
		val existing = mode
		if (existing != null) {
			existing.invalidate()
			existing.invalidateContentRect()
			existing.hide(0L)
		} else {
			mode = web.startManagedActionMode(callback)
			if (mode == null) clear()
		}
	}

	private val callback = object : ActionMode.Callback2() {
		override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
			menu.add(Menu.NONE,android.R.id.copy,0,android.R.string.copy).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
			menu.add(Menu.NONE,R.id.action_share,1,R.string.share)
			menu.add(Menu.NONE,android.R.id.selectAll,2,android.R.string.selectAll)
			menu.add(Menu.NONE,PublisherHtmlView.TEXT_DICTIONARY,3,R.string.dictionary).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
			menu.add(Menu.NONE,PublisherHtmlView.TEXT_HIGHLIGHT,4,R.string.highlight).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
			menu.add(Menu.NONE,PublisherHtmlView.TEXT_REMOVE_HIGHLIGHT,5,R.string.remove_highlight_action).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
			return true
		}
		override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
			val available = selection?.let { web.availableTextActions?.invoke(it) }.orEmpty()
			for (id in listOf(PublisherHtmlView.TEXT_DICTIONARY,PublisherHtmlView.TEXT_HIGHLIGHT,PublisherHtmlView.TEXT_REMOVE_HIGHLIGHT))
				menu.findItem(id)?.isVisible = id in available
			return true
		}
		override fun onActionItemClicked(mode: ActionMode,item: MenuItem): Boolean {
			val selected = selection ?: return false
			when(item.itemId) {
				android.R.id.copy -> {
					web.context.copyToClipboard(web.context.getString(R.string.app_name),selected.text)
					Toast.makeText(web.context,R.string.copied_to_clipboard,Toast.LENGTH_SHORT).show()
				}
				R.id.action_share -> web.context.startActivity(Intent.createChooser(
					Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,selected.text),null))
				android.R.id.selectAll -> {
					if (inFlight) return true
					val ticket = id
					inFlight = true
					web.managedSelectionQuery("all",ticket,0,0f,0f) { value ->
						if (ticket != id) return@managedSelectionQuery
						inFlight = false
						if (accept(value)) showActions()
					}
					return true
				}
				PublisherHtmlView.TEXT_DICTIONARY,PublisherHtmlView.TEXT_HIGHLIGHT,PublisherHtmlView.TEXT_REMOVE_HIGHLIGHT ->
					web.onTextAction?.invoke(item.itemId,selected)
				else -> return false
			}
			clear()
			return true
		}
		override fun onDestroyActionMode(mode: ActionMode) {
			if (this@PublisherManagedSelection.mode === mode) this@PublisherManagedSelection.mode = null
			if (!ending) clear()
		}
		override fun onGetContentRect(mode: ActionMode,view: View,outRect: Rect) {
			val area = geometry?.area ?: return
			val clipped = RectF(area)
			if (!clipped.intersect(0f,0f,web.width.toFloat(),web.height.toFloat())) {
				outRect.set(0,0,web.width,1)
			} else clipped.roundOut(outRect)
		}
	}

	fun clear(): Boolean {
		if (!active && !dragging && mode == null) return false
		val previous = id++
		ending = true
		lastFinger = null
		stopDragFeedback()
		pending = false
		inFlight = false
		side = 0
		queued = null
		releasePending = false
		initialFinger = null
		dragPointer = -1
		selection = null
		geometry = null
		host?.overlay?.remove(this)
		host = null
		val old = mode
		mode = null
		old?.finish()
		web.clearManagedSelection(previous)
		web.parent?.requestDisallowInterceptTouchEvent(false)
		ending = false
		return true
	}

	private companion object {
		const val START = 1
		const val END = 2
	}
}
