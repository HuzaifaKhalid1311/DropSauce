package org.koitharu.kotatsu.reader.ui.pager

import kotlin.math.abs
import kotlin.math.sqrt

internal class DetectedBubble(
	val bounds: BubbleBounds, val points: IntArray, val paperColor: Int, val single: DetectedBubble?,
	val bodies: Int,
) {
	val joined get() = single != null
}

/** Small balloons grow more. Punctuation and fragmented glyphs shouldn't dictate the zoom. */
internal fun bubbleZoomFactor(
	width: Float, height: Float, roomWidth: Float, roomHeight: Float, joined: Boolean = false,
): Float {
	val fit = minOf(
		roomWidth * 0.72f / width,
		roomHeight * 0.72f / height,
		minOf(roomWidth, roomHeight) * (if (joined) 1.15f else 0.95f) / maxOf(width, height),
	)
	return if (fit <= 1.4f) fit else sqrt(fit).coerceIn(1.4f, 4f)
}

// Scale only the final cutout so the size setting never changes which bubbles join.
internal fun adjustBubbleZoom(zoom: Float, size: Int): Float = when (size) {
	0 -> zoom
	2 -> zoom * 1.25f
	else -> zoom * 1.15f
}

internal data class BubbleBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
	val width get() = right - left
	val height get() = bottom - top

	fun distance(x: Int, y: Int) = maxOf(0, left - x, x - right) + maxOf(0, top - y, y - bottom)

	fun union(other: BubbleBounds) = BubbleBounds(
		minOf(left, other.left), minOf(top, other.top), maxOf(right, other.right), maxOf(bottom, other.bottom),
	)
}

/** Works on a disposable, reduced patch of the page. Coordinates are relative to that patch. */
internal class SpeechBubbleDetector(private val pixels: IntArray, private val width: Int, private val height: Int) {
	private lateinit var queue: IntArray
	private var count = 0
	private var strong = 0
	var clipped = false
		private set
	var retryDetail = false
		private set
	var hasInk = false
		private set

	fun find(
		x: Int, y: Int, wide: Boolean = false, tapRadius: Int = 24,
		fits: (BubbleBounds) -> Boolean = { true },
	): DetectedBubble? {
		if (x !in 0 until width || y !in 0 until height) return null
		// Estimate the background even when the finger lands directly on a letter.
		val histogram = IntArray(32)
		val colors = IntArray(histogram.size)
		var samples = 0
		for (row in maxOf(0, y - 15)..minOf(height - 1, y + 15)) {
			for (column in maxOf(0, x - 15)..minOf(width - 1, x + 15)) {
				val color = pixels[row * width + column]
				if (color ushr 24 < 224) continue
				val bin = lightness(color) / 8
				histogram[bin]++
				colors[bin] = color
				samples++
			}
		}
		// Bold lettering can outnumber the white paper directly under the finger.
		val peak = histogram.indices.maxBy { if (it == histogram.lastIndex) histogram[it] * 3 / 2 else histogram[it] }
		val adjacent = maxOf(histogram.getOrElse(peak - 1) { 0 }, histogram.getOrElse(peak + 1) { 0 })
		if (samples < 100 || (histogram[peak] + adjacent) * 6 < samples) return null
		// Look beyond the lettering on a small balloon, but skip blank margins.
		val reach = maxOf(24, tapRadius)
		hasInk = histogram.indices.any { abs(it - peak) >= 7 && histogram[it] >= 2 } ||
			(maxOf(0, y - reach)..minOf(height - 1, y + reach) step 2).any { row ->
				(maxOf(0, x - reach)..minOf(width - 1, x + reach) step 2).any { col ->
					abs(lightness(pixels[row * width + col]) / 8 - peak) >= 7
				}
			}
		if (!hasInk) return null
		val paper = peak * 8 + 4
		val paperColor = colors[peak]
		// Separate dark paper from black borders, but let pale gradients fade into white.
		val contrast = minOf(paper, 255 - paper)
		val tolerance = if (contrast in 18..44 && paper < 236) contrast - 6 else if (wide) 22 else 32
		val toned = isTonedPaper(paper)
		queue = IntArray(pixels.size)
		for (i in pixels.indices) {
			val color = pixels[i]
			val light = lightness(color)
			val delta = abs(light - paper)
			if (wide) queue[i] = color
			// Only stop at abrupt colour changes. Tinted paper often fades
			// to white over several pixels within the same balloon.
			pixels[i] = when {
				color ushr 24 < 224 -> 256
				toned && light > paper + tolerance && delta <= SOFT_INK -> BRIGHT
				wide && delta <= 22 && color != paperColor && colorDistance(color, paperColor) > 36 &&
					(i >= width && colorDistance(color, queue[i - width]) > 12 ||
						i + width < width * height && colorDistance(color, pixels[i + width]) > 12 ||
						i % width > 0 && colorDistance(color, queue[i - 1]) > 12 ||
						i % width + 1 < width && colorDistance(color, pixels[i + 1]) > 12) -> 43
				else -> delta
			}
		}

		// Sealing a downsampled grey scan also seals the spaces between letters.
		if (wide && (paper >= 236 || paper <= 20)) closeGutters(x, y)
		if (wide && !toned) sealGaps(tolerance)
		// Allow up to 8dp beyond the rim on plain margins. Artwork keeps its normal gestures.
		val slop = if ((histogram[peak] + adjacent) * 4 >= samples * 3) minOf(tapRadius / 3, FRAME_MARGIN) else 0
		val (region, distance) = findPaper(x, y, tolerance, slop, wide) ?: return null
		if (wide && cutByPatch(region)) {
			clipped = true
			return null
		}
		val area = if (fits(region)) region else heldBody(region, x, y) ?: return null
		val small = minOf(area.width, area.height) <= 2 * tapRadius && maxOf(area.width, area.height) <= 4 * tapRadius
		val bubble = detect(area, frameFor(area), tolerance, paperColor, x, y, small, distance <= slop)
		// A failed fill against the transparent page margin can still need the wider gutter check.
		if (bubble == null && (area.left == 1 || area.top == 1 || area.right == width - 1 || area.bottom == height - 1)) {
			clipped = true
		}
		var group = bubble ?: return null
		// Follow every shared divider, including both sides when the middle was held.
		var next = 0
		while (next < neighbors.size) {
			val other = neighbor(neighbors[next++], tolerance) ?: continue
			val frame = frameFor(other.union(group.bounds))
			val joined = detect(other, frame, tolerance, paperColor, first = group)
			if (joined == null) restore(frame, GAP) else group = joined
		}
		return group
	}

