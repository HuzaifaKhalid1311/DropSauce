package org.koitharu.kotatsu.reader.ui.pager

import java.io.DataInputStream
import java.io.InputStream
import java.util.stream.IntStream
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/** A balloon the network is sure about: its box, the box of its lettering and a 0..1 score. */
internal class BubbleHit(val box: FloatArray, val text: FloatArray, val score: Float)

/**
 * Finds speech bubbles and caption boxes with two small convolutional networks trained offline: the first suggests
 * places on the whole page, the second takes a close look at each. Plain Kotlin, 8-bit weights, no libraries.
 */
internal class BubbleNet(input: InputStream) {
	private class Conv(
		val inC: Int, val outC: Int, val kernel: Int, val stride: Int, val depthwise: Boolean, val relu: Boolean,
		val weights: FloatArray, val bias: FloatArray,
	)

	/** Planes stored one after another, each with a zero margin so kernels never check borders. */
	private class Planes(val c: Int, val h: Int, val w: Int) {
		val row = w + 2 * PAD
		val size = row * (h + 2 * PAD)
		val data = FloatArray(c * size)
		fun at(channel: Int, y: Int) = channel * size + (y + PAD) * row + PAD
	}

	private class Net(val depth: IntArray, val layers: List<Conv>)

	private val page: Net
	private val closeUp: Net

	init {
		val data = DataInputStream(input.buffered())
		page = read(data)
		closeUp = read(data)
	}

	private fun read(data: DataInputStream): Net {
		val depth = IntArray(data.readUnsignedByte()) { data.readUnsignedByte() }
		return Net(depth, List(data.readUnsignedByte()) {
			val inC = data.readUnsignedByte(); val outC = data.readUnsignedByte()
			val kernel = data.readUnsignedByte(); val stride = data.readUnsignedByte()
			val flags = data.readUnsignedByte()
			val perOut = (if (flags and 1 != 0) 1 else inC) * kernel * kernel
			// Sixteen-bit numbers relative to the largest one.
			fun numbers() = data.readFloat().let { top -> FloatArray(outC) { data.readShort() * top / Short.MAX_VALUE } }
			val scale = numbers()
			val bias = numbers()
			val weights = FloatArray(perOut * outC) { data.readByte() * scale[it / perOut] }
			Conv(inC, outC, kernel, stride, flags and 1 != 0, flags and 2 != 0, weights, bias)
		})
	}

	private fun parallel(n: Int, block: (Int) -> Unit) = IntStream.range(0, n).parallel().forEach(block)

	// Close-ups already run side by side.
	private fun Planes.each(n: Int, block: (Int) -> Unit) = if (w > CLOSE_UP) parallel(n, block) else for (i in 0 until n) block(i)

	private fun Conv.run(x: Planes, out: Planes) = if (kernel == 1) pointwise(x, out) else x.each(outC) { o -> spatial(x, out, o) }

	// The sums below keep one fixed order of additions. Several terms per pass only save loads and stores.
	private fun Conv.spatial(x: Planes, out: Planes, o: Int) {
		val a = x.data; val b = out.data; val w = out.w
		val half = kernel / 2
		val inputs = if (depthwise) 1 else inC
		for (y in 0 until out.h) {
			val to = out.at(o, y)
			b.fill(bias[o], to, to + w)
			for (i in 0 until inputs) for (ky in 0 until kernel) {
				val k = ((o * inputs + i) * kernel + ky) * kernel
				val from = x.at(if (depthwise) o else i, y * stride + ky - half) - half
				val k0 = weights[k]; val k1 = weights[k + 1]; val k2 = weights[k + 2]
				if (stride == 1) {
					val p1 = from + 1; val p2 = from + 2
					for (j in 0 until w) b[to + j] = b[to + j] + k0 * a[from + j] + k1 * a[p1 + j] + k2 * a[p2 + j]
				} else {
					for (j in 0 until w) b[to + j] = b[to + j] + k0 * a[from + 2 * j] + k1 * a[from + 2 * j + 1] + k2 * a[from + 2 * j + 2]
				}
				for (kx in 3 until kernel) {
					val kn = weights[k + kx]; val p = from + kx
					if (stride == 1) for (j in 0 until w) b[to + j] += kn * a[p + j] else for (j in 0 until w) b[to + j] += kn * a[p + 2 * j]
				}
			}
			if (relu) for (j in to until to + w) b[j] = max(0f, b[j])
		}
	}

