package org.koitharu.kotatsu.reader.ui.pager

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.activity.OnBackPressedCallback
import androidx.core.animation.doOnEnd
import androidx.core.graphics.withSave
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.ancestors
import androidx.core.view.descendants
import androidx.core.view.isVisible
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.ReaderMode
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.databinding.ViewGuidedReadingBinding
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.reader.ui.pager.webtoon.WebtoonImageView
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

private val LTR_TAGS = setOf("manhwa", "manhua", "webtoon", "webtoons", "comic", "comics", "western", "манхва", "маньхуа", "комикс", "комиксы")

/** A temporary close-up. The pager, scroll position and the user's own zoom never move. */
internal class SpeechBubbleZoom(private val root: ViewGroup, private val reader: ViewGroup) : OnBackPressedCallback(false) {
	private var animation: ValueAnimator? = null
	private val net by lazy { root.resources.openRawResource(R.raw.bubble_net).use(::BubbleNet) }

	override fun handleOnBackPressed() {
		dismiss()
	}

	fun dismiss(animate: Boolean = true) {
		val motion = animation ?: return
		// Detached: it shrinks back on its own while the next close-up opens.
		animation = null
		val wasOpen = isEnabled
		isEnabled = false
		if (animate && wasOpen) motion.reverse() else motion.end()
	}

	private fun pages() = reader.descendants.filterIsInstance<SubsamplingScaleImageView>()
		.filter { it.isShown && it.isReady && it.getTag(R.id.tag_pdf_layer) == null }
		.mapNotNull { it.visiblePage() }.toList()

	private fun room(): RectF? {
		val insets = ViewCompat.getRootWindowInsets(root)?.getInsets(
			WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
		) ?: return null
		val margin = 12 * root.resources.displayMetrics.density
		return RectF(
			insets.left.toFloat(), insets.top.toFloat(),
			(root.width - insets.right).toFloat(), (root.height - insets.bottom).toFloat(),
		).apply { inset(margin, margin) }
	}

	private fun List<Page>.sample(patch: RectF, scale: Float, w: Int, h: Int): IntArray? {
		val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
		return try {
			draw(Canvas(bitmap), patch, scale, unfiltered = true)
			IntArray(w * h).also { bitmap.getPixels(it, 0, w, 0, 0, w, h) }
		} catch (_: IllegalArgumentException) {
			// Hardware-only tiles cannot be sampled with a software canvas.
			null
		} finally {
			bitmap.recycle()
		}
	}

	/** Reduces a page (or a two-page spread) to the size the bubble scan expects. */
	private fun RectF.pageScale() = minOf(2f, (if (width() > height()) 1200f else 760f) / width(), 1620f / height())

	private class Stop(val sources: List<Page>, val target: Target)