	// Wide probes seal the outermost pixels. Only a real page edge may
	// serve as the missing wall of a balloon.
	var pageBounds = BubbleBounds(0, 0, width, height)

	private fun cutByPatch(box: BubbleBounds): Boolean =
		box.left <= 1 && pageBounds.left < 0 || box.top <= 1 && pageBounds.top < 0 ||
			box.right >= width - 1 && pageBounds.right > width || box.bottom >= height - 1 && pageBounds.bottom > height

	private fun frameFor(area: BubbleBounds): BubbleBounds {
		// Give a tapered pointer room to continue after its white centre disappears.
		fun reach(start: Int, step: Int, length: Int) =
			if (isNarrow(start, step, length, 10)) 112 else FRAME_MARGIN
		val p = area.top * width + area.left
		return BubbleBounds(
			maxOf(area.left - reach(p + 8, width, area.height), 0),
			maxOf(area.top - reach(p + 8 * width, 1, area.width), 0),
			minOf(area.right + reach(p + area.width - 9, width, area.height), width),
			minOf(area.bottom + reach(p + (area.height - 9) * width, 1, area.width), height),
		)
	}

	private fun detect(
		area: BubbleBounds, frame: BubbleBounds, tolerance: Int, paperColor: Int,
		x: Int = 0, y: Int = 0, small: Boolean = false, withinSlop: Boolean = false, first: DetectedBubble? = null,
	): DetectedBubble? {
		// Only count ink enclosed by this paper. Filling from outside first keeps the
		// border, artwork and nearby balloons separate, even in the crook of a join.
		fill(frame.top * width + frame.left, frame, OUTSIDE) { it == GAP || it in 0..PRIOR }
		val held = pixels[y * width + x]
		if (first == null && held >= OUTSIDE && (!small || !withinSlop)) return null

		// On grey paper, the soft edges of tightly printed letters can fuse a whole line.
		// Keep the original paper boundary, but count only the darker strokes as type.
		val inkThreshold = if (isTonedPaper(lightness(paperColor))) SOFT_INK else tolerance
		val marks = ArrayList<BubbleBounds>()
		var size = 0
		var bright = 0
		var shaded = 0
		var ink = 0
		var bold = 0
		var largest = 0
		var junk = 0
		var totalInk = 0
		var sumX = 0
		var sumY = 0
		var perimeter = 0
		for (row in area.top until area.bottom) {
			for (column in area.left until area.right) {
				val i = row * width + column
				val value = pixels[i]
				if (value >= OUTSIDE) continue
				size++
				sumX += column
				sumY += row
				if (pixels[i - 1] >= OUTSIDE) perimeter++
				if (pixels[i + 1] >= OUTSIDE) perimeter++
				if (pixels[i - width] >= OUTSIDE) perimeter++
				if (pixels[i + width] >= OUTSIDE) perimeter++
				if (value == SHADE || value in 16..tolerance) shaded++
				if (value == BRIGHT) {
					bright++
					continue
				}
				if (value <= inkThreshold) continue
				val mark = fill(i, area, INK) { it in inkThreshold + 1..256 }
				totalInk += count
				if (count < 3 || strong < 2 || strong * 6 < count) continue
				if (mark.width > 100 || mark.height > 100 || mark.width * mark.height > count * 9) {
					junk += count
					for (j in 0 until count) pixels[queue[j]] = FAINT
					continue
				}
				ink += count
				bold += strong
				largest = maxOf(largest, count)
				marks.add(mark)
				if (marks.size > 500) return null
			}
		}

		// Judge all the lettering together. A short reply can share its balloon with
		// a longer paragraph, and the tail can skew the bounding box considerably.
		if (marks.isEmpty() || ink * 100 < size || totalInk * 5 > size * 2 || bold * 3 < ink) return null
		if (junk > ink || marks.size < 10 && (totalInk - ink) * 3 > ink) return null
		// A pale panel can surround a white balloon and claim its lettering.
		if (bright * 5 > size) return null
		val text = marks.reduce(BubbleBounds::union)
		val offset = maxOf(
			abs(text.left + text.right - 1 - 2 * sumX / size) * 100 / area.width,
			abs(text.top + text.bottom - 1 - 2 * sumY / size) * 100 / area.height,
		)
		val padding = minOf(text.left - area.left, area.right - text.right, text.top - area.top, area.bottom - text.bottom)
		// A convex balloon scores 20. Dense line art tends to have a much longer perimeter.
		val complexity = perimeter * 10 / (area.width + area.height)
		if (offset > 32 || complexity > 36 || complexity > 26 && ink * 15 < size) {
			// A broken divider can let a paragraph bleed into surrounding line art.
			if (first == null && marks.size >= 10) retryDetail = true
			return null
		}
		val boxArea = area.width * area.height
		val n = marks.size
		val textArea = text.width * text.height
		val faint = bold * 5 < totalInk * 3
		// A dense block of dialogue can have just one pixel of margin on the wide retry.
		if (padding < 1 || padding == 1 && (n < 20 || faint)) return null
		// Long pointers skew the box area. Dense lettering still identifies the body.
		if (faint && size * 2 < boxArea && ink * 4 < textArea) return null
		if (faint && ink * 6 < textArea && (n <= 10 || shaded * 10 > size - ink)) return null
		// Legends and signs often run right up to one side of a rectangular box.
		val rectangular = size * 100 > boxArea * 98
		if (rectangular && offset > 8 && padding * 12 < maxOf(area.width, area.height)) return null
		val aligned = alignment(marks)
		// Allow blank space only inside the same balloon as a line of text.
		val onPaper = (held == PAPER || held == SHADE) && n >= 3 && aligned >= 2
		if (first == null && !small && !onPaper && marks.none { it.distance(x, y) <= 24 }) return null
		if (n >= 10 && aligned * 2 < n) return null
		if (first == null && n < 10) {
			// A jagged outline needs a clear line of type to rule out hatching.
			if (small && complexity > 26 && (n <= 4 || faint || aligned < n)) return null
			if (small && faint && aligned == 0 && minOf(text.width, text.height) < 6) return null
			// The viewport can cut a real balloon off-centre.
			if (offset > 24 && area.left > pageBounds.left + 1 && area.top > pageBounds.top + 1 &&
				area.right < pageBounds.right - 1 && area.bottom < pageBounds.bottom - 1) return null
		}
		// A shaded face can look like paper with a few aligned marks. Require
		// stronger evidence of type on textured surfaces and irregular outlines.
		val textured = shaded * 4 > size - totalInk || shaded * 5 > size - totalInk && faint
		if (textured && (n < 10 || aligned * 5 < n * 4)) return null
		if (complexity > 28 && aligned * 5 < n * (if (n >= 20) 3 else 4)) return null
		val sparse = ink * 9 < textArea && ink * 6 < size
		val shortCaption = rectangular && n <= 4 && !sparse
		if (shortCaption || n < 10 && offset > 10) {
			// Only short replies need a margin relative to the median letter size.
			val sizes = queue
			for (i in marks.indices) sizes[i] = minOf(marks[i].height, marks[i].width * 2)
			sizes.sort(0, n)
			val letterSize = minOf(sizes[n / 2], text.width, text.height).coerceAtLeast(4)
			if (padding * (if (shortCaption) 2 else 4) < letterSize) return null
		}

		// A tiny word or one complex character can be a single connected shape.
		// Check for repeated strokes on either axis. Two eyes also line up, but
		// have no pen strokes and usually sit far apart.
		if (n <= 4 || sparse) {
			if (complexity > 30 || sparse && offset > 18) return null
			if (n <= 4 && offset > 16 && (n == 1 || complexity > 26)) return null
			if (!sparse) {
				if (textArea * 3 > size * 2) return null
				if (textArea * 2 > size && (n == 1 || offset > 15 || complexity > 24 || !hasStrokes(text))) return null
			}
			val compact = offset <= 15 && n >= 2 && aligned == n && ink * 3 >= textArea
			if (!compact && !hasStrokes(text) && marks.none { hasStrokes(it) }) return null
		} else {
			if (aligned * 2 < n && padding < 6) return null
			// At page scale a word can fuse into one mark while punctuation stays separate.
			if (largest * 3 > ink * 2) {
				if (offset > 16 || complexity > 26 || padding < 6 ||
					maxOf(text.width, text.height) < 3 * minOf(text.width, text.height) || !hasStrokes(text)
				) return null
			}
			if (n < 10 && (offset > 21 || complexity > 26) && aligned * 5 < n * 4) return null
			if (aligned * 3 < n * 2 && marks.none { hasStrokes(it) }) return null
			if (aligned * 4 < n * 3 && !hasStrokes(text)) return null
		}

		val contacts = IntArray(perimeter)
		includeBorder(area, frame, tolerance, contacts)
		val bubble = trace(frame, paperColor, first) ?: return null
		if (first != null && bubble.bounds != bubble.bounds.union(first.bounds).union(area)) return null
		findNeighbors(contacts, frame, area, tolerance)
		if (neighbors.isNotEmpty()) restore(frame, PRIOR)
		return bubble
	}

