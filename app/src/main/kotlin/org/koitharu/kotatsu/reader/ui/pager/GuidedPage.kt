package org.koitharu.kotatsu.reader.ui.pager

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

internal enum class BubbleOrder { LTR, RTL }

/** One reduced page (or visible strip). Keep the contour in its original patch coordinates. */
internal class GuidedBubble(val bubble: DetectedBubble, val x: Int, val y: Int) {
	val bounds = with(bubble.bounds) { BubbleBounds(left + x, top + y, right + x, bottom + y) }
	val cx = (bounds.left + bounds.right) / 2
	val cy = (bounds.top + bounds.bottom) / 2

	fun includes(px: Int, py: Int): Boolean {
		if (px !in bounds.left..bounds.right || py !in bounds.top..bounds.bottom) return false
		val p = bubble.points
		var previousY = p.last()
		var inside = false
		for (i in p.indices step 2) {
			if ((p[i + 1] > py - y) != (previousY > py - y) && p[i] > px - x) inside = !inside
			previousY = p[i + 1]
		}
		return inside
	}
}

private val BubbleBounds.cx get() = (left + right) / 2
private val BubbleBounds.cy get() = (top + bottom) / 2
private val BubbleBounds.span get() = maxOf(width, height)

/**
 * Pure-Kotlin offline speech bubble detector & panel-aware reading orderer:
 * 1) Enclosed container pass validated with SpeechBubbleDetector + solidity leak rejection
 *    + interior typography & dark-bubble white-ink verification.
 * 2) Half-res Van Herk morphological Closing/Opening Top-Hat (handles bold webtoon fonts,
 *    colored/dark narration boxes, and borderless bubbles in O(N) time).
 * 3) Exact Felzenszwalb-Huttenlocher 2D Euclidean Distance Transform -> medial-axis stroke-width
 *    CV, 4-bin Sobel orientation entropy, anti-parallel edge pairing, and online ChapterFontProfile
 *    (cleanly separates typeset text from manga collars, hair, faces, hatching, and SFX).
 * 4) Bubble-masked slanted/straight panel tree + fixed RTL/LTR within-panel precedence DAG.
 */
internal class GuidedPage(private val original: IntArray, private val width: Int, private val height: Int) {
	private val pixels = IntArray(original.size) { luma(original[it]) }
	private val labels = IntArray(pixels.size)
	private val queue = IntArray((width + 2) * (height + 2))
	private val ink = ArrayList<BubbleBounds>()
	private val alternatives = ArrayList<GuidedBubble>()
	private val typeset = ArrayList<GuidedBubble>()
	private var greyPage = false
	private var colourPage = false

