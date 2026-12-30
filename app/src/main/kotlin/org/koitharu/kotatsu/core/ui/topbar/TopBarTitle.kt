package org.koitharu.kotatsu.core.ui.topbar

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import org.koitharu.kotatsu.settings.compose.DropSauceFonts
import org.koitharu.kotatsu.settings.compose.asHero
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

enum class TopBarTitleStyle {

	/** One line. Between the buttons it shrinks until it fits, down to 15sp, and gets "…" only then. */
	FIT,

	/** Up to two lines when expanded; between the buttons the rest is cut off with "…". */
	TWO_LINES,

	/** Neither a title nor a background: only the buttons, floating over the page. Not for a collapsing bar. */
	NONE,
}

internal val TitleMargin = 16.dp
private val TrailingLineHeight = 24.dp

// Past the back button, and some room around the title
internal val CollapsedTitleStart = 72.dp + 4.dp
private val CollapsedTitleEndMargin = 4.dp + 4.dp

// The extra gap matches the one after the back button, so the title doesn't touch the buttons
private val FitEndGap = 10.dp
private val MinFitSize = 15.sp

/**
 * Lays out the big title for the widths it gets and draws it wherever [TopBarState.fraction] puts it:
 * it swings sideways past the back button first, then rises next to it, shrinking on the way.
 */
