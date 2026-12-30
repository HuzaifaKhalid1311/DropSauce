package org.koitharu.kotatsu.reader.ui.pager

import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.recyclerview.widget.RecyclerView
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.getLocalizedTitle
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.reader.ui.config.ReaderSettings
import org.koitharu.kotatsu.reader.ui.withFontPadding
import org.koitharu.kotatsu.settings.compose.DropSauceFonts
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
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
	private val view: ComposeView,
	private val readerSettingsProducer: ReaderSettings.Producer,
) : RecyclerView.ViewHolder(view) {

	private var content by mutableStateOf<ChapterBreakContent?>(null)

	init {
		view.setContent {
			DropSauceTheme {
				content?.let { ChapterBreakPage(it) }
			}
		}
	}

	fun bind(
		item: ReaderItem.ChapterBreak,
		chapterInfoProvider: ((Long) -> ChapterBreakChapterInfo?)?,
	) {
		if (item.slot == ChapterBreakSlot.PADDING) {
			content = null
			return
		}
		val resources = view.resources
		val finishedInfo = chapterInfoProvider?.invoke(item.finishedChapterId)
		val nextInfo = chapterInfoProvider?.invoke(item.nextChapterId)
		val missingCount = if (item.slot != ChapterBreakSlot.FINISHED && finishedInfo != null && nextInfo != null) {
			computeMissingChapterCount(finishedInfo.chapter.number, nextInfo.chapter.number)
		} else {
			0
		}
		content = ChapterBreakContent(
			isLight = readerSettingsProducer.value.background.isLight(view.context),
			finishedTitle = finishedInfo?.takeIf { item.slot != ChapterBreakSlot.NEXT }
				?.let { it.chapter.getLocalizedTitle(resources, it.index) }
				?.ifBlank { null },
			nextTitle = nextInfo?.takeIf { item.slot != ChapterBreakSlot.FINISHED }
				?.let { it.chapter.getLocalizedTitle(resources, it.index) }
				?.ifBlank { null },
			isFull = item.slot == ChapterBreakSlot.FULL,
			missingChapters = if (missingCount > 0) {
				resources.getQuantityString(R.plurals.chapter_break_missing_chapters, missingCount, missingCount)
			} else {
				null
			},
		)
	}

	companion object {
		private const val WEBTOON_BREAK_HEIGHT_DP = 260

		fun create(
			parent: ViewGroup,
			readerSettingsProducer: ReaderSettings.Producer,
			isCompact: Boolean,
		) = ChapterBreakHolder(
			view = ComposeView(parent.context).apply {
				layoutParams = RecyclerView.LayoutParams(
					ViewGroup.LayoutParams.MATCH_PARENT,
					if (isCompact) {
						(WEBTOON_BREAK_HEIGHT_DP * resources.displayMetrics.density).roundToInt()
					} else {
						ViewGroup.LayoutParams.MATCH_PARENT
					},
				)
			},
			readerSettingsProducer = readerSettingsProducer,
		)
	}
}

/** What a chapter break shows; the parts that are null are left out. */
private data class ChapterBreakContent(
	val isLight: Boolean,
	val finishedTitle: String?,
	val nextTitle: String?,
	val isFull: Boolean,
	val missingChapters: String?,
)

@Composable
private fun ChapterBreakPage(content: ChapterBreakContent) = Box(
	modifier = Modifier.padding(32.dp),
	contentAlignment = Alignment.Center,
) {
	val ink = if (content.isLight) Color(0xFF1C1B1F) else Color(0xFFF2F0F4)
	Column(horizontalAlignment = Alignment.CenterHorizontally) {
		if (content.finishedTitle != null) {
			ChapterBreakLabel(R.string.chapter_break_finished, ink)
			ChapterBreakTitle(content.finishedTitle, ink.copy(alpha = 0.74f), MaterialTheme.typography.titleMedium)
		}
		if (content.isFull && (content.finishedTitle != null || content.nextTitle != null)) {
			Row(
				modifier = Modifier.padding(vertical = 22.dp),
				horizontalArrangement = Arrangement.spacedBy(14.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				ChapterBreakLine(ink)
				Icon(
					painter = painterResource(R.drawable.ic_chapter_break),
					contentDescription = null,
					modifier = Modifier.size(18.dp),
					tint = ink.copy(alpha = 0.36f),
				)
				ChapterBreakLine(ink)
			}
		}
		if (content.nextTitle != null) {
			ChapterBreakLabel(R.string.chapter_break_next, ink)
			ChapterBreakTitle(content.nextTitle, ink.copy(alpha = 0.94f), MaterialTheme.typography.titleLarge)
		}
		if (content.missingChapters != null) {
			val accent = if (content.isLight) Color(0xFFB26A00) else Color(0xFFFFB74D)
			Text(
				text = content.missingChapters,
				modifier = Modifier
					.padding(top = 20.dp)
					.background(accent.copy(alpha = 0.14f), CircleShape)
					.padding(horizontal = 14.dp, vertical = 6.dp),
				color = accent,
				textAlign = TextAlign.Center,
				style = MaterialTheme.typography.labelMedium.withFontPadding(),
			)
		}
	}
}

@Composable
private fun ChapterBreakLine(ink: Color) =
	Spacer(Modifier.size(width = 40.dp, height = 1.dp).background(ink.copy(alpha = 0.18f)))

// The body font thickened by the system, like a TextView with textStyle="bold"
private val LabelFont = FontFamily(Font(R.font.gflex_body, FontWeight.Medium))

@Composable
private fun ChapterBreakLabel(@StringRes text: Int, ink: Color) = Text(
	text = stringResource(text).uppercase(LocalConfiguration.current.locales[0]),
	color = ink.copy(alpha = 0.48f),
	style = TextStyle(
		fontFamily = if (DropSauceFonts.useSystemFont) FontFamily.Default else LabelFont,
		fontSize = 11.sp,
		fontWeight = FontWeight.Bold,
		letterSpacing = 0.14.em,
	).withFontPadding(),
)

@Composable
private fun ChapterBreakTitle(text: String, color: Color, style: TextStyle) = Text(
	text = text,
	modifier = Modifier.padding(top = 6.dp),
	color = color,
	textAlign = TextAlign.Center,
	overflow = TextOverflow.Ellipsis,
	maxLines = 2,
	style = style.withFontPadding(),
)
