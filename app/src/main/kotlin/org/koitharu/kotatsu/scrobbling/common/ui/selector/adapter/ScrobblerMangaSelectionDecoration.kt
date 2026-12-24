package org.koitharu.kotatsu.scrobbling.common.ui.selector.adapter

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.RecyclerView.NO_ID
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.list.decor.AbstractSelectionItemDecoration
import org.koitharu.kotatsu.core.util.ext.getItem
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerManga
import androidx.appcompat.R as appcompatR

class ScrobblerMangaSelectionDecoration(context: Context) : AbstractSelectionItemDecoration() {

	private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		color = context.getThemeColor(appcompatR.attr.colorPrimary, Color.RED)
		style = Paint.Style.STROKE
		strokeWidth = context.resources.getDimension(R.dimen.selection_stroke_width)
	}
	private val radius = context.resources.getDimension(R.dimen.list_selector_corner)

	var checkedItemId: Long
		get() = if (selection.size == 1) {
			selection.first()
		} else {
			NO_ID
		}
		set(value) {
			clearSelection()
			if (value != NO_ID) {
				selection.add(value)
			}
		}

	init {
		hasForeground = true
		isIncludeDecorAndMargins = false
	}

	override fun getItemId(parent: RecyclerView, child: View): Long {
		val holder = parent.getChildViewHolder(child) ?: return NO_ID
		val item = holder.getItem(ScrobblerManga::class.java) ?: return NO_ID
		return item.id
	}

	override fun onDrawForeground(
		canvas: Canvas,
		parent: RecyclerView,
		child: View,
		bounds: RectF,
		state: RecyclerView.State,
	) {
		canvas.drawRoundRect(bounds, radius, radius, paint)
	}
}