	private class Contact(val seed: Int, val shared: Int, val side: Int)
	private val neighbors = ArrayList<Contact>()

	// Only count paper directly across the printed rim. A margin usually wraps
	// around the balloon, whereas two balloons share a short stretch of ink.
	private fun findNeighbors(contacts: IntArray, frame: BubbleBounds, area: BubbleBounds, tolerance: Int) {
		if (neighbors.size >= MAX_CONTACTS || contacts.count { it != 0 } < MIN_SHARED) return
		for (j in contacts.indices) {
			val seed = contacts[j]
			if (seed == 0 || pixels[seed] !in OUTSIDE..OUTSIDE + tolerance) continue
			val label = NEIGHBOR + j
			val band = fill(seed, frame, label) { it in OUTSIDE..OUTSIDE + tolerance }
			if (count < 90 || count * 4 < band.width * band.height) continue
			val shared = contacts.count { it != 0 && pixels[it] == label }
			if (shared >= MIN_SHARED && shared * 4 < 3 * (area.width + area.height)) {
				neighbors.add(Contact(seed, shared, minOf(area.width, area.height)))
				if (neighbors.size >= MAX_CONTACTS) return
			}
		}
	}

	// Reuse the patch without counting previous lettering twice. A rejected
	// candidate must not erase the accepted bodies or block a different branch.
	private fun restore(frame: BubbleBounds, inside: Int) {
		for (row in frame.top until frame.bottom) {
			for (i in row * width + frame.left until row * width + frame.right) {
				val value = pixels[i]
				pixels[i] = when {
					value >= NEIGHBOR -> 0
					value >= OUTSIDE -> value - OUTSIDE
					else -> inside
				}
			}
		}
	}