@Stable
internal class TopBarTitle(
	private val measurer: TextMeasurer,
	private val expandedStyle: TextStyle,
	private val collapsedSize: TextUnit,
	private val color: Color,
	private val style: TopBarTitleStyle,
) {

	private class Lines(
		val full: TextLayoutResult,
		val collapsed: TextLayoutResult?, // only when it looks different between the buttons
		val collapsedScale: Float,
	)

	private var current by mutableStateOf<Lines?>(null)
	private var previous by mutableStateOf<Lines?>(null)
	private var bottomSpace = 0f

	/** [collapsedEnd] is where the buttons start. Returns the height that the lines after the first one add. */
	fun measure(
		density: Density,
		direction: LayoutDirection,
		state: TopBarState,
		barWidth: Int,
		collapsedEnd: Int,
	): Int = with(density) {
		if (style == TopBarTitleStyle.NONE) return 0
		val title = state.title
		val expandedRoom = barWidth - TitleMargin.roundToPx() - state.titleEndMargin.roundToPx()
		val collapsedRoom = collapsedEnd - (CollapsedTitleStart + CollapsedTitleEndMargin).toPx()
		val lines = measure(title, direction, expandedRoom, collapsedRoom)
		current = lines
		previous = state.previousTitle?.takeIf { it != title }?.let { measure(it, direction, expandedRoom, collapsedRoom) }
		val lastLine = lines.full.lineCount - 1
		state.titleEnd = TitleMargin.roundToPx() + (lines.full.getLineRight(lastLine) - lines.full.getLineLeft(lastLine)).roundToInt()
		val isTrailingFitting = state.titleTrailingWidth == 0 ||
			state.titleEnd + state.titleTrailingWidth <= barWidth - state.titleEndMargin.roundToPx()
		state.titleBottomSpace = if (isTrailingFitting) 0.dp else TrailingLineHeight
		bottomSpace = (TitleMargin + state.titleBottomSpace).toPx()
		lines.full.size.height - (lines.full.getLineBottom(0) - lines.full.getLineTop(0)).roundToInt()
	}

	private fun Density.measure(title: String, direction: LayoutDirection, expandedRoom: Int, collapsedRoom: Float): Lines {
		fun layout(room: Int, maxLines: Int = 1) = measurer.measure(
			text = title,
			style = expandedStyle,
			overflow = TextOverflow.Ellipsis,
			softWrap = maxLines > 1,
			maxLines = maxLines,
			constraints = Constraints(maxWidth = max(room, 0)),
			layoutDirection = direction,
			density = this,
		)

		val size = expandedStyle.fontSize.toPx()
		val scale = collapsedSize.toPx() / size
		if (style == TopBarTitleStyle.TWO_LINES) {
			val full = layout(expandedRoom, maxLines = 2)
			val isSame = full.lineCount == 1 && !full.isLineEllipsized(0) && full.size.width * scale <= collapsedRoom
			return Lines(full, if (isSame) null else layout((collapsedRoom / scale).toInt()), scale)
		}
		val full = layout(expandedRoom)
		val minScale = MinFitSize.toPx() / size
		val fitRoom = collapsedRoom - FitEndGap.toPx()
		val fitScale = fitRoom / full.size.width
		return Lines(
			full = full,
			collapsed = if (fitScale < minScale) layout((fitRoom / minScale).toInt()) else null,
			collapsedScale = max(min(scale, fitScale), minScale),
		)
	}

	/** [scope]'s size is that of the whole expanded bar. */
	fun draw(scope: DrawScope, state: TopBarState) = with(scope) {
		val lines = current ?: return
		val progress = state.titleProgress
		val old = previous
		if (progress >= 1f || old == null) {
			draw(lines, state, 1f)
		} else {
			draw(old, state, 1f - progress / 0.12f)
			draw(lines, state, ((progress - 0.08f) / 0.14f).coerceAtMost(1f))
		}
	}

	private fun DrawScope.draw(lines: Lines, state: TopBarState, opacity: Float) {
		// While a search is open the title stays below it and fades away as the bar collapses
		val isSearchOpen = state.search?.isOpen == true
		val f = if (isSearchOpen) 0f else state.fraction
		val alpha = if (isSearchOpen) opacity * (1f - state.fraction * 1.5f) else opacity
		if (alpha <= 0f) return
		val full = lines.full
		val scale = lerp(1f, lines.collapsedScale, 1f - (1f - f).pow(2))
		val start = lerp(TitleMargin.toPx(), CollapsedTitleStart.toPx(), 1f - (1f - f).pow(2.5f))
		val collapsedCenter = size.height - PinnedHeight.toPx() / 2
		val firstLineHeight = full.getLineBottom(0) - full.getLineTop(0)
		val top = if (style == TopBarTitleStyle.FIT) {
			val expandedBaseline = size.height - bottomSpace - (full.size.height - full.firstBaseline)
			val collapsedBaseline = collapsedCenter + (full.firstBaseline - firstLineHeight / 2) * lines.collapsedScale
			lerp(expandedBaseline, collapsedBaseline, f) - full.firstBaseline * scale
		} else {
			// Its baseline sits on the margin
			lerp(
				size.height - bottomSpace - full.lastBaseline,
				collapsedCenter - firstLineHeight / 2 * lines.collapsedScale,
				f,
			)
		}

		fun drawLines(text: TextLayoutResult, alpha: Float, prefixEnd: Int? = null) {
			val left = if (layoutDirection == LayoutDirection.Rtl) size.width - start - text.size.width * scale else start
			withTransform({
				translate(left, top)
				scale(scale, scale, Offset.Zero)
			}) {
				if (prefixEnd == null) {
					drawText(text, color, alpha = alpha.coerceIn(0f, 1f))
				} else {
					val x = text.getHorizontalPosition(prefixEnd, usePrimaryDirection = true)
					val isRtlText = text.getParagraphDirection(0) == ResolvedTextDirection.Rtl
					clipRect(left = if (isRtlText) x else 0f, right = if (isRtlText) text.size.width.toFloat() else x) {
						drawText(text, color, alpha = alpha.coerceIn(0f, 1f))
					}
				}
			}
		}

		val collapsed = lines.collapsed
		when {
			collapsed == null || f == 0f -> drawLines(full, alpha)
			style == TopBarTitleStyle.FIT -> drawLines(if (f < 0.5f) full else collapsed, alpha)
			f == 1f -> drawLines(collapsed, alpha)
			else -> {
				// The part both have stays, the rest gives way to the "…"
				drawLines(full, alpha * (1f - FastOutSlowInEasing.transform(f)))
				drawLines(collapsed, alpha * (1f - FastOutSlowInEasing.transform(1f - f)))
				drawLines(collapsed, alpha, prefixEnd = min(full.getLineEnd(0, visibleEnd = true), collapsed.getLineEnd(0, visibleEnd = true)))
			}
		}
	}
}

@Composable
internal fun rememberTopBarTitle(style: TopBarTitleStyle): TopBarTitle {
	val measurer = rememberTextMeasurer()
	val collapsedStyle = topBarTitleStyle()
	val color = MaterialTheme.colorScheme.onSurface
	return remember(measurer, collapsedStyle, color, style) {
		TopBarTitle(
			measurer = measurer,
			expandedStyle = collapsedStyle.copy(fontSize = if (DropSauceFonts.useSystemFont) 24.sp else 26.sp),
			collapsedSize = collapsedStyle.fontSize,
			color = color,
			style = style,
		)
	}
}

/** The heading font of all top bars, in the size it has between the buttons. */
@Composable
internal fun topBarTitleStyle(): TextStyle =
	MaterialTheme.typography.titleLarge.asHero().copy(fontSize = 22.sp, lineHeight = TextUnit.Unspecified)
