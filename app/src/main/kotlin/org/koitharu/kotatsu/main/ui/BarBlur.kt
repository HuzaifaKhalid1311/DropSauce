package org.koitharu.kotatsu.main.ui

import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.view.View
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.widgets.FloatingBottomNavigationView
import com.google.android.material.R as materialR
import kotlin.math.roundToInt

/**
 * Optional contract for main-screen tabs to report how much of their content still reaches into the
 * bottom navigation bar's zone, so [BarBlur] dissolves smoothly as the user nears the end of a list
 * (and stays off on short lists that don't extend behind the bar).
 */
fun interface BottomBlurFactorProvider {

	fun getBottomBlurFactor(screenBottomInContainer: Float, barOverlap: Float): Float
}

/**
 * Maps the trailing edge of a list's content (`contentBottomInContainer`, excluding empty bottom
 * padding) to a smooth `0f..1f` blur strength as it travels from the screen bottom up to the top of
 * the floating nav bar.
 */
fun blurFactorForContentBottom(
	contentBottomInContainer: Float,
	screenBottomInContainer: Float,
	barOverlap: Float,
): Float {
	if (barOverlap <= 0f) return 0f
	val barTop = screenBottomInContainer - barOverlap
	val t = ((contentBottomInContainer - barTop) / barOverlap).coerceIn(0f, 1f)
	return t * t * (3f - 2f * t)
}

fun LazyGridState.bottomBlurFactor(screenBottomInContainer: Float, barOverlap: Float): Float {
	val info = layoutInfo
	val total = info.totalItemsCount
	if (total == 0) return 0f
	val visible = info.visibleItemsInfo
	if (visible.isEmpty()) return 0f
	var maxIndex = -1
	var maxBottom = Int.MIN_VALUE
	for (i in visible.indices) {
		val item = visible[i]
		if (item.index > maxIndex) maxIndex = item.index
		val b = item.offset.y + item.size.height
		if (b > maxBottom) maxBottom = b
	}
	if (maxIndex < total - 1) return 1f
	val contentBottom = (maxBottom - info.viewportStartOffset).toFloat()
	return blurFactorForContentBottom(contentBottom, screenBottomInContainer, barOverlap)
}

fun LazyListState.bottomBlurFactor(screenBottomInContainer: Float, barOverlap: Float): Float {
	val info = layoutInfo
	val total = info.totalItemsCount
	if (total == 0) return 0f
	val visible = info.visibleItemsInfo
	if (visible.isEmpty()) return 0f
	val last = visible.last()
	if (last.index < total - 1) return 1f
	val contentBottom = (last.offset + last.size - info.viewportStartOffset).toFloat()
	return blurFactorForContentBottom(contentBottom, screenBottomInContainer, barOverlap)
}

fun RecyclerView.bottomBlurFactor(
	container: View,
	screenBottomInContainer: Float,
	barOverlap: Float,
): Float {
	val total = adapter?.itemCount ?: 0
	if (total == 0 || childCount == 0) return 0f
	val lm = layoutManager ?: return 1f
	var maxAdapterPos = -1
	var maxDecoratedBottom = Int.MIN_VALUE
	for (i in 0 until childCount) {
		val child = getChildAt(i)
		val pos = getChildAdapterPosition(child)
		if (pos > maxAdapterPos) maxAdapterPos = pos
		val b = lm.getDecoratedBottom(child)
		if (b > maxDecoratedBottom) maxDecoratedBottom = b
	}
	if (maxAdapterPos < total - 1) return 1f
	var offsetY = 0f
	var current: View? = this
	while (current != null && current !== container) {
		offsetY += current.top + current.translationY
		current = current.parent as? View
	}
	val contentBottom = offsetY + maxDecoratedBottom
	return blurFactorForContentBottom(contentBottom, screenBottomInContainer, barOverlap)
}