	private fun neighbor(contact: Contact, tolerance: Int): BubbleBounds? {
		if (pixels[contact.seed] !in 0..tolerance) return null
		val other = fill(contact.seed, BubbleBounds(0, 0, width, height), PAPER) { it in 0..tolerance }
		// Judge the divider against the smaller body whichever side was held.
		val side = minOf(other.width, other.height)
		if (side >= 10 && contact.shared * 5 >= minOf(side, contact.side) * 2 &&
			contact.shared * 4 < 3 * (other.width + other.height) &&
			other.width < width - 2 && other.height < height - 2
		) {
			val boxArea = other.width * other.height
			if (count * 5 >= boxArea * 2) {
				if (other.left > 0 && other.top > 0 && other.right < width && other.bottom < height &&
					!cutByPatch(other)) return other
				clipped = true
			} else if (side >= 32 && count * 3 >= boxArea) retryDetail = true
		}
		for (i in 0 until count) pixels[queue[i]] = GAP
		return null
	}

	// A balloon can open into a white gutter. Only bridge a break if the same
	// panel edge continues on both sides and a blank strip runs beside it.
	private fun closeGutters(x: Int, y: Int) {
		fun scan(start: Int, step: Int, across: Int, distance: Int, before: Int, after: Int) {
			if (before < 12 || after < 12) return
			// A stepped caption can have a solid ledge directly under the hold.
			// Defer drawing it so it can't hide a wider panel edge one row farther out.
			var ledge = -1
			var left = 0
			var right = 0
			for (d in 8 until distance - 2) {
				val p = start + d * step
				if (pixels[p] > 16 || pixels[p + step] > 16) continue
				fun end(dir: Int, room: Int): Int {
					var run = 0
					var last = -1
					for (i in 0 until minOf(room, 240)) {
						val q = p + i * dir
						if (pixels[q] > 20 || pixels[q + step] > 20) break
						if (pixels[q - step] > 64 || pixels[q - 2 * step] > 64) {
							if (++run >= 10) last = i
						} else run = 0
					}
					return last
				}
				val a = end(-across, before)
				if (a < 0) continue
				val b = end(across, after)
				if (b < 0 || a + b < 36) continue
				if (ledge >= 0 && a + b < 2 * (left + right)) continue
				// Only extend the search past a solid line for a real opening between anchors.
				var gap = 0
				for (i in -a..b) {
					val q = p + i * across
					if (pixels[q - step] > 64 || pixels[q - 2 * step] > 64) gap = 0
					else if (++gap >= 8) break
				}
				if (gap >= 8) {
					for (i in -a..b) pixels[p + i * across] = 256
					break
				}
				if (ledge < 0) {
					ledge = p
					left = a
					right = b
					if (a + b >= minOf(240, before) / 2 + minOf(240, after) / 2) break
				}
			}
			if (ledge >= 0) for (i in -left..right) pixels[ledge + i * across] = 256
		}
		val start = y * width + x
		scan(start, -1, width, x, y, height - y)
		scan(start, 1, width, width - x, y, height - y)
		scan(start, -width, 1, y, x, width - x)
		scan(start, width, 1, height - y, x, width - x)
	}