	/** Steps through speech bubbles on the visible page(s) using the floating pill. */
	inner class Guide(
		private val dock: ViewGuidedReadingBinding,
		private val scope: CoroutineScope,
		private val size: () -> Int,
		private val turn: (Int) -> Unit,
	) : ViewTreeObserver.OnPreDrawListener {
		private val worker = Dispatchers.Default.limitedParallelism(1)
		private var job: Job? = null
		private var turnLock: Job? = null
		private var visible = emptyList<Page>()
		private var stops = emptyList<Stop>()
		private var index = 0
		// Set when the arrows turned the page: going back, the next "previous" starts from its last bubble.
		private var entering = 0
		private var enteredAt = 0L
		private var chapter: Long? = null
		private var mode: ReaderMode? = null
		private var tagRtl: Boolean? = null
		private var greyPages = 0
		private var colourPages = 0

		init {
			// Holding the number goes back to the whole page; a stray tap does nothing.
			dock.position.setOnLongClickListener {
				it.hapticFeedback(HapticEffect.BUBBLE_POP)
				overview()
				true
			}
			root.viewTreeObserver.addOnPreDrawListener(this)
			dock.root.isVisible = true
			updatePositionButton()
		}

		fun close() {
			root.viewTreeObserver.removeOnPreDrawListener(this)
			job?.cancel()
			turnLock?.cancel()
			turnLock = null
			dismiss(false)
			dock.root.isVisible = false
			dock.previous.isEnabled = true
			dock.previous.alpha = 1f
			dock.next.isEnabled = true
			dock.next.alpha = 1f
			dock.previous.setOnClickListener(null)
			dock.next.setOnClickListener(null)
			dock.position.setOnLongClickListener(null)
		}

		fun reset(id: Long?, readerMode: ReaderMode?, tags: Collection<MangaTag>?) {
			if (chapter != id) {
				greyPages = 0
				colourPages = 0
			}
			chapter = id
			mode = readerMode
			// Right-to-left pages move forward with the left arrow.
			val forward = if (readerMode == ReaderMode.REVERSED) -1 else 1
			dock.previous.setOnClickListener {
				it.hapticFeedback(HapticEffect.BUBBLE_POP)
				move(-forward)
			}
			dock.next.setOnClickListener {
				it.hapticFeedback(HapticEffect.BUBBLE_POP)
				move(forward)
			}
			dock.previous.contentDescription = root.resources.getString(if (forward < 0) R.string.guided_next else R.string.guided_previous)
			dock.next.contentDescription = root.resources.getString(if (forward < 0) R.string.guided_previous else R.string.guided_next)
			// Bubble order follows the comic, not the page-turn direction.
			val names = tags.orEmpty().mapTo(HashSet()) { it.title.trim().lowercase() }
			tagRtl = when {
				names.any { it in LTR_TAGS } -> false
				"manga" in names || "манга" in names -> true
				else -> null
			}
			visible = emptyList()
			job?.cancel()
			job = null
			turnLock?.cancel()
			turnLock = null
			stops = emptyList()
			overview()
			root.invalidate()
		}

		fun overview() {
			dismiss()
			index = 0
			updatePositionButton()
		}

		private fun isReady() = visible.isNotEmpty() && job?.isActive != true && turnLock?.isActive != true

		private fun updatePositionButton() {
			val ready = isReady()
			dock.position.text = root.resources.getString(
				R.string.guided_position,
				if (index in 1..stops.size) index.toString() else "–",
				if (!ready) "–" else stops.size.toString(),
			)
			dock.position.alpha = if (ready) 1f else 0.55f
			val arrowAlpha = if (ready) 1f else 0.38f
			dock.previous.isEnabled = ready
			dock.previous.alpha = arrowAlpha
			dock.next.isEnabled = ready
			dock.next.alpha = arrowAlpha
		}

		private fun move(delta: Int) {
			if (!isReady()) return
			val next = index + delta
			if (next == 0) return overview()
			if (next !in 1..stops.size) {
				entering = delta
				enteredAt = SystemClock.uptimeMillis()
				turnLock?.cancel()
				turnLock = scope.launch {
					delay(250)
					turnLock = null
					updatePositionButton()
				}
				overview()
				turn(delta)
				return
			}
			val stop = stops[next - 1]
			val page = stop.sources.first()
			val room = availableRoom() ?: return
			dismiss()
			if (enlarge(stop.sources, stop.target, page, page.image.getCenter(), room, size())) {
				index = next
				updatePositionButton()
			}
		}

		private fun availableRoom(): RectF? {
			val density = root.resources.displayMetrics.density
			return room()?.apply {
				val dockTop = dock.root.y
				if (dock.root.isVisible && dockTop > top + 120 * density) {
					bottom = minOf(bottom, dockTop - 8 * density)
				}
			}?.takeIf { it.height() > 0 }
		}

		override fun onPreDraw(): Boolean {
			val current = pages()
			if (current == visible) return true
			visible = current
			turnLock?.cancel()
			turnLock = null
			job?.cancel()
			job = null
			stops = emptyList()
			if (current.isEmpty()) {
				overview()
				return true
			}
			job = scope.launch {
				// Wait for page turns, pans and pinches to settle before reading the tiles.
				delay(160)
				val space = availableRoom() ?: return@launch
				val reversed = mode == ReaderMode.REVERSED
				val result = ArrayList<Stop>()
				for (page in current.sortedBy { if (reversed) -it.bounds.left else it.bounds.left }) {
					val sources = listOf(page)
					val patch = RectF(page.bounds)
					if (patch.width() < 50 || patch.height() < 30) continue
					val scale = patch.pageScale()
					val w = ceil(patch.width() * scale).toInt()
					val h = ceil(patch.height() * scale).toInt()
					val pixels = sources.sample(patch, scale, w, h) ?: continue
					// Black-and-white chapters are almost always manga; colour ones follow the page mode.
					val colourful = (pixels.indices step 31).count {
						val p = pixels[it]
						val r = p shr 16 and 255; val g = p shr 8 and 255; val b = p and 255
						maxOf(r, g, b) - minOf(r, g, b) > 48
					} * 31 > pixels.size / 100
					if (colourful) colourPages++ else greyPages++
					val order = if (tagRtl ?: (reversed || greyPages > colourPages)) BubbleOrder.RTL else BubbleOrder.LTR
					val hits = withContext(worker) {
						GuidedPage(pixels, w, h, page.width * scale, page.isSpread)
							.scan(net, order, { Target(patch, it, scale).fit(space) >= 1.1f }) { ensureActive() }
					}
					for (hit in hits) {
						val target = Target(patch, hit.bubble, scale)
						if (target.fit(space) >= 1.1f) result.add(Stop(sources, target))
					}
				}
				stops = result
				job = null
				val entered = entering.takeIf { SystemClock.uptimeMillis() - enteredAt < 3000 && stops.isNotEmpty() } ?: 0
				entering = 0
				overview()
				if (entered < 0) {
					index = stops.size + 1
				}
			}
			overview()
			return true
		}
	}

