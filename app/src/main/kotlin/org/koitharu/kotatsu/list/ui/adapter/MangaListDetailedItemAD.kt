package org.koitharu.kotatsu.list.ui.adapter

import android.text.format.DateUtils
import androidx.core.view.isVisible
import com.hannesdorfmann.adapterdelegates4.dsl.adapterDelegateViewBinding
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.ui.list.AdapterDelegateClickListenerAdapter
import org.koitharu.kotatsu.core.util.ext.getQuantityStringSafe
import org.koitharu.kotatsu.core.util.ext.textAndVisible
import org.koitharu.kotatsu.databinding.ItemMangaListDetailsBinding
import org.koitharu.kotatsu.list.ui.ListModelDiffCallback
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.MangaDetailedListModel
import org.koitharu.kotatsu.parsers.util.formatSimple

fun mangaListDetailedItemAD(
	clickListener: MangaDetailsClickListener,
) = adapterDelegateViewBinding<MangaDetailedListModel, ListModel, ItemMangaListDetailsBinding>(
	{ inflater, parent -> ItemMangaListDetailsBinding.inflate(inflater, parent, false) },
) {

	AdapterDelegateClickListenerAdapter(this, clickListener)
		.attach(itemView)

	bind { payloads ->
		binding.textViewTitle.text = item.title
		binding.textViewSource.text = item.source.getTitle(context)
		binding.imageViewFavicon.setImageAsync(item.source)
		binding.textViewAuthor.textAndVisible = item.manga.authors.joinToString(", ")
		binding.corners.progressView.setProgress(
			value = item.progress,
			animate = ListModelDiffCallback.PAYLOAD_PROGRESS_CHANGED in payloads,
		)
		binding.iconsViewBottom.setMangaBadges(item.isSaved, item.isFavorite)
		binding.corners.imageViewPin.isVisible = item.isPinned
		binding.imageViewCover.setImageAsync(item.coverUrl, item.manga)
		binding.textViewTags.text = item.tags.joinToString(separator = ", ") { it.title ?: "" }
		binding.textViewLastRead.textAndVisible = buildString {
			val chapterNumber = item.lastReadChapterNumber
			val chapterName = item.lastReadChapterName
			val lastReadAt = item.lastReadAt
			val chapter = when {
				chapterNumber != null -> context.getString(
					R.string.chapter_short,
					chapterNumber.formatSimple(),
				)
				chapterName != null -> chapterName
				else -> null
			}
			val time = if (lastReadAt > 0L) {
				val now = System.currentTimeMillis()
				if (now - lastReadAt < DateUtils.MINUTE_IN_MILLIS) {
					context.getString(R.string.just_now)
				} else {
					DateUtils.getRelativeTimeSpanString(
						lastReadAt,
						now,
						DateUtils.MINUTE_IN_MILLIS,
						DateUtils.FORMAT_ABBREV_RELATIVE,
					).toString()
				}
			} else {
				null
			}
			when {
				chapter != null && time != null -> append(chapter).append(" • ").append(time)
				chapter != null -> append(chapter)
				time != null -> append(time)
				item.totalChapters > 0 -> append(
					context.resources.getQuantityStringSafe(R.plurals.chapters, item.totalChapters, item.totalChapters),
				)
			}
		}
		binding.corners.badge.number = item.counter
		binding.corners.badge.isVisible = item.counter > 0
	}
}