	// Only on the wider retry, close small breaks in downsampled lines.
	// A balloon can also end flush with the page. Ignore the outermost row and
	// column here, then reject any fill that swallowed most of the sample.
	private fun sealGaps(tolerance: Int) {
		pixels.fill(256, 0, width)
		pixels.fill(256, width * (height - 1))
		for (i in pixels.indices step width) {
			pixels[i] = 256
			pixels[i + width - 1] = 256
		}
		for (i in width + 1 until pixels.size - width - 1) {
			if (pixels[i] > tolerance) continue
			// Bridge two missing pixels only along a continuing stroke.
			if (pixels[i - 1] > 64 && i % width in 2 until width - 3 && pixels[i - 2] > 64 &&
				pixels[i + 1] in 0..tolerance && pixels[i + 2] > 64 && pixels[i + 3] > 64
			) {
				pixels[i] = GAP
				pixels[i + 1] = GAP
			} else if (i >= 2 * width && i < (height - 3) * width && pixels[i - width] > 64 &&
				pixels[i - 2 * width] > 64 && pixels[i + width] in 0..tolerance &&
				pixels[i + 2 * width] > 64 && pixels[i + 3 * width] > 64
			) {
				pixels[i] = GAP
				pixels[i + width] = GAP
			} else if (pixels[i - 1] > tolerance && pixels[i + 1] > tolerance ||
				pixels[i - width] > tolerance && pixels[i + width] > tolerance ||
				pixels[i - width - 1] > tolerance && pixels[i + width + 1] > tolerance ||
				pixels[i - width + 1] > tolerance && pixels[i + width - 1] > tolerance
			) pixels[i] = GAP
		}
	}

	private fun hasStrokes(text: BubbleBounds) = hasStrokes(text, true) || hasStrokes(text, false)

