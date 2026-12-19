package org.koitharu.kotatsu.reader.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.AppCompatSeekBar
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.isRtl
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.appcompat.R as appcompatR

class ScrollSpeedRuler(context: Context, attrs: AttributeSet) : AppCompatSeekBar(context, attrs) {

	private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		color = context.getThemeColor(appcompatR.attr.colorPrimary)
		strokeCap = Paint.Cap.ROUND
	}
	private val percent = NumberFormat.getPercentInstance()
	private var tracking = false

	fun bind(label: TextView, settings: AppSettings, timer: ScrollTimer, continuous: Boolean) {
		if (tracking) return
		setOnSeekBarChangeListener(null)
		min = 1
		max = if (continuous) 100 else 10
		progress = if (continuous) (settings.readerAutoscrollSpeed * 100).roundToInt() else settings.readerAutoscrollPageDelay
		contentDescription = context.getString(if (continuous) R.string.speed else R.string.interval)

		fun format(value: Int) = if (continuous) percent.format(value / 100.0) else context.getString(R.string.seconds_short, value)
		fun save() {
			if (continuous) settings.readerAutoscrollSpeed = progress / 100f else settings.readerAutoscrollPageDelay = progress
		}

		label.text = format(progress)
		setOnSeekBarChangeListener(object : OnSeekBarChangeListener {
			override fun onStartTrackingTouch(seekBar: SeekBar) {
				tracking = true
			}

			override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
				label.text = format(progress)
				timer.previewSpeed(continuous, progress)
				if (!tracking) save()
				if (fromUser && (!continuous || progress % 10 == 0)) hapticFeedback(HapticEffect.LIGHT_TICK)
				invalidate()
			}

			override fun onStopTrackingTouch(seekBar: SeekBar) {
				tracking = false
				invalidate()
				save()
			}
		})
		invalidate()
	}

	override fun onDraw(canvas: Canvas) {
		val dp = resources.displayMetrics.density
		val center = height / 2f
		val span = width - paddingLeft - paddingRight
		val fraction = (progress - min).toFloat() / (max - min)
		val ticks = if (max == 10) 9 else 30
		if (isRtl) canvas.scale(-1f, 1f, width / 2f, center)
		val marker = paddingLeft + fraction * span
		ink.strokeWidth = 3f * dp
		for (i in 0..ticks) {
			val x = paddingLeft + span * i.toFloat() / ticks
			val distance = abs(x - marker) / dp
			if (distance < 5f) continue
			val half = (if (i % 5 == 0) 8f else 4f) + (6f - distance / 3f).coerceAtLeast(0f)
			ink.alpha = if (x < marker) 220 else 65
			canvas.drawLine(x, center - half * dp, x, center + half * dp, ink)
		}
		ink.alpha = 255
		ink.strokeWidth = 5f * dp
		val radius = (if (tracking) 15f else 12f) * dp
		canvas.drawLine(marker, center - radius, marker, center + radius, ink)
	}
}