	suspend fun show(rawX: Float, rawY: Float, showAt: Long, size: Int): Boolean {
		val pages = pages()
		val page = pages.firstOrNull { it.bounds.contains(rawX, rawY) } ?: return false
		val center = page.image.getCenter()
		// A webtoon balloon can straddle two image files. A two-page spread cannot.
		val sources = if (page.image is WebtoonImageView) pages else listOf(page)
		val viewport = RectF(page.bounds)
		for (source in sources) viewport.union(source.bounds)
		if (viewport.width() < 50) return false
		val density = root.resources.displayMetrics.density
		val room = room() ?: return false

		var clipped = false
		var hasInk = false
		var retryDetail = false
		suspend fun sample(
			radiusFraction: Float, resolution: Float, wide: Boolean = false, padEdges: Boolean = false,
			centerX: Float = rawX, centerY: Float = rawY,
		): Target? {
			val radius = viewport.width() * radiusFraction
			val scale = minOf(resolution / viewport.width(), 2f)
			// Anchor sampling to the page. Shifting the grid with the tap can erase a
			// narrow join on one tap and leave it intact on the next.
			val left = viewport.left + floor((centerX - radius - viewport.left) * scale) / scale
			val top = viewport.top + floor((centerY - radius - viewport.top) * scale) / scale
			val patch = RectF(left, top, centerX + radius, centerY + radius)
			// Leave a transparent pixel beyond the page. A balloon ending there is
			// complete, so we can keep the fine lettering from the first sample.
			val pad = if (padEdges) 1f / scale else 0f
			patch.intersect(viewport.left - pad, viewport.top - pad, viewport.right + pad, viewport.bottom + pad)
			val w = ceil(patch.width() * scale).toInt()
			val h = ceil(patch.height() * scale).toInt()
			val pixels = sources.sample(patch, scale, w, h) ?: return null
			val tapRadius = (24 * density * scale).roundToInt()
			val detector = SpeechBubbleDetector(pixels, w, h)
			detector.pageBounds = BubbleBounds(
				((viewport.left - patch.left) * scale).roundToInt(), ((viewport.top - patch.top) * scale).roundToInt(),
				((viewport.right - patch.left) * scale).roundToInt(), ((viewport.bottom - patch.top) * scale).roundToInt(),
			)
			val result = withContext(Dispatchers.Default) {
				val x = ((rawX - patch.left) * scale).toInt()
				val y = ((rawY - patch.top) * scale).toInt()
				detector.find(x, y, wide, tapRadius) { box ->
					bubbleZoomFactor(box.width / scale, box.height / scale, room.width(), room.height()) >= 1.1f
				}
			}
			clipped = detector.clipped
			hasInk = detector.hasInk
			retryDetail = detector.retryDetail
			return result?.let { Target(patch, it, scale) }
		}

		suspend fun detected(): Target? {
			val first = sample(0.33f, 760f, padEdges = true)
			val found = first ?: when {
				clipped -> sample(0.71f, 450f, wide = true)
				retryDetail -> sample(0.25f, 1240f)
				hasInk -> sample(0.19f, 1240f)
				else -> null
			} ?: return null
			// Centre the retry on the balloon so a hold near one end can still
			// include the other. Small, complete first hits already have room.
			val box = found.bubble.bounds
			return if (first == null || clipped || retryDetail ||
				maxOf(box.width, box.height) >= viewport.width() * found.scale * 0.33f
			) {
				sample(
					0.42f, 760f, padEdges = true,
					centerX = found.patch.left + (box.left + box.right) / (2 * found.scale),
					centerY = found.patch.top + (box.top + box.bottom) / (2 * found.scale),
				)?.takeIf { it.bubble.bodies >= found.bubble.bodies && it.fit(room) >= 1.1f } ?: found
			} else found
		}

		val scale = viewport.pageScale()
		class Look(val part: GuidedPage, val spots: List<BubbleHit>, val patch: RectF, val held: Target?) {
			/** Whether something with these bounds may go on beyond the area we looked at. */
			fun cuts(box: RectF) = patch.left > viewport.left && box.left <= patch.left + 6 / scale ||
				patch.top > viewport.top && box.top <= patch.top + 6 / scale ||
				patch.right < viewport.right && box.right >= patch.right - 6 / scale ||
				patch.bottom < viewport.bottom && box.bottom >= patch.bottom - 6 / scale

			fun agrees(target: Target): Boolean {
				val box = target.box()
				val frame = GuidedBubble(target.bubble)
				val bounds = BubbleBounds(
					((box.left - patch.left) * scale).toInt(), ((box.top - patch.top) * scale).toInt(),
					((box.right - patch.left) * scale).toInt(), ((box.bottom - patch.top) * scale).toInt(),
				)
				return part.agrees(net, spots, bounds) { x, y ->
					frame.includes(
						((patch.left + x / scale - target.patch.left) * target.scale).toInt(),
						((patch.top + y / scale - target.patch.top) * target.scale).toInt(),
					)
				}
			}
		}
		fun around(x: Float, y: Float, radiusFraction: Float): RectF {
			val radius = viewport.width() * radiusFraction
			return RectF(x - radius, y - radius, x + radius, y + radius)
		}
		suspend fun lookAt(patch: RectF): Look? {
			if (!patch.intersect(viewport)) return null
			val w = ceil(patch.width() * scale).toInt()
			val h = ceil(patch.height() * scale).toInt()
			val pixels = sources.sample(patch, scale, w, h) ?: return null
			return withContext(Dispatchers.Default) {
				val part = GuidedPage(pixels, w, h, page.width * scale, page.isSpread)
				val spots = part.suggest(net) { ensureActive() }
				val x = ((rawX - patch.left) * scale).toInt()
				val y = ((rawY - patch.top) * scale).toInt()
				Look(part, spots, patch, part.at(net, spots, x, y, (12 * density * scale).roundToInt())?.let { Target(patch, it, scale) })
			}
		}

		// The network knows which balloon is held; the detector draws a finer outline and keeps joined balloons
		// together. When they disagree the network is right, and the detector still helps where it sees nothing.
		val target = coroutineScope {
			val detector = async { detected() }
			var look = lookAt(around(rawX, rawY, 0.3f))
			val fine = detector.await()
			for (wider in 0..1) {
				val box = look?.held?.box()
				// Whatever does not fit in the area gets a second look, centred on it. Looking at everything is slow.
				val area = when {
					box == null -> if (wider == 0 && fine == null) around(rawX, rawY, 0.5f) else break
					look.cuts(box) -> if (wider == 0) around(box.centerX(), box.centerY(), 0.5f) else RectF(viewport)
					fine != null && look.cuts(fine.box()) -> fine.box().apply { union(look.patch); inset(-8 / scale, -8 / scale) }
					else -> break
				}
				look = lookAt(area)?.takeIf { it.held != null } ?: look
			}
			val held = look?.held ?: return@coroutineScope fine
			val useFine = fine != null && (held.fit(room) < 1.1f || withContext(Dispatchers.Default) { look.agrees(fine) })
			if (useFine) fine else held
		} ?: return false
		// Count detection time toward the hold. A slow result can open immediately.
		delay(showAt - SystemClock.uptimeMillis())
		return page.image.isShown && page.image.getCenter() == center && page.image.visiblePage() == page &&
			enlarge(sources, target, page, center, room, size)
	}