	private fun hasStrokes(text: BubbleBounds, vertical: Boolean): Boolean {
		val lines = if (vertical) text.width else text.height
		val length = if (vertical) text.height else text.width
		var striped = 0
		for (i in 0 until lines) {
			var runs = 0
			var ink = false
			var p = text.top * width + text.left + if (vertical) i else i * width
			for (j in 0 until length) {
				val next = pixels[p] == INK
				if (!ink && next) runs++
				ink = next
				p += if (vertical) width else 1
			}
			if (runs >= 4) return true
			if (runs >= 3) striped++
		}
		return striped * 6 >= lines
	}

	private fun alignment(marks: List<BubbleBounds>): Int {
		var aligned = 0
		for (i in marks.indices) {
			val a = marks[i]
			if (minOf(a.width, a.height) < 2 || maxOf(a.width, a.height) > minOf(a.width, a.height) * 4) continue
			for (j in marks.indices) {
				if (j == i) continue
				val b = marks[j]
				val h = minOf(a.height, b.height)
				val w = minOf(a.width, b.width)
				val row = h >= 3 && maxOf(a.left - b.right, b.left - a.right) in -3..h * 2 &&
					abs(a.top + a.bottom - b.top - b.bottom) <= h && maxOf(a.height, b.height) <= h * 2
				val column = w >= 3 && maxOf(a.top - b.bottom, b.top - a.bottom) in -3..w * 2 &&
					abs(a.left + a.right - b.left - b.right) <= w && maxOf(a.width, b.width) <= w * 2
				if (row || column) {
					aligned++
					break
				}
			}
		}
		return aligned
	}

	// Sample the original border in both axes. Where it runs into the drawing, limit
	// growth to the usual line weight so that e.g. a dark panel stays on the page.
	private fun includeBorder(area: BubbleBounds, frame: BubbleBounds, tolerance: Int, contacts: IntArray) {
		val weights = IntArray(MAX_STROKE + 1)
		var edges = 0
		// Keep the ink intact until both axes have been measured. Marking it as
		// we go blocks crossing strokes and leaves notches along curved edges.
		val depth = queue
		for (y in frame.top until frame.bottom) {
			depth.fill(MAX_STROKE + 1, y * width + frame.left, y * width + frame.right)
		}
		fun extend(start: Int, step: Int, room: Int) {
			var p = start
			var peak = 0
			var length = 0
			while (length < minOf((MAX_STROKE * 3 + 1) / 2, room)) {
				val tone = pixels[p] - OUTSIDE
				if (tone !in tolerance..255) break
				// Keep a fading pixel if it is closer to the ink than to the next pixel.
				if (tone < peak - 20 && (length + 1 >= room || 2 * tone < peak + pixels[p + step] - OUTSIDE)) break
				peak = maxOf(peak, tone)
				length++
				p += step
			}
			// Allow a diagonal stroke to span up to 1.5x its thickness, but only
			// when the ink fades out instead of running into artwork.
			val clear = length + 1 < room && pixels[p] - OUTSIDE in 0..peak - 20 &&
				pixels[p + step] - OUTSIDE in 0..peak - 20
			if (length in 1..MAX_STROKE || clear && length == MAX_STROKE + 1) {
				weights[minOf(length, MAX_STROKE)]++
			}
			// A soft edge can have a few grey pixels before the next patch of paper.
			if (peak >= 64) {
				var d = length
				while (d < minOf(MAX_STROKE * 2, room - 1)) {
					val next = start + d * step
					if (pixels[next] - OUTSIDE in 0..tolerance) {
						if (pixels[next + step] - OUTSIDE in 0..tolerance) contacts[edges] = next
						break
					}
					d++
				}
			}
			for (d in 1..length) {
				val i = start + (d - 1) * step
				depth[i] = minOf(depth[i], if (clear) (d * 2 + 1) / 3 else d)
			}
			edges++
		}
		for (y in area.top until area.bottom) {
			for (x in area.left until area.right) {
				val p = y * width + x
				if (pixels[p] >= OUTSIDE) continue
				if (pixels[p - 1] >= OUTSIDE) extend(p - 1, -1, x - frame.left)
				if (pixels[p + 1] >= OUTSIDE) extend(p + 1, 1, frame.right - x - 1)
				if (pixels[p - width] >= OUTSIDE) extend(p - width, -width, y - frame.top)
				if (pixels[p + width] >= OUTSIDE) extend(p + width, width, frame.bottom - y - 1)
			}
		}
		val limit = if (weights.sum() * 5 < edges) 1 else weights.indices.maxBy { weights[it] }
		for (y in frame.top until frame.bottom) {
			for (i in y * width + frame.left until y * width + frame.right) {
				if (depth[i] <= limit) pixels[i] = RIM
			}
		}

		// At a pointed tip the two strokes meet and the paper ends before the
		// ink does. Follow that narrow run until it ends or hits the drawing.
		fun tip(start: Int, along: Int, across: Int, length: Int, room: Int) {
			var first = 0
			var last = length - 1
			while (first < length && pixels[start + first * across] >= OUTSIDE) first++
			while (last >= first && pixels[start + last * across] >= OUTSIDE) last--
			if (last - first !in 0..8) return
			for (d in 1..room) {
				val row = start + d * along
				fun ink(i: Int): Boolean {
					val value = pixels[row + i * across]
					return value == RIM || value - OUTSIDE in 56..255
				}
				while (first <= last && !ink(first)) first++
				if (first > last) break
				while (!ink(last)) last--
				while (first > 0 && ink(first - 1)) first--
				while (last + 1 < length && ink(last + 1)) last++
				if (last - first > 8) break
				for (i in first..last) if (ink(i)) pixels[row + i * across] = RIM
			}
		}
		tip(area.top * width + frame.left, -width, 1, frame.width, area.top - frame.top)
		tip((area.bottom - 1) * width + frame.left, width, 1, frame.width, frame.bottom - area.bottom)
		tip(frame.top * width + area.left, -1, width, frame.height, area.left - frame.left)
		tip(frame.top * width + area.right - 1, 1, width, frame.height, frame.right - area.right)
	}