/**
 * Progressive blur + surface fade over the content behind the status bar and the floating nav pill,
 * ported from AirSync's ProgressiveBlurModifier. Zones are re-measured every frame, so the bottom one
 * shrinks away as the pill slides off on scroll or as the list's end clears the nav bar. Android 13+
 * only (RuntimeShader).
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
class BarBlur(
	private val content: View,
	private val bar: FloatingBottomNavigationView?,
	private val bottomBlurFactorProvider: BottomBlurFactorProvider,
) : ViewTreeObserver.OnPreDrawListener {

	private val shader = RuntimeShader(SHADER).apply {
		// Top matches the old status bar scrim (fades into the screen background), bottom matches AirSync.
		setColorUniform("topColor", Color.valueOf(color(materialR.attr.colorSurface)))
		setColorUniform("bottomColor", Color.valueOf(color(materialR.attr.colorSurfaceContainer)))
	}
	private var last = FloatArray(5) { Float.NaN }

	var isEnabled = false
		set(value) {
			if (field == value) return
			field = value
			if (value) {
				content.viewTreeObserver.addOnPreDrawListener(this)
				content.invalidate()
			} else {
				content.viewTreeObserver.removeOnPreDrawListener(this)
				content.setRenderEffect(null)
				content.setTag(R.id.tag_bottom_nav_overlap, null)
				last.fill(Float.NaN)
			}
		}

	/** Height of the top zone in px: the status bar plus a tail below it, 0 when the bar is hidden. */
	var statusBarZone = 0f
		set(value) {
			field = value
			content.invalidate()
		}

	fun invalidate() {
		if (isEnabled) {
			content.invalidate()
		}
	}

	override fun onPreDraw(): Boolean {
		val parent = content.parent as? View ?: return true
		// Screen edges, in the content view's own coordinates (it is offset by the collapsing appbar).
		val top = -(content.top + content.translationY)
		val bottom = parent.height + top
		val barOverlap = if (bar != null && bar.isFloating && bar.isShown) {
			(parent.height - bar.top - bar.translationY).coerceAtLeast(0f)
		} else {
			0f
		}
		val bottomFactor = if (barOverlap >= 1f) {
			bottomBlurFactorProvider.getBottomBlurFactor(bottom, barOverlap).coerceIn(0f, 1f)
		} else {
			0f
		}
		val bottomZone = barOverlap * BOTTOM_HEIGHT_FACTOR * bottomFactor
		if (
			top == last[0] &&
			statusBarZone == last[1] &&
			barOverlap == last[2] &&
			bottomZone == last[3] &&
			bottomFactor == last[4]
		) return true
		last[0] = top
		last[1] = statusBarZone
		last[2] = barOverlap
		last[3] = bottomZone
		last[4] = bottomFactor
		// Keep reporting the real pill height so overlays like the fast scroller stay clear of it even
		// after the visual blur fades out at the bottom of a list.
		content.setTag(R.id.tag_bottom_nav_overlap, barOverlap.roundToInt())
		content.setRenderEffect(
			if (statusBarZone < 1f && (bottomZone < 1f || bottomFactor <= 0.001f)) {
				null
			} else {
				shader.setFloatUniform("top", top)
				shader.setFloatUniform("topHeight", statusBarZone)
				shader.setFloatUniform("bottom", bottom)
				shader.setFloatUniform("bottomHeight", bottomZone)
				shader.setFloatUniform("bottomStrength", bottomFactor)
				RenderEffect.createRuntimeShaderEffect(shader, "content")
			},
		)
		return true
	}

	private fun color(attr: Int) = MaterialColors.getColor(content, attr, Color.TRANSPARENT)

	private companion object {

		/** Bottom zone height relative to the visible part of the pill (incl. the gesture area below it). */
		const val BOTTOM_HEIGHT_FACTOR = 1.6f

		val SHADER = """
			uniform shader content;
			uniform float top;
			uniform float topHeight;
			uniform float bottom;
			uniform float bottomHeight;
			uniform float bottomStrength;
			layout(color) uniform half4 topColor;
			layout(color) uniform half4 bottomColor;

			const float BLUR_RADIUS = 40.0;
			// The status bar icons sit right on the top fade, so it stays stronger than AirSync's 0.65.
			const float TOP_ALPHA = 0.85;
			const float BOTTOM_ALPHA = 0.65;
			const int SAMPLES = 4;

			float zone(float distance, float height) {
				return height < 1.0 ? 0.0 : 1.0 - clamp(distance / height, 0.0, 1.0);
			}

			half4 main(float2 fragCoord) {
				float tTop = zone(fragCoord.y - top, topHeight);
				float tBottom = zone(bottom - fragCoord.y, bottomHeight) * bottomStrength;
				float t = max(tTop, tBottom);
				if (t <= 0.0) {
					return content.eval(fragCoord);
				}
				float radius = pow(t, 1.5) * BLUR_RADIUS;
				// Dithered jitter hides the sampling grid.
				float dither = fract(sin(dot(fragCoord, float2(12.9898, 78.233))) * 43758.5453);
				float2 jitter = float2(dither - 0.5, fract(dither * 1.618) - 0.5);
				float offsetScale = radius / float(SAMPLES);
				float radiusSq = radius * radius;
				half4 accum = half4(0.0);
				float weightSum = 0.0;
				for (int x = -SAMPLES; x <= SAMPLES; x++) {
					for (int y = -SAMPLES; y <= SAMPLES; y++) {
						float2 offset = (float2(float(x), float(y)) + jitter) * offsetScale;
						float distSq = dot(offset, offset);
						if (distSq <= radiusSq) {
							float weight = exp(-3.0 * distSq / radiusSq);
							accum += content.eval(fragCoord + offset) * weight;
							weightSum += weight;
						}
					}
				}
				half4 blurred = weightSum > 0.0 ? accum / weightSum : content.eval(fragCoord);
				return tTop >= tBottom
					? mix(blurred, topColor, tTop * TOP_ALPHA)
					: mix(blurred, bottomColor, tBottom * BOTTOM_ALPHA);
			}
		""".trimIndent()
	}
}
