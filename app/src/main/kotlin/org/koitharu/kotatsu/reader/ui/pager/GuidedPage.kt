package org.koitharu.kotatsu.reader.ui.pager

import java.util.IdentityHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal enum class BubbleOrder { LTR, RTL }

/** One stop on a page, outlined in page coordinates. */
internal class GuidedBubble(val bubble: DetectedBubble) {
	val bounds get() = bubble.bounds
	val cx = (bounds.left + bounds.right) / 2
	val cy = (bounds.top + bounds.bottom) / 2

	fun includes(px: Int, py: Int): Boolean {
		if (px !in bounds.left..bounds.right || py !in bounds.top..bounds.bottom) return false
		val p = bubble.points
		var previousY = p.last()
		var inside = false
		for (i in p.indices step 2) {
			if ((p[i + 1] > py) != (previousY > py) && p[i] > px) inside = !inside
			previousY = p[i + 1]
		}
		return inside
	}

	/** Whether most of [other] lies inside this outline. */
	fun holds(other: GuidedBubble): Boolean {
		var own = 0; var shared = 0
		for (i in 1..9) for (j in 1..9) {
			val x = other.bounds.left + other.bounds.width * j / 10; val y = other.bounds.top + other.bounds.height * i / 10
			if (other.includes(x, y)) { own++; if (includes(x, y)) shared++ }
		}
		return shared * 2 > own
	}
}

/**
 * Finds the bubbles of one page with [BubbleNet], traces their printed outlines and puts them in reading order
 * by following the panel gutters. [pageWidth] is the width the whole page would have when only a part of it is given.
 */