	private fun Conv.pointwise(x: Planes, out: Planes) = x.each(x.h) { y ->
		val a = x.data; val b = out.data; val w = x.w; val s = x.size
		for (o in 0 until outC) {
			val to = out.at(o, y)
			b.fill(bias[o], to, to + w)
			var i = 0
			while (i + 8 <= inC) {
				val k = o * inC + i
				val k0 = weights[k]; val k1 = weights[k + 1]; val k2 = weights[k + 2]; val k3 = weights[k + 3]
				val k4 = weights[k + 4]; val k5 = weights[k + 5]; val k6 = weights[k + 6]; val k7 = weights[k + 7]
				val p0 = x.at(i, y); val p1 = p0 + s; val p2 = p1 + s; val p3 = p2 + s
				val p4 = p3 + s; val p5 = p4 + s; val p6 = p5 + s; val p7 = p6 + s
				for (j in 0 until w) {
					b[to + j] = b[to + j] + (k0 * a[p0 + j] + k1 * a[p1 + j] + k2 * a[p2 + j] + k3 * a[p3 + j]) +
						(k4 * a[p4 + j] + k5 * a[p5 + j] + k6 * a[p6 + j] + k7 * a[p7 + j])
				}
				i += 8
			}
			while (i + 4 <= inC) {
				val k = o * inC + i
				val k0 = weights[k]; val k1 = weights[k + 1]; val k2 = weights[k + 2]; val k3 = weights[k + 3]
				val p0 = x.at(i, y); val p1 = p0 + s; val p2 = p1 + s; val p3 = p2 + s
				for (j in 0 until w) b[to + j] += k0 * a[p0 + j] + k1 * a[p1 + j] + k2 * a[p2 + j] + k3 * a[p3 + j]
				i += 4
			}
			while (i < inC) {
				val k = weights[o * inC + i]; val p = x.at(i, y)
				for (j in 0 until w) b[to + j] += k * a[p + j]
				i++
			}
			if (relu) for (j in to until to + w) b[j] = max(0f, b[j])
		}
	}

	private fun Planes.plus(o: Planes) {
		for (i in data.indices) data[i] += o.data[i]
	}

	private fun Planes.plusDoubled(o: Planes): Planes {
		for (k in 0 until c) for (y in 0 until h) {
			val to = at(k, y); val from = o.at(k, y / 2)
			for (j in 0 until w) data[to + j] += o.data[from + j / 2]
		}
		return this
	}

	/** One pass through a network. Planes that are done are used again: a page needs many megabytes of them. */
	private inner class Run(private val net: Net, var x: Planes, private val checkActive: () -> Unit = {}) {
		private var next = 0
		private val free = ArrayList<Planes>()

		fun Planes.release() { free.add(this) }

		fun Planes.go(): Planes {
			checkActive()
			val conv = net.layers[next++]
			val h = (h + conv.stride - 1) / conv.stride; val w = (w + conv.stride - 1) / conv.stride
			val i = free.indexOfFirst { it.c == conv.outC && it.h == h && it.w == w }
			val out = if (i < 0) Planes(conv.outC, h, w) else free.removeAt(i)
			conv.run(this, out)
			return out
		}

		fun Planes.block(residual: Boolean = true): Planes {
			val middle = go()
			val out = middle.go()
			middle.release()
			if (residual) out.plus(this)
			return out
		}

		fun level(i: Int, keepInput: Boolean = false): Planes {
			for (n in 0..net.depth[i]) {
				val old = x
				x = old.block(residual = n > 0)
				if (n > 0 || !keepInput) old.release()
			}
			return x
		}
	}

	/** Finds balloons on an ARGB page. Aim for pages about [PAGE_WIDTH] pixels wide. */
	fun find(pixels: IntArray, width: Int, height: Int, checkActive: () -> Unit): List<BubbleHit> {
		val x = Planes(3, (height + 31) / 32 * 32, (width + 31) / 32 * 32)
		for (c in 0 until 3) for (y in 0 until x.h) {
			val to = x.at(c, y)
			for (j in 0 until x.w) {
				val v = if (y < height && j < width) pixels[y * width + j] shr (16 - 8 * c) and 255 else 255
				x.data[to + j] = v / 255f - 0.5f
			}
		}
		return with(Run(page, x, checkActive)) {
			this.x = x.go()
			level(0)
			val l2 = level(1); val l3 = level(2, keepInput = true); val l4 = level(3, keepInput = true)
			val side4 = l4.go(); val side3 = l3.go(); val side2 = l2.go()
			l2.release(); l3.release(); l4.release()
			val y = side3.plusDoubled(side4).block()
			decode(side2.plusDoubled(y).block().block().go(), width.toFloat(), height.toFloat())
		}
	}

	/** Looks closely at each suggestion on the full-size page: null for what is no balloon, else a better box. */
	fun look(hits: List<BubbleHit>, pixels: IntArray, width: Int, height: Int): List<BubbleHit?> {
		val out = arrayOfNulls<BubbleHit>(hits.size)
		parallel(hits.size) { n ->
			val b = hits[n].box
			val w = max(b[2] - b[0], (b[3] - b[1]) / 2) * CONTEXT; val h = max(b[3] - b[1], (b[2] - b[0]) / 2) * CONTEXT
			val cx = (b[0] + b[2]) / 2; val cy = (b[1] + b[3]) / 2
			val y = with(Run(closeUp, window(pixels, width, height, cx - w / 2, cy - h / 2, w / CLOSE_UP, h / CLOSE_UP))) {
				x = x.go()
				repeat(3) { level(it) }
				x.go().go()
			}
			// The last kernel covers all 4x4 cells when centred on this one.
			fun value(k: Int) = y.data[y.at(k, 2) + 2]
			val first = hits[n].score
			val score = 1 / (1 + exp(-value(0) - FIRST * ln(first / (1 - first))))
			fun box(k: Int) = FloatArray(4) {
				if (it % 2 == 0) (cx + value(k + it) / 2 * w).coerceIn(0f, width.toFloat()) else (cy + value(k + it) / 2 * h).coerceIn(0f, height.toFloat())
			}
			if (score >= CANDIDATE) out[n] = BubbleHit(box(1), box(5), score).takeIf { it.box.isAtLeast(5) && it.text.isAtLeast(2) }
		}
		return out.asList()
	}