	private class Target(val patch: RectF, val bubble: DetectedBubble, val scale: Float) {
		fun fit(room: RectF, bubble: DetectedBubble = this.bubble) = bubbleZoomFactor(
			bubble.bounds.width / scale, bubble.bounds.height / scale,
			room.width(), room.height(), bubble.joined,
		)

		fun box(bubble: DetectedBubble = this.bubble) = with(bubble.bounds) {
			RectF(patch.left + left / scale, patch.top + top / scale, patch.left + right / scale, patch.top + bottom / scale)
		}
	}

	private fun enlarge(pages: List<Page>, target: Target, page: Page, center: PointF?, room: RectF, size: Int): Boolean {
		val density = root.resources.displayMetrics.density
		// If the page is already zoomed in too far to enlarge both, keep the held one usable.
		var bubble = target.bubble
		var zoom = target.fit(room)
		if (zoom < 1.1f) {
			bubble = bubble.single ?: return false
			zoom = target.fit(room, bubble)
			if (zoom < 1.1f) return false
		}
		zoom = adjustBubbleZoom(zoom, size)
		val crop = target.box(bubble)
		if (!crop.intersect(target.patch)) return false
		val location = IntArray(2)
		root.getLocationOnScreen(location)
		val cx = crop.centerX() - location[0]
		val cy = crop.centerY() - location[1]
		val w = crop.width() * zoom
		val h = crop.height() * zoom
		val x = (cx - w / 2).coerceIn(room.left, maxOf(room.left, room.right - w)).roundToInt()
		val y = (cy - h / 2).coerceIn(room.top, maxOf(room.top, room.bottom - h)).roundToInt()
		val path = bubble.toPath(zoom / target.scale)
		// Clamping near an edge can leave part of the original visible. Blank only
		// that bubble with its own paper colour, underneath the moving close-up.
		val paper = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			color = bubble.paperColor
			colorFilter = page.image.colorFilter
			style = Paint.Style.FILL_AND_STROKE
			strokeJoin = Paint.Join.ROUND
			strokeWidth = 3 * density * zoom
		}
		dismiss()
		val cover = object : View(root.context) {
			override fun onDraw(canvas: Canvas) {
				canvas.translate(crop.left - location[0], crop.top - location[1])
				canvas.scale(1f / zoom, 1f / zoom)
				canvas.drawPath(path, paper)
			}
		}.also {
			it.layout(0, 0, root.width, root.height)
			root.overlay.add(it)
		}
		val view = object : View(root.context) {
			override fun onDraw(canvas: Canvas) {
				canvas.clipPath(path)
				pages.draw(canvas, crop, zoom)
			}
		}
		view.layout(x, y, x + ceil(w).toInt(), y + ceil(h).toInt())
		root.overlay.add(view)
		val motion = ValueAnimator.ofFloat(0f, 1f)
		val positionCheck = ViewTreeObserver.OnPreDrawListener {
			// If the page moves, there is no longer a valid position to return to.
			if (!page.image.isShown || page.image.getCenter() != center || page.image.visiblePage() != page) {
				if (motion === animation) dismiss(animate = false) else motion.end()
			}
			true
		}
		root.viewTreeObserver.addOnPreDrawListener(positionCheck)
		isEnabled = true
		animation = motion
		motion.duration = 150
		motion.addUpdateListener {
			val remaining = 1f - it.animatedFraction
			view.scaleX = 1f - remaining * (1f - 1f / zoom)
			view.scaleY = view.scaleX
			view.translationX = (cx - x - w / 2) * remaining
			view.translationY = (cy - y - h / 2) * remaining
		}
		motion.doOnEnd {
			if (motion !== animation) {
				root.viewTreeObserver.removeOnPreDrawListener(positionCheck)
				root.overlay.remove(view)
				root.overlay.remove(cover)
			}
		}
		motion.start()
		return true
	}

	// Smooth the steps of the pixel boundary with short curves in display coordinates.
	private fun DetectedBubble.toPath(scale: Float) = Path().apply {
		val stride = 4
		// Average five neighbouring samples around the closed contour. Keep
		// sharp corners and tail tips if averaging would move them a pixel.
		fun smooth(i: Int, origin: Int): Float {
			val center = points[i]
			val n = points.size
			val delta = points[(i + n - 8) % n] + points[(i + n - 4) % n] +
				points[(i + 4) % n] + points[(i + 8) % n] - 4 * center
			val shift = if (delta in -4..4) delta / 5f else 0f
			return (center - origin + shift) * scale
		}
		val last = (points.size - 2) / stride * stride
		var x = smooth(0, bounds.left)
		var y = smooth(1, bounds.top)
		moveTo((smooth(last, bounds.left) + x) / 2, (smooth(last + 1, bounds.top) + y) / 2)
		for (i in 0..last step stride) {
			val next = if (i == last) 0 else i + stride
			val nx = smooth(next, bounds.left)
			val ny = smooth(next + 1, bounds.top)
			quadTo(x, y, (x + nx) / 2, (y + ny) / 2)
			x = nx
			y = ny
		}
		close()
	}

	private data class Page(
		val image: SubsamplingScaleImageView, val bounds: RectF, val left: Int, val top: Int, val scale: Float,
		// The whole page, also when only a part of it is on screen.
		val width: Float, val isSpread: Boolean,
	)

	private fun SubsamplingScaleImageView.visiblePage(): Page? {
		val visible = Rect()
		if (!getGlobalVisibleRect(visible)) return null
		val location = IntArray(2)
		rootView.getLocationOnScreen(location)
		visible.offset(location[0], location[1])
		getLocationOnScreen(location)
		var factor = 1f
		for (parent in ancestors) if (parent is View) factor *= parent.scaleX
		val origin = sourceToViewCoord(0f, 0f) ?: return null
		val rotated = orientation == SubsamplingScaleImageView.ORIENTATION_90 ||
			orientation == SubsamplingScaleImageView.ORIENTATION_270
		val left = location[0] + origin.x * factor
		val top = location[1] + origin.y * factor
		val bounds = RectF(
			left, top, left + scale * factor * (if (rotated) sHeight else sWidth),
			top + scale * factor * (if (rotated) sWidth else sHeight),
		)
		val width = bounds.width()
		val isSpread = width > bounds.height()
		if (!bounds.intersect(RectF(visible))) return null
		return Page(this, bounds, location[0], location[1], factor, width, isSpread)
	}

	private fun List<Page>.draw(canvas: Canvas, crop: RectF, zoom: Float, unfiltered: Boolean = false) {
		canvas.scale(zoom, zoom)
		canvas.translate(-crop.left, -crop.top)
		for (page in this) {
			if (!RectF.intersects(crop, page.bounds)) continue
			canvas.withSave {
				clipRect(page.bounds)
				translate(page.left.toFloat(), page.top.toFloat())
				scale(page.scale, page.scale)
				// Sample the original ink even when the reader dims or inverts the page.
				val filter = page.image.colorFilter
				if (unfiltered && filter != null) {
					page.image.colorFilter = null
					try {
						page.image.draw(this)
					} finally {
						page.image.colorFilter = filter
					}
				} else {
					page.image.draw(this)
				}
			}
		}
	}
}
