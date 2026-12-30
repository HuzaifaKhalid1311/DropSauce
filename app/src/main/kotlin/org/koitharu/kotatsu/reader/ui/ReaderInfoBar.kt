package org.koitharu.kotatsu.reader.ui

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.BatteryManager
import android.os.Build
import android.util.TypedValue
import android.view.RoundedCorner
import android.view.View
import androidx.annotation.AttrRes
import androidx.annotation.ColorInt
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withScale
import androidx.core.view.ViewCompat
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.core.util.ext.isNightMode
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.parsers.util.format
import org.koitharu.kotatsu.reader.ui.pager.ReaderUiState
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import com.google.android.material.R as materialR

private const val ALPHA_TEXT = 200
private const val TEXT_SIZE_SP = 12f
private const val OUTLINE_WIDTH_PX = 2f

/**
 * The line that stands in for the status bar while reading: chapter, page and percent on one side, battery and
 * clock on the other. Its values are only read while drawing, so a page turn redraws the line and nothing else.
 */
@Stable
class ReaderInfoBar(private val host: ComposeView) {

	private val context = host.context
	private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
		strokeWidth = OUTLINE_WIDTH_PX
		textSize = TypedValue.applyDimension(
			TypedValue.COMPLEX_UNIT_SP,
			TEXT_SIZE_SP,
			context.resources.displayMetrics,
		)
	}
	private val textBounds = Rect()
	private val timeFormat = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
	private val batteryIcon = ContextCompat.getDrawable(context, R.drawable.ic_battery_outline)
	private val batteryChargingIcon = ContextCompat.getDrawable(context, R.drawable.ic_battery_charging)

	private val insetLeftFallback: Int
	private val insetRightFallback: Int
	private val insetTop: Int
	private val insetCornerFallback = getSystemUiDimensionOffset("rounded_corner_content_padding")
	private var insetLeft by mutableIntStateOf(0)
	private var insetRight by mutableIntStateOf(0)

	private var textColor by mutableIntStateOf(Color.TRANSPARENT)
	private var outlineColor by mutableIntStateOf(Color.TRANSPARENT)
	private var text by mutableStateOf("")
	private var timeText by mutableStateOf(timeFormat.format(LocalTime.now()))
	private var batteryText by mutableStateOf("")
	private var isBatteryCharging by mutableStateOf(false)
	private var textHeight by mutableIntStateOf(computeTextHeight())

	var isTimeVisible by mutableStateOf(true)

	private val systemStateReceiver = object : BroadcastReceiver() {

		override fun onReceive(context: Context, intent: Intent) {
			val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
			val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
			if (level != -1 && scale > 0) {
				batteryText = context.getString(R.string.percent_string_pattern, (level * 100 / scale).toString())
			}
			if (intent.action == Intent.ACTION_BATTERY_CHANGED) {
				val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
				val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
				isBatteryCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
					status == BatteryManager.BATTERY_STATUS_FULL ||
					plugged != 0
			}
			timeText = timeFormat.format(LocalTime.now())
			textHeight = computeTextHeight()
		}
	}

	init {
		val insetStart = getSystemUiDimensionOffset("status_bar_padding_start").coerceAtLeast(0)
		val insetEnd = getSystemUiDimensionOffset("status_bar_padding_end").coerceAtLeast(0)
		val isRtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
		insetLeftFallback = if (isRtl) insetEnd else insetStart
		insetRightFallback = if (isRtl) insetStart else insetEnd
		insetTop = minOf(insetLeftFallback, insetRightFallback)
		applyColorScheme(isBlackOnWhite = !context.resources.isNightMode)
		// TalkBack never saw this line, and it changes all the time
		host.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
		host.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateCutoutInsets() }
		host.setContent {
			DisposableEffect(Unit) {
				ContextCompat.registerReceiver(
					context,
					systemStateReceiver,
					IntentFilter().apply {
						addAction(Intent.ACTION_TIME_TICK)
						addAction(Intent.ACTION_BATTERY_CHANGED)
					},
					ContextCompat.RECEIVER_EXPORTED,
				)
				onDispose { context.unregisterReceiver(systemStateReceiver) }
			}
			Spacer(
				Modifier
					.fillMaxWidth()
					.layout { measurable, constraints ->
						val height = constraints.constrainHeight(textHeight + insetTop)
						val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
						layout(placeable.width, height) { placeable.place(0, 0) }
					}
					.drawBehind {
						drawIntoCanvas {
							draw(it.nativeCanvas, size.width, size.height, layoutDirection == LayoutDirection.Rtl)
						}
					},
			)
		}
	}

	fun applyColorScheme(isBlackOnWhite: Boolean) {
		val isThemeColor = isBlackOnWhite != context.resources.isNightMode
		textColor = themeColor(
			if (isThemeColor) materialR.attr.colorOnSurface else materialR.attr.colorOnSurfaceInverse,
			if (isBlackOnWhite) Color.BLACK else Color.WHITE,
		)
		outlineColor = themeColor(
			if (isThemeColor) materialR.attr.colorSurface else materialR.attr.colorSurfaceInverse,
			if (isBlackOnWhite) Color.WHITE else Color.BLACK,
		)
	}

	@SuppressLint("StringFormatMatches")
	fun update(state: ReaderUiState?) {
		text = if (state != null) {
			context.getString(
				R.string.reader_info_pattern,
				state.chapterNumber,
				state.chaptersTotal,
				// epub scroll mode: currentPage is chapter progress 0..1000, show as x/100;
				// epub paged mode reports real page numbers, same as manga
				if (state.isEpub && !state.isEpubPaged) state.currentPage / 10 else state.currentPage + 1,
				if (state.isEpub && !state.isEpubPaged) 100 else state.totalPages,
			) + if (state.percent in 0f..1f) {
				"     " + context.getString(R.string.percent_string_pattern, (state.percent * 100).format())
			} else {
				""
			}
		} else {
			""
		}
		textHeight = computeTextHeight()
	}

	/** Keeps both ends clear of rounded corners and camera holes. Call it when the window insets change. */
	fun updateCutoutInsets() {
		var left = insetLeftFallback
		var right = insetRightFallback
		val insets = ViewCompat.getRootWindowInsets(host)
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && insets != null) {
			val nativeInsets = insets.toWindowInsets()
			left += nativeInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0
			right += nativeInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius ?: 0
		} else {
			left += insetCornerFallback
			right += insetCornerFallback
		}
		insets?.displayCutout?.let { cutout ->
			for (rect in cutout.boundingRects) {
				if (rect.left <= host.paddingLeft) {
					left += rect.width()
				}
				if (rect.right >= host.width - host.paddingRight) {
					right += rect.width()
				}
			}
		}
		insetLeft = left
		insetRight = right
	}

	private fun draw(canvas: Canvas, width: Float, height: Float, isRtl: Boolean) {
		computeTextHeight()
		val h = height - insetTop
		val y = insetTop + h / 2f + textBounds.height() / 2f - textBounds.bottom
		val left = insetLeft.toFloat()
		val right = width - insetRight
		paint.textAlign = if (isRtl) Paint.Align.RIGHT else Paint.Align.LEFT
		canvas.drawTextOutline(text, if (isRtl) right else left, y)
		if (!isTimeVisible) return
		paint.textAlign = if (isRtl) Paint.Align.LEFT else Paint.Align.RIGHT
		var endX = if (isRtl) left else right
		canvas.drawTextOutline(timeText, endX, y)
		if (batteryText.isEmpty()) return
		paint.getTextBounds(timeText, 0, timeText.length, textBounds)
		if (isRtl) {
			endX += textBounds.width() + h * 0.6f
		} else {
			endX -= textBounds.width() + h * 0.6f
		}
		canvas.drawTextOutline(batteryText, endX, y)
		val icon = (if (isBatteryCharging) batteryChargingIcon else null) ?: batteryIcon ?: return
		paint.getTextBounds(batteryText, 0, batteryText.length, textBounds)
		val iconCenter = insetTop + textBounds.height() / 2
		val iconLeft = if (isRtl) endX + textBounds.width() else endX - textBounds.width() - h
		icon.setBounds(
			iconLeft.toInt(),
			(iconCenter - h / 2).toInt(),
			(iconLeft + h).toInt(),
			(iconCenter + h / 2).toInt(),
		)
		icon.drawWithOutline(canvas)
	}

	private fun computeTextHeight(): Int {
		val str = text + batteryText + timeText
		paint.getTextBounds(str, 0, str.length, textBounds)
		return textBounds.height()
	}

	private fun Canvas.drawTextOutline(text: String, x: Float, y: Float) {
		paint.color = outlineColor
		paint.style = Paint.Style.STROKE
		drawText(text, x, y, paint)
		paint.color = textColor
		paint.style = Paint.Style.FILL
		drawText(text, x, y, paint)
	}

	private fun Drawable.drawWithOutline(canvas: Canvas) {
		if (bounds.isEmpty) {
			return
		}
		var requiredScale = (bounds.width() + OUTLINE_WIDTH_PX * 2f) / bounds.width().toFloat()
		setTint(outlineColor)
		canvas.withScale(requiredScale, requiredScale, bounds.exactCenterX(), bounds.exactCenterY()) {
			draw(canvas)
		}
		requiredScale = 1f / requiredScale
		canvas.withScale(requiredScale, requiredScale, bounds.exactCenterX(), bounds.exactCenterY()) {
			draw(canvas)
		}
		setTint(textColor)
		draw(canvas)
	}

	@ColorInt
	private fun themeColor(@AttrRes attr: Int, @ColorInt fallback: Int): Int =
		ColorUtils.setAlphaComponent(context.getThemeColor(attr, fallback), ALPHA_TEXT)

	@SuppressLint("DiscouragedApi")
	private fun getSystemUiDimensionOffset(name: String, fallback: Int = 0): Int = runCatching {
		val manager = context.packageManager
		val resources = manager.getResourcesForApplication("com.android.systemui")
		val resId = resources.getIdentifier(name, "dimen", "com.android.systemui")
		resources.getDimensionPixelOffset(resId)
	}.onFailure {
		it.printStackTraceDebug()
	}.getOrDefault(fallback)
}
