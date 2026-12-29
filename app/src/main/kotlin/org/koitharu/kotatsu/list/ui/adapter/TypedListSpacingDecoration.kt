package org.koitharu.kotatsu.list.ui.adapter

import android.content.Context
import android.graphics.Rect
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.RecyclerView.ItemDecoration
import org.koitharu.kotatsu.R

/** Space around the page thumbnails, none around their headers. */
class TypedListSpacingDecoration(context: Context) : ItemDecoration() {

	private val spacing = context.resources.getDimensionPixelOffset(R.dimen.list_spacing_normal)

	override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
		val isThumbnail = parent.getChildViewHolder(view).itemViewType == ListItemType.PAGE_THUMB.ordinal
		if (isThumbnail) outRect.set(spacing, spacing, spacing, spacing) else outRect.setEmpty()
	}
}