	private fun FloatArray.isAtLeast(size: Int) = this[2] - this[0] >= size && this[3] - this[1] >= size

	/** Averages the pixels behind each cell when shrinking, blends them when enlarging. */
	private fun window(pixels: IntArray, width: Int, height: Int, left: Float, top: Float, sx: Float, sy: Float): Planes {
		val out = Planes(3, CLOSE_UP, CLOSE_UP)
		val nx = ceil(sx).toInt(); val ny = ceil(sy).toInt()
		val sum = FloatArray(3)
		for (y in 0 until CLOSE_UP) for (x in 0 until CLOSE_UP) {
			sum.fill(0f)
			for (j in 0 until ny) for (i in 0 until nx) {
				val fx = left + (x + (i + .5f) / nx) * sx - .5f; val fy = top + (y + (j + .5f) / ny) * sy - .5f
				val x0 = floor(fx).toInt(); val y0 = floor(fy).toInt()
				for (dy in 0..1) for (dx in 0..1) {
					val weight = (if (dx == 0) x0 + 1 - fx else fx - x0) * (if (dy == 0) y0 + 1 - fy else fy - y0)
					val inside = x0 + dx in 0 until width && y0 + dy in 0 until height
					val c = if (inside) pixels[(y0 + dy) * width + x0 + dx] else 0x808080
					sum[0] += weight * (c shr 16 and 255); sum[1] += weight * (c shr 8 and 255); sum[2] += weight * (c and 255)
				}
			}
			for (c in 0 until 3) out.data[out.at(c, y) + x] = sum[c] / (nx * ny * 255) - .5f
		}
		return out
	}

	private fun decode(y: Planes, width: Float, height: Float): List<BubbleHit> {
		val all = ArrayList<BubbleHit>()
		for (r in 0 until y.h) for (c in 0 until y.w) {
			fun value(k: Int) = y.data[y.at(k, r) + c]
			val score = 1f / (1f + exp(-value(0)))
			if (score <= CANDIDATE) continue
			val cx = (c + .5f) * CELL; val cy = (r + .5f) * CELL
			fun box(k: Int) = FloatArray(4) {
				val d = exp(value(k + it).coerceIn(-4f, 5f)) * CELL
				if (it % 2 == 0) (if (it == 0) cx - d else cx + d).coerceIn(0f, width)
				else (if (it == 1) cy - d else cy + d).coerceIn(0f, height)
			}
			all.add(BubbleHit(box(2), box(6), score))
		}
		return merge(all, SUGGESTION)
	}

	/** Drops doubles and everything below [threshold]. */
	fun merge(all: List<BubbleHit>, threshold: Float): List<BubbleHit> {
		val out = ArrayList<BubbleHit>()
		var rest = all.sortedByDescending { it.score }
		while (rest.isNotEmpty() && rest[0].score >= threshold) {
			val top = rest[0]
			val (same, others) = rest.partition {
				it === top || overlap(top.box, it.box, false) > .45f || overlap(top.text, it.text, false) > .45f || overlap(top.text, it.text, true) > .7f
			}
			// Neighbouring cells see the same balloon: average their boxes.
			val near = same.filter { it === top || overlap(top.box, it.box, false) > .7f }
			val total = near.fold(0f) { s, h -> s + h.score }
			fun mean(pick: (BubbleHit) -> FloatArray) = FloatArray(4) { k -> near.fold(0f) { s, h -> s + pick(h)[k] * h.score } / total }
			out.add(BubbleHit(mean { it.box }, mean { it.text }, top.score))
			rest = others
		}
		return out
	}

	private fun overlap(a: FloatArray, b: FloatArray, ofSmaller: Boolean): Float {
		val i = max(0f, min(a[2], b[2]) - max(a[0], b[0])) * max(0f, min(a[3], b[3]) - max(a[1], b[1]))
		val p = (a[2] - a[0]) * (a[3] - a[1]); val q = (b[2] - b[0]) * (b[3] - b[1])
		return i / max(1e-6f, if (ofSmaller) min(p, q) else p + q - i)
	}

	companion object {
		const val PAGE_WIDTH = 640
		private const val PAD = 2
		private const val CELL = 8
		private const val CANDIDATE = .05f
		private const val SUGGESTION = .1f
		private const val CLOSE_UP = 64
		private const val CONTEXT = 1.45f
		private const val FIRST = .5f
	}
}
