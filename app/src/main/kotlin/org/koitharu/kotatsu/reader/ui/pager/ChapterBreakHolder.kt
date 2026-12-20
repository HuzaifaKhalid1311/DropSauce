package org.koitharu.kotatsu.reader.ui.pager

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.getLocalizedTitle
import org.koitharu.kotatsu.databinding.ItemPageChapterBreakBinding
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.reader.ui.config.ReaderSettings
import kotlin.math.floor
import kotlin.math.roundToInt

/** Metadata used by a chapter-break page to show localized chapter titles and missing-chapter gaps. */
data class ChapterBreakChapterInfo(
	val id: Long,
	val chapter: MangaChapter,
	val index: Int,
)

/** Which part of a chapter break this adapter item displays. */
enum class ChapterBreakSlot {
	/** Full chapter break showing finished chapter, subtle divider, and next chapter. */
	FULL,
	/** Left/right half of a double-page break showing only the finished chapter. */
	FINISHED,
	/** Left/right half of a double-page break showing only the next chapter. */
	NEXT,
	/** Pure blank half-page used in double-page mode to finish an odd-length chapter spread cleanly. */
	PADDING,
}

sealed interface ReaderItem {
	data class Page(val page: ReaderPage) : ReaderItem

	data class ChapterBreak(
		val finishedChapterId: Long,
		val nextChapterId: Long,
		val slot: ChapterBreakSlot,
		/** Anchor page index in `sourceItems` used when restoring state while resting on this break. */
		val anchorSourceIndex: Int,
	) : ReaderItem
}

/**
 * Counts whole chapters skipped between [finishedNumber] and [nextNumber], ignoring unnumbered
 * chapters (`<= 0`) and decimal/bonus chapters (e.g. `12` -> `12.5` -> `13` has gap 0).
 */
internal fun computeMissingChapterCount(finishedNumber: Float, nextNumber: Float): Int {
	if (finishedNumber <= 0f || nextNumber <= 0f) return 0
	val gap = floor(nextNumber).toInt() - floor(finishedNumber).toInt() - 1
	return gap.coerceAtLeast(0)
}

class ChapterBreakHolder(
	private val binding: ItemPageChapterBreakBinding,
	private val readerSettingsProducer: ReaderSettings.Producer,
	private val isCompact: Boolean,
) : RecyclerView.ViewHolder(binding.root) {

	init {
		if (isCompact) {
			val density = binding.root.resources.displayMetrics.density
			binding.root.layoutParams = RecyclerView.LayoutParams(
				ViewGroup.LayoutParams.MATCH_PARENT,
				(WEBTOON_BREAK_HEIGHT_DP * density).roundToInt(),
			)
		}
	}

	fun bind(
		item: ReaderItem.ChapterBreak,
		chapterInfoProvider: ((Long) -> ChapterBreakChapterInfo?)?,
	) {
		val context = binding.root.context
		val resources = context.resources
		val isLight = readerSettingsProducer.value.background.isLight(context)
		val baseInk = if (isLight) COLOR_INK_LIGHT_BG else COLOR_INK_DARK_BG

		val labelColor = ColorUtils.setAlphaComponent(baseInk, (255 * 0.48f).roundToInt())
		val finishedTitleColor = ColorUtils.setAlphaComponent(baseInk, (255 * 0.74f).roundToInt())
		val nextTitleColor = ColorUtils.setAlphaComponent(baseInk, (255 * 0.94f).roundToInt())
		val dividerColor = ColorUtils.setAlphaComponent(baseInk, (255 * 0.18f).roundToInt())
		val iconColor = ColorUtils.setAlphaComponent(baseInk, (255 * 0.36f).roundToInt())

		binding.labelFinished.setTextColor(labelColor)
		binding.titleFinished.setTextColor(finishedTitleColor)
		binding.labelNext.setTextColor(labelColor)
		binding.titleNext.setTextColor(nextTitleColor)
		binding.dividerStart.setBackgroundColor(dividerColor)
		binding.dividerEnd.setBackgroundColor(dividerColor)
		binding.iconBreak.imageTintList = ColorStateList.valueOf(iconColor)

		if (item.slot == ChapterBreakSlot.PADDING) {
			binding.content.isVisible = false
			return
		}
		binding.content.isVisible = true

		val finishedInfo = chapterInfoProvider?.invoke(item.finishedChapterId)
		val nextInfo = chapterInfoProvider?.invoke(item.nextChapterId)
		val finishedTitle = finishedInfo?.let { it.chapter.getLocalizedTitle(resources, it.index) }
		val nextTitle = nextInfo?.let { it.chapter.getLocalizedTitle(resources, it.index) }

		val showFinished = (item.slot == ChapterBreakSlot.FULL || item.slot == ChapterBreakSlot.FINISHED) &&
			!finishedTitle.isNullOrBlank()
		val showNext = (item.slot == ChapterBreakSlot.FULL || item.slot == ChapterBreakSlot.NEXT) &&
			!nextTitle.isNullOrBlank()

		binding.groupFinished.isVisible = showFinished
		binding.titleFinished.text = finishedTitle.orEmpty()
		binding.groupNext.isVisible = showNext
		binding.titleNext.text = nextTitle.orEmpty()
		binding.groupDivider.isVisible = item.slot == ChapterBreakSlot.FULL && (showFinished || showNext)

		val missingCount = if (
			(item.slot == ChapterBreakSlot.FULL || item.slot == ChapterBreakSlot.NEXT) &&
			finishedInfo != null && nextInfo != null
		) {
			computeMissingChapterCount(finishedInfo.chapter.number, nextInfo.chapter.number)
		} else {
			0
		}
		binding.textMissingChapters.isVisible = missingCount > 0
		if (missingCount > 0) {
			binding.textMissingChapters.text = resources.getQuantityString(
				R.plurals.chapter_break_missing_chapters,
				missingCount,
				missingCount,
			)
			val accent = if (isLight) COLOR_WARN_LIGHT_BG else COLOR_WARN_DARK_BG
			binding.textMissingChapters.setTextColor(accent)
			binding.textMissingChapters.background = GradientDrawable().apply {
				shape = GradientDrawable.RECTANGLE
				cornerRadius = 999f * resources.displayMetrics.density
				setColor(ColorUtils.setAlphaComponent(accent, (255 * 0.14f).roundToInt()))
			}
		}
	}

	companion object {
		private const val WEBTOON_BREAK_HEIGHT_DP = 260
		private const val COLOR_INK_LIGHT_BG = 0xFF1C1B1F.toInt()
		private const val COLOR_INK_DARK_BG = 0xFFF2F0F4.toInt()
		private const val COLOR_WARN_LIGHT_BG = 0xFFB26A00.toInt()
		private const val COLOR_WARN_DARK_BG = 0xFFFFB74D.toInt()

		fun create(
			parent: ViewGroup,
			readerSettingsProducer: ReaderSettings.Producer,
			isCompact: Boolean,
		) = ChapterBreakHolder(
			binding = ItemPageChapterBreakBinding.inflate(
				LayoutInflater.from(parent.context),
				parent,
				false,
			),
			readerSettingsProducer = readerSettingsProducer,
			isCompact = isCompact,
		)
	}
}