internal class GuidedPage(
	private val original: IntArray, private val width: Int, private val height: Int,
	pageWidth: Float = width.toFloat(), isSpread: Boolean = width > height,
) {
	// The network was trained on single pages this wide, so a spread gets twice the width.
	private val shrink = max(1f, pageWidth / (if (isSpread) 2 * BubbleNet.PAGE_WIDTH else BubbleNet.PAGE_WIDTH))
	private val looked = IdentityHashMap<BubbleHit, BubbleHit?>()
	private val pixels = IntArray(original.size) { luma(original[it]) }
	private val labels = IntArray(pixels.size)
	private val queue = IntArray((width + 2) * (height + 2))
	private var paperWhite = 225
	private var gutterTone = -1

	private fun luma(c: Int) = ((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10

	private fun colorDist(a: Int, b: Int) = maxOf(
		abs((a shr 16 and 255) - (b shr 16 and 255)), abs((a shr 8 and 255) - (b shr 8 and 255)), abs((a and 255) - (b and 255)),
	)

	/** [fits] tells whether joined balloons are still worth enlarging together. */
	fun scan(net: BubbleNet, order: BubbleOrder, fits: (DetectedBubble) -> Boolean = { true }, checkActive: () -> Unit = {}): List<GuidedBubble> {
		val spots = suggest(net, checkActive)
		val single = frames(confirm(net, spots), order)
		val groups = ArrayList<Pair<GuidedBubble, List<GuidedBubble>>>()
		for (stop in single) {
			val near = cluster(stop, single)
			if (near.size == 1 || groups.any { it.second.containsAll(near) }) continue
			checkActive()
			val group = GuidedBubble(held(stop, near)?.takeIf(fits) ?: continue)
			val members = near.filter { group.holds(it) }
			if (members.size > 1 && agrees(net, spots, group.bounds) { x, y -> group.includes(x.toInt(), y.toInt()) }) groups += group to members
		}
		// The place of the first balloon is the place of the group. Every balloon stays, in one group at most.
		val stops = single.toMutableList()
		for ((group, members) in groups.sortedByDescending { it.second.size }) if (stops.containsAll(members)) {
			stops[stops.indexOf(members[0])] = group
			stops.removeAll(members)
		}
		return stops
	}

	/** [stop] and every balloon close enough to be joined to it, directly or through others. */
	private fun cluster(stop: GuidedBubble, all: List<GuidedBubble>): List<GuidedBubble> {
		var near = listOf(stop)
		while (true) {
			val more = all.filter { b ->
				near.any {
					b.bounds.left <= it.bounds.right + REACH && b.bounds.right >= it.bounds.left - REACH &&
						b.bounds.top <= it.bounds.bottom + REACH && b.bounds.bottom >= it.bounds.top - REACH
				}
			}
			if (more.size == near.size) return near
			near = more
		}
	}

	/** What holding [stop] would pop out: the same detector, on the area its neighbours take up. */
	private fun held(stop: GuidedBubble, near: List<GuidedBubble>): DetectedBubble? {
		val area = near.map { it.bounds }.reduce { a, b -> a.union(b) }
		// One transparent pixel beyond the page: a balloon ending there is complete.
		val left = max(-1, area.left - MARGIN); val top = max(-1, area.top - MARGIN)
		val w = min(width + 1, area.right + MARGIN) - left; val h = min(height + 1, area.bottom + MARGIN) - top
		val part = IntArray(w * h) {
			val x = left + it % w; val y = top + it / w
			if (x in 0 until width && y in 0 until height) original[y * width + x] else 0
		}
		val detector = SpeechBubbleDetector(part, w, h)
		detector.pageBounds = BubbleBounds(-left, -top, width - left, height - top)
		return detector.find(stop.cx - left, stop.cy - top, tapRadius = TAP)?.moved(left, top)
	}

	private fun DetectedBubble.moved(x: Int, y: Int): DetectedBubble = DetectedBubble(
		BubbleBounds(bounds.left + x, bounds.top + y, bounds.right + x, bounds.bottom + y),
		IntArray(points.size) { points[it] + if (it % 2 == 0) x else y }, paperColor, single?.moved(x, y), bodies,
	)

	internal fun frames(hits: List<BubbleHit>, order: BubbleOrder) = ordered(hits.indices.map { outline(hits[it], hits, it + 1) }, order)

	/** Places worth a closer look. */
	fun suggest(net: BubbleNet, checkActive: () -> Unit = {}): List<BubbleHit> {
		val w = (width / shrink).roundToInt(); val h = (height / shrink).roundToInt()
		return net.find(if (shrink > 1f) shrunk(w, h) else original, w, h, checkActive)
			.map { hit -> BubbleHit(FloatArray(4) { hit.box[it] * shrink }, FloatArray(4) { hit.text[it] * shrink }, hit.score) }
	}

	private fun confirm(net: BubbleNet, spots: List<BubbleHit>, threshold: Float = THRESHOLD): List<BubbleHit> {
		val new = spots.filter { it !in looked }
		net.look(new, original, width, height).forEachIndexed { i, hit -> looked[new[i]] = hit }
		return net.merge(spots.mapNotNull { looked[it] }, threshold)
	}

	private fun List<BubbleHit>.near(area: BubbleBounds) =
		filter { it.box[0] <= area.right && it.box[2] >= area.left && it.box[1] <= area.bottom && it.box[3] >= area.top }

	/** The balloon under a finger, or the nearest one within [slack] pixels. */
	fun at(net: BubbleNet, spots: List<BubbleHit>, x: Int, y: Int, slack: Int): DetectedBubble? {
		fun gap(b: FloatArray) = max(0f, max(b[0] - x, x - b[2])) + max(0f, max(b[1] - y, y - b[3]))
		return confirm(net, spots.near(BubbleBounds(x - slack, y - slack, x + slack, y + slack))).sortedBy { gap(it.box) }.firstNotNullOfOrNull { hit ->
			// Neighbours decide where a joined balloon ends.
			val by = hit.slack()
			val all = confirm(net, spots.near(BubbleBounds(hit.box[0].toInt() - by, hit.box[1].toInt() - by, hit.box[2].toInt() + by, hit.box[3].toInt() + by)))
			val own = all.minByOrNull { other -> hit.text.indices.sumOf { abs(hit.text[it] - other.text[it]).toDouble() } } ?: return@firstNotNullOfOrNull null
			val stop = outline(own, all, 1)
			stop.bubble.takeIf {
				(-slack..slack step 3).any { dy -> (-slack..slack step 3).any { dx -> dx * dx + dy * dy <= slack * slack && stop.includes(x + dx, y + dy) } }
			}
		}
	}

	/** Whether an outline within [box] holds whole balloons, one or several joined ones, and little else. */
	fun agrees(net: BubbleNet, spots: List<BubbleHit>, box: BubbleBounds, includes: (x: Float, y: Float) -> Boolean): Boolean {
		val steps = 0 until 24
		fun FloatArray.x(i: Int) = this[0] + (i + .5f) / steps.count() * (this[2] - this[0])
		fun FloatArray.y(i: Int) = this[1] + (i + .5f) / steps.count() * (this[3] - this[1])
		fun FloatArray.share() = steps.sumOf { i -> steps.count { j -> includes(x(j), y(i)) } } / 576f
		// Being joined to a sure balloon makes a less sure one likely, but only sure ones can speak against the outline.
		val touched = confirm(net, spots.near(box), JOINED).map { it to it.text.share() }.filter { (hit, share) -> share >= WHOLE || share > .1f && hit.score >= THRESHOLD }
		if (touched.isEmpty() || touched.any { (_, share) -> share < WHOLE }) return false
		val inside = touched.map { it.first }
		val frame = floatArrayOf(box.left.toFloat(), box.top.toFloat(), box.right.toFloat(), box.bottom.toFloat())
		// One balloon has to match its box. A group can have long tails and gaps between the boxes.
		inside.singleOrNull()?.box?.let { b ->
			val shared = max(0f, min(b[2], frame[2]) - max(b[0], frame[0])) * max(0f, min(b[3], frame[3]) - max(b[1], frame[1]))
			return shared > .7f * ((b[2] - b[0]) * (b[3] - b[1]) + box.width * box.height - shared)
		}
		var filled = 0; var stray = 0
		for (i in steps) for (j in steps) {
			val x = frame.x(j); val y = frame.y(i)
			if (!includes(x, y)) continue
			filled++
			if (inside.none { x in it.box[0] - 4..it.box[2] + 4 && y in it.box[1] - 4..it.box[3] + 4 }) stray++
		}
		return stray < filled * STRAY
	}

	/** Area-averaged copy: skipping pixels would break up small lettering. */
	private fun shrunk(w: Int, h: Int): IntArray {
		val out = IntArray(w * h)
		val sx = width / w.toFloat(); val sy = height / h.toFloat()
		for (y in 0 until h) {
			val y0 = y * sy; val y1 = min(height.toFloat(), y0 + sy)
			for (x in 0 until w) {
				val x0 = x * sx; val x1 = min(width.toFloat(), x0 + sx)
				var r = 0f; var g = 0f; var b = 0f; var total = 0f
				var yy = y0.toInt()
				while (yy < y1) {
					val wy = min(y1, yy + 1f) - max(y0, yy.toFloat())
					var xx = x0.toInt()
					while (xx < x1) {
						val weight = wy * (min(x1, xx + 1f) - max(x0, xx.toFloat()))
						val c = original[yy * width + xx]
						r += weight * (c shr 16 and 255); g += weight * (c shr 8 and 255); b += weight * (c and 255); total += weight
						xx++
					}
					yy++
				}
				out[y * w + x] = (255 shl 24) or ((r / total).roundToInt() shl 16) or ((g / total).roundToInt() shl 8) or (b / total).roundToInt()
			}
		}
		return out
	}

	/** Flood the paper around the lettering and trace its edge: the printed one if it is closed, else inside the box. */
	private fun outline(hit: BubbleHit, all: List<BubbleHit>, id: Int) =
		fill(hit, all, id, hit.slack()) ?: fill(hit, all, id, 0)!!

	private fun BubbleHit.slack() = max(box[2] - box[0], box[3] - box[1]).roundToInt() / 6

	private fun fill(hit: BubbleHit, all: List<BubbleHit>, id: Int, slack: Int): GuidedBubble? {
		fun bounds(b: FloatArray, by: Int) = BubbleBounds(
			max(0, b[0].roundToInt() - by), max(0, b[1].roundToInt() - by),
			min(width, b[2].roundToInt() + by), min(height, b[3].roundToInt() + by),
		)
		val text = bounds(hit.text, 2)
		val area = bounds(hit.box, 3 + slack).union(text)
		// The rim of the lettering is almost pure paper.
		val votes = HashMap<Int, Int>()
		var paper = original[text.top * width + text.left]
		var best = 0
		for (y in text.top until text.bottom) for (x in text.left until text.right) {
			if (y - text.top > 3 && text.bottom - y > 4 && x - text.left > 3 && text.right - x > 4) continue
			val c = original[y * width + x]
			val n = votes.merge(c shr 4 and 0xF0F0F, 1, Int::plus)!!
			if (n > best) { best = n; paper = c }
		}
		val w = area.width; val h = area.height
		val state = ByteArray(w * h)
		var head = 0; var tail = 0
		fun push(i: Int) { state[i] = 1; queue[tail++] = i }
		// Start well inside: the corners of the lettering's box can lie outside a round balloon.
		val dx = text.width / 5; val dy = text.height / 5
		for (y in text.top + dy until text.bottom - dy) for (x in text.left + dx until text.right - dx) push((y - area.top) * w + x - area.left)
		val seeds = tail
		val touching = all.filter { it !== hit && it.box[0] < area.right && it.box[2] > area.left && it.box[1] < area.bottom && it.box[3] > area.top }
		fun reach(b: FloatArray, x: Int, y: Int): Float {
			val dx = (2 * x - b[0] - b[2]) / (b[2] - b[0]); val dy = (2 * y - b[1] - b[3]) / (b[3] - b[1])
			return dx * dx + dy * dy
		}
		fun open(i: Int, from: Int): Boolean {
			val x = area.left + i % w; val y = area.top + i / w
			val c = original[y * width + x]
			val d = colorDist(c, paper)
			if (d > 38 && (d > 90 || colorDist(c, from) > 9)) return false
			// Joined balloons share their paper: each keeps its own side.
			return touching.isEmpty() || reach(hit.box, x, y).let { own -> touching.none { reach(it.box, x, y) < own } }
		}
		while (head < tail) {
			val i = queue[head++]
			val from = if (head <= seeds) paper else original[(area.top + i / w) * width + area.left + i % w]
			if (i % w > 0 && state[i - 1] == 0.toByte() && open(i - 1, from)) push(i - 1)
			if (i % w < w - 1 && state[i + 1] == 0.toByte() && open(i + 1, from)) push(i + 1)
			if (i >= w && state[i - w] == 0.toByte() && open(i - w, from)) push(i - w)
			if (i < w * (h - 1) && state[i + w] == 0.toByte() && open(i + w, from)) push(i + w)
		}
		dropPockets(state, w, h, tail, seeds, text.copy(text.left - area.left, text.top - area.top, text.right - area.left, text.bottom - area.top))
		if (slack > 0) {
			// Paper running past the wider area as well: the border is open, so only the box can hold it.
			val open = state.indices.count {
				state[it] > 0 && (it % w == 0 && area.left > 0 || it % w == w - 1 && area.right < width || it < w && area.top > 0 || it >= w * (h - 1) && area.bottom < height)
			}
			if (open > 0) return null
		}
		// Letters that touch the border let the outside in between them.
		val round = min(text.width, text.height) / 3
		for (y in 0 until text.height) for (x in 0 until text.width) {
			val rx = max(0, max(round - x, x - (text.width - 1 - round))); val ry = max(0, max(round - y, y - (text.height - 1 - round)))
			if (rx * rx + ry * ry <= round * round) state[(text.top + y - area.top) * w + text.left + x - area.left] = 1
		}
		// Include the printed rim, then everything enclosed by it.
		repeat(RIM) { step ->
			for (i in state.indices) if (state[i] == 0.toByte()) {
				fun near(j: Int) = state[j] in 1..step + 1
				if (i % w > 0 && near(i - 1) || i % w < w - 1 && near(i + 1) || i >= w && near(i - w) || i < w * (h - 1) && near(i + w)) state[i] = (step + 2).toByte()
			}
		}
		head = 0; tail = 0
		for (i in state.indices) if (state[i] == 0.toByte() && (i % w == 0 || i % w == w - 1 || i < w || i >= w * (h - 1))) { state[i] = -1; queue[tail++] = i }
		while (head < tail) {
			val i = queue[head++]
			fun outside(j: Int) { if (state[j] == 0.toByte()) { state[j] = -1; queue[tail++] = j } }
			if (i % w > 0) outside(i - 1)
			if (i % w < w - 1) outside(i + 1)
			if (i >= w) outside(i - w)
			if (i < w * (h - 1)) outside(i + w)
		}
		// Artwork or a pattern stopped the fill, or it lost some lettering: a rounded box still frames it well.
		var lettering = 0
		for (y in text.top until text.bottom) for (x in text.left until text.right) if (state[(y - area.top) * w + x - area.left] >= 0) lettering++
		if (state.count { it >= 0 } * 100 < w * h * 40 || lettering * 100 < text.width * text.height * 85) {
			if (slack > 0) return null
			val r = min(w, h) / 4
			for (i in state.indices) {
				val rx = max(0, max(r - i % w, i % w - (w - 1 - r))); val ry = max(0, max(r - i / w, i / w - (h - 1 - r)))
				state[i] = if (rx * rx + ry * ry <= r * r) 1 else -1
			}
		}
		for (y in 0 until h) for (x in 0 until w) labels[(area.top + y) * width + area.left + x] = if (state[y * w + x] >= 0) id else 0
		return GuidedBubble(trace(area, paper, id)!!)
	}

	/**
	 * Hand-drawn outlines have gaps, often at the tip of the tail, and the fill escapes through them. Drop whatever
	 * hangs on by a narrow neck, but only when it is too big to be the tail itself. The gaps between letters are
	 * no necks. The queue still holds the fill.
	 */
	private fun dropPockets(state: ByteArray, w: Int, h: Int, filled: Int, seeds: Int, text: BubbleBounds) {
		val neck = (min(w, h) / 24).coerceIn(2, 6)
		val far = IntArray(w * h)
		for (i in far.indices) if (state[i] != 0.toByte()) {
			far[i] = 1 + min(if (i % w > 0) far[i - 1] else neck, if (i >= w) far[i - w] else neck)
		}
		for (i in far.indices.reversed()) if (far[i] > 0) {
			far[i] = min(far[i], 1 + min(if (i % w < w - 1) far[i + 1] else neck, if (i < w * (h - 1)) far[i + w] else neck))
		}
		val steps = IntArray(w * h)
		val order = IntArray(filled)
		var head = 0; var tail = 0
		for (k in 0 until seeds) { steps[queue[k]] = 1; order[tail++] = queue[k] }
		while (head < tail) {
			val i = order[head++]
			// Wide paper costs nothing; beyond it, only the strip next to the edge is given back.
			fun go(j: Int) {
				if (state[j] == 0.toByte() || steps[j] > 0) return
				val step = if (far[j] > neck || j % w in text.left - 3..text.right + 3 && j / w in text.top - 3..text.bottom + 3) 1 else if (steps[i] == 1 && head <= seeds) 2 else steps[i] + 1
				if (step <= neck + 1) { steps[j] = step; order[tail++] = j }
			}
			if (i % w > 0) go(i - 1)
			if (i % w < w - 1) go(i + 1)
			if (i >= w) go(i - w)
			if (i < w * (h - 1)) go(i + w)
		}
		if (tail * 100 >= filled * 94) return
		for (i in state.indices) if (steps[i] == 0) state[i] = 0
	}

	private fun ordered(found: List<GuidedBubble>, order: BubbleOrder): List<GuidedBubble> {
		if (found.size <= 1) return found
		val rtl = order == BubbleOrder.RTL
		val mid = width / 2
		if (width > height && found.none { it.bounds.left < mid - 14 && it.bounds.right > mid + 14 } && isPageJoin(mid)) {
			val (left, right) = found.partition { it.cx < mid }
			val a = orderPanels(left, BubbleBounds(0, 0, mid, height), rtl, found)
			val b = orderPanels(right, BubbleBounds(mid, 0, width, height), rtl, found)
			return if (rtl) b + a else a + b
		}
		return orderPanels(found, BubbleBounds(0, 0, width, height), rtl, found)
	}

	/** Two pages in one image have a clean strip between them. On a true spread the art runs through the middle. */
	private fun isPageJoin(mid: Int) = (mid - width / 40..mid + width / 40).any { x ->
		val white = (0 until height).count { pixels[it * width + x] >= 225 }
		val black = (0 until height).count { pixels[it * width + x] <= 30 }
		max(white, black) * 100 >= height * 95
	}

	private fun orderPanels(
		items: List<GuidedBubble>, box: BubbleBounds, rtl: Boolean, allBubbles: List<GuidedBubble>,
	): List<GuidedBubble> {
		if (items.size <= 1) return items
		// Yellowed scans have off-white gutters: judge "white" against the page's own margin.
		val edge = IntArray(256)
		for (x in 0 until width step 3) { edge[pixels[x]]++; edge[pixels[(height - 1) * width + x]]++ }
		for (y in 0 until height step 3) { edge[pixels[y * width]]++; edge[pixels[y * width + width - 1]]++ }
		var seen = 0; var p75 = 255; var p50 = -1
		val total = edge.sum()
		for (v in 0..255) {
			seen += edge[v]
			if (p50 < 0 && seen * 2 >= total) p50 = v
			if (seen * 4 >= total * 3) { p75 = v; break }
		}
		paperWhite = if (p75 >= 190) minOf(225, p75 - 30) else 225
		// Tinted or grey page margins (sepia scans, coloured comics) are the gutter colour too.
		gutterTone = if (p50 in 31 until paperWhite) p50 else -1
		labels.fill(0)
		for (b in allBubbles) {
			val bl = (b.bounds.left + 2).coerceIn(0, width)
			val br = (b.bounds.right - 2).coerceIn(0, width)
			val bt = (b.bounds.top + 2).coerceIn(0, height)
			val bb = (b.bounds.bottom - 2).coerceIn(0, height)
			for (ry in bt until bb) {
				val off = ry * width
				for (rx in bl until br) labels[off + rx] = 1
			}
		}
		return splitPanels(items, box, rtl)
	}

	private fun splitPanels(items: List<GuidedBubble>, region: BubbleBounds, rtl: Boolean): List<GuidedBubble> {
		if (items.size <= 1) return items
		// Only the stretch the balloons occupy matters: a gutter that ends below them still separates them.
		val reach = items.map { it.bounds }.reduce { a, b -> a.union(b) }
		// Rows of panels without balloons say nothing about this one.
		val outer = region.copy(
			top = (reach.top downTo region.top + 1).firstOrNull { isGutterRow(it, region) } ?: region.top,
			bottom = (reach.bottom until region.bottom).firstOrNull { isGutterRow(it, region) } ?: region.bottom,
		)
		val box = BubbleBounds(
			maxOf(outer.left, reach.left - 12), maxOf(outer.top, reach.top - 12),
			minOf(outer.right, reach.right + 12), minOf(outer.bottom, reach.bottom + 12),
		)
		var best = 0
		var cut = -1
		var horizontal = false
		var slope = 0

		// A continuous horizontal panel rule may be drawn directly over art without a white gutter.
		if (box.width >= 160) {
			val stride = maxOf(1, box.width / 96)
			for (y in box.top + 3 until box.bottom - 3) {
				var seen = 0; var darker = 0; var lighter = 0
				for (x in box.left until box.right step stride) {
					val i = y * width + x
					if (labels[i] != 0) continue
					seen++
					val delta = pixels[i + 2 * width] - pixels[i - 2 * width]
					if (delta >= 45) lighter++ else if (delta <= -45) darker++
				}
				val edge = maxOf(lighter, darker)
				if (seen * stride * 2 < box.width || edge * 100 < seen * 65) continue
				val rank = 110 + edge * 100 / seen
				if (rank > best && items.any { it.cy < y - 5 } && items.any { it.cy > y + 5 } &&
					items.none { abs(it.cy - y) * 3 < it.bounds.height }
				) {
					best = rank; cut = y; horizontal = true
				}
			}
		}

		for (across in listOf(true, false)) {
			val start = if (across) box.top else box.left
			val end = if (across) box.bottom else box.right
			val span = if (across) box.width else box.height
			if (span < 40 || end - start < 24) continue
			val step = if (across) 1 else width
			val normal = if (across) width else 1
			val stride = maxOf(1, span / 96)
			val samples = (span + stride - 1) / stride

			for (angle in 0..48) {
				val skew = if (angle % 2 == 0) angle / 2 else -(angle + 1) / 2
				if (skew != 0 && (span < 160 || best >= if (abs(skew) > 12) 200 else 225 + 2 * FULL_GUTTER)) continue
				val shift = span * skew / 160
				val margin = abs(shift) + 4
				if (start + margin >= end - margin) continue
				val offsets = IntArray(samples) { j ->
					j * stride * step + (2 * j * stride - span) * skew / 160 * normal
				}
				// Where the line would pass under each balloon's middle, measured from where it starts.
				val middles = IntArray(items.size) {
					val b = items[it]
					(if (across) b.cy else b.cx) - (2 * (if (across) b.cx - box.left else b.cy - box.top) - span) * skew / 160
				}
				for (i in maxOf(start + margin, middles.min() + 5)..minOf(end - margin - 1, middles.max() - 5)) {
					if (middles.any { abs(it - i) < 5 }) continue
					val p = if (across) i * width + box.left else box.top * width + i
					if (abs(skew) > 3) { // Every fourth sample is enough to drop most lines.
						var miss = 0; var j = 0
						while (j < samples && miss * 16 <= samples) {
							val idx = p + offsets[j]
							val v = pixels[idx]
							if (labels[idx] != 1 && v < paperWhite && v > 30 && (gutterTone < 0 || abs(v - gutterTone) > 20)) miss++
							j += 4
						}
						if (miss * 16 > samples) continue
					}
					var white = 0; var black = 0; var tone = 0; var unmasked = 0; var bad = 0
					val maxBad = samples / 7 + 1
					for (j in offsets.indices) {
						val idx = p + offsets[j]
						if (labels[idx] == 1) continue
						unmasked++
						val v = pixels[idx]
						if (v >= paperWhite) white++ else if (v <= 30) black++ else if (gutterTone >= 0 && abs(v - gutterTone) <= 20) tone++ else bad++
						if (bad > maxBad) break
					}
					if (unmasked * 3 < samples) continue
					var gutter = gutterTone
					val own = bad > maxBad || maxOf(white, black, tone) * 100 < unmasked * 86
					// Old scans and coloured pages can have gutters of any even tone.
					if (own) gutter = if (abs(skew) <= 3) evenTone(p, offsets) else -1
					if (own && gutter < 0) continue
					val kind = if (own || tone > maxOf(white, black)) 2 else if (white > black) 0 else 1

					// Balloons hanging over the line to both sides of it are not told apart by it.
					val over = items.indices.filter { abs(middles[it] - i) * 3 < if (across) items[it].bounds.height else items[it].bounds.width }
					if (over.any { middles[it] < i } && over.any { middles[it] > i }) continue
					val reach = minOf(28, i - start - abs(shift), end - 1 - i - abs(shift))
					// A panel border runs parallel to the gutter: most samples meet ink at the same distance.
					fun edge(d: Int): Int {
						val hits = IntArray(reach + 2)
						var checked = 0
						for (offset in offsets) {
							val baseIdx = p + offset
							if (labels[baseIdx] == 1) continue
							// A balloon lying over the border hides it: that sample says nothing either way.
							for (k in 1..reach) {
								val idx = baseIdx + d * k
								if (labels[idx] == 1) break
								val v = pixels[idx]
								if (when (kind) { 0 -> v < 200; 1 -> v > 45; else -> abs(v - gutter) > if (own) 24 else 35 }) {
									hits[k]++; break
								}
								if (k == reach) checked++
							}
						}
						var straight = 0
						for (k in 1..reach) straight = maxOf(straight, hits[k - 1] + hits[k] + hits[k + 1])
						checked += hits.sum()
						if (checked * 3 < offsets.size) return -1
						return if (checked == 0) 0 else straight * 100 / checked
					}
					var e1 = edge(normal); var e2 = edge(-normal)
					// One side hidden under balloons: trust the visible border if it is clean.
					if (e1 < 0) e1 = if (e2 >= 70) e2 else 0
					if (e2 < 0) e2 = if (e1 >= 70) e1 else 0
					// A solid black band across the whole stretch is a gutter even when dark art hides both borders.
					fun solid(row: Int) = row in 0 until height &&
						(box.left until box.right step 3).none { x -> labels[row * width + x] != 1 && pixels[row * width + x] > 30 }
					val band = skew == 0 && kind == 1 && black == unmasked && unmasked * 10 >= samples * 9 &&
						if (across) solid(i - 5) && solid(i + 5) || maxOf(e1, e2) >= 45 && items.none { abs(it.cy - i) * 2 < it.bounds.height }
						else span >= 160 && minOf(e1, e2) >= 15 && i >= 4 && i + 4 < width && items.none { i in it.bounds.left..it.bounds.right } &&
							offsets.all { pixels[p + it - 4] <= 30 && pixels[p + it + 4] <= 30 }
					val solidEdge = !own && across && maxOf(e1, e2) >= 78 && unmasked * 2 > samples && abs(skew) <= 6
					val score = if (band || solidEdge) maxOf(e1 + e2, 120) else e1 + e2
					// Dark artwork can fake a black gutter: those need a straighter pair of borders.
					if (!band && !solidEdge && (score < (if (abs(skew) > 12) 150 else if (own) 135 else if (kind == 1) 125 else 110) || minOf(e1, e2) < if (own) 50 else 30)) continue
					// A tall balloon straddling a row boundary may belong to a separate column.
					val rowBonus = when {
						!across -> 0
						over.isNotEmpty() -> 22
						else -> 40
					}
					// A gutter crossing the whole area outranks one that only separates two panels inside it.
					fun crosses(): Boolean {
						val from = if (across) outer.left else outer.top
						val to = if (across) outer.right else outer.bottom
						val first = if (across) box.left else box.top
						var seen = 0; var clear = 0
						for (c in from until to step maxOf(1, (to - from) / 120)) {
							val q = i + (2 * (c - first) - span) * skew / 160
							if (q !in 0 until if (across) height else width) return false
							val idx = if (across) q * width + c else c * width + q
							if (labels[idx] == 1) continue
							seen++
							val v = pixels[idx]
							if (when (kind) { 0 -> v >= paperWhite; 1 -> v <= 30; else -> abs(v - gutter) <= 20 }) clear++
						}
						return seen > 20 && clear * 100 >= seen * 92
					}
					val base = score + rowBonus - abs(skew) * 2
					// Where a full row and a full column gutter meet, rows are read first. Not when borders are
					// missing on both sides of the row: then it runs out into a tall panel next to it.
					val bonus = if (across && (band || maxOf(e1, e2) >= 78)) 2 * FULL_GUTTER else FULL_GUTTER
					val rank = if (base + bonus > best && crosses()) base + bonus else base
					if (rank > best) {
						cut = i; best = rank; horizontal = across; slope = skew
					}
				}
			}
		}

		// Two inset panels can have parallel light rims over artwork instead
		// of a full-height gutter. Vote for a shared line through both rims.
		if (cut < 0 && items.size >= 4 && box.height >= 140 && box.width >= 220) {
			var count = 0
			for (y in box.top until box.bottom step 5) {
				for (x in box.left + 10 until box.right - 10) {
					val i = y * width + x
					val rim = minOf(pixels[i - 5], pixels[i + 5])
					if (rim < 165 || pixels[i] + 14 > rim || maxOf(pixels[i - 10], pixels[i + 10]) + 22 > rim) continue
					queue[count++] = i
				}
			}
			val votes = IntArray(box.width)
			for (skew in -16..16 step 2) {
				if (count < 19) break
				votes.fill(0)
				for (j in 0 until count) {
					val i = queue[j]
					val k = i % width - box.left - (2 * (i / width) - box.top - box.bottom) * skew / 160
					if (k in votes.indices) votes[k]++
				}
				for (k in votes.indices) {
					if (votes[k] < maxOf(19, box.height / 14)) continue
					val line = k + box.left
					val left = items.count { it.cx < line }
					if (left !in 2..items.size - 2 || items.any { line + (2 * it.cy - box.top - box.bottom) * skew / 160 in
							it.bounds.left - 5..it.bounds.right + 5 }) continue
					cut = line; slope = skew
					break
				}
				if (cut >= 0) break
			}
		}
		// Staggered panels can interrupt a vertical gutter at the last row.
		// Separate that row only when a broad black band spans most of the gap.
		if (cut < 0 && items.size >= 3 && box.width >= 240) {
			for (y in box.top + 8 until box.bottom - 8 step 3) {
				if (items.any { y in it.bounds.top - 8..it.bounds.bottom + 8 } ||
					items.none { it.cy < y } || items.none { it.cy > y }) continue
				var run = 0
				for (x in box.left until box.right step 3) {
					val i = y * width + x
					run = if (pixels[i] <= 30 && pixels[i - width * 4] <= 30 && pixels[i + width * 4] <= 30) run + 3 else 0
					if (run * 5 >= box.width * 3) {
						cut = y; horizontal = true
						break
					}
				}
				if (cut >= 0) break
			}
		}
		if (cut >= 0) {
			val (a, b) = items.partition {
				if (horizontal) it.cy < cut + (2 * it.cx - box.left - box.right) * slope / 160
				else {
					val line = cut + (2 * it.cy - box.top - box.bottom) * slope / 160
					val b = it.bounds
					// A tall caption centred on the gutter introduces the first panel.
					if (b.height > b.width * 2 && abs(it.cx - line) * 3 < b.width &&
						it.includes(b.left + 2, b.top + 2) && it.includes(b.right - 3, b.bottom - 3)
					) !rtl else it.cx < line
				}
			}
			if (a.isNotEmpty() && b.isNotEmpty()) {
				val first = splitPanels(a, if (horizontal) box.copy(bottom = cut) else box.copy(right = cut), rtl)
				val second = splitPanels(b, if (horizontal) box.copy(top = cut) else box.copy(left = cut), rtl)
				return if (horizontal || !rtl) first + second else second + first
			}
		}

		return orderWithinPanel(items, rtl)
	}

	private fun isGutterRow(y: Int, region: BubbleBounds): Boolean {
		if (y !in 0 until height) return false
		var seen = 0; var white = 0; var black = 0
		for (x in region.left until region.right step 4) {
			val i = y * width + x
			if (labels[i] == 1) continue
			seen++
			if (pixels[i] >= paperWhite) white++ else if (pixels[i] <= 30) black++
		}
		return seen > 20 && max(white, black) * 100 >= seen * 95
	}

	/** The tone shared by nearly the whole line, or -1. */
	private fun evenTone(start: Int, offsets: IntArray): Int {
		val bins = IntArray(34)
		var seen = 0
		for (o in offsets) if (labels[start + o] != 1) { bins[pixels[start + o] / 8 + 1]++; seen++ }
		val top = (1..32).maxBy { bins[it - 1] + 2 * bins[it] + bins[it + 1] }
		return if ((bins[top - 1] + bins[top] + bins[top + 1]) * 100 >= seen * 86) top * 8 - 4 else -1
	}

	private fun orderWithinPanel(items: List<GuidedBubble>, rtl: Boolean): List<GuidedBubble> {
		if (items.size <= 1) return items
		// Right to left is the same job on the mirrored page.
		val boxes = items.map { b -> b.bounds.let { if (rtl) it.copy(left = width - it.right, right = width - it.left) else it } }
		fun touch(a: BubbleBounds, b: BubbleBounds) = a.left <= b.right && b.left <= a.right && a.top <= b.bottom && b.top <= a.bottom
		// Balloons that touch are one piece of talk, read to its end before the eye moves on.
		val groups = ArrayList<List<Int>>()
		for (i in boxes.indices) {
			val near = groups.filter { g -> g.any { touch(boxes[it], boxes[i]) } }
			groups.removeAll(near)
			groups.add(near.flatten() + i)
		}
		val areas = groups.map { g -> g.map { boxes[it] }.reduce { a, b -> a.union(b) } }
		if (areas.any { a -> areas.any { it !== a && touch(a, it) } }) return orderBoxes(boxes, rtl).map { items[it] }
		return orderBoxes(areas, rtl).flatMap { g -> orderBoxes(groups[g].map { boxes[it] }, rtl).map { items[groups[g][it]] } }
	}

	private fun orderBoxes(boxes: List<BubbleBounds>, rtl: Boolean): List<Int> {
		val n = boxes.size
		val cx = IntArray(n) { (boxes[it].left + boxes[it].right) / 2 }
		val cy = IntArray(n) { (boxes[it].top + boxes[it].bottom) / 2 }
		val before = Array(n) { BooleanArray(n) }
		for (i in 0 until n) for (j in 0 until n) {
			if (i == j) continue
			val a = boxes[i]; val b = boxes[j]
			val overlapY = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
			val overlapX = minOf(a.right, b.right) - maxOf(a.left, b.left)
			val minH = minOf(a.height, b.height)
			val minW = minOf(a.width, b.width)
			val sameRow = overlapY > minH / 4 || abs(cy[i] - cy[j]) < maxOf(minH / 2, 20)
			val sameCol = overlapX > minW / 4 || abs(cx[i] - cx[j]) < maxOf(minW / 2, 20)
			val farAbove = b.top - a.bottom > maxOf(a.height, b.height) / 2
			before[i][j] = when {
				sameCol && cy[i] < cy[j] -> true
				sameRow && !sameCol -> cx[i] < cx[j]
				a.bottom <= b.top + 6 && (cx[i] <= cx[j] + width / 6 || farAbove) -> true
				else -> rtl && a.right <= b.left + 8 && a.top < b.bottom
			}
		}
		for (i in 0 until n) for (j in i + 1 until n) if (before[i][j] && before[j][i]) {
			before[i][j] = boxes[i].top + cx[i] / 2 < boxes[j].top + cx[j] / 2
			before[j][i] = !before[i][j]
		}
		// Take the balloon with the fewest unread ones before it, the one nearest the starting corner if in doubt.
		val left = (0 until n).toMutableList()
		return List(n) {
			left.minWith(compareBy({ j -> left.count { before[it][j] } }, { boxes[it].top + boxes[it].left * 3 / 4 })).also { left.remove(it) }
		}
	}

	private val dx = intArrayOf(1, 0, -1, 0)
	private val dy = intArrayOf(0, 1, 0, -1)
	private fun trace(area: BubbleBounds, paperColor: Int, label: Int): DetectedBubble? {
		fun inside(x: Int, y: Int): Boolean {
			if (x !in area.left until area.right || y !in area.top until area.bottom) return false
			return labels[y * width + x] == label
		}
		var startY = area.top; var startX = area.left
		while (!inside(startX, startY)) {
			if (++startX == area.right) {
				startX = area.left
				if (++startY == area.bottom) return null
			}
		}
		var x = startX; var y = startY
		var left = x; var right = x; var top = y; var bottom = y
		var direction = 0; var size = 0
		val points = queue
		do {
			if (size + 1 >= points.size) return null
			points[size++] = x; points[size++] = y
			x += dx[direction]; y += dy[direction]
			if (x < left) left = x
			if (x > right) right = x
			if (y < top) top = y
			if (y > bottom) bottom = y
			val rx = x - if (direction == 1 || direction == 2) 1 else 0
			val ry = y - if (direction >= 2) 1 else 0
			direction = when {
				!inside(rx, ry) -> (direction + 1) % 4
				inside(rx + dy[direction], ry - dx[direction]) -> (direction + 3) % 4
				else -> direction
			}
		} while (x != startX || y != startY || direction != 0)
		return DetectedBubble(
			BubbleBounds(left, top, right, bottom), points.copyOf(size), paperColor, null, 1,
		)
	}

	private companion object {
		const val THRESHOLD = .9f
		const val JOINED = .4f
		const val WHOLE = .85f
		const val STRAY = .15f
		const val RIM = 3
		const val REACH = 20
		const val MARGIN = 120
		const val TAP = 46
		const val FULL_GUTTER = 80
	}
}
