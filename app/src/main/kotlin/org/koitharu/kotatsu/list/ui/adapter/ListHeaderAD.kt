package org.koitharu.kotatsu.list.ui.adapter

import android.content.res.ColorStateList
import android.graphics.Color
import androidx.core.view.isGone
import com.google.android.material.color.MaterialColors
import com.hannesdorfmann.adapterdelegates4.dsl.adapterDelegateViewBinding
import org.koitharu.kotatsu.databinding.ItemHeaderBinding
import org.koitharu.kotatsu.list.ui.model.ListHeader
import org.koitharu.kotatsu.list.ui.model.ListModel
import androidx.appcompat.R as appcompatR

fun listHeaderAD(
	listener: ListHeaderClickListener?,
) = adapterDelegateViewBinding<ListHeader, ListModel, ItemHeaderBinding>(
	{ inflater, parent -> ItemHeaderBinding.inflate(inflater, parent, false) },
) {
	if (listener != null) {
		binding.buttonMore.setOnClickListener {
			listener.onListHeaderClick(item, it)
		}
	}

	bind {
		val currentItem = item
		binding.textViewTitle.text = currentItem.getText(context)
		if (currentItem.buttonTextRes == 0) {
			binding.buttonMore.isGone = true
			binding.buttonMore.text = null
		} else {
			binding.buttonMore.icon = null
			binding.buttonMore.setText(currentItem.buttonTextRes)
			binding.buttonMore.contentDescription = context.getString(currentItem.buttonTextRes)
			binding.buttonMore.isGone = false
			val primaryColor = MaterialColors.getColor(binding.buttonMore, appcompatR.attr.colorPrimary)
			binding.buttonMore.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
			binding.buttonMore.strokeWidth = 0
			binding.buttonMore.strokeColor = null
			binding.buttonMore.setTextColor(primaryColor)
		}
	}
}