	private fun luma(c: Int) = ((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10

	private fun chroma(c: Int): Int {
		val r = c shr 16 and 255
		val g = c shr 8 and 255
		val b = c and 255
		return maxOf(r, g, b) - minOf(r, g, b)
	}

	private fun colorDist(a: Int, b: Int) = maxOf(
		abs((a shr 16 and 255) - (b shr 16 and 255)),
		abs((a shr 8 and 255) - (b shr 8 and 255)),
		abs((a and 255) - (b and 255)),
	)

	private class Seed(val paper: BubbleBounds, val label: Int, var text: BubbleBounds) {
		val marks = ArrayList<BubbleBounds>()
		val count get() = marks.size

		fun centerMark() = marks.minBy { it.distance(text.cx, text.cy) }
	}

	private class Glyph(
		val box: BubbleBounds,
		val area: Int,
		val pol: Int,
		val bgRgb: Int,
		val bgLuma: Int,
		val bgFlat: Int,
		val contrast: Int,
		val crossings: Int,
	) {
		val cx get() = box.cx
		val cy get() = box.cy
		val w get() = box.width
		val h get() = box.height
		val span get() = box.span
	}

	private class TextBlock(
		val glyphs: ArrayList<Glyph>,
		val pol: Int,
		val box: BubbleBounds,
		val bgRgb: Int,
		val bgLuma: Int,
		val medH: Int,
		val medW: Int,
		val meanFlat: Int,
		val meanContrast: Int,
		val aligned: Int,
		val consistent: Int,
		val richCrossings: Int,
		val maxLineLen: Int,
	) {
		var medSw10 = 0
		var meanSwCv = 0
		var blockSwCv = 0
	}

	// ---- Half-Res Van Herk / Gil-Werman O(N) Separable Morphological Closing & Opening ----

	private fun vanHerk1D(src: IntArray, dst: IntArray, n: Int, r: Int, isMax: Boolean, pref: IntArray, suff: IntArray) {
		val k = 2 * r + 1
		var blockStart = 0
		while (blockStart < n) {
			val blockEnd = minOf(n, blockStart + k)
			pref[blockStart] = src[blockStart]
			for (i in blockStart + 1 until blockEnd) {
				pref[i] = if (isMax) maxOf(pref[i - 1], src[i]) else minOf(pref[i - 1], src[i])
			}
			suff[blockEnd - 1] = src[blockEnd - 1]
			for (i in blockEnd - 2 downTo blockStart) {
				suff[i] = if (isMax) maxOf(suff[i + 1], src[i]) else minOf(suff[i + 1], src[i])
			}
			blockStart = blockEnd
		}
		for (x in 0 until n) {
			val l = maxOf(0, x - r)
			val ri = minOf(n - 1, x + r)
			dst[x] = when {
				l == 0 -> pref[ri]
				ri == n - 1 && l / k == ri / k -> suff[l]
				else -> if (isMax) maxOf(suff[l], pref[ri]) else minOf(suff[l], pref[ri])
			}
		}
	}

	private fun morph2D(
		src: IntArray, dst: IntArray, tmp: IntArray, w: Int, h: Int, r: Int, isMax: Boolean,
		lineIn: IntArray, lineOut: IntArray, pref: IntArray, suff: IntArray,
	) {
		for (y in 0 until h) {
			val off = y * w
			src.copyInto(lineIn, 0, off, off + w)
			vanHerk1D(lineIn, lineOut, w, r, isMax, pref, suff)
			lineOut.copyInto(tmp, off, 0, w)
		}
		for (x in 0 until w) {
			for (y in 0 until h) lineIn[y] = tmp[y * w + x]
			vanHerk1D(lineIn, lineOut, h, r, isMax, pref, suff)
			for (y in 0 until h) dst[y * w + x] = lineOut[y]
		}
	}

	// ---- Per-CC Exact Linear-Time 2D Squared EDT -> Medial-Axis Stroke Width (medSw10, meanCv%, blockCv%) ----

	private val edtBuf = IntArray(180 * 70)
	private val edtV = IntArray(180)
	private val edtZ = FloatArray(181)
	private val edtTmp = IntArray(180)

	private fun edt1D(f: IntArray, fOff: Int, fStep: Int, n: Int, out: IntArray) {
		var k = 0
		edtV[0] = 0
		edtZ[0] = Float.NEGATIVE_INFINITY
		edtZ[1] = Float.POSITIVE_INFINITY
		for (q in 1 until n) {
			val fq = f[fOff + q * fStep]
			if (fq >= EDT_INF) continue
			while (true) {
				val vk = edtV[k]
				val fvk = f[fOff + vk * fStep]
				val s = ((fq + q * q) - (fvk + vk * vk)).toFloat() / (2 * (q - vk))
				if (s <= edtZ[k]) {
					if (--k < 0) {
						k = 0; edtV[0] = q; edtZ[0] = Float.NEGATIVE_INFINITY; edtZ[1] = Float.POSITIVE_INFINITY
						break
					}
				} else {
					k++
					edtV[k] = q
					edtZ[k] = s
					edtZ[k + 1] = Float.POSITIVE_INFINITY
					break
				}
			}
		}
		k = 0
		for (q in 0 until n) {
			while (edtZ[k + 1] < q) k++
			val vk = edtV[k]
			val d = q - vk
			out[q] = minOf(EDT_INF, d * d + f[fOff + vk * fStep])
		}
	}

	/** Exact medial-axis stroke width (medSw10, meanSwCv%, blockSwCv%) across a set of glyph boxes. */
	private fun markStrokeStats(marks: List<BubbleBounds>, darkInk: Boolean, paperL: Int): Triple<Int, Int, Int> {
		val sws = ArrayList<Int>(minOf(marks.size, 36))
		var cvSum = 0; var cnt = 0
		val thresh = if (darkInk) minOf(paperL - 55, 130) else maxOf(paperL + 55, 175)
		val g = edtBuf
		for (m in marks.take(36)) {
			if (m.width < 2 || m.height < 2 || m.width > 120 || m.height > 60) continue
			val pw = m.width + 2; val ph = m.height + 2
			if (pw * ph > g.size) continue
			for (ry in 0 until ph) {
				val gOff = ry * pw; val y = m.top + ry - 1
				if (y !in 0 until height) {
					for (rx in 0 until pw) g[gOff + rx] = 0
				} else {
					val pOff = y * width
					for (rx in 0 until pw) {
						val x = m.left + rx - 1
						val isIn = x in m.left until m.right && ry in 1 until ph - 1 &&
							(if (darkInk) pixels[pOff + x] < thresh else pixels[pOff + x] > thresh)
						g[gOff + rx] = if (isIn) EDT_INF else 0
					}
				}
			}
			for (x in 0 until pw) {
				edt1D(g, x, pw, ph, edtTmp)
				for (y in 0 until ph) g[y * pw + x] = edtTmp[y]
			}
			for (y in 0 until ph) {
				val off = y * pw
				edt1D(g, off, 1, pw, edtTmp)
				edtTmp.copyInto(g, off, 0, pw)
			}
			var maxD = 0
			for (y in 1 until ph - 1) {
				val off = y * pw
				for (x in 1 until pw - 1) if (g[off + x] > maxD) maxD = g[off + x]
			}
			val minRD = if (maxD >= 4) 2 else 1
			var c = 0; var sm = 0.0; var sm2 = 0.0
			for (y in 1 until ph - 1) {
				val off = y * pw
				for (x in 1 until pw - 1) {
					val d = g[off + x]
					if (d < minRD) continue
					val r = (d >= g[off + x - 1] && d >= g[off + x + 1]) ||
						(d >= g[off - pw + x] && d >= g[off + pw + x]) ||
						(d >= g[off - pw + x - 1] && d >= g[off + pw + x + 1]) ||
						(d >= g[off - pw + x + 1] && d >= g[off + pw + x - 1])
					if (!r) continue
					val sw = (2.0 * sqrt(d.toDouble()) - 0.5).coerceAtLeast(1.0)
					sm += sw; sm2 += sw * sw; c++
				}
			}
			if (c == 0) continue
			val mn = sm / c; val vr = (sm2 / c - mn * mn).coerceAtLeast(0.0)
			val cv = if (mn > 0.1) (sqrt(vr) * 100.0 / mn).toInt().coerceIn(0, 200) else 0
			sws.add((mn * 10.0).toInt().coerceIn(8, 120))
			cvSum += cv; cnt++
		}
		if (cnt == 0) return Triple(0, 0, 0)
		sws.sort()
		val medSw = sws[sws.size / 2]
		val meanSw = sws.average()
		val bVar = sws.map { (it - meanSw) * (it - meanSw) }.average()
		val bCv = if (meanSw > 1.0) (sqrt(bVar) * 100.0 / meanSw).toInt() else 0
		return Triple(medSw, cvSum / cnt, bCv)
	}

	/**
	 * Unified 4-bin undirected Sobel orientation entropy (0..200 = H*100) and anti-parallel edge pair ratio (0..100).
	 * Hatching, collars, speed lines, blinds -> low entropy or dominant single bin or low anti-parallel pairing.
	 */
	private fun orientationAndPairing(t: BubbleBounds, darkInk: Boolean, reach: Int): Pair<Int, Int> {
		val x0 = maxOf(1, t.left); val y0 = maxOf(1, t.top)
		val x1 = minOf(width - 2, t.right - 1); val y1 = minOf(height - 2, t.bottom - 1)
		if (x1 <= x0 || y1 <= y0) return 0 to 0
		val bins = IntArray(4)
		var totalEdges = 0; var pairs = 0; var checked = 0
		val step = if (t.width * t.height > 18000) 2 else 1
		val sign = if (darkInk) -1 else 1
		for (y in y0..y1 step step) {
			val rM = (y - 1) * width; val r0 = y * width; val rP = (y + 1) * width
			for (x in x0..x1 step step) {
				val gx = -pixels[rM + x - 1] + pixels[rM + x + 1] - 2 * pixels[r0 + x - 1] + 2 * pixels[r0 + x + 1] - pixels[rP + x - 1] + pixels[rP + x + 1]
				val gy = -pixels[rM + x - 1] - 2 * pixels[rM + x] - pixels[rM + x + 1] + pixels[rP + x - 1] + 2 * pixels[rP + x] + pixels[rP + x + 1]
				val agx = abs(gx); val agy = abs(gy)
				if (agx + agy < 140) continue
				val bin = when {
					agy > 2 * agx -> 0
					agx > 2 * agy -> 1
					(gx > 0) == (gy > 0) -> 2
					else -> 3
				}
				bins[bin]++
				totalEdges++
				if ((totalEdges and 1) == 0 && checked < 150) {
					checked++
					val dxStep = if (agx * 2 >= agy) (if (gx > 0) sign else -sign) else 0
					val dyStep = if (agy * 2 >= agx) (if (gy > 0) sign else -sign) else 0
					for (d in 1..reach) {
						val nx = x + dxStep * d; val ny = y + dyStep * d
						if (nx !in 1 until width - 1 || ny !in 1 until height - 1) break
						val nrM = (ny - 1) * width; val nr0 = ny * width; val nrP = (ny + 1) * width
						val ngx = -pixels[nrM + nx - 1] + pixels[nrM + nx + 1] - 2 * pixels[nr0 + nx - 1] + 2 * pixels[nr0 + nx + 1] - pixels[nrP + nx - 1] + pixels[nrP + nx + 1]
						val ngy = -pixels[nrM + nx - 1] - 2 * pixels[nrM + nx] - pixels[nrM + nx + 1] + pixels[nrP + nx - 1] + 2 * pixels[nrP + nx] + pixels[nrP + nx + 1]
						if (gx.toLong() * ngx + gy.toLong() * ngy < -12000L) { pairs++; break }
					}
				}
			}
		}
		if (totalEdges < 10) return 0 to 0
		var entropy = 0.0; var maxBin = 0
		for (b in bins) {
			if (b > maxBin) maxBin = b
			if (b > 0) { val p = b.toDouble() / totalEdges; entropy -= p * (ln(p) / LN2) }
		}
		val h100 = if (maxBin * 100 > totalEdges * 73) minOf((entropy * 100).toInt(), 85) else (entropy * 100).toInt()
		return h100 to (if (checked == 0) 0 else pairs * 100 / checked)
	}

	// ---- Stage 1: Multi-threshold enclosed paper pass ----

	// All traced contours have one vertex per pixel. Store scanline crossings in
	// the idle flood queue so each pixel is visited once, even on a long caption.
	private inline fun paint(b: GuidedBubble, visit: (Int, Int, Int) -> Unit) {
		val box = b.bounds
		val w = box.width
		val p = b.bubble.points
		queue.fill(0, 0, w * box.height)
		var prev = p.last()
		for (i in p.indices step 2) {
			val y = p[i + 1]
			val x = p[i] + b.x - box.left
			if (prev != y && x < w) {
				val j = (minOf(y, prev) + b.y - box.top) * w + x
				queue[j] = queue[j] xor 1
			}
			prev = y
		}
		for (y in 0 until box.height) {
			var inside = false
			val off = (box.top + y) * width + box.left
			for (x in 0 until w) {
				val j = y * w + x
				if (queue[j] != 0) inside = !inside
				queue[j] = 0
				if (inside) visit(x, y, off + x)
			}
		}
	}

	// Probing both ends of A–B–C can produce A+B and B+C. Keep the first frame
	// and trace just the unseen part of the second, provided it stays in one piece.
	private fun withoutRepeats(ordered: List<GuidedBubble>): List<GuidedBubble> {
		if (ordered.none { it.bubble.bodies > 1 }) return ordered
		labels.fill(0)
		val shown = ArrayList<GuidedBubble>(ordered.size)
		for ((index, frame) in ordered.withIndex()) {
			val box = frame.bounds
			if (frame.bubble.points.size < 4 * (box.width + box.height) ||
				box.left < 0 || box.top < 0 || box.right > width || box.bottom > height
			) {
				shown.add(frame)
				continue
			}
			val id = index + 1
			var area = 0; var left = 0
			paint(frame) { _, _, i ->
				area++
				if (labels[i] == 0) {
					labels[i] = id
					left++
				}
			}
			if (frame.bubble.bodies == 1 || left * 5 > area * 4) {
				shown.add(frame)
			} else if (left * 10 > area) {
				val rest = remainder(frame, id, left)
				if (rest == null) shown.add(frame) else if (hasLettering(rest, Outline.TRIMMED)) shown.add(rest)
			}
		}
		return shown
	}

	// Ignore detached rim pixels. If two distinct replies would be separated, keep the original.
	private fun remainder(frame: GuidedBubble, id: Int, left: Int): GuidedBubble? {
		val box = frame.bounds
		for (y in box.top until box.bottom) for (x in box.left until box.right) {
			val start = y * width + x
			if (labels[start] != id) continue
			var size = 0; var head = 0
			fun add(i: Int) {
				if (labels[i] != id) return
				labels[i] = -1
				queue[size++] = i
			}
			add(start)
			while (head < size) {
				val i = queue[head++]
				if (i % width > box.left) add(i - 1)
				if (i % width + 1 < box.right) add(i + 1)
				if (i >= width) add(i - width)
				if (i + width < pixels.size) add(i + width)
			}
			if (size * 10 >= left * 9) {
				for (k in 0 until size) labels[queue[k]] = -id - 1
				val rest = trace(box, frame.bubble.paperColor, -id - 1) ?: return null
				return GuidedBubble(rest, 0, 0)
			}
		}
		return null
	}

	// Two staggered caption boxes can share a single fill. Infer their corners from
	// the four outside edges and check both words before accepting the joint outline.
	private fun pairedCaptions(w: Int, h: Int): Boolean {
		if (w < 90 || h < w || h > 2 * w) return false
		val mirror = queue[3 * w + 3] != 0
		fun at(x: Int, y: Int) = queue[y * w + if (mirror) w - 1 - x else x]
		val l = (0 until w).firstOrNull { at(it, 3) != 0 } ?: return false
		val r = (0 until w).lastOrNull { at(it, h - 4) != 0 } ?: return false
		val t = (0 until h).firstOrNull { at(3, it) != 0 } ?: return false
		val b = (0 until h).lastOrNull { at(w - 4, it) != 0 } ?: return false
		if (l !in w / 3..w * 2 / 3 || r !in l - 4..l + w / 5 || t !in h / 4..h / 2 || b !in t..h * 3 / 4) return false
		var errors = 0; var topInk = 0; var bottomInk = 0
		for (y in 0 until h) for (x in 0 until w) {
			val v = at(x, y)
			if ((v != 0) != (x >= l && y <= b || x <= r && y >= t)) errors++
			if (v == 2) {
				if (x > r) topInk++ else if (x < l) bottomInk++
			}
		}
		return errors * 40 < w * h && minOf(topInk, bottomInk) * 60 > w * h
	}

	private enum class Outline { DETECTED, RECOVERED, TRIMMED }

	// Second moments give the centre and radii of the paper body without letting a thin tail
	// dictate its size. Compare the ink with that body, independently of the writing system.
	private fun hasLettering(b: GuidedBubble, source: Outline): Boolean {
		val recovery = source == Outline.RECOVERED
		val keepByDefault = source == Outline.DETECTED
		val box = b.bounds
		val w = box.width
		val h = box.height
		val perimeter = b.bubble.points.size * 50 / (w + h)
		val paper = luma(b.bubble.paperColor)
		val tint = chroma(b.bubble.paperColor)
		if (recovery && (perimeter > 225 || paper < 190 || tint >= 30)) return false
		// Only pixel traces have a crossing at every scanline. Leave joined and borderless
		// frames alone. The flood queue is idle while we inspect a completed contour.
		if (perimeter < 200 || b.bubble.bodies > 1 || w * h > 250_000 ||
			box.left < 0 || box.top < 0 || box.right > width || box.bottom > height
		) return keepByDefault
		var area = 0
		var sx = 0L; var sy = 0L; var xx = 0L; var yy = 0L
		val contrast = maxOf(58, minOf(paper, 255 - paper) / 2 + 32)
		paint(b) { x, y, i ->
			area++; sx += x; sy += y; xx += x * x; yy += y * y
			queue[y * w + x] = if (abs(pixels[i] - paper) >= contrast) 2 else 1
		}
		if (area == 0) return keepByDefault
		val cx = sx.toDouble() / area
		val cy = sy.toDouble() / area
		val rx = 2 * sqrt(xx.toDouble() / area - cx * cx)
		val ry = 2 * sqrt(yy.toDouble() / area - cy * cy)
		if (rx < 1 || ry < 1) return keepByDefault
		val compactness = area / (Math.PI * rx * ry)
		if (recovery && compactness < .935) return paper >= 240 && pairedCaptions(w, h)

		// The normal detector includes the outline, while the recovery trace starts inside it.
		val inset = if (recovery) 2 else 5
		val columns = IntArray(w)
		var runs = 0; var ink = 0; var outer = 0
		var ix = 0L; var iy = 0L
		var l = w; var t = h; var r = 0; var bottom = 0
		for (y in inset until h - inset) {
			var row = 0
			val dy = (y - cy) / ry
			for (x in inset until w - inset) {
				val j = y * w + x
				if (queue[j] != 2) continue
				fun edge(d: Int) = queue[j - d] == 0 || queue[j + d] == 0
				if ((1..inset).any { edge(it) || edge(it * w) }) continue
				if (!recovery && (edge(3 * w - 3) || edge(3 * w + 3))) continue
				val dx = (x - cx) / rx
				val radius = dx * dx + dy * dy
				if (recovery && radius >= .85) return false
				if (radius > .72) outer++
				ink++; ix += x; iy += y
				l = minOf(l, x); r = maxOf(r, x)
				t = minOf(t, y); bottom = y
				if (queue[j - 1] != 2) row++
				if (queue[j - w] != 2) columns[x]++
				runs = maxOf(runs, row, columns[x])
			}
		}
		if (ink == 0) return keepByDefault
		val shift = maxOf(abs(ix.toDouble() / ink - cx) / rx, abs(iy.toDouble() / ink - cy) / ry)
		val density = ink.toDouble() / ((r - l + 1) * (bottom - t + 1))
		val coverage = ink.toDouble() / area
		// Two separated words can have low density. Count the stroke crossings
		// rather than the empty space between them when checking the remainder.
		if (source == Outline.TRIMMED) return runs >= 5 && coverage >= .01
		if (recovery) {
			// A short utterance has a clear margin on all sides. Demand more strokes
			// on broad, non-oval backgrounds where signs and scoreboards are common.
			return coverage in 0.025..0.20 && shift < .17 && density >= .19 &&
				runs >= (if (h * 10 >= w * 13 || compactness >= .978) 3 else 6)
		}
		// Drawn features inside a face tend to trail into the rim or sit off-centre.
		val irregular = perimeter >= 215 && area * 2 >= w * h && coverage >= .10 && runs <= 10 &&
			(shift >= .24 || shift >= .10 && outer * 100 >= ink * 3 && density < .23)
		val illustration = paper < 95 && minOf(r - l, bottom - t) >= 140 && runs < 12
		val legend = area * 100 >= w * h * 95 && shift >= .30 && outer * 10 >= ink
		// Eyes and mouths on a flat fill produce a few widely scattered strokes.
		val sparse = runs <= 6 && density < .18 && (tint > 40 ||
			perimeter >= 225 && w * 4 >= h * 3 && w < 150 && r - l >= 30 && bottom - t >= 24 && coverage < .08)
		return !sparse && !irregular && !illustration && !legend && !(coverage < .02 && tint > 40)
	}

	private fun seeds(threshold: Int, probes: MutableMap<Int, Seed>, checkActive: () -> Unit): List<Seed> {
		labels.fill(0)
		val paper = HashMap<Int, BubbleBounds>()
		val seeds = HashMap<Int, Seed>()
		for (start in pixels.indices) {
			if (start and 65535 == 0) checkActive()
			if (labels[start] != 0) continue
			val label = start + 1
			val light = pixels[start] > threshold
			var size = 0; var head = 0
			var left = width; var right = 0; var strong = 0
			fun add(i: Int) {
				if (labels[i] != 0 || (pixels[i] > threshold) != light) return
				labels[i] = label
				queue[size++] = i
			}
			add(start)
			val top = start / width
			var bottom = top
			while (head < size) {
				val i = queue[head++]
				val x = i % width
				if (x < left) left = x
				if (x + 1 > right) right = x + 1
				val y1 = i / width + 1
				if (y1 > bottom) bottom = y1
				if (if (light) pixels[i] > 226 else pixels[i] < 147) strong++
				if (x > 0) add(i - 1)
				if (x + 1 < width) add(i + 1)
				if (i >= width) add(i - width)
				if (i + width < pixels.size) add(i + width)
			}
			val w = right - left
			val h = bottom - top
			if (size >= 200 && minOf(w, h) >= 14 && size * 8 >= w * h) {
				paper[label] = BubbleBounds(left, top, right, bottom)
			}
			if (top == 0 || strong < 3 || size < 6 || minOf(w, h) < 2 || maxOf(w, h) > 75 || size > 1300) continue
			if (threshold == 130 && !light) ink.add(BubbleBounds(left, top, right, bottom))
			if (threshold == 130 && !light && maxOf(w, h) in 6..44 && strong >= 6 && size * 10 >= w * h) {
				val mark = BubbleBounds(left, top, right, bottom)
				val key = (left + right) / 96 + (top + bottom) / 96 * width
				val spot = probes.getOrPut(key) { Seed(mark, 0, mark) }
				spot.text = spot.text.union(mark)
				spot.marks.add(mark)
			}
			val parent = labels[start - width]
			val box = paper[parent] ?: continue
			if (left <= box.left || right >= box.right || bottom >= box.bottom) continue
			val mark = BubbleBounds(left, top, right, bottom)
			val seed = seeds.getOrPut(parent) { Seed(box, parent, mark) }
			seed.marks.add(mark)
			seed.text = seed.text.union(mark)
		}
		// Keep the paper outline independently of the tap detector. A short reply
		// can have too few separate letters for a reliable simulated tap.
		if (threshold == 185) for (seed in seeds.values) {
			if (alternatives.size >= 48) break
			val b = seed.paper
			val short = minOf(b.width, b.height)
			if (seed.count < 2 || short < 34 || b.width > b.height && short < 55 ||
				b.span !in 65..short * 3 || b.width * b.height > 100_000 || pixels[seed.label - 1] <= threshold
			) continue
			checkActive()
			val edge = trace(b, paperRgb(b, seed.label), seed.label) ?: continue
			val frame = GuidedBubble(edge, 0, 0)
			if (hasLettering(frame, Outline.RECOVERED)) alternatives.add(frame)
		}
		return seeds.values.filter {
			val b = it.paper
			val t = it.text
			(it.count >= 2 || maxOf(t.width, t.height) >= 9) &&
				minOf(b.width, b.height) >= 23 && maxOf(b.width, b.height) < 5 * minOf(b.width, b.height) &&
				t.width * t.height * 100 >= b.width * b.height &&
				abs(t.left + t.right - b.left - b.right) < b.width &&
				abs(t.top + t.bottom - b.top - b.bottom) < b.height
		}.sortedByDescending { it.count }
	}

	private fun probe(
		x: Int, y: Int, area: BubbleBounds, margin: Int, threshold: Int, fits: (BubbleBounds) -> Boolean,
	): GuidedBubble? {
		val left = maxOf(-1, area.left - margin)
		val top = maxOf(-1, area.top - margin)
		val w = minOf(width + 1, area.right + margin) - left
		val h = minOf(height + 1, area.bottom + margin) - top
		fun detect(wide: Boolean): DetectedBubble? {
			val patch = IntArray(w * h)
			val start = maxOf(left, 0)
			val end = minOf(width, left + w)
			for (row in maxOf(top, 0) until minOf(top + h, height)) {
				original.copyInto(patch, (row - top) * w + start - left, row * width + start, row * width + end)
			}
			if (wide && threshold > 220) {
				for (i in 0 until w * h) {
					val light = luma(patch[i])
					if (light in 190..threshold) patch[i] = (patch[i] and 0xff000000.toInt()) or (light - 60) * 0x010101
				}
			}
			return SpeechBubbleDetector(patch, w, h).apply {
				pageBounds = BubbleBounds(-left, -top, this@GuidedPage.width - left, this@GuidedPage.height - top)
			}.find(x - left, y - top, wide, 55, fits)
		}
		val bubble = if (threshold == 0) detect(true) else detect(false) ?: detect(true)
		return bubble?.let { GuidedBubble(it, left, top) }
	}

	private fun candidate(
		seed: Seed, x: Int, y: Int, threshold: Int, fits: (BubbleBounds) -> Boolean,
	): GuidedBubble? {
		val area = seed.paper
		val light = pixels[seed.label - 1] > threshold
		if (!light && (seed.count < 10 || area.width > 3 * area.height) || seed.count > 500) return null
		val marks = seed.marks
		val aligned = marks.count { a ->
			marks.any { b ->
				a !== b && (abs(a.left + a.right - b.left - b.right) <= maxOf(a.width, b.width) / 2 ||
					abs(a.top + a.bottom - b.top - b.bottom) <= maxOf(a.height, b.height) / 2)
			}
		}
		if (marks.size >= 3 && aligned * 2 < marks.size) return null
		if (!light && aligned * 5 < marks.size * 3) return null
		val text = seed.text
		val centered = abs(text.left + text.right - area.left - area.right) * 3 <= area.width &&
			abs(text.top + text.bottom - area.top - area.bottom) * 3 <= area.height
		val contour = trace(area, paperRgb(area, seed.label), label = seed.label) ?: return null
		val complexity = contour.points.size * 5 / (area.width + area.height)
		if (complexity > 52 || marks.size < 5 && (!centered || complexity > 27)) return null

		var sum = 0; var chr = 0; var paper = 0
		for (row in area.top until area.bottom) {
			for (i in row * width + area.left until row * width + area.right) {
				if (labels[i] == seed.label) {
					sum += pixels[i]
					val c = original[i]
					chr += abs((c shr 16 and 255) - (c and 255))
					paper++
				}
			}
		}
		if (paper == 0) return null
		val mean = sum / paper
		if (chr > paper * 65 && mean < 210) return null
		if (mean in 60..164 || !greyPage && mean in 165..200 && marks.size < 16) return null
		val coverage = marks.sumOf { it.width * it.height } * 100 / maxOf(1, text.width * text.height)
		val letter = marks.map { maxOf(it.width, it.height) }.sorted()[marks.size / 2]
		val pad = minOf(text.left - area.left, area.right - text.right, text.top - area.top, area.bottom - text.bottom)
		if (letter <= 4 && marks.size > 15 || marks.size == 2 && aligned == 0) return null
		if (complexity >= 30 && (pad < 4 || coverage < 15) && !(greyPage && seed.count >= 40)) return null
		val side = minOf(area.width, area.height)
		if (marks.size <= 9 && mean > 220 && area.height > area.width * 2 && letter * 4 > side &&
			paper * 10 < area.width * area.height * 6 && pad * 2 < letter
		) return null
		if (marks.size <= 9 && mean > 220 && paper * 10 < area.width * area.height * 6 &&
			letter * 3 > side && maxOf(area.width, area.height) > 2 * side
		) return null
		if (!greyPage && mean in 165..238 && area.width * area.height < 2 * text.width * text.height && side > 95 &&
			(marks.size < 12 || mean > 214 && pad < 10)
		) return null
		val margin = (maxOf(area.width, area.height) * 3 / 2).coerceIn(45, 250)
		val hit = probe(x, y, area, margin, threshold, fits)
		if (hit != null) {
			if (seed.count < 2 && minOf(hit.bounds.width, hit.bounds.height) * 20 < width) return null
			if (isLeakedBox(hit.bounds, text, marks.size)) return null
			return hit
		}
		if (greyPage && seed.count >= 35 && complexity <= 46 && mean >= 170 && coverage >= 10) return GuidedBubble(contour, 0, 0)
		if (!light || !centered || complexity > 27 || seed.count < 6 || aligned * 5 < marks.size * 4 ||
			coverage < 28 || pad < 3 || pad * 3 < letter && marks.size < 12 || mean < 240 && (coverage < 40 || complexity > 24)
		) return null
		return GuidedBubble(contour, 0, 0)
	}

	/** Average colour of a seed's paper. Its first pixel sits on the anti-aliased rim, too dark to judge the inside by. */
	private fun paperRgb(area: BubbleBounds, label: Int): Int {
		var r = 0L; var g = 0L; var b = 0L; var n = 0
		for (row in area.top until area.bottom) {
			for (i in row * width + area.left until row * width + area.right) {
				if (labels[i] != label) continue
				val c = original[i]
				r += c shr 16 and 255; g += c shr 8 and 255; b += c and 255; n++
			}
		}
		if (n == 0) return original[label - 1]
		return (0xff shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
	}

	/** Track 3: flat rectangles of any colour holding lettering. Caption boxes have no balloon paper for the other tracks. */
	private fun captionBoxes(checkActive: () -> Unit, peak: Boolean = false): List<GuidedBubble> {
		val out = ArrayList<GuidedBubble>()
		val n = width * height
		if (peak) for (i in original.indices) labels[i] = if (brightest(original[i]) >= 110) -1 else 0
		else labels.fill(0)
		var id = 0
		for (s in 0 until n) {
			if (s % 65536 == 0) checkActive()
			val level = labels[s]
			if (level > 0) continue
			// Start a peak flood only on a long horizontal stretch of paper.
			// Tiny fragments and lettering do not need their own components.
			if (peak && (s % 8 != 0 || s % width + 32 >= width || labels[s + 8] != level ||
					labels[s + 16] != level || labels[s + 24] != level || labels[s + 32] != level)) continue
			val fill = original[s]
			labels[s] = ++id
			var size = 1
			var head = 0
			queue[0] = s
			var l = s % width; var r = l; var t = s / width; var b = t
			while (head < size) {
				val i = queue[head++]
				val x = i % width; val y = i / width
				if (x < l) l = x
				if (x > r) r = x
				if (y < t) t = y
				if (y > b) b = y
				for (o in 0..3) {
					val j = when (o) { 0 -> if (x > 0) i - 1 else -1; 1 -> if (x + 1 < width) i + 1 else -1; 2 -> i - width; else -> i + width }
					if (j < 0 || j >= n || labels[j] != level || !peak && colorDist(original[j], fill) > 22) continue
					labels[j] = id
					queue[size++] = j
				}
			}
			if (size < 300) continue
			val box = BubbleBounds(l, t, r + 1, b + 1)
			val frame = if (peak) gradientCaption(box, id, size, level == -1) else captionAt(box, id, size, fill)
			if (frame != null) out.add(frame)
		}
		return out
	}

	private fun brightest(c: Int) = maxOf(c shr 16 and 255, c shr 8 and 255, c and 255)

	// Printed gradients can change luminance as much as the text. At least
	// one channel stays bright across the paper while black ink absorbs all three.
	private fun gradientCaption(b: BubbleBounds, id: Int, size: Int, light: Boolean): GuidedBubble? {
		val w = b.width; val h = b.height
		if (w !in 64..width / 2 || h !in 25..155 || w < h || size * 100 !in w * h * 45..w * h * 94) return null
		val rows = (b.top until b.bottom).count { y ->
			val i = y * width + b.left
			labels[i + 5] == id && labels[i + w - 6] == id
		}
		val cols = (b.left until b.right).count { x ->
			labels[(b.top + 2) * width + x] == id && labels[(b.bottom - 3) * width + x] == id
		}
		if (rows * 2 < h || cols * 4 < w) return null
		// Sample the margins, not the lettering. Flat coloured title cards
		// and shaded drawings can also have strong edges inside a rectangle.
		fun margin(y: Int) = paperRgb(b.copy(top = y, bottom = y + 3), id)
		val top = margin(b.top + 3)
		val bottom = margin(b.bottom - 6)
		if (light) {
			if (abs(chroma(top) - chroma(bottom)) < 27 || minOf(brightest(top), brightest(bottom)) < 150) return null
		} else if (brightest(top) > 60 || colorDist(top, bottom) > 12) return null
		val paper = paperRgb(b, id)
		val edge = trace(b, paper, id) ?: return null
		if (edge.points.size > 5 * (w + h)) return null
		val frame = GuidedBubble(edge, 0, 0)
		val crossings = IntArray(h)
		paint(frame) { x, y, i ->
			if (x in 3 until w - 3 && y in 3 until h - 3 &&
				(brightest(original[i]) < 110) == light && (brightest(original[i - 1]) >= 110) == light
			) crossings[y]++
		}
		var lines = 0; var run = 0; var most = 0; var total = 0
		for (c in crossings) {
			if (c >= 3) {
				run++; most = maxOf(most, c)
			} else {
				if (run >= 4 && most >= 6) { lines++; total += run }
				run = 0; most = 0
			}
		}
		if (lines < 2 || total * 3 < h || !light && total * 5 < h * 2) return null
		return frame
	}

	private fun captionAt(box: BubbleBounds, id: Int, size: Int, fill: Int): GuidedBubble? {
		val bw = box.width; val bh = box.height
		val area = bw * bh
		if (bw < 24 || bh < 16 || area > width * height / 12 || bw > width * 9 / 10 || bw > bh * 14 || bh > bw * 14) return null
		if (size * 100 < area * 45 || size * 100 > area * 96) return null
		fun member(x: Int, y: Int) = labels[y * width + x] == id
		// A rectangle: nearly every row and column reaches both sides of the box.
		val rows = (box.top until box.bottom).count { y ->
			(member(box.left, y) || member(box.left + 1, y)) && (member(box.right - 1, y) || member(box.right - 2, y))
		}
		val cols = (box.left until box.right).count { x ->
			(member(x, box.top) || member(x, box.top + 1)) && (member(x, box.bottom - 1) || member(x, box.bottom - 2))
		}
		val reverse = luma(fill) < 75 && bw >= 64 && bh >= 30
		val required = if (reverse) 7 else 9
		if (rows * 10 < bh * required || cols * 10 < bw * required) return null
		// Crisp sides: two pixels out, the page is clearly another colour (or the page ends).
		var sides = 0; var probes = 0
		fun probe(x: Int, y: Int) {
			probes++
			if (x !in 0 until width || y !in 0 until height || colorDist(original[y * width + x], fill) > 40) sides++
		}
		for (x in box.left until box.right step 2) { probe(x, box.top - 2); probe(x, box.bottom + 1) }
		for (y in box.top until box.bottom step 2) { probe(box.left - 2, y); probe(box.right + 1, y) }
		if (sides * 10 < probes * 7) return null
		val fl = luma(fill)
		fun ink(x: Int, y: Int) = abs(pixels[y * width + x] - fl) >= 60
		// Lettering: one or more lines (rows, or columns for vertical scripts) dense with letter strokes.
		fun lettered(across: Boolean): Boolean {
			val lo = if (across) box.top + 2 else box.left + 2
			val hi = if (across) box.bottom - 2 else box.right - 2
			val a0 = if (across) box.left + 2 else box.top + 2
			val a1 = if (across) box.right - 2 else box.bottom - 2
			var lines = 0; var lineRows = 0; var run = 0; var inkTotal = 0; var best = 0; var words = 0
			var shortest = 999; var tallest = 0; var reach = 0
			for (k in lo..hi) {
				var c = 0; var flips = 0; var prev = false
				if (k < hi) for (a in a0 until a1) {
					val v = if (across) ink(a, k) else ink(k, a)
					if (v) c++
					if (v && !prev) flips++
					prev = v
				}
				inkTotal += c
				if (c >= 2) { run++; best = maxOf(best, flips) } else if (run in 1..3) {
					run = 0; best = 0 // dots and vowel marks between lines (Arabic, Thai, Hindi)
				} else if (run > 0 && best < 3) {
					run = 0; best = 0 // a rule or a lone stroke, not a line of letters (joined scripts still split somewhere)
				} else if (run > 0) {
					if (run > 72) return false
					// Words on this line: ink groups split by gaps of at least a third of the line height.
					var groups = 0; var gap = run
					for (a in a0 until a1) {
						if ((k - run until k).any { if (across) ink(a, it) else ink(it, a) }) {
							if (gap * 3 >= run) groups++
							gap = 0
						} else gap++
					}
					words = maxOf(words, groups)
					val first = (a0 until a1).firstOrNull { a -> (k - run until k).any { if (across) ink(a, it) else ink(it, a) } } ?: a0
					val last = (a1 - 1 downTo a0).firstOrNull { a -> (k - run until k).any { if (across) ink(a, it) else ink(it, a) } } ?: a0
					reach = maxOf(reach, last - first)
					shortest = minOf(shortest, run); tallest = maxOf(tallest, run)
					lines++; lineRows += run; run = 0; best = 0
				}
			}
			val inner = (hi - lo) * (a1 - a0)
			// Two lines, or several words on one: a lone word in a box is a sign, label or score.
			// One font size, and the longest line fills most of the box: a panel with a doodle and a sound effect does neither.
			return lines in 1..14 && (lines >= 2 || words >= 2) && lineRows * 4 >= hi - lo && inkTotal * 100 in inner * 4..inner * 50 &&
				tallest <= shortest * 5 / 2 && reach * 2 >= a1 - a0
		}
		if (!lettered(true) && !lettered(false)) return null
		return captionFrame(box, fill)
	}

	private fun captionFrame(box: BubbleBounds, fill: Int): GuidedBubble {
		val bw = box.width; val bh = box.height
		val pts = IntArray(4 * (bw + bh))
		var k = 0
		for (x in box.left until box.right) { pts[k++] = x; pts[k++] = box.top }
		for (y in box.top until box.bottom) { pts[k++] = box.right; pts[k++] = y }
		for (x in box.right downTo box.left + 1) { pts[k++] = x; pts[k++] = box.bottom }
		for (y in box.bottom downTo box.top + 1) { pts[k++] = box.left; pts[k++] = y }
		return GuidedBubble(DetectedBubble(box, pts, fill, null, 1), 0, 0)
	}

	private fun isLeakedBox(box: BubbleBounds, text: BubbleBounds, markCount: Int): Boolean {
		val bArea = box.width.toLong() * box.height.toLong()
		val tArea = maxOf(1L, text.width.toLong() * text.height.toLong())
		if (box.width > width * 65 / 100 && box.height < 60 && markCount < 30) return true
		if (markCount >= 4 && bArea > tArea * 15 && (box.width > width * 38 / 100 || box.height > height * 28 / 100)) return true
		if (bArea > tArea * 6 && (box.width > width * 40 / 100 || box.height > height * 26 / 100)) {
			if (abs(box.cx - text.cx) * 4 > box.width || abs(box.cy - text.cy) * 4 > box.height) return true
		}
		return false
	}

	// ---- Stage 2: Van Herk Morphological Top-Hat + Exact EDT Stroke-Physics Engine ----

	private var isCreditsPage = false
	private var paperWhite = 225
	private var gutterTone = -1
	private var profileMiss = false
	private var lastInkMask: ByteArray? = null
	private var lastWallMask: ByteArray? = null
	private var floodGen = 10

	private fun extractTextBlocks(found: List<GuidedBubble>, checkActive: () -> Unit): List<TextBlock> {
		isCreditsPage = false
		// Compute half-res max/min downsampled grids, then Van Herk Closing (bgLight) & Opening (bgDark).
		val hw = (width + 1) / 2
		val hh = (height + 1) / 2
		val hi = IntArray(hw * hh)
		val lo = IntArray(hw * hh)
		for (hy in 0 until hh) {
			val y0 = hy * 2
			val y1 = minOf(height - 1, y0 + 1)
			val r0 = y0 * width; val r1 = y1 * width; val hOff = hy * hw
			for (hx in 0 until hw) {
				val x0 = hx * 2
				val x1 = minOf(width - 1, x0 + 1)
				val a = pixels[r0 + x0]; val b = pixels[r0 + x1]
				val c = pixels[r1 + x0]; val d = pixels[r1 + x1]
				hi[hOff + hx] = maxOf(maxOf(a, b), maxOf(c, d))
				lo[hOff + hx] = minOf(minOf(a, b), minOf(c, d))
			}
		}
		// Closing = erode(dilate(hi)), Opening = dilate(erode(lo)) with r = 8 (33px full-res span -> handles bold webtoon).
		val tmp = IntArray(hw * hh)
		val bgLight = IntArray(hw * hh)
		val bgDark = IntArray(hw * hh)
		val mLen = maxOf(hw, hh)
		val lineIn = IntArray(mLen); val lineOut = IntArray(mLen)
		val pref = IntArray(mLen); val suff = IntArray(mLen)
		morph2D(hi, bgLight, tmp, hw, hh, 8, isMax = true, lineIn, lineOut, pref, suff)
		morph2D(bgLight, hi, tmp, hw, hh, 8, isMax = false, lineIn, lineOut, pref, suff)
		morph2D(lo, bgDark, tmp, hw, hh, 8, isMax = false, lineIn, lineOut, pref, suff)
		morph2D(bgDark, lo, tmp, hw, hh, 8, isMax = true, lineIn, lineOut, pref, suff)
		// hi now holds Closing (bgLight), lo now holds Opening (bgDark).
		checkActive()

		// Mark already-found Track 1 bubbles as -1 in labels[] so Track 2 skips them immediately.
		labels.fill(0)
		for (b in found) {
			val bl = b.bounds.left.coerceIn(0, width)
			val br = b.bounds.right.coerceIn(0, width)
			val bt = b.bounds.top.coerceIn(0, height)
			val bb = b.bounds.bottom.coerceIn(0, height)
			for (ry in bt until bb) {
				val off = ry * width
				for (rx in bl until br) labels[off + rx] = -1
			}
		}

		// Dual Top-Hat binarization: extracts glyphs of any density up to 32px stroke while big dark fills vanish.
		val inkMask = ByteArray(pixels.size)
		val wallMask = ByteArray(pixels.size)
		for (y in 0 until height) {
			val hRow = (y shr 1) * hw
			val rowOff = y * width
			for (x in 0 until width) {
				val idx = rowOff + x
				val v = pixels[idx]
				val hIdx = hRow + (x shr 1)
				val tb = hi[hIdx] - v
				val tw = v - lo[hIdx]
				inkMask[idx] = when {
					v <= 125 && tb >= 52 -> 1
					v >= 175 && tw >= 58 -> 2
					else -> 0
				}
			}
		}

		val glyphs = ArrayList<Glyph>(256)
		for (pol in 1..2) {
			for (i in labels.indices) if (labels[i] > 0) labels[i] = 0
			val pb = pol.toByte()
			for (start in pixels.indices) {
				if (start and 65535 == 0) checkActive()
				if (inkMask[start] != pb || labels[start] != 0) continue
				val label = start + 1
				var size = 0; var head = 0
				labels[start] = label; queue[size++] = start
				var left = start % width; var right = left + 1
				val top = start / width; var bottom = top + 1
				var inkSum = 0; var chrSum = 0
				var minL = 255; var maxL = 0
				while (head < size) {
					val i = queue[head++]
					val x = i % width; val y = i / width
					if (x < left) left = x
					if (x + 1 > right) right = x + 1
					if (y + 1 > bottom) bottom = y + 1
					val lv = pixels[i]
					inkSum += lv
					if (lv < minL) minL = lv
					if (lv > maxL) maxL = lv
					chrSum += chroma(original[i])
					if (x > 0 && inkMask[i - 1] == pb && labels[i - 1] == 0) { labels[i - 1] = label; queue[size++] = i - 1 }
					if (x + 1 < width && inkMask[i + 1] == pb && labels[i + 1] == 0) { labels[i + 1] = label; queue[size++] = i + 1 }
					if (y > 0 && inkMask[i - width] == pb && labels[i - width] == 0) { labels[i - width] = label; queue[size++] = i - width }
					if (y + 1 < height && inkMask[i + width] == pb && labels[i + width] == 0) { labels[i + width] = label; queue[size++] = i + width }
				}
				val w = right - left; val h = bottom - top
				if (size > 2000 || w > 170 || h > 56 || (w > 130 && h > 40)) {
					for (k in 0 until size) wallMask[queue[k]] = pb
					continue
				}
				if (size < 3 || h < 3 || w < 1) continue
				val meanInk = inkSum / size
				val meanInkChr = chrSum / size
				if (pol == 1 && (meanInk > 105 || minL > 68 || meanInkChr > 50)) continue
				if (pol == 2 && (meanInk < 185 || maxL < 215 || meanInkChr > 55)) continue

				val rL = maxOf(0, left - 2); val rR = minOf(width - 1, right + 1)
				val rT = maxOf(0, top - 2); val rB = minOf(height - 1, bottom + 1)
				var bgCount = 0; var extCount = 0
				var extR = 0; var extG = 0; var extB = 0; var extL = 0
				val threshL = if (pol == 1) meanInk + 62 else meanInk - 62
				for (ry in rT..rB) {
					val off = ry * width
					val onEdgeY = ry < top || ry >= bottom
					for (rx in rL..rR) {
						if (!onEdgeY && rx >= left && rx < right) continue
						val idx = off + rx
						if (inkMask[idx] == pb) continue
						bgCount++
						val lv = pixels[idx]
						if (if (pol == 1) lv >= threshL else lv <= threshL) {
							val c = original[idx]
							extCount++
							extR += c shr 16 and 255
							extG += c shr 8 and 255
							extB += c and 255
							extL += lv
						}
					}
				}
				if (bgCount < 4 || extCount * 2 < bgCount) continue
				val bgR = extR / extCount; val bgG = extG / extCount; val bgB = extB / extCount
				val bgL = extL / extCount
				val bgRgb = (0xff shl 24) or (bgR shl 16) or (bgG shl 8) or bgB
				val contrast = abs(bgL - meanInk)
				if (contrast < 86) continue
				if (pol == 1 && bgL < 105) continue
				if (pol == 2 && bgL > 120) continue

				var flat = 0
				for (ry in rT..rB) {
					val off = ry * width
					val onEdgeY = ry < top || ry >= bottom
					for (rx in rL..rR) {
						if (!onEdgeY && rx >= left && rx < right) continue
						val idx = off + rx
						if (inkMask[idx] == pb) continue
						if (colorDist(original[idx], bgRgb) <= 36) flat++
					}
				}
				val bgFlat = flat * 100 / bgCount
				if (bgFlat < 74) continue

				var maxCross = 0
				for (f in 1..3) {
					val sy = top + h * f / 4
					var runs = 0; var prevIn = false
					val rowOff = sy * width
					for (rx in left until right) {
						val cur = labels[rowOff + rx] == label
						if (cur && !prevIn) runs++
						prevIn = cur
					}
					if (runs > maxCross) maxCross = runs
					val sx = left + w * f / 4
					runs = 0; prevIn = false
					for (ry in top until bottom) {
						val cur = labels[ry * width + sx] == label
						if (cur && !prevIn) runs++
						prevIn = cur
					}
					if (runs > maxCross) maxCross = runs
				}

				glyphs.add(Glyph(BubbleBounds(left, top, right, bottom), size, pol, bgRgb, bgL, bgFlat, contrast, maxCross))
			}
		}

		lastInkMask = inkMask
		lastWallMask = wallMask
		return clusterGlyphs(glyphs, inkMask, wallMask, checkActive)
	}

	private fun clearPath(
		a: Glyph, b: Glyph, pol: Byte, bgRgb: Int, inkMask: ByteArray, wallMask: ByteArray,
	): Boolean {
		val x0 = a.cx; val y0 = a.cy; val x1 = b.cx; val y1 = b.cy
		val dist = maxOf(abs(x1 - x0), abs(y1 - y0))
		if (dist <= 3) return true
		val steps = maxOf(2, dist / 2)
		var bad = 0
		for (s in 1 until steps) {
			val x = x0 + (x1 - x0) * s / steps
			val y = y0 + (y1 - y0) * s / steps
			if (x in a.box.left until a.box.right && y in a.box.top until a.box.bottom) continue
			if (x in b.box.left until b.box.right && y in b.box.top until b.box.bottom) continue
			val idx = y * width + x
			if (wallMask[idx] == pol) return false
			if (inkMask[idx] != pol && colorDist(original[idx], bgRgb) > 52) {
				if (++bad >= 2) return false
			}
		}
		return true
	}

	private fun clearRectBetween(a: BubbleBounds, b: BubbleBounds, pol: Byte, bgRgb: Int, inkMask: ByteArray, wallMask: ByteArray): Boolean {
		val xL = maxOf(a.left, b.left); val xR = minOf(a.right, b.right)
		val yT = minOf(a.bottom, b.bottom); val yB = maxOf(a.top, b.top)
		if (xR <= xL || yB <= yT) return true
		var bad = 0; var total = 0
		val sx = maxOf(1, (xR - xL) / 12); val sy = maxOf(1, (yB - yT) / 6)
		for (y in yT until yB step sy) {
			val off = y * width
			for (x in xL until xR step sx) {
				val idx = off + x
				total++
				if (wallMask[idx] == pol) return false
				if (inkMask[idx] != pol && colorDist(original[idx], bgRgb) > 48) bad++
			}
		}
		return total == 0 || bad * 5 < total
	}

	private fun buildTextBlock(list: ArrayList<Glyph>): TextBlock {
		var box = list[0].box
		var sumR = 0; var sumG = 0; var sumB = 0; var sumL = 0
		var sumFlat = 0; var sumContrast = 0; var richCross = 0
		val hs = IntArray(list.size); val ws = IntArray(list.size)
		for (k in list.indices) {
			val g = list[k]
			box = box.union(g.box)
			sumR += g.bgRgb shr 16 and 255
			sumG += g.bgRgb shr 8 and 255
			sumB += g.bgRgb and 255
			sumL += g.bgLuma
			sumFlat += g.bgFlat
			sumContrast += g.contrast
			if (g.crossings >= 2) richCross++
			hs[k] = g.h; ws[k] = g.w
		}
		hs.sort(); ws.sort()
		val medH = hs[hs.size / 2]
		val medW = ws[ws.size / 2]
		val medSpan = maxOf(medH, medW)
		var aligned = 0; var consistent = 0
		var maxLineLen = 0
		val lim = minOf(list.size, 80)
		val rowSort = ArrayList<Glyph>(lim)
		val colSort = ArrayList<Glyph>(lim)
		for (i in 0 until lim) {
			val a = list[i]
			if (a.h * 2 >= medH && a.h <= medH * 2 + 4 || a.span * 2 >= medSpan && a.span <= medSpan * 2 + 5) consistent++
			var hasNeighbor = false
			rowSort.clear(); colSort.clear()
			val yTol = maxOf(4, medH * 6 / 10)
			val xTol = maxOf(4, medW * 6 / 10)
			for (j in 0 until lim) {
				val b = list[j]
				if (abs(a.cy - b.cy) <= yTol) rowSort.add(b)
				if (abs(a.cx - b.cx) <= xTol) colSort.add(b)
				if (i != j && !hasNeighbor) {
					val row = abs(a.cy - b.cy) <= maxOf(a.h, b.h) / 2 + 2 &&
						maxOf(a.box.left - b.box.right, b.box.left - a.box.right) <= maxOf(14, maxOf(a.h, b.h) * 2)
					val col = abs(a.cx - b.cx) <= maxOf(a.w, b.w) / 2 + 2 &&
						maxOf(a.box.top - b.box.bottom, b.box.top - a.box.bottom) <= maxOf(14, maxOf(a.w, b.w) * 2)
					if (row || col) hasNeighbor = true
				}
			}
			if (hasNeighbor) aligned++
			if (rowSort.size > maxLineLen) {
				rowSort.sortBy { it.box.left }
				val maxStepX = minOf(40, maxOf(10, medH * 16 / 10))
				var run = 1; var prevR = rowSort[0].box.right
				for (k in 1 until rowSort.size) {
					val g = rowSort[k]
					if (g.box.left - prevR <= maxStepX) {
						run++
						if (run > maxLineLen) maxLineLen = run
					} else run = 1
					if (g.box.right > prevR) prevR = g.box.right
				}
			}
			if (colSort.size > maxLineLen) {
				colSort.sortBy { it.box.top }
				val maxStepY = minOf(36, maxOf(10, medW * 16 / 10))
				var run = 1; var prevB = colSort[0].box.bottom
				for (k in 1 until colSort.size) {
					val g = colSort[k]
					if (g.box.top - prevB <= maxStepY) {
						run++
						if (run > maxLineLen) maxLineLen = run
					} else run = 1
					if (g.box.bottom > prevB) prevB = g.box.bottom
				}
			}
		}
		if (lim < list.size) {
			aligned = aligned * list.size / lim
			consistent = consistent * list.size / lim
		}
		val bgRgb = (0xff shl 24) or ((sumR / list.size) shl 16) or ((sumG / list.size) shl 8) or (sumB / list.size)
		return TextBlock(
			list, list[0].pol, box, bgRgb, sumL / list.size,
			medH, medW, sumFlat / list.size, sumContrast / list.size,
			aligned, consistent, richCross, maxLineLen,
		)
	}

	private fun clusterGlyphs(
		glyphs: List<Glyph>, inkMask: ByteArray, wallMask: ByteArray, checkActive: () -> Unit,
	): List<TextBlock> {
		val n = glyphs.size
		if (n == 0) return emptyList()
		val parent = IntArray(n) { it }
		fun find(i: Int): Int {
			var r = i
			while (parent[r] != r) r = parent[r]
			var c = i
			while (c != r) { val nxt = parent[c]; parent[c] = r; c = nxt }
			return r
		}
		fun union(a: Int, b: Int) {
			val ra = find(a); val rb = find(b)
			if (ra != rb) parent[ra] = rb
		}

		val cell = 44
		val gw = (width + cell - 1) / cell
		val gh = (height + cell - 1) / cell
		val grid = HashMap<Int, ArrayList<Int>>(n)
		for (i in 0 until n) {
			val g = glyphs[i]
			grid.getOrPut((g.cy / cell) * gw + (g.cx / cell)) { ArrayList(4) }.add(i)
		}

		for (i in 0 until n) {
			if (i and 255 == 0) checkActive()
			val a = glyphs[i]
			val gx = a.cx / cell; val gy = a.cy / cell
			val pb = a.pol.toByte()
			for (dy in -1..1) {
				val ny = gy + dy
				if (ny !in 0 until gh) continue
				for (dx in -1..1) {
					val nx = gx + dx
					if (nx !in 0 until gw) continue
					val bucket = grid[ny * gw + nx] ?: continue
					for (j in bucket) {
						if (j <= i) continue
						val b = glyphs[j]
						if (a.pol != b.pol || colorDist(a.bgRgb, b.bgRgb) > 32) continue
						val gapX = maxOf(0, maxOf(a.box.left - b.box.right, b.box.left - a.box.right))
						val gapY = maxOf(0, maxOf(a.box.top - b.box.bottom, b.box.top - a.box.bottom))
						val refH = maxOf(minOf(a.h, b.h), 5)
						val refW = maxOf(minOf(a.w, b.w), 5)
						val tiny = minOf(a.span, b.span) <= 5
						val similarH = tiny || maxOf(a.h, b.h) * 10 <= minOf(a.h, b.h) * 24
						val similarS = tiny || maxOf(a.span, b.span) * 10 <= minOf(a.span, b.span) * 26
						val maxGapX = minOf(40, maxOf(7, refH * 14 / 10))
						val maxGapY = minOf(32, maxOf(7, refH * 12 / 10))
						val horiz = similarH && gapX <= maxGapX &&
							(gapY == 0 || abs(a.cy - b.cy) <= maxOf(a.h, b.h) * 55 / 100)
						val vert = similarS && gapY <= maxGapY &&
							(gapX == 0 || abs(a.cx - b.cx) <= maxOf(a.w, b.w) * 65 / 100)
						val wrap = similarS && gapX <= minOf(18, refW) && gapY <= minOf(18, refH)
						if (!horiz && !vert && !wrap) continue
						val avgBg = (((a.bgRgb shr 16 and 255) + (b.bgRgb shr 16 and 255)) / 2 shl 16) or
							(((a.bgRgb shr 8 and 255) + (b.bgRgb shr 8 and 255)) / 2 shl 8) or
							(((a.bgRgb and 255) + (b.bgRgb and 255)) / 2)
						if (clearPath(a, b, pb, avgBg, inkMask, wallMask)) union(i, j)
					}
				}
			}
		}

		val groups = HashMap<Int, ArrayList<Glyph>>()
		for (i in 0 until n) groups.getOrPut(find(i)) { ArrayList() }.add(glyphs[i])

		val rawBlocks = ArrayList<TextBlock>()
		var tinyDenseGlyphs = 0
		var tinyMinY = height; var tinyMaxY = 0
		for (list in groups.values) {
			if (list.size < 2) continue
			var minY = height; var maxY = 0; var tinyC = 0
			for (g in list) {
				if (g.box.top < minY) minY = g.box.top
				if (g.box.bottom > maxY) maxY = g.box.bottom
				if (g.h <= 20) tinyC++
			}
			if (list.size > 160 && (maxY - minY) > height * 32 / 100 && tinyC * 10 >= list.size * 7) {
				tinyDenseGlyphs += list.size
				if (minY < tinyMinY) tinyMinY = minY
				if (maxY > tinyMaxY) tinyMaxY = maxY
				continue
			}
			if (list.size > 280) continue
			val tb = buildTextBlock(list)
			if (tb.box.height > height * 45 / 100 || tb.box.width > width * 78 / 100) continue
			rawBlocks.add(tb)
		}
		if (tinyDenseGlyphs >= 240 && (tinyMaxY - tinyMinY) > height * 35 / 100) isCreditsPage = true
		if (!isCreditsPage) {
			var allTiny = tinyDenseGlyphs
			var aMinY = tinyMinY; var aMaxY = tinyMaxY
			for (tb in rawBlocks) {
				if (tb.medH <= 21 && tb.glyphs.size >= 10) {
					allTiny += tb.glyphs.size
					if (tb.box.top < aMinY) aMinY = tb.box.top
					if (tb.box.bottom > aMaxY) aMaxY = tb.box.bottom
				}
			}
			if (allTiny >= 320 && (aMaxY - aMinY) > height * 55 / 100) isCreditsPage = true
		}

		// Level 2: Merge cleanly stacked horizontal lines of the same bubble (Arabic, German, webtoon).
		val merged = ArrayList<TextBlock>(rawBlocks)
		var changed = true
		while (changed) {
			changed = false
			outer@ for (i in merged.indices) {
				val a = merged[i]
				for (j in i + 1 until merged.size) {
					val b = merged[j]
					if (a.pol != b.pol || colorDist(a.bgRgb, b.bgRgb) > 30) continue
					if (maxOf(a.medH, b.medH) * 10 > minOf(a.medH, b.medH) * 19 + 4) continue
					val overlapX = minOf(a.box.right, b.box.right) - maxOf(a.box.left, b.box.left)
					val minW = minOf(a.box.width, b.box.width)
					if (overlapX * 10 < minW * 3) continue
					val gapY = maxOf(a.box.top - b.box.bottom, b.box.top - a.box.bottom)
					val maxLineGap = minOf(38, maxOf(10, maxOf(a.medH, b.medH) * 18 / 10))
					if (gapY !in -4..maxLineGap) continue
					val combined = a.box.union(b.box)
					if (combined.height > height * 42 / 100 || combined.width > width * 75 / 100) continue
					if (a.glyphs.size + b.glyphs.size > 260) continue
					if (!clearRectBetween(a.box, b.box, a.pol.toByte(), a.bgRgb, inkMask, wallMask)) continue
					val both = ArrayList<Glyph>(a.glyphs.size + b.glyphs.size)
					both.addAll(a.glyphs); both.addAll(b.glyphs)
					merged[i] = buildTextBlock(both)
					merged.removeAt(j)
					changed = true
					break@outer
				}
			}
		}
		merged.sortByDescending { it.glyphs.size }
		return merged
	}

	private fun hasCleanTextInterior(tb: TextBlock): Boolean {
		val inkMask = lastInkMask ?: return false
		val wallMask = lastWallMask ?: return false
		val t = tb.box
		val pol = tb.pol.toByte()
		val bg = tb.bgRgb
		val refBg = if (tb.pol == 1 && tb.bgLuma >= 220) 0xffffffff.toInt() else bg
		val tol = if (tb.pol == 1 && tb.bgLuma >= 220) 46 else 40
		var total = 0; var wallPx = 0; var cleanPx = 0
		val step = if (t.width * t.height > 15000) 2 else 1
		for (y in t.top until t.bottom step step) {
			val off = y * width
			for (x in t.left until t.right step step) {
				val idx = off + x
				total++
				if (wallMask[idx] == pol) {
					wallPx++
				} else if (inkMask[idx] == pol || colorDist(original[idx], refBg) <= tol || colorDist(original[idx], bg) <= 38) {
					cleanPx++
				}
			}
		}
		if (total == 0) return false
		return wallPx * 100 <= total * 3 && cleanPx * 100 >= total * 80
	}

	/**
	 * Precision-first physics typography gate for Track 2:
	 * Rejects manga collars, hair, hands, faces, headers, and SFX.
	 */
	private fun isStrictDialogue(tb: TextBlock, memory: LetterBank, boxed: Boolean): Boolean {
		val n = tb.glyphs.size
		if (n < 5) return false
		val primary = tb.glyphs.count { it.span >= 4 && it.area >= 4 }
		val wideWords = tb.glyphs.count { it.w >= 14 && it.h >= 4 && it.area >= 28 && it.crossings >= 2 }
		val memHits = if (memory.count > 0) tb.glyphs.count { it.span >= 6 && memory.matches(bitmap(it.box), it.span) } else 0
		val onWhite = tb.pol == 1 && tb.bgLuma >= 200
		// Coloured comic: dark letters on plain white paper are lettering, even when soft or crowded.
		val whiteOnColour = onWhite && colourPage && chroma(tb.bgRgb) <= 30
		if (onWhite) {
			if (primary < 8 && wideWords < 3 && memHits < 5) return false
			if (tb.maxLineLen < 5 && wideWords < 3) return false
		} else {
			if (primary < 6 && wideWords < 2 && memHits < 4) return false
			if (tb.maxLineLen < 4 && wideWords < 2) return false
		}
		if (tb.medH > tb.medW * 3 + 4 && tb.maxLineLen < 6) return false
		if (!whiteOnColour && (tb.meanFlat < (if (tb.pol == 2) 78 else 84) || tb.meanContrast < 96)) return false
		val maxH = if (tb.pol == 2) 52 else 40
		if (tb.medH !in 4..maxH) return false
		if (tb.aligned * 10 < n * 75 / 10) return false
		if (tb.consistent * 10 < n * 60 / 10 && wideWords < 3) return false
		if (tb.richCrossings * 10 < n * 40 / 10 && wideWords < 2) return false
		val t = tb.box
		// Reject page headers, titles, and footers in outer top/bottom 6% margins.
		if ((t.bottom > height * 94 / 100 || t.top < height * 6 / 100) && t.height <= 40) return false
		if (t.height <= 10 && n < 8) return false
		val glyphArea = tb.glyphs.sumOf { it.w * it.h }
		if (glyphArea * 100 < maxOf(1, t.width * t.height) * 22) return false
		if (!whiteOnColour && !hasCleanTextInterior(tb)) return false
		// Lazy exact medial-axis EDT only on surviving candidate blocks.
		val (medSw, meanSwCv, blockSwCv) = markStrokeStats(tb.glyphs.map { it.box }, tb.pol == 1, tb.bgLuma)
		if (medSw < 10) return false
		tb.medSw10 = medSw; tb.meanSwCv = meanSwCv; tb.blockSwCv = blockSwCv
		if (meanSwCv > (if (boxed) 48 else if (onWhite) 34 else 38) || blockSwCv > (if (boxed) 40 else if (onWhite) 28 else 36)) return false
		// ChapterFontProfile check on white paper (rejects tiny footnotes/omake & giant logos/SFX).
		// Off-profile lettering (shouts, emphasis) only counts inside a traced outline.
		profileMiss = onWhite && !memory.matchesProfile(tb.medH, medSw)
		// 4-bin Sobel orientation entropy & anti-parallel edge pairing.
		val (entropy100, pairPct) = orientationAndPairing(t, tb.pol == 1, ((medSw * 16 + 50) / 100).coerceIn(2, 10))
		if (entropy100 < (if (onWhite) 120 else 108) || pairPct < (if (onWhite) 52 else 46)) return false
		return true
	}

	private fun colorFloodContainer(tb: TextBlock, fits: (BubbleBounds) -> Boolean): GuidedBubble? {
		// Only flood colored narration boxes or dark/black bubbles (plain white paper is handled by T1 / T2-probe).
		if (tb.pol == 1 && tb.bgLuma >= 208 && chroma(tb.bgRgb) < 22) return null
		val inkMask = lastInkMask ?: return null
		val wallMask = lastWallMask ?: return null
		val t = tb.box
		val padMax = maxOf(maxOf(t.width, t.height) * 2, 160).coerceAtMost(340)
		val limL = maxOf(0, t.left - padMax); val limT = maxOf(0, t.top - padMax)
		val limR = minOf(width, t.right + padMax); val limB = minOf(height, t.bottom + padMax)
		val bg = tb.bgRgb
		val pol = tb.pol.toByte()
		val tol = if (tb.bgLuma > 215 || tb.bgLuma < 45) 36 else 42
		val inkL = maxOf(0, t.left - 3); val inkT = maxOf(0, t.top - 3)
		val inkR = minOf(width, t.right + 3); val inkB = minOf(height, t.bottom + 3)

		val mark = ++floodGen
		val rimMark = ++floodGen
		var size = 0; var head = 0
		for (g in tb.glyphs) {
			val gl = maxOf(limL, g.box.left - 2); val gr = minOf(limR - 1, g.box.right + 1)
			val gt = maxOf(limT, g.box.top - 2); val gb = minOf(limB - 1, g.box.bottom + 1)
			for (ry in gt..gb) {
				val off = ry * width
				for (rx in gl..gr) {
					val idx = off + rx
					if (labels[idx] != mark && inkMask[idx] != pol && wallMask[idx] != pol &&
						colorDist(original[idx], bg) <= tol - 4
					) {
						labels[idx] = mark; queue[size++] = idx
					}
				}
			}
		}
		if (size < 10) return null

		var left = width; var right = 0; var top = height; var bottom = 0
		var leaked = false; var borderHits = 0
		val maxPixels = minOf(pixels.size / 3, maxOf(t.width * t.height * 12, 140000))
		while (head < size) {
			val i = queue[head++]
			val x = i % width; val y = i / width
			if (x < left) left = x
			if (x + 1 > right) right = x + 1
			if (y < top) top = y
			if (y + 1 > bottom) bottom = y + 1
			if (x == limL || x == limR - 1 || y == limT || y == limB - 1) {
				if (x == 0 || x == width - 1 || y == 0 || y == height - 1) borderHits++
				else { leaked = true; break }
			}
			if (size > maxPixels) { leaked = true; break }
			fun tryAdd(ni: Int, nx: Int, ny: Int) {
				if (labels[ni] == mark || wallMask[ni] == pol) return
				if (colorDist(original[ni], bg) <= tol ||
					(inkMask[ni] == pol && nx in inkL until inkR && ny in inkT until inkB)
				) {
					labels[ni] = mark; queue[size++] = ni
				}
			}
			if (x > limL) tryAdd(i - 1, x - 1, y)
			if (x + 1 < limR) tryAdd(i + 1, x + 1, y)
			if (y > limT) tryAdd(i - width, x, y - 1)
			if (y + 1 < limB) tryAdd(i + width, x, y + 1)
		}
		if (leaked) return null
		val area = BubbleBounds(left, top, right, bottom)
		if (area.width < 24 || area.height < 18 || !fits(area)) return null
		val boxArea = area.width * area.height
		// Colored boxes and black bubbles are compact rectangles/ovals (solidity >= 58%, smooth rim <= 25).
		if (size * 100 < boxArea * 58) return null
		val textArea = maxOf(1, t.width * t.height)
		if (boxArea > textArea * 12) return null
		if (abs(area.cx - t.cx) * 3 > area.width && area.width > t.width * 2) return null
		if (abs(area.cy - t.cy) * 3 > area.height && area.height > t.height * 2) return null
		val covered = tb.glyphs.count { it.box.left >= left - 2 && it.box.right <= right + 2 && it.box.top >= top - 2 && it.box.bottom <= bottom + 2 }
		if (covered * 4 < tb.glyphs.size * 3) return null
		if (borderHits > (area.width + area.height) / 2 && boxArea > textArea * 4) return null

		val bL = maxOf(0, left - 2); val bT = maxOf(0, top - 2)
		val bR = minOf(width, right + 2); val bB = minOf(height, bottom + 2)
		for (k in 0 until size) {
			val i = queue[k]
			val x = i % width; val y = i / width
			if (x > bL && labels[i - 1] != mark && colorDist(original[i - 1], bg) > tol) labels[i - 1] = rimMark
			if (x + 1 < bR && labels[i + 1] != mark && colorDist(original[i + 1], bg) > tol) labels[i + 1] = rimMark
			if (y > bT && labels[i - width] != mark && colorDist(original[i - width], bg) > tol) labels[i - width] = rimMark
			if (y + 1 < bB && labels[i + width] != mark && colorDist(original[i + width], bg) > tol) labels[i + width] = rimMark
		}
		for (ry in bT until bB) {
			val off = ry * width
			for (rx in bL until bR) if (labels[off + rx] == rimMark) labels[off + rx] = mark
		}
		val traced = trace(BubbleBounds(bL, bT, bR, bB), bg, mark) ?: return null
		val complexity = traced.points.size * 5 / maxOf(1, traced.bounds.width + traced.bounds.height)
		if (complexity > 25) return null
		return GuidedBubble(traced, 0, 0)
	}

	private fun borderlessContainer(
		tb: TextBlock, fits: (BubbleBounds) -> Boolean, memory: LetterBank, hasEnclosed: Boolean,
	): GuidedBubble? {
		val inkMask = lastInkMask ?: return null
		val wallMask = lastWallMask ?: return null
		if (tb.pol == 1 && tb.bgLuma < (if (greyPage) 172 else 218)) return null
		if (tb.pol == 2 && tb.bgLuma > 55) return null
		val t = tb.box
		// Reject headers, chapter titles, and footers on open background.
		if (t.top < height * 8 / 100 || t.bottom > height * 92 / 100) return null
		// Check chapter font profile & require LetterBank match whenever the chapter uses enclosed bubbles.
		if (!memory.matchesProfile(tb.medH, tb.medSw10)) return null
		val wideWords = tb.glyphs.count { it.w >= 14 && it.h >= 4 && it.crossings >= 2 }
		val memHits = if (memory.count > 0) tb.glyphs.count { it.span >= 6 && memory.matches(bitmap(it.box), it.span) } else 0
		if (memory.count >= 24) {
			if (memHits < maxOf(4, tb.glyphs.size / 4)) return null
		} else if (hasEnclosed) {
			// Page already has enclosed bubbles but chapter font isn't learned yet -> avoid borderless art FPs.
			return null
		} else {
			// Pure borderless page (e.g. Pepper&Carrot, webtoon strip): require unmistakable multi-word typography.
			if (tb.glyphs.size < 9 && wideWords < 3) return null
			if (tb.maxLineLen < 5 && wideWords < 3) return null
			if (tb.meanSwCv > 28 || tb.blockSwCv > 22) return null
			if (tb.aligned * 100 < tb.glyphs.size * 85 || tb.consistent * 100 < tb.glyphs.size * 72) return null
			val (h100, pairPct) = orientationAndPairing(t, tb.pol == 1, ((tb.medSw10 * 16 + 50) / 100).coerceIn(2, 10))
			if (h100 < 128 || pairPct < 58) return null
		}
		if (tb.glyphs.size < 8 && wideWords < 3) return null
		if (tb.maxLineLen < 4 && wideWords < 3) return null
		// Reject thick logo/SFX lettering on open background.
		if (tb.medSw10 > 46 && tb.pol == 1 && tb.medH < 28) return null
		val pad = (tb.medH * 12 / 10).coerceIn(10, 28)
		val bg = if (tb.pol == 1 && tb.bgLuma >= 220) 0xffffffff.toInt() else tb.bgRgb
		val pol = tb.pol.toByte()
		val cx = t.cx; val cy = t.cy
		val n = 36
		val xs = IntArray(n); val ys = IntArray(n)
		var cleanRays = 0
		for (i in 0 until n) {
			val a = i * 2.0 * Math.PI / n
			val dx = cos(a); val dy = sin(a)
			val baseDist = minOf((t.width / 2.0 + 2.0) / (abs(dx) + 1e-4), (t.height / 2.0 + 2.0) / (abs(dy) + 1e-4)).toInt()
			val maxDist = baseDist + pad
			var reach = baseDist
			var bgSteps = 0
			for (d in baseDist..maxDist) {
				val px = (cx + dx * d).toInt()
				val py = (cy + dy * d).toInt()
				if (px !in 0 until width || py !in 0 until height) break
				val idx = py * width + px
				if (wallMask[idx] == pol) break
				if (inkMask[idx] != pol && colorDist(original[idx], bg) > 46 && colorDist(original[idx], tb.bgRgb) > 42) break
				if (colorDist(original[idx], bg) <= 40 || colorDist(original[idx], tb.bgRgb) <= 36) bgSteps++
				reach = d
			}
			if (bgSteps >= 2) cleanRays++
			xs[i] = (cx + dx * reach).toInt().coerceIn(0, width - 1)
			ys[i] = (cy + dy * reach).toInt().coerceIn(0, height - 1)
		}
		if (cleanRays * 20 < n * 13) return null
		val area = BubbleBounds(xs.min(), ys.min(), xs.max() + 1, ys.max() + 1)
		if (minOf(area.width, area.height) < 28 || !fits(area)) return null
		val pts = IntArray(2 * n) { if (it % 2 == 0) xs[it / 2] else ys[it / 2] }
		return GuidedBubble(DetectedBubble(area, pts, tb.bgRgb, null, 1), 0, 0)
	}

	// ---- Main Scan Pipeline ----

	fun scan(
		order: BubbleOrder, fits: (BubbleBounds) -> Boolean, memory: LetterBank, checkActive: () -> Unit = {},
	): List<GuidedBubble> {
		val found = ArrayList<GuidedBubble>()
		val probes = HashMap<Int, Seed>()
		greyPage = pixels.indices.step(13).count { pixels[it] >= 230 } * 260 < pixels.size
		colourPage = original.indices.step(31).count { chroma(original[it]) > 48 } * 31 > original.size / 100

		// Track 1: Proven enclosed bubble detection.
		for (threshold in intArrayOf(185, if (greyPage) 155 else 238, 130)) {
			for (seed in seeds(threshold, probes, checkActive).take(48)) {
				checkActive()
				val t = seed.text
				val mark = seed.centerMark()
				val x = t.cx.coerceIn(mark.left, mark.right)
				val y = t.cy.coerceIn(mark.top, mark.bottom)
				if (found.any { it.bounds.union(t) == it.bounds }) continue
				var fromFallback = false
				val hit = candidate(seed, x, y, threshold, fits) ?: if (pixels[seed.label - 1] > threshold &&
					seed.paper.width * seed.paper.height < t.width * t.height * 6 &&
					seed.count in 4..150 &&
					abs(seed.paper.cx - t.cx) * 7 < seed.paper.width && abs(seed.paper.cy - t.cy) * 7 < seed.paper.height &&
					seed.marks.count { it.span >= 7 && memory.matches(bitmap(it), it.span) } >= maxOf(4, seed.count / 4)
				) {
					val edge = trace(seed.paper, paperRgb(seed.paper, seed.label), label = seed.label) ?: continue
					if (edge.points.size > 6 * (seed.paper.width + seed.paper.height)) continue
					if (isLeakedBox(edge.bounds, t, seed.count)) continue
					fromFallback = true
					GuidedBubble(edge, 0, 0)
				} else continue
				if (!fits(hit.bounds) || hit.bounds.distance(x, y) > 0) continue
				if (fromFallback && found.any { it.overlaps(hit) || hit.includes(it.cx, it.cy) || it.includes(hit.cx, hit.cy) }) continue
				val prior = found.firstOrNull { it.overlaps(hit) }
				if (prior != null) {
					if (!hit.includes(prior.cx, prior.cy) && !prior.includes(hit.cx, hit.cy)) {
						found.add(hit)
						continue
					}
					if (prior.bubble.bodies > hit.bubble.bodies || prior.bubble.bodies == hit.bubble.bodies &&
						prior.bounds.width * prior.bounds.height * 3 > hit.bounds.width * hit.bounds.height * 2
					) continue
					found.remove(prior)
				}
				found.add(hit)
			}
		}

		var attempts = 0
		for (spot in probes.values.sortedByDescending { it.count }) {
			if (spot.count < 3 || attempts >= 15) break
			val t = spot.text
			val mark = spot.centerMark()
			val x = t.cx.coerceIn(mark.left, mark.right)
			val y = t.cy.coerceIn(mark.top, mark.bottom)
			if (found.any { it.includes(x, y) }) continue
			var white = 0; var samples = 0
			for (row in maxOf(0, y - 23)..minOf(height - 1, y + 23) step 2) {
				for (col in maxOf(0, x - 23)..minOf(width - 1, x + 23) step 2) {
					if (pixels[row * width + col] >= 175) white++
					samples++
				}
			}
			if (white * 5 < samples * 3) continue
			checkActive()
			attempts++
			val hit = probe(x, y, BubbleBounds(x, y, x, y), 190, 0, fits)?.takeIf { !isLeakedBox(it.bounds, t, spot.count) }
				?: continue
			val box = hit.bounds
			if (!fits(box) || box.width > box.height * 4 || box.top <= 1 && box.width > box.height * 2) continue
			if (found.none { it.overlaps(hit) || it.includes(hit.cx, hit.cy) || hit.includes(it.cx, it.cy) }) found.add(hit)
		}

		verify(found, memory)
		val pieces = openPapers(if (greyPage) 185 else 225, found, fits, checkActive)

		// Track 2: Van Herk Top-Hat + Exact EDT Stroke-Width CV + Orientation Entropy + ChapterFontProfile.
		val blocks = extractTextBlocks(found, checkActive)
		if (isCreditsPage && found.size <= 1) {
			// Dense screentones can mimic credits. Only keep substantial upright balloons here.
			return ordered(alternatives.filter { fits(it.bounds) && it.bounds.height > it.bounds.width && it.bounds.width >= 70 }, order)
		}
		labels.fill(0)
		floodGen = 10
		val hadEnclosed = found.isNotEmpty()
		for (tb in blocks) {
			checkActive()
			val piece = pieces.firstOrNull { p -> tb.glyphs.count { p.includes(it.cx, it.cy) } * 3 >= tb.glyphs.size * 2 }
			if (!isStrictDialogue(tb, memory, piece != null)) continue
			val alreadyCovered = tb.glyphs.count { g -> found.any { it.includes(g.cx, g.cy) } }
			if (alreadyCovered * 3 >= tb.glyphs.size * 2) continue

			val centerG = tb.glyphs.minBy { it.box.distance(tb.box.cx, tb.box.cy) }
			val sx = tb.box.cx.coerceIn(centerG.box.left, centerG.box.right)
			val sy = tb.box.cy.coerceIn(centerG.box.top, centerG.box.bottom)
			val probeMargin = maxOf(tb.box.width, tb.box.height).coerceIn(80, 260)
			val probed = probe(sx, sy, tb.box, probeMargin, 0, fits)?.takeIf { p ->
				!isLeakedBox(p.bounds, tb.box, tb.glyphs.size) &&
					tb.glyphs.count { p.includes(it.cx, it.cy) } * 3 >= tb.glyphs.size * 2
			}
			val hit = probed ?: if (profileMiss) continue else piece ?: colorFloodContainer(tb, fits) ?: borderlessContainer(tb, fits, memory, hadEnclosed) ?: continue
			if (!fits(hit.bounds)) continue
			if (found.none { it.overlaps(hit) || it.includes(hit.cx, hit.cy) || hit.includes(it.cx, it.cy) }) {
				found.add(hit)
			}
		}

		for (frame in captionBoxes(checkActive) + alternatives) {
			if (fits(frame.bounds) && found.none { it.overlaps(frame) || it.includes(frame.cx, frame.cy) || frame.includes(it.cx, it.cy) }) {
				found.add(frame)
			}
		}
		found.removeAll { !hasLettering(it, Outline.DETECTED) || gridCell(it.bounds) }
		for (frame in typeset) {
			// A long tail can put the centre of the bounding box outside its
			// own balloon and over the lettering of the next one.
			if (fits(frame.bounds) && found.none { it.overlaps(frame) || it.includes(frame.cx, frame.cy) ||
					frame.includes(it.cx, it.cy) && it.includes(it.cx, it.cy) }) found.add(frame)
		}
		// On a full page of aligned small print, an isolated heading can
		// look like the only balloon. Check the surrounding type columns.
		if (found.size == 1 && ink.size >= 400 && found.single().bounds.height > found.single().bounds.width * 2) {
			val columns = IntArray(width / 8 + 1)
			for (m in ink) if (m.width in 8..24 && m.height in 8..24) columns[m.cx / 8]++
			if (columns.count { it >= 12 } >= 10) return emptyList()
		}
		if (!colourPage) return ordered(found, order)
		val captions = captionBoxes(checkActive, peak = true)
		for (frame in captions) {
			if (!fits(frame.bounds)) continue
			val prior = found.filter { it.overlaps(frame) || it.includes(frame.cx, frame.cy) || frame.includes(it.cx, it.cy) }
			// A flat portion of a gradient may already have been read on its own.
			if (prior.isEmpty()) found.add(frame)
			else if (prior.size == 1) {
				val part = prior.single().bounds
				if (part.height * 4 <= frame.bounds.height * 3 && part.width * 10 >= frame.bounds.width * 9 &&
					frame.bounds.overlapArea(part) * 10 >= part.width * part.height * 9) {
					found[found.indexOf(prior.single())] = frame
				}
			}
		}
		val stops = ordered(found, order)
		if (captions.size < 2) return stops
		// Stacked narration boxes sharing a border are read without an
		// intervening speech bubble, even if a nearby panel starts higher.
		val result = stops.toMutableList()
		for (upper in captions) {
			val i = result.indexOf(upper)
			if (i < 0) continue
			val lower = captions.firstOrNull { other ->
				val a = upper.bounds; val b = other.bounds
				abs(a.bottom - b.top) <= 3 && maxOf(a.left, b.left) + minOf(a.width, b.width) * 3 / 4 <= minOf(a.right, b.right)
			} ?: continue
			val j = result.indexOf(lower)
			if (j > i + 1) result.add(i + 1, result.removeAt(j))
		}
		return result
	}

	// Require two intersecting rules. Adjacent narration boxes can share a
	// border, but their dividers do not continue into another row.
	private fun gridCell(b: BubbleBounds): Boolean {
		if (b.width < 55 || b.width < b.height * 3 / 2 || b.height > 110) return false
		fun rule(y: Int, l: Int, r: Int): Boolean {
			if (l < 0 || r > width || y < 3 || y + 3 >= height) return false
			var hits = 0
			for (x in l until r) {
				val i = y * width + x
				if (pixels[i] < 180 && pixels[i - 3 * width] > 210 && pixels[i + 3 * width] > 210) hits++
			}
			return hits * 5 >= (r - l) * 4
		}
		if (b.top < 0 || b.bottom > height || b.left < 0 || b.right > width) return false
		for (y in b.top - 3..b.bottom + 2) {
			if (!rule(y, b.left, b.right)) continue
			if (y in b.top + 6..b.bottom - 6) {
				if (verticalRule(b, b.left + 8, b.right - 8)) return true
			} else if (y >= b.bottom - 5 && y + 18 < height) {
				fun divider(x: Int) = (maxOf(3, x - 3)..minOf(width - 4, x + 3)).any { col ->
					(3..18).count { d ->
						val i = (y + d) * width + col
						pixels[i] < 180 && pixels[i - 3] > 210 && pixels[i + 3] > 210
					} >= 14
				}
				if (rule(y, b.left - 24, b.left) && divider(b.left) ||
					rule(y, b.right, b.right + 24) && divider(b.right)) return true
			}
		}
		return false
	}

	private fun verticalRule(b: BubbleBounds, from: Int, to: Int): Boolean {
		for (x in maxOf(0, from)..minOf(width - 1, to)) {
			var hits = 0
			for (y in b.top until b.bottom) if (pixels[y * width + x] < 180) hits++
			if (hits * 10 >= b.height * 9) return true
		}
		return false
	}

	private fun ordered(found: List<GuidedBubble>, order: BubbleOrder): List<GuidedBubble> {
		if (found.size <= 1) return found
		val rtl = order == BubbleOrder.RTL
		if (width > height && found.none { it.bounds.left < width / 2 - 14 && it.bounds.right > width / 2 + 14 }) {
			val mid = width / 2
			val halves = found.partition { it.cx < mid }
			val a = orderPanels(halves.first, BubbleBounds(0, 0, mid, height), rtl, found)
			val b = orderPanels(halves.second, BubbleBounds(mid, 0, width, height), rtl, found)
			return withoutRepeats(if (rtl) b + a else a + b)
		}
		return withoutRepeats(orderPanels(found, BubbleBounds(0, 0, width, height), rtl, found))
	}

	/**
	 * Light paper that touches a gutter, margin or neighbouring panel floods into one huge region. Cut every
	 * neck narrower than 2r (morphological opening, letters filled in first) and judge each piece on its own.
	 */
	private fun openPapers(t: Int, found: List<GuidedBubble>, fits: (BubbleBounds) -> Boolean, checkActive: () -> Unit): List<GuidedBubble> {
		val n = pixels.size
		val m = ByteArray(n)
		for (i in 0 until n) if (pixels[i] > t) m[i] = 1
		// Gutters and margins are light runs spanning much of the page: drop them so touching bubbles come loose.
		val gut = BooleanArray(n)
		for (y in 0 until height) {
			var x = 0
			while (x < width) {
				if (m[y * width + x] == 0.toByte()) { x++; continue }
				var e = x
				while (e < width && m[y * width + e] != 0.toByte()) e++
				if (e - x >= width * 2 / 5) for (k in x until e) gut[y * width + k] = true
				x = e
			}
		}
		for (x in 0 until width) {
			var y = 0
			while (y < height) {
				if (m[y * width + x] == 0.toByte()) { y++; continue }
				var e = y
				while (e < height && m[e * width + x] != 0.toByte()) e++
				// A vertical gutter can pass through a caption. Match the two
				// ruled sides before removing the gutter splits its lettering.
				if (e - y in 96..320 && x >= 4 && alternatives.size < 48 &&
					(pixels[(y + e) / 2 * width + x - 1] < 200 || pixels[(y + e) / 2 * width + x - 2] < 200)
				) ruledCaption(x, y, e)?.let(alternatives::add)
				if (e - y >= minOf(height, width * 3 / 2) * 2 / 5) for (k in y until e) gut[k * width + x] = true
				y = e
			}
		}
		for (i in 0 until n) if (gut[i]) m[i] = 0
		for (b in found) for (y in maxOf(0, b.bounds.top) until minOf(height, b.bounds.bottom)) {
			m.fill(0, y * width + maxOf(0, b.bounds.left), y * width + minOf(width, b.bounds.right))
		}
		labels.fill(0)
		val letters = ArrayList<BubbleBounds>()
		for (s in 0 until n) {
			if (m[s] != 0.toByte() || labels[s] != 0) continue
			if (s and 65535 == 0) checkActive()
			var size = 0; var head = 0
			labels[s] = -1; queue[size++] = s
			var l = s % width; var r = l; var tp = s / width; var bt = tp; var edge = false
			while (head < size) {
				val i = queue[head++]
				val x = i % width; val y = i / width
				if (x < l) l = x; if (x > r) r = x; if (y > bt) bt = y
				if (x == 0 || y == 0 || x == width - 1 || y == height - 1) edge = true
				if (x > 0 && m[i - 1] == 0.toByte() && labels[i - 1] == 0) { labels[i - 1] = -1; queue[size++] = i - 1 }
				if (x + 1 < width && m[i + 1] == 0.toByte() && labels[i + 1] == 0) { labels[i + 1] = -1; queue[size++] = i + 1 }
				if (y > 0 && m[i - width] == 0.toByte() && labels[i - width] == 0) { labels[i - width] = -1; queue[size++] = i - width }
				if (y + 1 < height && m[i + width] == 0.toByte() && labels[i + width] == 0) { labels[i + width] = -1; queue[size++] = i + width }
			}
			val w = r - l + 1; val h = bt - tp + 1
			if (edge || size < 6 || maxOf(w, h) > 64 || minOf(w, h) < 2 || size > 1600) continue
			for (k in 0 until size) m[queue[k]] = 2
			letters.add(BubbleBounds(l, tp, r + 1, bt + 1))
		}
		// Chamfer 3-4 distance to the nearest non-paper pixel (outside the page counts as non-paper).
		val d = IntArray(n)
		for (y in 0 until height) for (x in 0 until width) {
			val i = y * width + x
			if (m[i] == 0.toByte()) continue
			var v = 3
			if (x > 0 && y > 0) {
				v = minOf(d[i - 1] + 3, d[i - width] + 3, d[i - width - 1] + 4, if (x + 1 < width) d[i - width + 1] + 4 else 4)
			}
			d[i] = v
		}
		for (y in height - 1 downTo 0) for (x in width - 1 downTo 0) {
			val i = y * width + x
			if (d[i] == 0) continue
			if (x + 1 == width || y + 1 == height || x == 0) { d[i] = 3; continue }
			d[i] = minOf(d[i], d[i + 1] + 3, d[i + width] + 3, d[i + width + 1] + 4, d[i + width - 1] + 4)
		}
		checkActive()
		val out = ArrayList<GuidedBubble>()
		if (letters.isEmpty()) return out
		for (rad in intArrayOf((width / 80).coerceIn(5, 14), (width / 55).coerceIn(7, 20))) {
			// Label cores, then grow each back by rad inside the paper (BFS keeps the pieces apart).
			labels.fill(0)
			var next = 0
			var size = 0
			for (s in 0 until n) {
				if (d[s] < 3 * rad || labels[s] != 0) continue
				val id = ++next
				labels[s] = id; queue[size++] = s
				var head = size - 1
				while (head < size) {
					val i = queue[head++]
					val x = i % width
					if (x > 0 && d[i - 1] >= 3 * rad && labels[i - 1] == 0) { labels[i - 1] = id; queue[size++] = i - 1 }
					if (x + 1 < width && d[i + 1] >= 3 * rad && labels[i + 1] == 0) { labels[i + 1] = id; queue[size++] = i + 1 }
					if (i >= width && d[i - width] >= 3 * rad && labels[i - width] == 0) { labels[i - width] = id; queue[size++] = i - width }
					if (i + width < n && d[i + width] >= 3 * rad && labels[i + width] == 0) { labels[i + width] = id; queue[size++] = i + width }
				}
			}
			if (next == 0) break
			var from = 0
			repeat(rad) {
				val to = size
				for (k in from until to) {
					val i = queue[k]
					val id = labels[i]
					val x = i % width
					// Edge neighbours only: trace() follows 4-connected outlines, a corner join would cut the piece short.
					for (o in 0..3) {
						val j = i + when (o) { 0 -> -1; 1 -> 1; 2 -> -width; else -> width }
						if (j < 0 || j >= n || labels[j] != 0 || m[j] == 0.toByte() || abs(j % width - x) > 1) continue
						labels[j] = id; queue[size++] = j
					}
				}
				from = to
			}
			val box = arrayOfNulls<BubbleBounds>(next + 1)
			val area = IntArray(next + 1)
			val edge = IntArray(next + 1)
			for (k in 0 until size) {
				val i = queue[k]; val id = labels[i]
				val x = i % width; val y = i / width
				area[id]++
				if (x == 0 || y == 0 || x == width - 1 || y == height - 1) edge[id]++
				val b = box[id]
				box[id] = if (b == null) BubbleBounds(x, y, x + 1, y + 1) else
					if (x >= b.left && x < b.right && y >= b.top && y < b.bottom) b else BubbleBounds(minOf(b.left, x), minOf(b.top, y), maxOf(b.right, x + 1), maxOf(b.bottom, y + 1))
			}
			val groups = HashMap<Int, ArrayList<BubbleBounds>>()
			for (g in letters) {
				val id = labels[g.cy * width + g.cx]
				// A letter sits on the paper: the pixels just outside its box on all four sides belong to the same piece.
				if (id <= 0 || g.left == 0 || g.top == 0 || g.right >= width || g.bottom >= height) continue
				if (labels[g.cy * width + g.left - 1] != id || labels[g.cy * width + g.right] != id ||
					labels[(g.top - 1) * width + g.cx] != id || labels[g.bottom * width + g.cx] != id
				) continue
				groups.getOrPut(id) { ArrayList() }.add(g)
			}
			for ((id, marks) in groups) {
				val b = box[id]!!
				if (!fits(b) || out.any { it.bounds.overlapArea(b) > 0 }) continue
				val text = marks.reduce { a, c -> a.union(c) }
				if (marks.size in 18..160 && b.span in 100..340 && area[id] * 2 >= b.width * b.height &&
					text.width * 4 >= b.width * 3 && text.height * 4 >= b.height * 3 &&
					typeset.none { it.bounds.overlapArea(b) > 0 } && regularLines(marks, b.height > b.width)
				) {
					typesetFrame(b, text, id, m)?.let(typeset::add)
				}
				if (alternatives.size < 48 && area[id] * 100 >= b.width * b.height * 70 &&
					minOf(b.width, b.height) >= 24 && b.span < 340 &&
					abs(text.cx - b.cx) * 8 <= b.width && abs(text.cy - b.cy) * 8 <= b.height &&
					alternatives.none { it.includes(b.cx, b.cy) } && printedCore(b, text, id, marks)
				) {
					trace(b, paperRgb(b, id), id)?.let { alternatives.add(GuidedBubble(it, 0, 0)) }
				}
				val paper = paperOf(b, area[id], edge[id], marks, text, id, m) ?: continue
				val contour = trace(b, paper, id) ?: continue
				out.add(GuidedBubble(contour, 0, 0))
			}
		}
		return out
	}

	// Multiple baselines of equally sized type can identify dialogue even
	// when the surrounding outline is shared or broken by another panel.
	private fun regularLines(marks: List<BubbleBounds>, vertical: Boolean): Boolean {
		val sizes = IntArray(42)
		for (m in marks) {
			val size = if (vertical) m.width else m.height
			if (size in 8..40) sizes[size]++
		}
		val mode = (8..40).maxBy { sizes[it - 1] + sizes[it] + sizes[it + 1] }
		val positions = marks.mapNotNull { m ->
			if (abs((if (vertical) m.width else m.height) - mode) <= 2) {
				if (vertical) m.cx else m.cy
			} else null
		}.sorted()
		if (positions.size < 18 || positions.size * 4 < marks.size) return false
		var lines = 0; var aligned = 0; var start = 0
		while (start < positions.size) {
			var end = start + 1
			while (end < positions.size && positions[end] <= positions[start] + 3) end++
			if (end - start >= 3) { lines++; aligned += end - start }
			start = end
		}
		return lines >= 4 && aligned * 10 >= positions.size * 7
	}

	private fun typesetFrame(b: BubbleBounds, text: BubbleBounds, id: Int, mask: ByteArray): GuidedBubble? {
		if (b.union(text) != b) return null
		var strong = 0; var paper = 0; var samples = 0
		val columns = BooleanArray(b.width)
		for (y in b.top until b.bottom) for (x in b.left until b.right) {
			val i = y * width + x
			if (labels[i] != id) continue
			if (pixels[i] < 100) { strong++; columns[x - b.left] = true }
			if (mask[i] == 1.toByte()) { paper += pixels[i]; samples++ }
		}
		if (samples == 0 || strong * 30 < samples || paper < samples * 195) return null
		var gap = 0
		for (x in text.left until text.right) {
			gap = if (columns[x - b.left]) 0 else gap + 1
			if (gap * 5 > text.width) return null
		}
		// Letter strokes touching the rim can leave small notches in the paper.
		// Close short gaps bracketed by this same component on both sides.
		for (y in b.top until b.bottom) {
			var last = -20
			for (x in b.left until b.right) {
				val i = y * width + x
				if (labels[i] != id) continue
				if (x - last in 2..16) {
					for (j in i - (x - last) + 1 until i) if (labels[j] == 0) labels[j] = id
				}
				last = x
			}
		}
		// The gutter mask sometimes removes the blank strip above the first
		// line. Reconnect it down to the text only under a solid panel edge.
		var top = b.top
		if (text.top - top <= 3 && top >= 10) {
			val border = (top - 1 downTo top - 10).firstOrNull { y ->
				(b.left until b.right).count { x -> pixels[y * width + x] < 130 } * 10 >= b.width * 9
			} ?: return null
			top = border + 1
			for (x in b.left until b.right) {
				val first = (b.top until minOf(b.bottom, b.top + 16)).firstOrNull { labels[it * width + x] == id } ?: continue
				for (y in top until first) if (labels[y * width + x] == 0) labels[y * width + x] = id
			}
		}
		val clipped = b.copy(top = top, left = maxOf(b.left, text.left - 9), right = minOf(b.right, text.right + 14))
		val edge = trace(clipped, paperRgb(b, id), id) ?: return null
		if (edge.points.size * 10 > 53 * (b.width + b.height) || edge.bounds.union(text) != edge.bounds) return null
		return GuidedBubble(edge, 0, 0)
	}

	private fun ruledCaption(l: Int, t: Int, bottom: Int): GuidedBubble? {
		val h = bottom - t
		val b = BubbleBounds(l, t, l, bottom)
		if (!verticalRule(b, l - 3, l - 1)) return null
		for (r in l + 42..minOf(width - 1, l + h * 2 / 3)) {
			if (pixels[b.cy * width + r] >= 180 || pixels[b.cy * width + r - 1] < 210 ||
				!verticalRule(b, r, r)) continue
			val box = b.copy(right = r)
			if (alternatives.any { it.includes(box.cx, box.cy) }) return null
			fun closed(y: Int, delta: Int) = y !in 0 until height ||
				(l until r).count { x -> pixels[y * width + x] < 200 || y + delta in 0 until height &&
					pixels[(y + delta) * width + x] < 200 } * 2 >= box.width
			if (!closed(t - 1, -1) || !closed(bottom, 1)) return null
			var ink = 0; var strokes = 0
			for (x in l + 2 until r - 2) {
				var runs = 0
				for (y in t + 3 until bottom - 3) {
					val i = y * width + x
					if (pixels[i] >= 180) continue
					if (y - t < h / 12 || bottom - y < h / 12) return null
					if (pixels[i - width] >= 180) runs++
					ink++
				}
				if (runs >= 7) strokes++
			}
			if (strokes < 6 || ink * 100 !in h * box.width * 4..h * box.width * 28) return null
			return captionFrame(box, -1)
		}
		return null
	}

	// A closed word at low resolution can become a single blob. Reslice the
	// loosened paper at higher contrast and check its strokes and clear margins.
	private fun printedCore(b: BubbleBounds, t: BubbleBounds, id: Int, marks: List<BubbleBounds>): Boolean {
		if (t.width < 16 || t.height < 8) return false
		// A pair of exclamation marks has two matching stems, each over its own dot.
		if (marks.size == 4 && t.height >= 24 && t.height > t.width && t.height * 3 >= b.height) {
			val (left, right, dotL, dotR) = marks.sortedWith(compareBy({ it.cy > t.cy }, { it.cx }))
			fun bang(stem: BubbleBounds, dot: BubbleBounds) = stem.height >= stem.width * 2 &&
				abs(stem.cx - dot.cx) <= 2 && stem.bottom < dot.top && abs(dot.width - dot.height) <= 3 &&
				abs(dot.width - stem.width) <= 3
			if (abs(left.top - right.top) <= 2 && abs(dotL.bottom - dotR.bottom) <= 2 &&
				bang(left, dotL) && bang(right, dotR)) return true
		}
		// Both sides must terminate at real edges. The opening can otherwise
		// carve a plausible-looking word out of a longer line or credits.
		if (!verticalRule(b, b.left - 4, b.left) || !verticalRule(b, b.right - 1, b.right + 3)) return false
		if (t.width < t.height * 2 || t.width * 5 < b.width * 3 || t.height > 26 ||
			minOf(t.top - b.top, b.bottom - t.bottom, t.left - b.left, b.right - t.right) < 3
		) return false
		var ink = 0
		var runs = 0
		var rows = 0
		for (y in b.top until b.bottom) {
			var row = 0
			for (x in b.left until b.right) {
				val i = y * width + x
				if (labels[i] != id || pixels[i] >= 120) continue
				if (x !in t.left until t.right || y !in t.top until t.bottom) return false
				if (labels[i - 2] != id || labels[i + 2] != id ||
					labels[i - 2 * width] != id || labels[i + 2 * width] != id) return false
				ink++
				if (pixels[i - 1] >= 120) row++
			}
			if (row >= 4) rows++
			runs = maxOf(runs, row)
		}
		if (ink * 100 !in t.width * t.height * 14..t.width * t.height * 52) return false
		return runs >= 6 && rows * 2 >= t.height
	}

	private fun BubbleBounds.overlapArea(o: BubbleBounds) =
		maxOf(0, minOf(right, o.right) - maxOf(left, o.left)) * maxOf(0, minOf(bottom, o.bottom) - maxOf(top, o.top))

	/** Paper colour of a loosened piece that looks like a balloon around its letters, else null. */
	private fun paperOf(b: BubbleBounds, area: Int, edge: Int, marks: List<BubbleBounds>, text: BubbleBounds, id: Int, m: ByteArray): Int? {
		if (marks.size < 3) return null
		if (minOf(b.width, b.height) < 24 || area * 6 > pixels.size) return null
		if (area * 100 < b.width * b.height * 55) return null
		if (edge * 4 > b.width + b.height) return null
		val tArea = text.width * text.height
		if (area > tArea * 10 || area * 10 < tArea * 11) return null
		if (abs(text.cx - b.cx) * 4 > b.width || abs(text.cy - b.cy) * 4 > b.height) return null
		val hs = marks.map { maxOf(it.width, it.height) }.sorted()
		val med = hs[hs.size / 2]
		if (med < 5) return null
		val aligned = marks.count { a -> marks.any { c -> a !== c &&
			(abs(a.cy - c.cy) <= maxOf(a.height, c.height) / 2 + 2 && maxOf(a.left - c.right, c.left - a.right) <= maxOf(14, med * 2) ||
				abs(a.cx - c.cx) <= maxOf(a.width, c.width) / 2 + 2 && maxOf(a.top - c.bottom, c.top - a.bottom) <= maxOf(14, med * 2)) } }
		if (aligned * 10 < marks.size * 8) return null
		// Paper must be flat: most non-letter pixels close to the mean paper colour.
		var flat = 0; var tot = 0
		val step = if (area > 20000) 2 else 1
		var sr = 0L; var sg = 0L; var sb = 0L
		for (y in b.top until b.bottom step step) for (x in b.left until b.right step step) {
			val i = y * width + x
			if (labels[i] != id || m[i] != 1.toByte()) continue
			val c = original[i]
			sr += c shr 16 and 255; sg += c shr 8 and 255; sb += c and 255; tot++
		}
		if (tot == 0) return null
		val paper = ((sr / tot).toInt() shl 16) or ((sg / tot).toInt() shl 8) or (sb / tot).toInt()
		for (y in b.top until b.bottom step step) for (x in b.left until b.right step step) {
			val i = y * width + x
			if (labels[i] == id && m[i] == 1.toByte() && colorDist(original[i], paper) <= 30) flat++
		}
		return if (flat * 100 < tot * 85) null else paper or (0xff shl 24)
	}

	private fun bitmap(m: BubbleBounds): Long {
		var fingerprint = 0L
		for (j in 0..7) {
			val row = (m.top + (2 * j + 1) * m.height / 16) * width
			for (i in 0..7) if (pixels[row + m.left + (2 * i + 1) * m.width / 16] < 145)
				fingerprint = fingerprint or (1L shl (8 * j + i))
		}
		return fingerprint
	}

	// Interior verification + solidity leak rejection + EDT physics + online ChapterFontProfile calibration.
	private fun verify(found: MutableList<GuidedBubble>, memory: LetterBank) {
		val learn = ArrayList<BubbleBounds>()
		val mask = labels
		mask.fill(0)
		for ((idx, b) in found.withIndex()) {
			paint(b) { x, y, i ->
				if (b.bounds.left + x in 0 until width && b.bounds.top + y in 0 until height) {
					mask[i] = mask[i] xor (idx + 1)
				}
			}
		}
		val groups = Array(found.size) { ArrayList<BubbleBounds>() }
		for (m in ink) {
			val k = mask[m.cy * width + m.cx] - 1
			if (k in groups.indices && found[k].bounds.union(m) == found[k].bounds) groups[k].add(m)
		}
		val pageArea = width.toLong() * height.toLong()
		for (i in found.indices.reversed()) {
			val b = found[i]
			val box = b.bounds
			val marks = groups[i]
			val paperRgb = b.bubble.paperColor
			val paperL = luma(paperRgb)
			var interiorSamples = 0; var flatSamples = 0; var strongInkPx = 0; var totalGrid = 0
			val step = when {
				box.width * box.height > 12000 -> 3
				box.width * box.height > 4000 -> 2
				else -> 1
			}
			for (ry in maxOf(0, box.top) until minOf(height, box.bottom) step step) {
				val off = ry * width
				for (rx in maxOf(0, box.left) until minOf(width, box.right) step step) {
					totalGrid++
					if (mask[off + rx] != i + 1) continue
					val lv = pixels[off + rx]
					val isInk = if (paperL > 128) lv < paperL - 55 else lv > paperL + 55
					if (isInk) {
						strongInkPx++
						continue
					}
					interiorSamples++
					if (colorDist(original[off + rx], paperRgb) <= 32) flatSamples++
				}
			}
			val filledSamples = interiorSamples + strongInkPx
			val solidity = if (totalGrid == 0) 100 else filledSamples * 100 / totalGrid
			val inkPermille = if (filledSamples == 0) 0 else strongInkPx * 1000 / filledSamples
			val interiorFlat = if (interiorSamples == 0) 100 else flatSamples * 100 / interiorSamples
			val complexity = b.bubble.points.size * 5 / maxOf(1, box.width + box.height)
			val boxArea = box.width.toLong() * box.height.toLong()

			val gutterSpider = boxArea * 10 > pageArea && solidity < 34
			val leakedPanel = boxArea * 100 > pageArea * 9 && inkPermille < 16 && b.bubble.bodies == 1
			if (gutterSpider || leakedPanel) {
				found.removeAt(i)
				continue
			}

			if (marks.isEmpty() || (paperL < 95 && marks.size <= 4)) {
				if (paperL < 95) {
					if (strongInkPx < 8 || interiorFlat < 78 || complexity > 30 || boxArea * 3 > pageArea || !hasAlignedLightText(box, mask, i + 1, paperL)) {
						found.removeAt(i)
					}
				} else {
					// Light paper with zero letter-sized dark marks -> keep only large bold bubbles, reject small artwork patches.
					if (minOf(box.width, box.height) < 110 || strongInkPx < 25 || inkPermille > 350 || interiorFlat < 88 || complexity > 22 || solidity < 58) {
						found.removeAt(i)
					}
				}
				continue
			}

			val t = marks.reduce { a, m -> a.union(m) }
			val short = minOf(box.width, box.height)
			val longSide = maxOf(box.width, box.height)
			val sizes = marks.map { it.span }.sorted()
			val median = sizes[sizes.size / 2]
			val regular = marks.filter { it.span >= 5 && it.span * 2 >= median && it.span <= median * 2 }
			val matches = regular.count { memory.matches(bitmap(it), it.span) }
			val confirmed = matches >= maxOf(2, (regular.size + 2) / 3) && (matches >= 3 || matches * 2 >= regular.size)
			val density = marks.sumOf { it.width * it.height } * 100 / maxOf(1, t.width * t.height)
			val shifted = abs(box.cx - t.cx) * 5 > box.width || abs(box.cy - t.cy) * 5 > box.height
			val small = marks.size < 5
			val thin = t.width <= 5 || t.height <= 5
			val noisy = median < 5 || (sizes.last() > median * 3 && marks.size < 10)
			val dotted = thin && marks.size in 2..6 && !shifted && sizes.last() <= 9
			val irregular = marks.size in 5..24 && sizes.last() > median * 2 && short < 115 && t.width < box.width * .9 && t.height < box.height * .9
			val effect = box.height > 2 * box.width && median > 16 && marks.size in 5..8 && t.height > t.width * 2
			val wideHeader = box.width > box.height * 5 && box.height < 55 && marks.size < 25
			// Hard physical vetoes that even bitmap matches cannot override (huge shaded panels & snaking gaps).
			val hardArt = b.bubble.bodies == 1 && !dotted && (
				(interiorFlat < 12 && boxArea * 100 > pageArea * 4 && inkPermille < 55) ||
					solidity < 30
				)
			val textured = interiorFlat < 55 || (interiorFlat < 76 && marks.size < 18)
			// Tiny 1-3 mark pockets & dense artwork blobs (smoke puffs, eyes, helmets, clothing gaps).
			val tinyFew = marks.size <= 3 && !dotted && (
				longSide < 64 || median < 8 || density > 90 || inkPermille > 350 || complexity > 22 || solidity < 58 ||
					(marks.size <= 2 && (median < 10 || regular.size < marks.size || inkPermille > 260 || median * 10 > short * 6))
				)
			val tinyPocket = !dotted && (
				(inkPermille > 310 && longSide < 68) ||
					(density > 95 && marks.size < 16 && longSide < 75) ||
					(longSide < 68 && short < 56 && (marks.size < 8 || regular.size * 10 < marks.size * 7 || memory.count >= 60))
				)
			val tinyArt = tinyFew || tinyPocket || (small && !dotted && (
				short < 36 || complexity >= 24 || interiorFlat < 86 || strongInkPx < 5 ||
					(marks.size <= 2 && (shifted || solidity < 54))
				))
			val sparseSpecks = !dotted && (
				(density <= 6 && marks.size <= 4 && median < 9) ||
					(median <= 5 && short >= 90 && marks.size <= 8)
				)
			// Face / knee / irregular artwork physics check on unconfirmed Track-1 bubbles.
			// In a coloured comic the artwork is coloured: plain white paper with letters is a balloon or caption.
			val whiteOnColour = colourPage && paperL >= 200 && chroma(paperRgb) <= 30
			val needPhysics = !confirmed && !dotted && b.bubble.bodies == 1 && !whiteOnColour
			val cheapReject = wideHeader || hardArt || (needPhysics && (
				textured || tinyArt || sparseSpecks ||
					irregular && (density in 15..30 || noisy && density >= 30 || regular.size * 2 < marks.size) ||
					effect || small && shifted && (complexity >= 23 || noisy) ||
					complexity >= 26 && density < 16 && t.width > box.width / 2 && marks.size <= 12))
			if (cheapReject) {
				found.removeAt(i)
				continue
			}
			val canLearn = regular.size >= 6 && density >= 23 && complexity < 32 && !shifted && interiorFlat >= 82
			val (medSw, _, blockSwCv) = if (needPhysics || canLearn) {
				markStrokeStats(marks, paperL > 128, paperL)
			} else Triple(0, 0, 0)
			val swBad = memory.modeSw10 >= 10 && medSw > 0 && medSw * 100 !in (memory.modeSw10 * 64)..(memory.modeSw10 * 195)
			val irregularFace = needPhysics && (
				(marks.size >= 5 && regular.size * 100 < marks.size * 62 && (complexity >= 25 || (blockSwCv >= 46 && (swBad || memory.modeSw10 < 10)))) ||
					(marks.size in 5..24 && blockSwCv >= 54) ||
					(memory.count >= 80 && marks.size in 4..20 && swBad &&
						(short < 85 || density <= 14 || complexity >= 25 || regular.size * 100 <= marks.size * 55))
				)
			val failedPhysics = if (needPhysics && !irregularFace && marks.size in 3..22) {
				val (h100, pairPct) = orientationAndPairing(t, paperL > 128, (median * 3 / 2).coerceIn(2, 8))
				h100 < 92 || pairPct < 36
			} else false
			if (irregularFace || failedPhysics) {
				found.removeAt(i)
			} else if (canLearn) {
				val sampleMarks = regular.take(40)
				learn.addAll(sampleMarks)
				if (medSw > 0) for (m in sampleMarks) memory.recordTypography(m.height, medSw)
			}
		}
		for (m in learn) memory.add(bitmap(m), m.span)
	}

	private fun hasAlignedLightText(box: BubbleBounds, mask: IntArray, id: Int, paperL: Int): Boolean {
		val l = maxOf(0, box.left); val r = minOf(width, box.right)
		val t = maxOf(0, box.top); val b = minOf(height, box.bottom)
		val bw = r - l; val bh = b - t
		if (bw < 12 || bh < 12) return false
		val vis = BooleanArray(bw * bh)
		val bright = ArrayList<BubbleBounds>()
		val thresh = paperL + 65
		for (ry in t until b) {
			val off = ry * width
			val vOff = (ry - t) * bw
			for (rx in l until r) {
				val vi = vOff + (rx - l)
				if (vis[vi] || mask[off + rx] != id || pixels[off + rx] <= thresh) continue
				var sz = 0; var hd = 0
				vis[vi] = true; queue[sz++] = vi
				var lx = rx; var rx2 = rx + 1; var ty = ry; var by2 = ry + 1
				while (hd < sz) {
					val cur = queue[hd++]
					val cy = cur / bw + t; val cx = cur % bw + l
					if (cx < lx) lx = cx; if (cx + 1 > rx2) rx2 = cx + 1
					if (cy < ty) ty = cy; if (cy + 1 > by2) by2 = cy + 1
					fun tryNb(nx: Int, ny: Int) {
						val ni = (ny - t) * bw + (nx - l)
						if (!vis[ni] && mask[ny * width + nx] == id && pixels[ny * width + nx] > thresh) {
							vis[ni] = true; queue[sz++] = ni
						}
					}
					if (cx > l) tryNb(cx - 1, cy)
					if (cx + 1 < r) tryNb(cx + 1, cy)
					if (cy > t) tryNb(cx, cy - 1)
					if (cy + 1 < b) tryNb(cx, cy + 1)
				}
				val cw = rx2 - lx; val ch = by2 - ty
				if (sz >= 4 && cw <= 60 && ch <= 50) bright.add(BubbleBounds(lx, ty, rx2, by2))
			}
		}
		if (bright.size < 5) return false
		val aligned = bright.count { a ->
			bright.any { c ->
				a !== c && (
					(abs(a.cy - c.cy) <= maxOf(a.height, c.height) / 2 + 2 &&
						maxOf(a.left - c.right, c.left - a.right) <= maxOf(14, maxOf(a.height, c.height) * 2)) ||
						(abs(a.cx - c.cx) <= maxOf(a.width, c.width) / 2 + 2 &&
							maxOf(a.top - c.bottom, c.top - a.bottom) <= maxOf(14, maxOf(a.width, c.width) * 2))
					)
			}
		}
		return aligned * 10 >= bright.size * 6
	}

	private fun GuidedBubble.overlaps(other: GuidedBubble): Boolean {
		val a = bounds; val b = other.bounds
		val w = minOf(a.right, b.right) - maxOf(a.left, b.left)
		val h = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
		return w > 0 && h > 0 && w * h * 4 >= minOf(a.width * a.height, b.width * b.height) * 3
	}

	// ---- Stage 3: Bubble-Masked Panel Tree & Fixed RTL/LTR Within-Panel DAG ----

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

	private fun splitPanels(items: List<GuidedBubble>, outer: BubbleBounds, rtl: Boolean): List<GuidedBubble> {
		if (items.size <= 1) return items
		// Only the stretch the balloons occupy matters: a gutter that ends below them still separates them.
		val reach = items.map { it.bounds }.reduce { a, b -> a.union(b) }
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

			for (angle in 0..24) {
				val skew = if (angle % 2 == 0) angle / 2 else -(angle + 1) / 2
				if (skew != 0 && (span < 160 || best >= 225)) continue
				val shift = span * skew / 160
				val margin = abs(shift) + 4
				if (start + margin >= end - margin) continue
				val offsets = IntArray(samples) { j ->
					j * stride * step + (2 * j * stride - span) * skew / 160 * normal
				}
				for (i in start + margin until end - margin) {
					val p = if (across) i * width + box.left else box.top * width + i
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
					if (maxOf(white, black, tone) * 100 < unmasked * 86) continue
					val kind = if (tone > maxOf(white, black)) 2 else if (white > black) 0 else 1

					fun distance(b: GuidedBubble): Int {
						val along = if (across) b.cx - box.left else b.cy - box.top
						return (if (across) b.cy else b.cx) - i - (2 * along - span) * skew / 160
					}
					if (items.none { distance(it) < 0 } || items.none { distance(it) > 0 }) continue
					if (items.any { abs(distance(it)) < 5 }) continue

					val reach = minOf(28, i - start - abs(shift), end - 1 - i - abs(shift))
					if (reach < 3) continue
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
								if (when (kind) { 0 -> v < 200; 1 -> v > 45; else -> abs(v - gutterTone) > 35 }) {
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
					val solidEdge = across && maxOf(e1, e2) >= 78 && unmasked * 2 > samples && abs(skew) <= 6
					val score = if (band || solidEdge) maxOf(e1 + e2, 120) else e1 + e2
					// Dark artwork can fake a black gutter: those need a straighter pair of borders.
					if (!band && !solidEdge && (score < (if (kind == 1) 125 else 110) || minOf(e1, e2) < 30)) continue
					// A tall balloon straddling a row boundary may belong to a separate column.
					val rowBonus = when {
						!across -> 0
						items.any { abs(distance(it)) * 3 < it.bounds.height } -> 22
						else -> 40
					}
					val rank = score + rowBonus - abs(skew) * 2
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

	private fun orderWithinPanel(items: List<GuidedBubble>, rtl: Boolean): List<GuidedBubble> {
		if (items.size <= 1) return items
		val n = items.size
		val before = Array(n) { BooleanArray(n) }
		val indeg = IntArray(n)
		for (i in 0 until n) {
			val a = items[i]
			for (j in 0 until n) {
				if (i == j) continue
				val b = items[j]
				val overlapY = minOf(a.bounds.bottom, b.bounds.bottom) - maxOf(a.bounds.top, b.bounds.top)
				val overlapX = minOf(a.bounds.right, b.bounds.right) - maxOf(a.bounds.left, b.bounds.left)
				val minH = minOf(a.bounds.height, b.bounds.height)
				val minW = minOf(a.bounds.width, b.bounds.width)
				val sameRow = overlapY > minH / 4 || abs(a.cy - b.cy) < maxOf(minH / 2, 20)
				val sameCol = overlapX > minW / 4 || abs(a.cx - b.cx) < maxOf(minW / 2, 20)
				val favorsDir = if (rtl) a.cx >= b.cx - width / 6 else a.cx <= b.cx + width / 6
				val farAbove = b.bounds.top - a.bounds.bottom > maxOf(a.bounds.height, b.bounds.height) / 2
				val aBeforeB = when {
					sameCol && a.cy < b.cy -> true
					sameRow && !sameCol -> if (rtl) a.cx > b.cx else a.cx < b.cx
					a.bounds.bottom <= b.bounds.top + 6 && (favorsDir || farAbove) -> true
					rtl && a.bounds.left >= b.bounds.right - 8 && a.bounds.top < b.bounds.bottom -> true
					else -> false
				}
				if (aBeforeB) before[i][j] = true
			}
		}
		for (i in 0 until n) {
			for (j in i + 1 until n) {
				if (before[i][j] && before[j][i]) {
					val a = items[i]; val b = items[j]
					val aFirst = if (rtl) (a.bounds.top - a.cx / 2 < b.bounds.top - b.cx / 2)
					else (a.bounds.top + a.cx / 2 < b.bounds.top + b.cx / 2)
					before[i][j] = aFirst; before[j][i] = !aFirst
				}
			}
		}
		for (i in 0 until n) for (j in 0 until n) if (before[i][j]) indeg[j]++

		val used = BooleanArray(n)
		val out = ArrayList<GuidedBubble>(n)
		repeat(n) {
			var best = -1
			for (i in 0 until n) {
				if (used[i]) continue
				if (best < 0 || indeg[i] < indeg[best] || (indeg[i] == indeg[best] && betterStart(items[i], items[best], rtl))) {
					best = i
				}
			}
			used[best] = true
			out.add(items[best])
			for (j in 0 until n) if (!used[j] && before[best][j]) indeg[j]--
		}
		return out
	}

	private fun betterStart(a: GuidedBubble, b: GuidedBubble, rtl: Boolean): Boolean {
		val scoreA = a.bounds.top + if (rtl) (width - a.bounds.right) * 3 / 4 else a.bounds.left * 3 / 4
		val scoreB = b.bounds.top + if (rtl) (width - b.bounds.right) * 3 / 4 else b.bounds.left * 3 / 4
		return scoreA < scoreB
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
		const val EDT_INF = 1_000_000
		const val LN2 = 0.6931471805599453
	}
}