	private fun trace(area: BubbleBounds, paperColor: Int, first: DetectedBubble?): DetectedBubble? {
		fun inside(x: Int, y: Int): Boolean {
			if (x !in area.left until area.right || y !in area.top until area.bottom) return false
			val value = pixels[y * width + x]
			return value < OUTSIDE || value == OUTSIDE + PRIOR
		}
		var startY = area.top
		var startX = area.left
		while (!inside(startX, startY)) {
			if (++startX == area.right) {
				startX = area.left
				if (++startY == area.bottom) return null
			}
		}
		// Walk the outer edge clockwise, keeping the balloon on the right.
		var x = startX
		var y = startY
		var left = x
		var right = x
		var top = y
		var bottom = y
		var direction = 0
		var size = 0
		// The fill is finished. Reuse its queue for the walk.
		val points = queue
		do {
			if (size + 1 >= points.size) return null
			points[size++] = x
			points[size++] = y
			x += DX[direction]
			y += DY[direction]
			left = minOf(left, x)
			right = maxOf(right, x)
			top = minOf(top, y)
			bottom = maxOf(bottom, y)
			val rx = x - if (direction == 1 || direction == 2) 1 else 0
			val ry = y - if (direction >= 2) 1 else 0
			direction = when {
				!inside(rx, ry) -> (direction + 1) % 4
				inside(rx + DY[direction], ry - DX[direction]) -> (direction + 3) % 4
				else -> direction
			}
		} while (x != startX || y != startY || direction != 0)
		return DetectedBubble(
			BubbleBounds(left, top, right, bottom), points.copyOf(size), paperColor,
			first?.single ?: first, (first?.bodies ?: 0) + 1,
		)
	}

	private fun isNarrow(start: Int, step: Int, length: Int, limit: Int): Boolean {
		var first = -1
		for (i in 0 until length) {
			val v = pixels[start + i * step]
			if (v != PAPER && v != SHADE) continue
			if (first < 0) first = i
			if (i - first >= limit) return false
		}
		return first >= 0
	}

	// Only split a chain that cannot be enlarged. Look for a sustained narrow
	// bridge along its long axis, keeping the body on the finger's side.
	private fun heldBody(area: BubbleBounds, x: Int, y: Int): BubbleBounds? {
		val horizontal = area.width >= area.height
		val origin = area.top * width + area.left
		val length = maxOf(area.width, area.height)
		val breadth = minOf(area.width, area.height)
		val hold = if (horizontal) x - area.left else y - area.top
		val limit = minOf(16, breadth / 6)
		fun cut(range: IntProgression): Int {
			var run = 0
			for (i in range) {
				val narrow = if (horizontal) isNarrow(origin + i, width, breadth, limit)
				else isNarrow(origin + i * width, 1, breadth, limit)
				run = if (narrow) run + 1 else 0
				if (run >= maxOf(16, breadth / 5)) return i - (run - 1) * range.step
			}
			return -1
		}
		if (hold !in 0 until length) return null
		val low = cut(hold downTo 12)
		val high = cut(hold until length - 12)
		if (low < 0 && high < 0) return area
		val seed = queue[0]
		for (j in 0 until count) {
			val p = queue[j]
			val i = if (horizontal) p % width - area.left else p / width - area.top
			pixels[p] = when {
				i <= low || high >= 0 && i >= high -> GAP
				pixels[p] == SHADE -> 16
				else -> 0
			}
		}
		if (pixels[seed] == GAP) return null
		return fill(seed, area, PAPER) { it in 0..16 }.takeIf { minOf(it.width, it.height) >= 10 }
	}

