package org.koitharu.kotatsu.explore.ui.adapter

import com.google.android.material.carousel.MultiBrowseCarouselStrategy
import com.hannesdorfmann.adapterdelegates4.dsl.adapterDelegateViewBinding
import org.koitharu.kotatsu.core.ui.BaseListAdapter
import org.koitharu.kotatsu.core.ui.list.OnListItemClickListener
import org.koitharu.kotatsu.core.ui.widgets.CarouselRecyclerView
import org.koitharu.kotatsu.core.ui.widgets.SafeCarouselLayoutManager
import org.koitharu.kotatsu.databinding.ItemMangaCarouselBinding
import org.koitharu.kotatsu.list.ui.adapter.ListItemType
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.parsers.model.Manga

/** The details page's related titles carousel. */
fun CarouselRecyclerView.setUpMangaCarousel(
	itemClickListener: OnListItemClickListener<Manga>,
): BaseListAdapter<ListModel> {
	val adapter = BaseListAdapter<ListModel>()
		.addDelegate(ListItemType.MANGA_CAROUSEL, carouselItemAD(itemClickListener))
	this.adapter = adapter
	layoutManager = SafeCarouselLayoutManager(MultiBrowseCarouselStrategy())
	return adapter
}

private fun carouselItemAD(
	itemClickListener: OnListItemClickListener<Manga>,
) = adapterDelegateViewBinding<MangaListModel, ListModel, ItemMangaCarouselBinding>(
	{ layoutInflater, parent -> ItemMangaCarouselBinding.inflate(layoutInflater, parent, false) },
) {

	binding.root.setOnClickListener { v ->
		itemClickListener.onItemClick(item.toMangaWithOverride(), v)
	}
	binding.root.setOnLongClickListener { v ->
		itemClickListener.onItemLongClick(item.toMangaWithOverride(), v)
	}
	binding.fadeTitleWithMask()

	bind {
		binding.textViewTitle.text = item.title
		// Same cache key as the library lists, so covers saved ahead of time are found.
		binding.imageViewCover.setImageAsync(item.coverUrl, item.manga)
	}
}

// The title sits over the cover's full width, so a narrowed tile would cut it at both edges: fade it
// out before the mask reaches the text's side padding (gone well before the medium/small peek tiles),
// and evaluate on layout too so initial peek tiles don't stay opaque before the first scroll.
private fun ItemMangaCarouselBinding.fadeTitleWithMask() {
	fun updateAlpha(maskWidth: Float) {
		val width = carouselItem.width
		if (width > 0) {
			textViewTitle.alpha = ((maskWidth / width - 0.74f) / 0.16f).coerceIn(0f, 1f)
		}
	}
	carouselItem.setOnMaskChangedListener { maskRect ->
		updateAlpha(maskRect.width())
	}
	carouselItem.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
		updateAlpha(carouselItem.maskRectF.width())
	}
}