	// Start near the tap, skipping small pockets inside letters like O.
	private fun findPaper(x: Int, y: Int, tolerance: Int, slop: Int, wide: Boolean): Pair<BubbleBounds, Int>? {
		val patch = BubbleBounds(0, 0, width, height)
		for (r in 0..maxOf(12, slop)) {
			for (dy in -r..r) {
				val row = y + dy
				if (row !in 0 until height) continue
				val dx = r - abs(dy)
				for (column in x - dx..x + dx step maxOf(1, 2 * dx)) {
					if (column !in 0 until width) continue
					val seed = row * width + column
					if (pixels[seed] !in 0..minOf(18, tolerance)) continue
					val region = fill(seed, patch, PAPER) { it in 0..tolerance }
					if (region.width >= 10 && region.height >= 10 && count >= 180) {
						val open = region.left == 0 || region.top == 0 || region.right == width || region.bottom == height
						if (!open) {
							if (wide && region.width * region.height * 2 > pixels.size) return null
							return region to r
						}
						clipped = true
						if (r >= slop) return null
					}
					for (j in 0 until count) pixels[queue[j]] = GAP
				}
			}
		}
		return null
	}

	private inline fun fill(start: Int, bounds: BubbleBounds, label: Int, matches: (Int) -> Boolean): BubbleBounds {
		count = 0
		strong = 0
		add(start, label)
		var head = 0
		var left = width
		var right = 0
		var top = height
		var bottom = 0
		while (head < count) {
			val i = queue[head++]
			val row = i / width
			val column = i - row * width
			left = minOf(left, column)
			right = maxOf(right, column + 1)
			top = minOf(top, row)
			bottom = maxOf(bottom, row + 1)
			if (column > bounds.left && matches(pixels[i - 1])) add(i - 1, label)
			if (column + 1 < bounds.right && matches(pixels[i + 1])) add(i + 1, label)
			if (row > bounds.top && matches(pixels[i - width])) add(i - width, label)
			if (row + 1 < bounds.bottom && matches(pixels[i + width])) add(i + width, label)
		}
		return BubbleBounds(left, top, right, bottom)
	}

	private fun add(i: Int, label: Int) {
		pixels[i] = when {
			label >= NEIGHBOR -> label
			label == OUTSIDE -> OUTSIDE + pixels[i].coerceAtLeast(0)
			label == PAPER -> if (pixels[i] > 15) SHADE else PAPER
			pixels[i] in 94..255 -> {
				strong++
				INK
			}
			else -> FAINT
		}
		queue[count++] = i
	}

	private fun colorDistance(a: Int, b: Int) = maxOf(
		abs((a shr 16 and 255) - (b shr 16 and 255)),
		abs((a shr 8 and 255) - (b shr 8 and 255)),
		abs((a and 255) - (b and 255)),
	)

	private fun isTonedPaper(lightness: Int) = lightness in 150..223

	// Pale coloured paper often fades to white. Give the brightest channel some
	// weight there so both ends of the gradient read as the same background.
	private fun lightness(color: Int): Int {
		if (color and 0xffffff == 0xffffff) return 255
		val r = color shr 16 and 255
		val g = color shr 8 and 255
		val b = color and 255
		val luma = (r * 3 + g * 6 + b) / 10
		return if (luma >= 224) (luma + maxOf(r, g, b)) / 2 else luma
	}

	private companion object {
		const val PAPER = -1
		const val INK = -2
		const val SHADE = -3
		const val FAINT = -4
		const val GAP = -5
		const val RIM = -6
		const val SOFT_INK = 72
		const val BRIGHT = 257
		const val PRIOR = 258
		const val OUTSIDE = PRIOR + 1
		const val NEIGHBOR = 2 * OUTSIDE
		// Bound work on busy line art that resembles a row of dividers.
		const val MAX_CONTACTS = 6
		const val MIN_SHARED = 12
		const val MAX_STROKE = 5
		const val FRAME_MARGIN = 18
		val DX = intArrayOf(1, 0, -1, 0)
		val DY = intArrayOf(0, 1, 0, -1)
	}
}
