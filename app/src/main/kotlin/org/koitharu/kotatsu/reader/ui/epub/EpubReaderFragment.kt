package org.koitharu.kotatsu.reader.ui.epub

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.Layout
import android.text.Spannable
import android.text.SpannableString
import android.text.Spanned
import android.text.SpannedString
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.text.style.CharacterStyle
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.LineHeightSpan
import android.text.style.StyleSpan
import android.text.style.SuperscriptSpan
import android.text.style.TabStopSpan
import android.text.style.UpdateAppearance
import android.text.style.URLSpan
import android.util.Base64
import android.util.TypedValue
import android.view.ActionMode
import android.view.ContextThemeWrapper
import android.view.GestureDetector
import android.view.Gravity
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import androidx.core.net.toUri
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.size.Scale
import coil3.svg.SvgDecoder
import coil3.svg.css
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.bookmarks.domain.Bookmark
import org.koitharu.kotatsu.bookmarks.domain.BookmarksRepository
import org.koitharu.kotatsu.bookmarks.domain.epubHighlight
import org.koitharu.kotatsu.bookmarks.domain.epubHighlightUrl
import eu.kanade.tachiyomi.source.online.HttpSource
import org.koitharu.kotatsu.core.exceptions.resolve.ExceptionResolver
import org.koitharu.kotatsu.core.model.isNovelSource
import org.koitharu.kotatsu.core.model.unwrap
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.network.BaseHttpClient
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.lnreader.model.LnMangaSource
import org.koitharu.kotatsu.mihon.model.MihonMangaSource
import org.koitharu.kotatsu.lnreader.model.absoluteUrl
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.util.ext.getDisplayIcon
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.getDrawableOrThrow
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.core.util.ext.isNightMode
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.URI_SCHEME_ZIP
import org.koitharu.kotatsu.core.util.ext.isZipUri
import org.koitharu.kotatsu.local.data.input.EpubParser
import org.koitharu.kotatsu.databinding.FragmentReaderEpubBinding
import org.koitharu.kotatsu.databinding.ItemErrorStateBinding
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.util.ifZero
import org.koitharu.kotatsu.reader.ui.BookSearch
import org.koitharu.kotatsu.reader.ui.DictionarySheet
import org.koitharu.kotatsu.reader.ui.ReaderState
import org.koitharu.kotatsu.reader.ui.tts.ReaderTts
import org.koitharu.kotatsu.reader.ui.pager.BaseReaderAdapter
import org.koitharu.kotatsu.reader.ui.pager.BaseReaderFragment
import org.koitharu.kotatsu.reader.ui.pager.ReaderPage
import java.io.Closeable
import java.io.File
import java.net.URI
import java.text.BreakIterator
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile
import javax.inject.Inject
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt
import com.google.android.material.R as materialR

/**
 * Native EPUB flow. Chapters are virtualized by RecyclerView in vertical mode and converted to a
 * flat, chapter-spanning ViewPager2 page list in paged mode. Both modes navigate with the same
 * chapter/character locator, so changing modes never reloads a chapter or loses the position.
 */
@AndroidEntryPoint
class EpubReaderFragment : BaseReaderFragment<FragmentReaderEpubBinding>() {

	@Inject
	lateinit var settings: AppSettings
	@Inject
	lateinit var bookmarksRepository: BookmarksRepository
	@Inject
	@BaseHttpClient
	lateinit var httpClient: OkHttpClient
	@Inject
	lateinit var imageLoader: ImageLoader

	@Inject
	lateinit var mangaRepositoryFactory: MangaRepository.Factory

	@Inject
	lateinit var tts: ReaderTts

	private var chapters: List<NativeChapter> = emptyList()
	private val chapterDividerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
	private val chapterDividerDecoration = object : RecyclerView.ItemDecoration() {
		override fun onDrawOver(canvas: Canvas, parent: RecyclerView, state: RecyclerView.State) {
			if (!settings.isEpubChapterDividerEnabled) return
			chapterDividerPaint.strokeWidth = resources.displayMetrics.density
			for (index in 0 until parent.childCount) {
				val child = parent.getChildAt(index)
				if (parent.getChildAdapterPosition(child) !in 0 until chapters.lastIndex) continue
				val y = child.bottom + child.translationY
				canvas.drawLine(0f, y, parent.width.toFloat(), y, chapterDividerPaint)
			}
		}
	}
	private var chapterContent: ChapterContent? = null
	private val loadingChapters = HashSet<Int>()
	private var verticalView: RecyclerView? = null
	private var pagerView: ViewPager2? = null
	private var pages: List<NativePage> = emptyList()
	private var paginationKey: String? = null
	private var pageRange: IntRange? = null
	private var extendingPages = false
	private var lastLocator = Locator(0, 0)
	private var loading = false
	private var restoring = false
	private var progressScheduled = false
	private var renderGeneration = 0
	private var reflowLocator: Locator? = null
	private var colorAnimator: ValueAnimator? = null
	private var scrollTopClipPx = 0
	private var pagedTopBarClearancePx = 0
	@Volatile
	private var lastContainerWidthPx = 0
	@Volatile
	private var highlights: List<Bookmark> = emptyList()
	@Volatile
	private var highlightsRevision = 0
	private var highlightsJob: Job? = null
	private var highlightMangaId = 0L
	private var appContext: Context? = null
	private var cachedCustomTypeface: Typeface? = null
	private var cachedCustomTypefaceStamp = Long.MIN_VALUE
	private var ttsHighlightHost: TextView? = null
	private var isTtsPickMode = false
	private val ttsHighlightSpan = HighlightColorSpan(0)
	private var pendingVerticalLayoutListener: View.OnLayoutChangeListener? = null
	private var pendingUnloadedPosition: ReaderState? = null

	private val rebuildRunnable = Runnable {
		val locator = reflowLocator
		reflowLocator = null
		if (chapters.isNotEmpty()) refreshReader(locator ?: currentLocator())
	}

	override fun onCreateViewBinding(inflater: LayoutInflater, container: ViewGroup?) =
		FragmentReaderEpubBinding.inflate(inflater, container, false)

	override fun onViewBindingCreated(binding: FragmentReaderEpubBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		appContext = requireContext().applicationContext
		binding.root.setBackgroundColor(backgroundColor)
		binding.root.post(::updateTopClearances)
		settings.observeAsFlow(AppSettings.KEY_EPUB_THEME) { epubTheme }
			.observe(viewLifecycleOwner) {
				animateColors()
				refreshHighlightColors()
			}
		settings.observeAsFlow(AppSettings.KEY_EPUB_CUSTOM_BACKGROUND_COLOR) { epubCustomBackgroundColor }
			.observe(viewLifecycleOwner) { if (settings.epubTheme == EPUB_THEME_CUSTOM) animateColors() }
		settings.observeAsFlow(AppSettings.KEY_EPUB_CUSTOM_TEXT_COLOR) { epubCustomTextColor }
			.observe(viewLifecycleOwner) { if (settings.epubTheme == EPUB_THEME_CUSTOM) animateColors() }
		settings.observeAsFlow(AppSettings.KEY_EPUB_CUSTOM_HIGHLIGHT_COLOR) { epubCustomHighlightColor }
			.observe(viewLifecycleOwner) { if (settings.epubTheme == EPUB_THEME_CUSTOM) refreshHighlightColors() }
		settings.observeAsFlow(AppSettings.KEY_EPUB_FONT_SIZE) { epubFontSize }
			.observe(viewLifecycleOwner) { scheduleReflow() }
		settings.observeAsFlow(AppSettings.KEY_EPUB_FONT_FAMILY) { epubFontFamily }
			.observe(viewLifecycleOwner) { scheduleReflow() }
		settings.observeAsFlow(AppSettings.KEY_EPUB_CUSTOM_FONT_REVISION) { epubCustomFontRevision }
			.observe(viewLifecycleOwner) {
				cachedCustomTypeface = null
				cachedCustomTypefaceStamp = Long.MIN_VALUE
				if (settings.epubFontFamily == EPUB_FONT_CUSTOM) scheduleReflow()
			}
		settings.observeAsFlow(AppSettings.KEY_EPUB_LINE_HEIGHT) { epubLineHeight }
			.observe(viewLifecycleOwner) { scheduleReflow() }
		settings.observeAsFlow(AppSettings.KEY_EPUB_PARAGRAPH_SPACING) { epubParagraphSpacing }
			.observe(viewLifecycleOwner) { scheduleReflow() }
		settings.observeAsFlow(AppSettings.KEY_EPUB_HORIZONTAL_PADDING) { epubHorizontalPadding }
			.observe(viewLifecycleOwner) { scheduleReflow() }
		settings.observeAsFlow(AppSettings.KEY_EPUB_VERTICAL_PADDING) { epubVerticalPadding }
			.observe(viewLifecycleOwner) { scheduleReflow() }
		settings.observeAsFlow(AppSettings.KEY_EPUB_TEXT_ALIGN) { epubTextAlign }
			.observe(viewLifecycleOwner) { refreshAlignment() }
		settings.observeAsFlow(AppSettings.KEY_EPUB_PUBLISHER_STYLE) { isEpubPublisherStyleEnabled }
			.observe(viewLifecycleOwner) { scheduleReflow() }
		settings.observeAsFlow(AppSettings.KEY_EPUB_BIONIC_READING) { isEpubBionicReadingEnabled }
			.observe(viewLifecycleOwner) { scheduleReflow() }
		settings.observeAsFlow(AppSettings.KEY_EPUB_READING_MODE) { epubReadingMode }
			.observe(viewLifecycleOwner) {
				binding.root.requestApplyInsets()
				switchReadingMode()
			}
		settings.observeAsFlow(AppSettings.KEY_EPUB_RTL) { isEpubRtl }
			.observe(viewLifecycleOwner) { switchReadingMode() }
		settings.observeAsFlow(AppSettings.KEY_EPUB_CHAPTER_DIVIDER) { isEpubChapterDividerEnabled }
			.observe(viewLifecycleOwner) { verticalView?.invalidate() }
		tts.position.observe(viewLifecycleOwner) { onTtsPositionChanged(it) }
		tts.spokenPosition.observe(viewLifecycleOwner) { onTtsSpokenPositionChanged(it) }
		tts.chapterFinished.observe(viewLifecycleOwner) { onTtsChapterFinished(it) }
	}

	/** Starts speaking the current chapter from wherever the reader is right now. */
	fun startTts() {
		val locator = currentLocator().clamped()
		startTtsAt(locator.chapter, locator.offset)
	}

	fun setTtsPickMode(value: Boolean) {
		isTtsPickMode = value
		if (value) verticalView?.stopScroll()
	}

	private fun startTtsAt(chapter: Int, offset: Int) {
		loadChapterForTts(chapter) { text ->
			preloadAround(chapter)
			tts.setChapter(chapter, text)
			tts.play(offset)
		}
	}

	private fun startTtsAtTap(textView: TextView, localX: Float, localY: Float) {
		val location = textView.tag as? TextLocation ?: return
		val offset = offsetAt(textView, localX, localY) ?: return
		startTtsAt(location.chapter, location.baseOffset + offset)
	}

	private fun onTtsChapterFinished(chapter: Int) {
		val next = chapter + 1
		if (next > chapters.lastIndex) {
			return
		}
		loadChapterForTts(next) { text ->
			preloadAround(next)
			if (!isTtsPickMode) goTo(Locator(next, 0), smooth = true)
			tts.setChapter(next, text)
			tts.play(0)
		}
	}

	private fun loadChapterForTts(index: Int, onLoaded: (String) -> Unit) {
		if (chapters.getOrNull(index) == null) {
			return
		}
		viewLifecycleOwner.lifecycleScope.launch {
			val text = withContext(Dispatchers.IO) {
				ensureChapterLoaded(index)
				chapters.getOrNull(index)?.content?.toString()
			}
			if (settings.isReaderTtsFabVisible && !text.isNullOrEmpty()) onLoaded(text)
		}
	}

	private fun onTtsPositionChanged(position: ReaderTts.Position?) {
		(ttsHighlightHost?.text as? Spannable)?.removeSpan(ttsHighlightSpan)
		ttsHighlightHost = null
		if (position == null) {
			return
		}
		if (bringTtsOffsetIntoView(position.chapter, position.start)) {
			applyTtsHighlight(position, position.start)
		} else {
			// The page it lives on still has to be bound and laid out before it can be painted on.
			viewBinding?.root?.post { applyTtsHighlight(position, position.start) }
		}
	}

	/** Follows the live spoken word so long sentences turn pages mid-sentence and scroll smoothly. */
	private fun onTtsSpokenPositionChanged(spoken: ReaderTts.SpokenPosition?) {
		if (spoken == null) return
		val position = tts.position.value ?: return
		if (position.chapter != spoken.chapter || position.index != spoken.index) return
		if (pagerView != null) {
			if (!bringTtsOffsetIntoView(spoken.chapter, spoken.start)) {
				(ttsHighlightHost?.text as? Spannable)?.removeSpan(ttsHighlightSpan)
				ttsHighlightHost = null
				viewBinding?.root?.post { applyTtsHighlight(position, spoken.start) }
			} else if (ttsHighlightHost == null) {
				applyTtsHighlight(position, spoken.start)
			}
			return
		}
		val host = textViewAt(spoken.chapter, spoken.start) ?: return
		val location = host.tag as? TextLocation ?: return
		val localOffset = (spoken.start - location.baseOffset).coerceIn(0, (host.text.length - 1).coerceAtLeast(0))
		followTtsLine(host, localOffset)
	}

	/**
	 * Puts [offset] in [chapter] on screen. Returns false when that needed a page turn or a jump,
	 * so the caller knows the target view does not exist yet.
	 */
	private fun bringTtsOffsetIntoView(chapter: Int, offset: Int): Boolean {
		if (isTtsPickMode) return true
		val pager = pagerView ?: return true
		val target = pages.indexOfFirst {
			it.chapter == chapter && offset in it.start until it.end
		}
		if (target < 0) {
			// Outside the loaded page window - the locator jump rebuilds it around the sentence.
			goTo(Locator(chapter, offset), smooth = true)
			return false
		}
		if (target == pager.currentItem) {
			return true
		}
		pager.setCurrentItem(target, isAnimationEnabled())
		return false
	}

	private fun applyTtsHighlight(position: ReaderTts.Position, anchorOffset: Int) {
		ttsHighlightSpan.color = highlightColor
		val host = textViewAt(position.chapter, anchorOffset) ?: return
		val location = host.tag as? TextLocation ?: return
		val spannable = host.text as? Spannable ?: return
		val start = (position.start - location.baseOffset).coerceIn(0, spannable.length)
		val end = (position.end - location.baseOffset).coerceIn(start, spannable.length)
		if (start != end) {
			spannable.setSpan(ttsHighlightSpan, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			ttsHighlightHost = host
		}
		val followOffset = (anchorOffset - location.baseOffset).coerceIn(0, (spannable.length - 1).coerceAtLeast(0))
		followTtsLine(host, followOffset)
	}

	/**
	 * In paged mode the pager keeps neighbouring pages bound off screen, so the match has to be the
	 * page actually being shown - otherwise the highlight lands on a page nobody is looking at.
	 */
	private fun textViewAt(chapter: Int, offset: Int): TextView? {
		val recycler = verticalView ?: (pagerView?.getChildAt(0) as? RecyclerView) ?: return null
		val visiblePage = pagerView?.currentItem
		for (index in 0 until recycler.childCount) {
			val textView = recycler.getChildAt(index) as? TextView ?: continue
			if (visiblePage != null && recycler.getChildAdapterPosition(textView) != visiblePage) continue
			val location = textView.tag as? TextLocation ?: continue
			if (location.chapter == chapter && offset - location.baseOffset in 0 until textView.text.length) {
				return textView
			}
		}
		return null
	}

	/** Keeps the spoken line on screen in scroll mode without scrolling on every single sentence. */
	private fun followTtsLine(host: TextView, offsetInView: Int) {
		if (isTtsPickMode) return
		val recycler = verticalView ?: return
		if (recycler.scrollState != RecyclerView.SCROLL_STATE_IDLE) return
		val layout = host.layout ?: return
		val line = layout.getLineForOffset(offsetInView)
		val top = host.top + host.paddingTop + layout.getLineTop(line)
		val bottom = host.top + host.paddingTop + layout.getLineBottom(line)
		val visibleTop = recycler.paddingTop
		val visibleBottom = recycler.height - recycler.paddingBottom
		if (top >= visibleTop && bottom <= visibleBottom) {
			return
		}
		recycler.smoothScrollBy(0, top - visibleTop - (visibleBottom - visibleTop) / 3)
	}

	private fun paragraphStart(text: String, offset: Int): Int {
		val at = offset.coerceIn(0, text.length - 1)
		return text.lastIndexOf('\n', at).let { if (it < 0) 0 else it + 1 }
	}

	override fun onDestroyView() {
		ttsHighlightHost = null
		pendingVerticalLayoutListener?.let { verticalView?.removeOnLayoutChangeListener(it) }
		pendingVerticalLayoutListener = null
		pendingUnloadedPosition = null
		viewBinding?.root?.removeCallbacks(rebuildRunnable)
		highlightsJob?.cancel()
		highlightsJob = null
		highlights = emptyList()
		highlightMangaId = 0L
		colorAnimator?.cancel()
		colorAnimator = null
		cachedCustomTypeface = null
		cachedCustomTypefaceStamp = Long.MIN_VALUE
		verticalView = null
		pagerView = null
		pages = emptyList()
		paginationKey = null
		pageRange = null
		reflowLocator = null
		loadingChapters.clear()
		runCatching { chapterContent?.close() }
		chapterContent = null
		// The chapters are only readable through the source closed above; keeping them would make a new
		// view skip preparing the book and load every chapter it hadn't cached yet as blank.
		chapters = emptyList()
		super.onDestroyView()
	}

	override fun onCreateAdapter(): BaseReaderAdapter<*>? = null

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val density = resources.displayMetrics.density
		val scrollClearance = activity?.findViewById<View>(R.id.infoBar)?.height
			?.takeIf { it > 0 }
			?: (SCROLL_INFO_BAR_HEIGHT_DP * density).toInt()
		updateScrollTopClearance(scrollClearance)
		// Constrain the host so pagination, illustrations and scrolling use the same width.
		val safe = insets.getInsetsIgnoringVisibility(
			WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.navigationBars(),
		)
		val width = resources.configuration.screenWidthDp
		val gutter = ((width - 760).coerceAtLeast(0) * density / 2).toInt()
		v.updatePadding(maxOf(gutter, safe.left), 0, maxOf(gutter, safe.right), 0)
		v.post(::updateTopClearances)
		return insets
	}

	private fun updateTopClearances() {
		val density = resources.displayMetrics.density
		activity?.findViewById<View>(R.id.infoBar)?.height?.takeIf { it > 0 }?.let { height ->
			updateScrollTopClearance(height)
		}
		val topBarBottom = activity?.findViewById<View>(R.id.appbar_top)?.bottom ?: 0
		val clearance = topBarBottom.takeIf { it > 0 }
			?: (PAGED_TOP_BAR_FALLBACK_DP * density).toInt()
		if (clearance != pagedTopBarClearancePx) {
			pagedTopBarClearancePx = clearance
			if (isPagedMode && pagerView != null) scheduleReflow()
		}
	}

	private fun updateScrollTopClearance(height: Int) {
		if (height == scrollTopClipPx) return
		val recycler = verticalView
		val manager = recycler?.layoutManager as? LinearLayoutManager
		val first = manager?.findFirstVisibleItemPosition()?.takeIf { it >= 0 }
		val childTop = first?.let(manager::findViewByPosition)?.top
		scrollTopClipPx = height
		recycler?.setPadding(0, height, 0, 0)
		if (first != null && childTop != null) {
			manager.scrollToPositionWithOffset(first, childTop - height)
		}
		if (isPagedMode && pagerView != null) scheduleReflow()
	}

	override suspend fun onPagesChanged(pages: List<ReaderPage>, pendingState: ReaderState?) {
		// Ignore transient empty clears emitted mid-chapter-switch before the new chapter arrives.
		if (pages.isEmpty() && pendingState == null) return
		val manga = viewModel.getMangaOrNull() ?: return
		val state = pendingState ?: viewModel.getCurrentState() ?: return
		observeHighlights(manga)
		val mangaChapters = manga.chapters.orEmpty()
		if (mangaChapters.isEmpty()) return
		// A local book opens straight from disk, but a novel chapter is a network fetch — the indicator
		// covers the gap. `finally` also clears it on the early returns below.
		setChapterLoading(true)
		try {
			if (chapters.isEmpty() && !loading) {
				loading = true
				try {
					val prepared = withContext(Dispatchers.IO) { prepareBook(manga, mangaChapters) }
					chapters = prepared.chapters
					chapterContent = prepared.content
				} finally {
					loading = false
				}
			}
			if (chapters.isEmpty()) return
			val chapter = chapters.indexOfFirst { it.id == state.chapterId }
				.takeIf { it >= 0 } ?: return
			val item = chapters[chapter]
			val isHighlight = state.page == ReaderState.EPUB_PAGE_CENTERED
			val savedOffset = ReaderState.decodeEpubOffset(state.scroll)
			val legacyOffset = legacyOffset(state)
			withContext(Dispatchers.IO) {
				ensureChapterLoaded(chapter, needsLegacyText = !isHighlight && legacyOffset != null && legacyOffset > 0)
				chapter.preloadRange().forEach { if (it != chapter) ensureChapterLoaded(it) }
			}
			pendingUnloadedPosition = state.takeIf { item.content == null && (it.scroll != 0 || isHighlight) }
			val highlight = if (isHighlight && savedOffset != null && item.content != null) {
				val bookmark = viewModel.getRequestedEpubHighlightId()?.let { bookmarksRepository.getBookmark(manga, it) }
					?.takeIf { it.chapterId == item.id && it.page == savedOffset }
					?: bookmarksRepository.observeBookmark(manga, item.id, savedOffset).first()
				bookmark?.epubHighlight
			} else {
				null
			}
			val range = highlight?.let {
				withContext(Dispatchers.Default) { resolveHighlightRange(item.text, it.start, it.end, it.text) }
			}
			val oldText = item.legacyText
			val offset = range?.first ?: when {
				legacyOffset != null && oldText != null -> withContext(Dispatchers.Default) {
					resolveLegacyEpubOffset(oldText, item.text.toString(), legacyOffset)
				}
				savedOffset != null -> savedOffset
				else -> (item.text.length.toLong() * state.scroll.coerceIn(0, 1000) / 1000).toInt()
			}
			renderMode(
				Locator(chapter, offset),
				state.epubPage.takeIf { isPagedMode },
				centerEnd = if (isHighlight) (range?.last ?: offset) + 1 else null,
			)
		} finally {
			setChapterLoading(false)
		}
	}

	private fun setChapterLoading(value: Boolean) {
		viewBinding?.loadingIndicator?.isVisible = value
	}

	private fun legacyOffset(state: ReaderState): Int? = ReaderState.decodeEpubOffset(state.scroll)
		.takeUnless { state.hasRichEpubOffset || state.page == ReaderState.EPUB_PAGE_CENTERED }

	private fun needsLegacyTextOnRetry(chapter: NativeChapter): Boolean = pendingUnloadedPosition
		?.takeIf { it.chapterId == chapter.id }?.let(::legacyOffset)?.let { it > 0 } == true

	private fun observeHighlights(manga: Manga) {
		if (highlightMangaId == manga.id) return
		highlightMangaId = manga.id
		highlightsJob?.cancel()
		highlightsJob = viewLifecycleOwner.lifecycleScope.launch {
			bookmarksRepository.observeBookmarks(manga).collect { bookmarks ->
				highlights = bookmarks.filter { it.epubHighlight != null }
				highlightsRevision++
				verticalView?.adapter?.notifyDataSetChanged()
				pagerView?.adapter?.notifyDataSetChanged()
			}
		}
	}

	private fun prepareBook(manga: Manga, source: List<MangaChapter>): PreparedBook {
		val items = source.map { chapter ->
			NativeChapter(
				id = chapter.id,
				title = chapter.title.orEmpty(),
				url = chapter.url,
			)
		}
		val archives = HashMap<File, ZipFile>()
		try {
			items.mapNotNull { it.url.toUri().takeIf { u -> u.isZipUri() }?.let { u -> File(u.schemeSpecificPart) } }
				.distinct()
				.forEach { archives[it] = ZipFile(it) }
		} catch (error: Throwable) {
			archives.values.forEach(ZipFile::close)
			throw error
		}
		val repository = if (manga.source.isNovelSource) {
			mangaRepositoryFactory.create(manga.source)
		} else {
			null
		}
		return PreparedBook(items, HybridContentSource(archives, repository, source))
	}

	private fun ensureChaptersLoaded(range: IntRange, legacyChapter: Int? = null) {
		range.forEach { ensureChapterLoaded(it, needsLegacyText = it == legacyChapter) }
	}

	private fun ensureChapterLoaded(index: Int, needsLegacyText: Boolean = false) {
		val chapter = chapters.getOrNull(index) ?: return
		if (chapter.content != null && (!needsLegacyText || chapter.legacyText != null)) return
		synchronized(chapter) {
			val isLoaded = chapter.content != null
			if (isLoaded && (!needsLegacyText || chapter.legacyText != null)) return
			// Leave content null on failure so the next bind retries. Caching a blank chapter would
			// permanently blank it, for a remote source where one flaky request is expected and for a
			// download whose archive was momentarily unreadable alike.
			val source = chapterContent ?: return
			val result = runCatching { source.loadHtml(chapter.url) }
			val raw = result.getOrNull()
			if (raw.isNullOrBlank()) {
				if (isLoaded) return
				chapter.error = result.exceptionOrNull()
				chapter.failedAttempts++
				return
			}
			if (needsLegacyText) chapter.legacyText = legacyEpubText(raw)
			if (isLoaded) return
			val compiled = parseChapter(chapter, raw)
			chapter.error = null
			chapter.anchors = compiled.anchors
			chapter.footnotes = compiled.footnotes
			chapter.styledCache = null
			chapter.content = compiled.text
		}
	}

	private fun parseChapter(chapter: NativeChapter, raw: String): CompiledEpubChapter {
		val ctx = appContext ?: context?.applicationContext ?: return CompiledEpubChapter(
			EMPTY_CHAPTER_TEXT,
			emptyMap(),
			emptyMap(),
		)
		val metrics = ctx.resources.displayMetrics
		val baseTextPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, metrics)
		return EpubHtmlCompiler(
			density = metrics.density,
			baseTextPx = baseTextPx,
			loadCss = { href -> chapterContent?.loadCss(chapter.url, href) },
			loadImage = { src, inlineSvgXml, widthHintPx ->
				loadEpubImage(ctx, chapter, src, inlineSvgXml, widthHintPx)
			},
		).compile(raw, EMPTY_CHAPTER_TEXT)
	}

	private fun loadEpubImage(
		ctx: Context,
		chapter: NativeChapter,
		source: String?,
		inlineSvgXml: String?,
		widthHintPx: Int?,
	): LoadedEpubImage? = runCatching {
		val metrics = ctx.resources.displayMetrics
		val viewportWidth = lastContainerWidthPx.takeIf { it > 0 } ?: metrics.widthPixels
		val maxWidth = (viewportWidth - 2 * effectiveHorizontalPadding * metrics.density).toInt().coerceAtLeast(1)
		val maxHeight = (metrics.heightPixels * MAX_IMAGE_HEIGHT_FRACTION).toInt().coerceAtLeast(1)
		val targetW = widthHintPx?.coerceIn(1, maxWidth) ?: maxWidth

		val isSvg: Boolean
		val data: Any = when {
			inlineSvgXml != null -> {
				isSvg = true
				inlineSvgXml.toByteArray(Charsets.UTF_8)
			}
			source != null && source.startsWith("data:image/svg+xml", ignoreCase = true) -> {
				isSvg = true
				decodeSvgDataUri(source) ?: return null
			}
			source != null -> {
				val raw = chapterContent?.imageData(chapter.url, source) ?: return null
				isSvg = source.substringBefore('?').substringBefore('#').endsWith(".svg", ignoreCase = true) ||
					(raw is ByteArray && looksLikeSvg(raw))
				raw
			}
			else -> return null
		}
		val normalizedData = if (isSvg && data is ByteArray) trimSvgPrefix(data) else data

		val drawable = if (!isSvg && normalizedData is ByteArray) {
			decodeSampledBitmap(normalizedData, targetW, maxHeight)?.let { BitmapDrawable(ctx.resources, it) }
				?: decodeWithCoil(ctx, normalizedData, isSvg = false, targetW = targetW, maxHeight = maxHeight)
		} else {
			decodeWithCoil(ctx, normalizedData, isSvg = isSvg, targetW = targetW, maxHeight = maxHeight)
		}

		val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: return null
		val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: return null
		val widthLimit = widthHintPx?.coerceIn(1, maxWidth) ?: maxWidth
		val scale = minOf(1f, widthLimit / width.toFloat(), maxHeight / height.toFloat())
		drawable.setBounds(
			0,
			0,
			(width * scale).roundToInt().coerceAtLeast(1),
			(height * scale).roundToInt().coerceAtLeast(1),
		)
		val tint = isSvg && (drawable as? BitmapDrawable)?.bitmap?.let(::isMonochromeDark) == true
		LoadedEpubImage(drawable, tintWithTextColor = tint)
	}.getOrNull()

	private fun decodeSampledBitmap(bytes: ByteArray, reqWidth: Int, reqHeight: Int): Bitmap? {
		val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
		BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
		val srcW = bounds.outWidth
		val srcH = bounds.outHeight
		if (srcW <= 0 || srcH <= 0) return null
		var sampleSize = 1
		while ((srcW / (sampleSize * 2)) >= reqWidth && (srcH / (sampleSize * 2)) >= reqHeight) {
			sampleSize *= 2
		}
		val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
		return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
	}

	private fun trimSvgPrefix(bytes: ByteArray): ByteArray {
		var start = 0
		if (bytes.size >= 3 &&
			bytes[0] == 0xEF.toByte() &&
			bytes[1] == 0xBB.toByte() &&
			bytes[2] == 0xBF.toByte()
		) {
			start = 3
		}
		while (start < bytes.size) {
			val b = bytes[start].toInt()
			if (b == ' '.code || b == '\t'.code || b == '\r'.code || b == '\n'.code) start++ else break
		}
		return if (start == 0) bytes else bytes.copyOfRange(start, bytes.size)
	}

	private fun decodeWithCoil(
		ctx: Context,
		data: Any,
		isSvg: Boolean,
		targetW: Int,
		maxHeight: Int,
	): Drawable = runBlocking {
		// Tag the request with the source so it goes out with that source's headers/client:
		// illustrations on Referer-checking hosts 403 on a bare request.
		imageLoader.execute(
			ImageRequest.Builder(ctx)
				.data(data)
				.mangaSourceExtra(viewModel.getMangaOrNull()?.source)
				.allowHardware(false)
				.apply {
					if (isSvg) {
						decoderFactory(SvgDecoder.Factory())
						size(targetW, maxHeight)
						scale(Scale.FIT)
						precision(Precision.INEXACT)
						css("svg { color: #000000; }")
					}
				}
				.build(),
		).getDrawableOrThrow()
	}

	private fun decodeSvgDataUri(uri: String): ByteArray? {
		val comma = uri.indexOf(',')
		if (comma < 0) return null
		val meta = uri.substring(0, comma)
		val payload = uri.substring(comma + 1)
		return if (";base64" in meta.lowercase()) {
			runCatching { Base64.decode(payload, Base64.DEFAULT) }.getOrNull()
		} else {
			EpubHtmlCompiler.decodeUriPart(payload).toByteArray(Charsets.UTF_8)
		}
	}

	private fun looksLikeSvg(bytes: ByteArray): Boolean {
		val head = String(bytes, 0, minOf(bytes.size, 512), Charsets.UTF_8)
			.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
			.lowercase()
		return head.startsWith("<svg") || (head.startsWith("<?xml") && "<svg" in head)
	}

	private fun isMonochromeDark(bitmap: Bitmap): Boolean {
		val w = bitmap.width
		val h = bitmap.height
		if (w <= 0 || h <= 0) return false
		val stepX = (w / 20).coerceAtLeast(1)
		val stepY = (h / 20).coerceAtLeast(1)
		var opaque = 0
		var nonDarkOrColorful = 0
		var y = 0
		while (y < h) {
			var x = 0
			while (x < w) {
				val px = bitmap.getPixel(x, y)
				if (Color.alpha(px) >= 48) {
					opaque++
					val r = Color.red(px)
					val g = Color.green(px)
					val b = Color.blue(px)
					val sat = maxOf(r, g, b) - minOf(r, g, b)
					val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
					if (sat >= 36 || lum > 0.45f) nonDarkOrColorful++
				}
				x += stepX
			}
			y += stepY
		}
		return opaque > 0 && nonDarkOrColorful * 20 <= opaque
	}

	private fun Int.preloadRange(): IntRange =
		(this - PRELOAD_RADIUS).coerceAtLeast(0)..(this + PRELOAD_RADIUS).coerceAtMost(chapters.lastIndex)

	private fun preloadAround(center: Int) {
		center.preloadRange().forEach { index ->
			val chapter = chapters[index]
			// Past the cap a failed chapter waits on its Try again button instead of retrying forever
			if (chapter.content != null || chapter.failedAttempts >= MAX_AUTO_RETRIES || !loadingChapters.add(index)) {
				return@forEach
			}
			val needsLegacyText = needsLegacyTextOnRetry(chapter)
			viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
				try {
					ensureChapterLoaded(index, needsLegacyText)
					// A failed load stays blank and the rebind below retries it at once; pace that so a
					// dead connection doesn't become a tight request loop.
					if (chapters.getOrNull(index)?.content == null) delay(LOAD_RETRY_DELAY_MS)
				} finally {
					withContext(Dispatchers.Main) {
						loadingChapters.remove(index)
						if (!restoreLoadedPosition(index)) verticalView?.adapter?.notifyItemChanged(index)
					}
				}
			}
		}
	}

	private fun scheduleReflow() {
		// settings observers fire once on subscribe, before the book is loaded; a reflow queued
		// then would later render from an empty view and jump to the first page
		if (chapters.isEmpty()) return
		val root = viewBinding?.root ?: return
		if (reflowLocator == null) reflowLocator = currentLocator()
		root.removeCallbacks(rebuildRunnable)
		refreshVisibleStyles()
		root.postDelayed(rebuildRunnable, REPAGINATE_DELAY_MS)
	}

	private fun refreshVisibleStyles() {
		viewBinding?.readerContainer?.setBackgroundColor(backgroundColor)
		verticalView?.apply {
			setBackgroundColor(backgroundColor)
			adapter?.notifyDataSetChanged()
		}
		pagerView?.adapter?.notifyDataSetChanged()
	}

	private fun animateColors() {
		val container = viewBinding?.readerContainer ?: return
		val targetBackground = backgroundColor
		val targetForeground = foregroundColor
		val startBackground = (container.background as? ColorDrawable)?.color ?: targetBackground
		val startForeground = firstVisibleTextView()?.currentTextColor ?: targetForeground
		colorAnimator?.cancel()
		colorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
			duration = COLOR_ANIMATION_MS
			addUpdateListener { animator ->
				val fraction = animator.animatedFraction
				applyVisibleColors(
					ColorUtils.blendARGB(startBackground, targetBackground, fraction),
					ColorUtils.blendARGB(startForeground, targetForeground, fraction),
				)
			}
			start()
		}
	}

	private fun applyVisibleColors(background: Int, foreground: Int) {
		chapterDividerPaint.color = foreground
		viewBinding?.root?.setBackgroundColor(background)
		viewBinding?.readerContainer?.setBackgroundColor(background)
		fun recolor(recycler: RecyclerView?) {
			recycler?.setBackgroundColor(background)
			if (recycler != null) for (index in 0 until recycler.childCount) {
				val child = recycler.getChildAt(index)
				child.setBackgroundColor(background)
				(child as? TextView ?: child.findViewById<TextView>(R.id.textView_error))?.setTextColor(foreground)
			}
		}
		recolor(verticalView)
		verticalView?.invalidateItemDecorations()
		recolor(pagerView?.getChildAt(0) as? RecyclerView)
	}

	private fun firstVisibleTextView(): TextView? =
		(verticalView?.getChildAt(0) as? TextView)
			?: ((pagerView?.getChildAt(0) as? RecyclerView)?.getChildAt(0) as? TextView)

	private fun refreshHighlightColors() {
		highlightsRevision++
		fun recolor(recycler: RecyclerView?) {
			if (recycler != null) for (index in 0 until recycler.childCount) {
				val textView = recycler.getChildAt(index) as? TextView ?: continue
				val text = textView.text as? Spanned ?: continue
				text.getSpans(0, text.length, HighlightColorSpan::class.java).forEach { it.color = highlightColor }
				textView.invalidate()
			}
		}
		recolor(verticalView)
		recolor(pagerView?.getChildAt(0) as? RecyclerView)
	}

	private fun refreshAlignment() {
		fun update(recycler: RecyclerView?) {
			if (recycler != null) for (index in 0 until recycler.childCount) {
				(recycler.getChildAt(index) as? TextView)?.let(::applyTextAlignment)
			}
		}
		update(verticalView)
		update(pagerView?.getChildAt(0) as? RecyclerView)
	}

	private fun switchReadingMode() {
		if (chapters.isEmpty()) return
		val locator = currentLocator()
		viewBinding?.root?.removeCallbacks(rebuildRunnable)
		reflowLocator = null
		paginationKey = null
		refreshReader(locator)
	}

	private fun refreshReader(locator: Locator) {
		if (isPagedMode) {
			paginationKey = null
			renderPaged(viewBinding?.readerContainer ?: return, locator)
		} else if (verticalView != null) {
			verticalView?.setBackgroundColor(backgroundColor)
			verticalView?.adapter?.notifyDataSetChanged()
			goTo(locator)
		} else {
			renderMode(locator)
		}
	}

	/** [centerEnd] is the exclusive end of a range to centre in scroll mode. */
	private fun renderMode(locator: Locator, pageInChapter: Int? = null, centerEnd: Int? = null) {
		val container = viewBinding?.readerContainer ?: return
		if (container.width == 0 || container.height == 0) {
			container.post { renderMode(locator, pageInChapter, centerEnd) }
			return
		}
		lastContainerWidthPx = container.width
		val alreadyThere = currentLocator() == locator.clamped()
		lastLocator = locator.clamped()
		if (!isPagedMode && verticalView != null) {
			// re-emissions of the same state must not re-snap the scroll position
			if (!alreadyThere || centerEnd != null) goTo(lastLocator, centerEnd = centerEnd)
			return
		}
		if (isPagedMode && pagerView != null && paginationKey != null && pages.any {
				it.chapter == lastLocator.chapter && lastLocator.offset in it.start until it.end
			}
		) {
			goTo(lastLocator)
			return
		}
		restoring = true
		renderGeneration++
		if (isPagedMode) {
			renderPaged(container, lastLocator, pageInChapter)
		} else {
			container.removeAllViews()
			verticalView = null
			pagerView = null
			renderVertical(container, lastLocator, centerEnd)
		}
	}

	private fun renderVertical(container: FrameLayout, locator: Locator, centerEnd: Int?) {
		viewBinding?.readerContainer?.isVerticalReadingMode = true
		chapterDividerPaint.color = foregroundColor
		val recycler = RecyclerView(requireContext()).apply {
			layoutParams = FrameLayout.LayoutParams(-1, -1)
			layoutManager = object : LinearLayoutManager(context) {
				// RecyclerView can retain focus on a detached chapter after a jump.
				// Only let the layout manager anchor to a focused chapter it still lays out.
				override fun getFocusedChild(): View? = super.getFocusedChild()?.takeIf {
					findViewByPosition(getPosition(it)) === it
				}

				override fun onRequestChildFocus(
					parent: RecyclerView,
					state: RecyclerView.State,
					child: View,
					focused: View?,
				): Boolean = true

				// Once tapped, a selectable chapter view keeps focus and asks to bring its invisible
				// cursor on screen after every rebind, which parks that cursor at the chapter start, so
				// taps yanked the reader back to it. Paged mode never did: ViewPager2 refuses these too.
				// Only a real selection may scroll, so a dragged handle can still reach past the edge.
				override fun requestChildRectangleOnScreen(
					parent: RecyclerView,
					child: View,
					rect: Rect,
					immediate: Boolean,
					focusedChildVisible: Boolean,
				): Boolean = (child as? TextView)?.hasSelection() == true &&
					super.requestChildRectangleOnScreen(parent, child, rect, immediate, focusedChildVisible)
			}
			adapter = ChapterAdapter()
			itemAnimator = null
			overScrollMode = View.OVER_SCROLL_NEVER
			isClickable = false
			isFocusable = false
			descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
			setBackgroundColor(backgroundColor)
			clipToPadding = true
			setPadding(0, scrollTopClipPx, 0, 0)
			addItemDecoration(chapterDividerDecoration)
			addOnScrollListener(object : RecyclerView.OnScrollListener() {
				override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = scheduleProgress()
			})
		}
		verticalView = recycler
		container.addView(recycler)
		positionVertical(locator, centerEnd)
	}

	private fun renderPaged(container: FrameLayout, locator: Locator, pageInChapter: Int? = null) {
		val generation = ++renderGeneration
		val key = "${container.width}:${container.height}:$verticalTopPaddingPx:$verticalBottomPaddingPx:" +
			"$effectiveFontSize:${readerTypeface.hashCode()}:${settings.epubCustomFontRevision}:" +
			"$effectiveLineHeight:$effectiveParagraphSpacing:$effectiveHorizontalPadding:$effectiveVerticalPadding:" +
			"$effectiveTextAlign:${settings.epubReadingMode}:${settings.isEpubRtl}:${settings.isEpubPublisherStyleEnabled}:" +
			"${settings.isEpubBionicReadingEnabled}"
		container.setBackgroundColor(backgroundColor)
		if (pages.isNotEmpty() && paginationKey == key && pageRange?.contains(locator.chapter) == true) {
			renderPagedReady(container, locator, pageInChapter)
			return
		}
		val range = (locator.chapter - PAGE_LOOKAHEAD).coerceAtLeast(0)..
			(locator.chapter + PAGE_LOOKAHEAD).coerceAtMost(chapters.lastIndex)
		val spec = capturePaginateSpec(container.width, container.height)
		val legacyChapter = locator.chapter.takeIf { needsLegacyTextOnRetry(chapters[it]) }
		viewLifecycleOwner.lifecycleScope.launch {
			// Load on IO before laying out on Default: remote text sources fetch here, and a network
			// call must never run on a CPU dispatcher.
			withContext(Dispatchers.IO) { ensureChaptersLoaded(range, legacyChapter) }
			if (generation != renderGeneration || !isPagedMode || viewBinding?.readerContainer !== container) return@launch
			if (restoreLoadedPosition(locator.chapter)) return@launch
			val newPages = withContext(Dispatchers.Default) { paginate(spec, range) }
			if (generation != renderGeneration || !isPagedMode || viewBinding?.readerContainer !== container) return@launch
			pages = newPages
			paginationKey = key
			pageRange = range
			renderPagedReady(container, locator, pageInChapter)
		}
	}

	private fun renderPagedReady(container: FrameLayout, locator: Locator, pageInChapter: Int? = null) {
		viewBinding?.readerContainer?.isVerticalReadingMode = false
		restoring = true
		container.removeAllViews()
		verticalView = null
		pagerView = null
		val pager = ViewPager2(requireContext()).apply {
			layoutParams = FrameLayout.LayoutParams(-1, -1)
			orientation = ViewPager2.ORIENTATION_HORIZONTAL
			layoutDirection = if (isRtlPagedMode) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
			adapter = PageAdapter()
			overScrollMode = View.OVER_SCROLL_NEVER
			isClickable = false
			isFocusable = false
			registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
				override fun onPageSelected(position: Int) {
				if (!restoring) {
					notifyProgress()
					extendPageWindow(position)
				}
			}
			})
		}
		(pager.getChildAt(0) as? RecyclerView)?.apply {
			isClickable = false
			isFocusable = false
			descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
		}
		pagerView = pager
		container.addView(pager)
		val locatorTarget = pages.indexOfFirst {
			it.chapter == locator.chapter && locator.offset >= it.start && locator.offset < it.end
		}.takeIf { it >= 0 } ?: pages.indexOfLast { it.chapter <= locator.chapter }.coerceAtLeast(0)
		val firstChapterPage = pages.indexOfFirst { it.chapter == locator.chapter }
		val chapterPageCount = pages.count { it.chapter == locator.chapter }
		val savedTarget = pageInChapter
			?.takeIf { firstChapterPage >= 0 && it in 0 until chapterPageCount }
			?.let { firstChapterPage + it }
			?.takeIf { index ->
				val savedPage = pages[index]
				val tolerance = chapters[locator.chapter].text.length / 1000 + 1
				locator.offset in savedPage.start until savedPage.end ||
					kotlin.math.abs(locator.offset - savedPage.start) <= tolerance
			}
		val target = savedTarget ?: locatorTarget
		pager.setCurrentItem(target, false)
		pager.post {
			restoring = false
			notifyProgress()
			extendPageWindow(pager.currentItem)
		}
	}

	private fun extendPageWindow(position: Int) {
		if (extendingPages) return
		val range = pageRange ?: return
		val chapter = pages.getOrNull(position)?.chapter ?: return
		val prepend = chapter == range.first && range.first > 0
		val append = chapter == range.last && range.last < chapters.lastIndex
		if (!prepend && !append) return
		val target = if (prepend) range.first - 1 else range.last + 1
		val pager = pagerView ?: return
		val generation = renderGeneration
		val spec = capturePaginateSpec(pager.width, pager.height)
		extendingPages = true
		viewLifecycleOwner.lifecycleScope.launch {
			withContext(Dispatchers.IO) { ensureChaptersLoaded(target..target) }
			val added = withContext(Dispatchers.Default) { paginate(spec, target..target) }
			if (generation == renderGeneration && pagerView === pager) {
				val adapter = pager.adapter ?: run { extendingPages = false; return@launch }
				if (prepend) {
					restoring = true
					pages = added + pages
					pageRange = target..range.last
					adapter.notifyItemRangeInserted(0, added.size)
					pager.setCurrentItem(position + added.size, false)
					pager.post { restoring = false; notifyProgress() }
				} else {
					val start = pages.size
					pages = pages + added
					pageRange = range.first..target
					adapter.notifyItemRangeInserted(start, added.size)
				}
			}
			extendingPages = false
		}
	}

	private fun captureStyleSpec(
		availWidthPx: Int,
		maxImageHeightPx: Int = currentPagedTextHeightPx(),
	): StyleSpec = StyleSpec(
		publisherStyle = settings.isEpubPublisherStyleEnabled,
		lineHeight = effectiveLineHeight,
		paragraphSpacing = effectiveParagraphSpacing,
		bionicReading = settings.isEpubBionicReadingEnabled,
		highlightColor = highlightColor,
		highlightsRevision = highlightsRevision,
		highlights = highlights,
		density = resources.displayMetrics.density,
		availWidthPx = availWidthPx.coerceAtLeast(0),
		maxImageHeightPx = maxImageHeightPx.coerceAtLeast(0),
	)

	private fun capturePaginateSpec(viewWidth: Int, viewHeight: Int): PaginateSpec {
		val metrics = resources.displayMetrics
		val density = metrics.density
		val horizontal = (effectiveHorizontalPadding * density).toInt()
		val availWidth = (viewWidth - horizontal * 2).coerceAtLeast(1)
		val scaledTextPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, metrics) *
			effectiveFontSize / 100f
		val tf = readerTypeface
		val pageHeight = pagedTextHeight(viewHeight, verticalTopPaddingPx, verticalBottomPaddingPx, scaledTextPx, tf)
		return PaginateSpec(
			pageHeight = pageHeight,
			availWidth = availWidth,
			scaledTextPx = scaledTextPx,
			foregroundColor = foregroundColor,
			typeface = tf,
			lineHeight = effectiveLineHeight,
			textAlignment = textAlignment,
			effectiveTextAlign = effectiveTextAlign,
			isRtl = isRtlPagedMode,
			styleSpec = captureStyleSpec(availWidth, maxImageHeightPx = pageHeight),
		)
	}

	private fun currentAvailableTextWidthPx(): Int {
		val density = resources.displayMetrics.density
		val viewport = (verticalView?.width?.takeIf { it > 0 }
			?: pagerView?.width?.takeIf { it > 0 }
			?: viewBinding?.readerContainer?.width?.takeIf { it > 0 }
			?: resources.displayMetrics.widthPixels)
		return (viewport - 2 * (effectiveHorizontalPadding * density).toInt()).coerceAtLeast(1)
	}

	private fun currentPagedTextHeightPx(): Int {
		if (!isPagedMode) return 0
		val metrics = resources.displayMetrics
		val viewportHeight = pagerView?.height?.takeIf { it > 0 }
			?: viewBinding?.readerContainer?.height?.takeIf { it > 0 }
			?: metrics.heightPixels
		val scaledTextPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, metrics) *
			effectiveFontSize / 100f
		return pagedTextHeight(viewportHeight, verticalTopPaddingPx, verticalBottomPaddingPx, scaledTextPx, readerTypeface)
	}

	private fun pagedTextHeight(
		viewHeight: Int,
		verticalTopPx: Int,
		verticalBottomPx: Int,
		textSizePx: Float,
		typeface: Typeface,
	): Int {
		val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
			textSize = textSizePx
			this.typeface = typeface
		}
		val fm = paint.fontMetricsInt
		// Sliced pages regain top/bottom font padding (and a heading at the top can be taller).
		val padAllowance = ceil(((fm.ascent - fm.top).coerceAtLeast(0) + (fm.bottom - fm.descent).coerceAtLeast(0)) * 1.5f).toInt()
		return (viewHeight - verticalTopPx - verticalBottomPx - padAllowance).coerceAtLeast(1)
	}

	private fun paginate(spec: PaginateSpec, range: IntRange): List<NativePage> {
		// Callers load [range] on IO and snapshot [spec] on Main first - safe for Dispatchers.Default.
		val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
			color = spec.foregroundColor
			textSize = spec.scaledTextPx
			typeface = spec.typeface
		}
		val height = spec.pageHeight
		val result = ArrayList<NativePage>()
		range.forEach { chapterIndex ->
			val chapterText = styledChapterText(chapterIndex, spec.styleSpec)
			val layout = StaticLayout.Builder.obtain(chapterText, 0, chapterText.length, paint, spec.availWidth)
				.setAlignment(spec.textAlignment)
				.setTextDirection(if (spec.isRtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.FIRSTSTRONG_LTR)
				.setIncludePad(true)
				.setLineSpacing(0f, spec.lineHeight / 100f)
				.setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
				.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
				.apply {
					if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
						setUseLineSpacingFromFallbacks(true)
					}
					if (spec.effectiveTextAlign == "justify") {
						enableInterWordJustificationCompat()
					}
				}.build()
			var start = 0
			while (start < chapterText.length) {
				val visibleStart = (start until chapterText.length).firstOrNull { !chapterText[it].isWhitespace() } ?: start
				val firstLine = layout.getLineForOffset(visibleStart)
				val limit = layout.getLineTop(firstLine) + height
				var lastLine = layout.getLineForVertical((limit - 1).coerceIn(0, (layout.height - 1).coerceAtLeast(0)))
				while (lastLine > firstLine && layout.getLineBottom(lastLine) > limit) {
					lastLine--
				}
				val end = layout.getLineEnd(lastLine).coerceAtLeast(start + 1).coerceAtMost(chapterText.length)
				result += NativePage(chapterIndex, start, end)
				start = end
			}
		}
		return result.ifEmpty {
			val chapter = range.first.coerceIn(chapters.indices)
			listOf(NativePage(chapter, 0, chapters[chapter].text.length))
		}
	}

	@SuppressLint("WrongConstant")
	private fun StaticLayout.Builder.enableInterWordJustificationCompat() {
		// StaticLayout supports this value from API 26, but its current annotation only names API 29 constants.
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) setJustificationMode(1)
	}

	private fun createTextView(parent: ViewGroup, paged: Boolean): TextView = EpubSelectableTextView(parent.context).apply {
		layoutParams = if (paged) ViewGroup.LayoutParams(-1, -1) else ViewGroup.LayoutParams(-1, -2)
		lockScroll = paged
		applyTextStyle(this, paged)
		setTextIsSelectable(true)
		setTag(R.id.tag_epub_selectable_text, true)
		customSelectionActionModeCallback = TextSelectionCallback(this)
	}

	private fun styledChapterText(
		chapterIndex: Int,
		spec: StyleSpec = captureStyleSpec(currentAvailableTextWidthPx()),
	): Spanned {
		val chapter = chapters[chapterIndex]
		val content = chapter.content ?: return EMPTY_CHAPTER_TEXT
		val hasTables = content.getSpans(0, content.length, TableTabStopsSpan::class.java).isNotEmpty()
		val images = content.getSpans(0, content.length, ThemedImageSpan::class.java)
		val hasStandaloneImages = images.any { it.standalone }
		val widthKey = if (hasTables || images.isNotEmpty()) spec.availWidthPx else 0
		val imageHeightKey = if (images.isNotEmpty()) spec.maxImageHeightPx else 0
		val lineHeightKey = if (hasStandaloneImages) spec.lineHeight else 0
		val key = "${spec.publisherStyle}:${spec.paragraphSpacing}:" +
			"${spec.bionicReading}:${spec.highlightColor}:${spec.highlightsRevision}:$widthKey:$imageHeightKey:$lineHeightKey"
		chapter.styledCache?.takeIf { it.source === content && it.key == key }?.let { return it.text }
		val text = SpannableString(content)
		text.getSpans(0, text.length, ForegroundColorSpan::class.java).forEach(text::removeSpan)
		text.getSpans(0, text.length, BackgroundColorSpan::class.java).forEach(text::removeSpan)
		if (!spec.publisherStyle) {
			text.getSpans(0, text.length, PublisherAlignmentSpan::class.java).forEach(text::removeSpan)
			text.getSpans(0, text.length, PublisherSizeSpan::class.java).forEach(text::removeSpan)
			text.getSpans(0, text.length, PublisherIndentSpan::class.java).forEach(text::removeSpan)
		}
		if (hasTables && spec.availWidthPx > 0) {
			for (tabSpan in text.getSpans(0, text.length, TableTabStopsSpan::class.java)) {
				val s = text.getSpanStart(tabSpan)
				val e = text.getSpanEnd(tabSpan)
				if (s < 0 || e <= s) continue
				for (fraction in tabSpan.fractions) {
					val stop = (spec.availWidthPx * fraction).roundToInt().coerceAtLeast(1)
					text.setSpan(TabStopSpan.Standard(stop), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
				}
			}
		}
		if (images.isNotEmpty()) {
			val lineSpacingMult = spec.lineHeight / 100f
			val boxPadPx = (28f * spec.density).roundToInt()
			for (img in text.getSpans(0, text.length, ThemedImageSpan::class.java)) {
				val s = text.getSpanStart(img)
				val e = text.getSpanEnd(img)
				if (s < 0 || e <= s) continue
				val maxH = if (spec.maxImageHeightPx > 0) {
					val insideBox = text.getSpans(s, e, BoxSpan::class.java).isNotEmpty()
					if (insideBox) (spec.maxImageHeightPx - boxPadPx).coerceAtLeast(1) else spec.maxImageHeightPx
				} else {
					0
				}
				val (fitW, fitH) = fitImageSize(img.displayWidth, img.displayHeight, spec.availWidthPx, maxH)
				if (fitW != img.displayWidth || fitH != img.displayHeight) {
					val flags = text.getSpanFlags(img)
					text.removeSpan(img)
					text.setSpan(img.resized(fitW, fitH), s, e, flags)
				}
				if (img.standalone && fitH > 0) {
					text.setSpan(
						ImageLineHeightSpan(fitH, lineSpacingMult),
						s,
						e,
						Spanned.SPAN_EXCLUSIVE_EXCLUSIVE or Spanned.SPAN_PRIORITY,
					)
				}
			}
		}
		applyParagraphSpacing(text, spec.paragraphSpacing, spec.density)
		if (spec.bionicReading) applyBionicReading(text)
		spec.highlights.forEach { bookmark ->
			if (bookmark.chapterId != chapter.id) return@forEach
			val highlight = bookmark.epubHighlight ?: return@forEach
			val range = resolveHighlightRange(text, highlight.start, highlight.end, highlight.text) ?: return@forEach
			text.setSpan(HighlightColorSpan(spec.highlightColor), range.first, range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			text.setSpan(HighlightMarker(bookmark.pageId), range.first, range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
		}
		chapter.styledCache = StyledCache(content, key, text)
		return text
	}

	/**
	 * Bionic reading: bold the leading letters of every word so the eye can skim on the word shapes.
	 * The prefix length comes from [bionicPrefixLength], the table text-vide uses at its default
	 * fixation point, so the result matches other readers rather than a guessed percentage.
	 */
	private fun applyBionicReading(text: Spannable) {
		BIONIC_WORD.findAll(text).forEach { match ->
			val word = match.value
			// Scripts without word spacing have no leading letters to fix on - the whole run reads as
			// one "word" and would come out almost entirely bold.
			if (BIONIC_UNSPACED_SCRIPT.containsMatchIn(word)) return@forEach
			val prefix = bionicPrefixLength(word.length)
			if (prefix == 0) return@forEach
			val start = match.range.first
			text.setSpan(StyleSpan(Typeface.BOLD), start, start + prefix, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
		}
	}

	private fun applyParagraphSpacing(text: Spannable, paragraphSpacing: Int, density: Float) {
		val extra = (paragraphSpacing * density).toInt()
		if (extra == 0) return
		var index = text.indexOf('\n')
		while (index >= 0) {
			var end = index + 1
			while (end < text.length && text[end] == '\n') end++
			if (end - index > 1) {
				text.setSpan(ParagraphSpacingSpan(extra), end - 1, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			}
			index = text.indexOf('\n', end)
		}
	}

	private fun applyTextStyle(textView: TextView, paged: Boolean) = with(textView) {
		setTextColor(foregroundColor)
		setBackgroundColor(backgroundColor)
		textSize = 16f * effectiveFontSize / 100f
		typeface = readerTypeface
		setLineSpacing(0f, effectiveLineHeight / 100f)
		includeFontPadding = true
		breakStrategy = Layout.BREAK_STRATEGY_HIGH_QUALITY
		hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
			isFallbackLineSpacing = true
		}
		applyTextAlignment(this)
		val density = resources.displayMetrics.density
		val h = (effectiveHorizontalPadding * density).toInt()
		val top = if (paged) verticalTopPaddingPx else (20 * density).toInt()
		val bottom = if (paged) verticalBottomPaddingPx else (36 * density).toInt()
		setPadding(h, top, h, bottom)
	}

	private fun applyTextAlignment(textView: TextView) = with(textView) {
		layoutDirection = View.LAYOUT_DIRECTION_LTR
		textDirection = if (isRtlPagedMode) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_FIRST_STRONG
		gravity = Gravity.TOP or when (effectiveTextAlign) {
			"center" -> Gravity.CENTER_HORIZONTAL
			"right", "end" -> Gravity.END
			"justify" -> if (isRtlPagedMode) Gravity.END else Gravity.START
			else -> Gravity.START
		}
		textAlignment = when (effectiveTextAlign) {
			"center" -> View.TEXT_ALIGNMENT_CENTER
			"right", "end" -> View.TEXT_ALIGNMENT_GRAVITY
			"justify" -> if (isRtlPagedMode) View.TEXT_ALIGNMENT_TEXT_START else View.TEXT_ALIGNMENT_VIEW_START
			else -> View.TEXT_ALIGNMENT_VIEW_START
		}
		if (android.os.Build.VERSION.SDK_INT >= 26) {
			justificationMode = if (effectiveTextAlign == "justify") {
				Layout.JUSTIFICATION_MODE_INTER_WORD
			} else {
				Layout.JUSTIFICATION_MODE_NONE
			}
		}
	}

	private inner class TextSelectionCallback(
		private val textView: TextView,
	) : ActionMode.Callback {

		override fun onCreateActionMode(mode: ActionMode?, menu: Menu): Boolean {
			textView.parent?.requestDisallowInterceptTouchEvent(true)
			pagerView?.isUserInputEnabled = false
			menu.add(Menu.NONE, ACTION_DICTIONARY, Menu.NONE, R.string.dictionary)
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
			menu.add(Menu.NONE, ACTION_HIGHLIGHT, Menu.NONE, R.string.highlight)
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
			menu.add(Menu.NONE, ACTION_REMOVE_HIGHLIGHT, Menu.NONE, R.string.remove_highlight_action)
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
			return updateSelectionActions(menu)
		}

		override fun onPrepareActionMode(mode: ActionMode?, menu: Menu): Boolean = updateSelectionActions(menu)

		override fun onActionItemClicked(mode: ActionMode?, item: MenuItem): Boolean {
			val selection = selectedText(textView) ?: return false
			return when (item.itemId) {
				ACTION_DICTIONARY -> {
					DictionarySheet.show(requireContext(), viewLifecycleOwner.lifecycleScope, httpClient, selection.text)
					mode?.finish()
					true
				}

				ACTION_HIGHLIGHT -> {
					addHighlight(selection)
					mode?.finish()
					true
				}

				ACTION_REMOVE_HIGHLIGHT -> {
					selectedHighlight(selection)?.let { removeHighlight(it.pageId) } ?: return false
					mode?.finish()
					true
				}

				else -> false
			}
		}

		override fun onDestroyActionMode(mode: ActionMode?) {
			textView.parent?.requestDisallowInterceptTouchEvent(false)
			pagerView?.isUserInputEnabled = true
		}

		private fun updateSelectionActions(menu: Menu): Boolean {
			val selection = selectedText(textView)
			val highlight = selection?.let(::selectedHighlight)
			menu.findItem(ACTION_DICTIONARY)?.isVisible = selection?.text?.let(DictionarySheet::isWord) == true
			menu.findItem(ACTION_HIGHLIGHT)?.isVisible = selection != null && highlight == null
			menu.findItem(ACTION_REMOVE_HIGHLIGHT)?.isVisible = highlight != null
			return true
		}
	}

	private fun selectedText(textView: TextView): SelectedText? {
		val location = textView.tag as? TextLocation ?: return null
		val value = textView.text
		var start = minOf(textView.selectionStart, textView.selectionEnd).coerceAtLeast(0)
		var end = maxOf(textView.selectionStart, textView.selectionEnd).coerceAtMost(value.length)
		while (start < end && value[start].isWhitespace()) start++
		while (end > start && value[end - 1].isWhitespace()) end--
		if (start == end) return null
		return SelectedText(
			chapter = location.chapter,
			start = location.baseOffset + start,
			end = location.baseOffset + end,
			text = value.subSequence(start, end).toString(),
		)
	}

	private fun addHighlight(selection: SelectedText, showToast: Boolean = true) {
		val manga = viewModel.getMangaOrNull() ?: return
		val chapter = chapters.getOrNull(selection.chapter) ?: return
		if (highlights.any {
				it.chapterId == chapter.id && it.epubHighlight?.let { h ->
					resolveHighlightRange(chapter.text, h.start, h.end, h.text) == (selection.start until selection.end)
				} == true
			}) return
		val bookmark = Bookmark(
			manga = manga,
			pageId = UUID.randomUUID().leastSignificantBits and Long.MAX_VALUE,
			chapterId = chapter.id,
			page = selection.start,
			scroll = (selection.start.toLong() * 1000 / chapter.text.length.coerceAtLeast(1)).toInt(),
			imageUrl = epubHighlightUrl(selection.end, selection.text),
			createdAt = Instant.now(),
			percent = selection.start / chapter.text.length.coerceAtLeast(1).toFloat(),
		)
		viewLifecycleOwner.lifecycleScope.launch {
			withContext(Dispatchers.IO) { bookmarksRepository.addBookmark(bookmark) }
			if (showToast) Toast.makeText(requireContext(), R.string.highlight_added, Toast.LENGTH_SHORT).show()
		}
	}

	/** Highlight pick mode (armed from the reader dock): the tapped sentence becomes a highlight. */
	private fun highlightSentenceAt(textView: TextView, localX: Float, localY: Float) {
		val location = textView.tag as? TextLocation ?: return
		val offset = offsetAt(textView, localX, localY) ?: return
		val text = chapters.getOrNull(location.chapter)?.text?.toString() ?: return
		val at = (location.baseOffset + offset).coerceIn(0, text.lastIndex)
		// Sentences never cross a paragraph, so break within the tapped paragraph only.
		val paragraphStart = paragraphStart(text, at)
		val paragraphEnd = text.indexOf('\n', at).let { if (it < 0) text.length else it }
		if (paragraphStart >= paragraphEnd) return // tapped the blank line between paragraphs
		val sentences = BreakIterator.getSentenceInstance()
		sentences.setText(text.substring(paragraphStart, paragraphEnd))
		var end = sentences.following(at - paragraphStart)
		if (end == BreakIterator.DONE) end = paragraphEnd - paragraphStart
		var start = sentences.previous().coerceAtLeast(0) + paragraphStart
		end += paragraphStart
		while (start < end && text[start].isWhitespace()) start++
		while (end > start && text[end - 1].isWhitespace()) end--
		if (start == end) return
		viewModel.isHighlightPicking.value = false
		val selection = SelectedText(location.chapter, start, end, text.substring(start, end))
		// the sentence lighting up is the feedback - no toast
		if (selectedHighlight(selection) == null) addHighlight(selection, showToast = false)
	}

	private fun selectedHighlight(selection: SelectedText): Bookmark? {
		val chapter = chapters.getOrNull(selection.chapter) ?: return null
		return highlights.firstOrNull { bookmark ->
			bookmark.chapterId == chapter.id && bookmark.epubHighlight?.let { highlight ->
				val range = resolveHighlightRange(chapter.text, highlight.start, highlight.end, highlight.text)
				range != null && selection.start <= range.last && selection.end > range.first
			} == true
		}
	}

	private fun removeHighlight(bookmarkId: Long) {
		viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
			bookmarksRepository.removeBookmarks(setOf(bookmarkId))
		}
	}

	/**
	 * Handles a single tap routed from [ReaderActivity.onContentTap] before tap zones fire, so links,
	 * footnotes, highlights, and pick modes never double-trigger toolbars or page turns.
	 */
	fun onContentTap(rawX: Float, rawY: Float): Boolean {
		val hit = textViewAtScreenPoint(rawX, rawY)
		if (isTtsPickMode) {
			if (hit != null) startTtsAtTap(hit.first, hit.second, hit.third)
			return true
		}
		if (viewModel.isHighlightPicking.value) {
			if (hit != null) highlightSentenceAt(hit.first, hit.second, hit.third)
			return true
		}
		val (textView, localX, localY) = hit ?: return false
		if (textView.hasSelection()) return false
		findLinkAt(textView, localX, localY)?.let { link ->
			openLink(textView, link.span.url, link.label)
			return true
		}
		findHighlightAt(textView, localX, localY)?.let { marker ->
			showRemoveHighlight(marker.bookmarkId)
			return true
		}
		return false
	}

	private fun textViewAtScreenPoint(rawX: Float, rawY: Float): Triple<TextView, Float, Float>? {
		val recycler = verticalView ?: (pagerView?.getChildAt(0) as? RecyclerView) ?: return null
		val visiblePage = pagerView?.currentItem
		val zoomChild = viewBinding?.readerContainer?.getChildAt(0)
		val scaleX = (zoomChild?.scaleX ?: 1f).coerceAtLeast(0.01f)
		val scaleY = (zoomChild?.scaleY ?: 1f).coerceAtLeast(0.01f)
		val loc = IntArray(2)
		for (index in 0 until recycler.childCount) {
			val child = recycler.getChildAt(index) as? TextView ?: continue
			if (!child.isShown) continue
			if (visiblePage != null && recycler.getChildAdapterPosition(child) != visiblePage) continue
			child.getLocationOnScreen(loc)
			val localX = (rawX - loc[0]) / scaleX
			val localY = (rawY - loc[1]) / scaleY
			if (localX >= 0f && localX <= child.width && localY >= 0f && localY <= child.height) {
				return Triple(child, localX, localY)
			}
		}
		return null
	}

	private data class LinkHit(val span: URLSpan, val label: String)

	private fun findLinkAt(textView: TextView, localX: Float, localY: Float): LinkHit? {
		val text = textView.text as? Spanned ?: return null
		if (text.isEmpty()) return null
		val selectable = textView as? EpubSelectableTextView
		val layout = selectable?.activeLayout() ?: textView.layout ?: return null
		val density = textView.resources.displayMetrics.density
		val maxSlop = LINK_THUMB_SLOP_DP * density
		val normalSlop = LINK_NORMAL_SLOP_DP * density
		val lx = localX - textView.totalPaddingLeft + textView.scrollX
		val ly = localY - textView.totalPaddingTop + textView.scrollY
		if (ly < -maxSlop || ly > layout.height + maxSlop) return null

		val centerLine = layout.getLineForVertical(ly.toInt().coerceIn(0, (layout.height - 1).coerceAtLeast(0)))
		val firstLine = (centerLine - 1).coerceAtLeast(0)
		val lastLine = (centerLine + 1).coerceAtMost(layout.lineCount - 1)
		val scanStart = layout.getLineStart(firstLine)
		val scanEnd = layout.getLineEnd(lastLine)
		val links = text.getSpans(scanStart, scanEnd, URLSpan::class.java)
		if (links.isEmpty()) return null

		var best: URLSpan? = null
		var bestDist = Float.MAX_VALUE
		var bestLabel = ""
		for (span in links) {
			val s = text.getSpanStart(span).coerceIn(0, text.length)
			val e = text.getSpanEnd(span).coerceIn(s, text.length)
			if (s >= e) continue
			val isCompactLink = (e - s) <= 14 || text.getSpans(s, e, SuperscriptSpan::class.java).isNotEmpty()
			val allowedSlop = if (isCompactLink) maxSlop else normalSlop
			val spanStartLine = layout.getLineForOffset(s).coerceAtLeast(firstLine)
			val spanEndLine = layout.getLineForOffset((e - 1).coerceAtLeast(s)).coerceAtMost(lastLine)
			for (line in spanStartLine..spanEndLine) {
				val segStart = maxOf(s, layout.getLineStart(line))
				val segEnd = minOf(e, layout.getLineEnd(line))
				if (segStart >= segEnd) continue
				val x1 = selectable?.correctedHorizontal(segStart, line) ?: layout.getPrimaryHorizontal(segStart)
				val x2 = if (segEnd < layout.getLineEnd(line)) {
					selectable?.correctedHorizontal(segEnd, line) ?: layout.getPrimaryHorizontal(segEnd)
				} else if (layout.getParagraphDirection(line) == Layout.DIR_RIGHT_TO_LEFT) {
					layout.getLineLeft(line)
				} else {
					layout.getLineRight(line)
				}
				val left = minOf(x1, x2)
				val right = maxOf(x1, x2)
				val top = layout.getLineTop(line).toFloat()
				val bottom = layout.getLineBottom(line).toFloat()
				val dx = when {
					lx < left -> left - lx
					lx > right -> lx - right
					else -> 0f
				}
				val dy = when {
					ly < top -> top - ly
					ly > bottom -> ly - bottom
					else -> 0f
				}
				val dist = hypot(dx, dy)
				if (dist <= allowedSlop && dist < bestDist) {
					bestDist = dist
					best = span
					bestLabel = text.subSequence(s, e).toString().trim()
				}
			}
		}
		return best?.let { LinkHit(it, bestLabel) }
	}

	private fun openLink(textView: TextView, href: String, label: String) {
		val location = textView.tag as? TextLocation ?: return
		val current = chapters.getOrNull(location.chapter) ?: return
		val trimmedHref = href.trim()
		if (trimmedHref == "#") return
		val target = resolveChapterLink(current.url, trimmedHref, chapters.map { it.url })
		if (target == null) {
			chapterContent?.resolveExternalLink(current.url, trimmedHref)?.let(router::openExternalBrowser)
			return
		}
		val rawFragment = trimmedHref.substringAfter('#', "").takeIf { it.isNotEmpty() }
		val fragment = rawFragment?.let(EpubHtmlCompiler::decodeUriPart)
		viewLifecycleOwner.lifecycleScope.launch {
			val wasUnloaded = chapters.getOrNull(target)?.content == null
			if (wasUnloaded) {
				withContext(Dispatchers.IO) { ensureChapterLoaded(target) }
				if (chapters.getOrNull(target)?.content != null) {
					paginationKey = null
				}
			}
			val targetChapter = chapters.getOrNull(target) ?: return@launch
			if (fragment != null) {
				val footnote = if (!EpubHtmlCompiler.isBacklinkText(label)) targetChapter.footnotes[fragment] else null
				val anchorOffset = targetChapter.anchors[fragment]
				if (footnote != null) {
					showFootnoteDialog(target, footnote, anchorOffset, label)
					return@launch
				}
				if (anchorOffset != null) {
					goTo(Locator(target, anchorOffset), smooth = true, centerEnd = anchorOffset + 1)
					return@launch
				}
				// Missing anchor within the same chapter: stay put rather than jumping to the top.
				if (target == location.chapter) return@launch
			}
			goTo(Locator(target, 0), smooth = true)
		}
	}

	private fun showFootnoteDialog(
		targetChapter: Int,
		footnote: EpubFootnote,
		anchorOffset: Int?,
		label: String,
	) {
		val digits = NOTE_NUMBER_REGEX.find(label)?.value
		val title = if (digits != null) {
			"${getString(R.string.epub_footnote)} $digits"
		} else {
			getString(R.string.epub_footnote)
		}
		showConfirmDialog(
			context = requireContext(),
			icon = R.drawable.ic_info_outline,
			title = title,
			message = footnote.text,
			confirmLabel = if (anchorOffset != null) getString(R.string.epub_go_to_note) else null,
			onConfirm = {
				anchorOffset?.let { offset ->
					goTo(Locator(targetChapter, offset), smooth = true, centerEnd = offset + 1)
				}
			},
		)
	}

	private fun findHighlightAt(textView: TextView, localX: Float, localY: Float): HighlightMarker? {
		val text = textView.text as? Spanned ?: return null
		val offset = offsetAt(textView, localX, localY, strictLineBounds = true) ?: return null
		return text.getSpans(offset, offset + 1, HighlightMarker::class.java).firstOrNull()
	}

	/** Character offset under the touch, in the text of [textView] itself. */
	private fun offsetAt(
		textView: TextView,
		localX: Float,
		localY: Float,
		strictLineBounds: Boolean = false,
	): Int? {
		val text = textView.text
		if (text.isNullOrEmpty()) return null
		val layout = (textView as? EpubSelectableTextView)?.activeLayout() ?: textView.layout ?: return null
		val x = localX - textView.totalPaddingLeft + textView.scrollX
		val y = (localY - textView.totalPaddingTop + textView.scrollY).toInt()
		if (x < 0f || x > layout.width || y < 0 || y > layout.height) return null
		val line = layout.getLineForVertical(y)
		if (strictLineBounds && (x < layout.getLineLeft(line) || x > layout.getLineRight(line))) return null
		return layout.getOffsetForHorizontal(line, x).coerceIn(0, text.length - 1)
	}

	private fun showRemoveHighlight(bookmarkId: Long) {
		val bookmark = highlights.firstOrNull { it.pageId == bookmarkId } ?: return
		showConfirmDialog(
			context = requireContext(),
			icon = R.drawable.ic_ink_highlighter,
			title = getString(R.string.remove_highlight),
			message = bookmark.epubHighlight?.text,
			confirmLabel = getString(R.string.remove),
			destructive = true,
		) {
			removeHighlight(bookmarkId)
		}
	}

	private fun currentLocator(): Locator {
		// mid-restore the views are not at the target position yet; trust the target instead
		// so idle/pause saves and scheduled reflows never capture a transient page 0
		if (restoring) return lastLocator.clamped()
		pagerView?.let { pager ->
			return pages.getOrNull(pager.currentItem)?.let { Locator(it.chapter, it.start) } ?: lastLocator
		}
		verticalView?.let { recycler ->
			val manager = recycler.layoutManager as? LinearLayoutManager ?: return lastLocator
			if (isAtVerticalBottom(recycler, manager)) {
				val lastIndex = chapters.lastIndex
				return Locator(lastIndex, (chapters[lastIndex].text.length - 1).coerceAtLeast(0))
			}
			val index = manager.findFirstVisibleItemPosition().takeIf { it >= 0 } ?: return lastLocator
			val child = manager.findViewByPosition(index) ?: return Locator(index, 0)
			// A failed chapter's error card has no text to point into: its start is where we are
			if (child !is TextView) return Locator(index, 0)
			val layout = child.layout ?: return lastLocator
			val visibleOffset = (recycler.paddingTop - child.top).coerceIn(0, layout.height)
			val charOffset = layout.getLineStart(layout.getLineForVertical(visibleOffset))
			return Locator(index, charOffset).clamped()
		}
		return lastLocator.clamped()
	}

	private fun isAtVerticalBottom(recycler: RecyclerView, manager: LinearLayoutManager): Boolean {
		if (chapters.isEmpty()) return false
		val lastIndex = chapters.lastIndex
		if (chapters[lastIndex].content == null) return false
		val lastView = manager.findViewByPosition(lastIndex) ?: return false
		val bottomLimit = recycler.height - recycler.paddingBottom
		return !recycler.canScrollVertically(1) || lastView.bottom - lastView.paddingBottom <= bottomLimit
	}

	private fun verticalChapterPermille(recycler: RecyclerView, locator: Locator): Int {
		val chapter = chapters[locator.chapter]
		val manager = recycler.layoutManager as? LinearLayoutManager
		if (locator.chapter == chapters.lastIndex && manager != null && chapter.content != null) {
			if (isAtVerticalBottom(recycler, manager)) return 1000
			val child = manager.findViewByPosition(locator.chapter)
			if (child != null) {
				val viewportHeight = (recycler.height - recycler.paddingTop - recycler.paddingBottom).coerceAtLeast(1)
				val maxScroll = (child.height - child.paddingBottom - viewportHeight).coerceAtLeast(0)
				if (maxScroll == 0) return 1000
				val scrolled = (recycler.paddingTop - child.top).coerceIn(0, maxScroll)
				return (scrolled.toLong() * 1000 / maxScroll).toInt()
			}
		}
		return (locator.offset.toLong() * 1000 / chapter.text.length.coerceAtLeast(1)).toInt()
	}

	private fun scheduleProgress() {
		if (restoring || progressScheduled) return
		progressScheduled = true
		viewBinding?.root?.postDelayed({
			progressScheduled = false
			notifyProgress()
		}, PROGRESS_INTERVAL_MS)
	}

	private fun notifyProgress() {
		if (chapters.isEmpty()) return
		val locator = currentLocator().clamped()
		lastLocator = locator
		val chapter = chapters[locator.chapter]
		// A network error page has no text to anchor. Keep the saved position until text loads.
		if (pendingUnloadedPosition?.chapterId == chapter.id) return
		pendingUnloadedPosition = null
		val chapterPm = verticalView?.let { verticalChapterPermille(it, locator) }
			?: (locator.offset.toLong() * 1000 / chapter.text.length.coerceAtLeast(1)).toInt()
		val globalPage = pagerView?.currentItem ?: 0
		val firstChapterPage = if (pagerView != null) pages.indexOfFirst { it.chapter == locator.chapter }.coerceAtLeast(0) else 0
		val page = globalPage - firstChapterPage
		val pageCount = if (pagerView != null) pages.count { it.chapter == locator.chapter } else 0
		viewModel.onEpubProgressChanged(chapter.id, locator.offset, chapterPm, page, pageCount)
	}

	override fun getCurrentState(): ReaderState? {
		if (chapters.isEmpty() || (verticalView == null && pagerView == null)) return null
		val locator = currentLocator().clamped()
		val chapter = chapters[locator.chapter]
		if (pendingUnloadedPosition?.chapterId == chapter.id) return pendingUnloadedPosition
		val firstChapterPage = pagerView?.let { pages.indexOfFirst { page -> page.chapter == locator.chapter } } ?: 0
		val page = pagerView?.currentItem?.minus(firstChapterPage)?.coerceAtLeast(0) ?: 0
		return ReaderState(
			chapter.id,
			ReaderState.encodeEpubPage(page),
			ReaderState.encodeEpubOffset(locator.offset),
		)
	}

	override fun switchPageBy(delta: Int) {
		pagerView?.let {
			it.setCurrentItem((it.currentItem + delta).coerceIn(0, pages.lastIndex), isAnimationEnabled())
			return
		}
		verticalView?.smoothScrollBy(0, (verticalView?.height ?: 0) * 9 / 10 * delta)
	}

	override fun switchPageTo(position: Int, smooth: Boolean) {
		pagerView?.let {
			val chapter = pages.getOrNull(it.currentItem)?.chapter ?: return
			val first = pages.indexOfFirst { page -> page.chapter == chapter }.coerceAtLeast(0)
			val count = pages.count { page -> page.chapter == chapter }
			it.setCurrentItem(first + position.coerceIn(0, count - 1), smooth && isAnimationEnabled())
			return
		}
		val chapter = currentLocator().chapter
		val recycler = verticalView
		val manager = recycler?.layoutManager as? LinearLayoutManager
		if (chapter == chapters.lastIndex && recycler != null && manager != null) {
			val child = manager.findViewByPosition(chapter)
			if (child != null) {
				val viewportHeight = (recycler.height - recycler.paddingTop - recycler.paddingBottom).coerceAtLeast(1)
				val maxScroll = (child.height - child.paddingBottom - viewportHeight).coerceAtLeast(0)
				val targetScroll = (maxScroll.toLong() * position.coerceIn(0, 1000) / 1000).toInt()
				manager.scrollToPositionWithOffset(chapter, -targetScroll)
				recycler.post(::notifyProgress)
				return
			}
		}
		val offset = (chapters[chapter].text.length.toLong() * position.coerceIn(0, 1000) / 1000).toInt()
		goTo(Locator(chapter, offset), smooth)
	}

	override fun scrollBy(delta: Int, smooth: Boolean): Boolean {
		val recycler = verticalView ?: return false
		if (!recycler.canScrollVertically(delta)) return false
		if (smooth) recycler.smoothScrollBy(0, delta) else recycler.scrollBy(0, delta)
		return true
	}

	private fun goTo(locator: Locator, smooth: Boolean = false, centerEnd: Int? = null) {
		lastLocator = locator.clamped()
		if (pagerView != null) {
			val page = pages.indexOfFirst { it.chapter == lastLocator.chapter && lastLocator.offset in it.start until it.end }
			if (page >= 0) {
				pagerView?.setCurrentItem(page, smooth && isAnimationEnabled())
			} else {
				renderMode(lastLocator, centerEnd = centerEnd)
			}
		} else {
			positionVertical(lastLocator, centerEnd)
		}
	}

	private fun positionVertical(locator: Locator, centerEnd: Int? = null) {
		val target = locator.clamped()
		val recycler = verticalView ?: return
		val manager = recycler.layoutManager as LinearLayoutManager
		lastLocator = target
		restoring = true
		pendingVerticalLayoutListener?.let(recycler::removeOnLayoutChangeListener)
		val listener = object : View.OnLayoutChangeListener {
			override fun onLayoutChange(
				v: View,
				left: Int,
				topBound: Int,
				right: Int,
				bottomBound: Int,
				oldLeft: Int,
				oldTop: Int,
				oldRight: Int,
				oldBottom: Int,
			) {
				v.removeOnLayoutChangeListener(this)
				if (pendingVerticalLayoutListener === this) pendingVerticalLayoutListener = null
				val textView = manager.findViewByPosition(target.chapter) as? TextView
				val layout = textView?.layout
				if (layout != null) {
					val length = textView.text.length
					val offset = target.offset.coerceIn(0, length)
					val top = layout.getLineTop(layout.getLineForOffset(offset))
					if (centerEnd != null) {
						val bottom = layout.getLineBottom(layout.getLineForOffset((centerEnd - 1).coerceIn(offset, length)))
						val viewport = recycler.height - recycler.paddingTop
						val margin = ((viewport - (bottom - top)) / 2).coerceAtLeast(0)
						val rawDelta = textView.totalPaddingTop + top - margin
						val delta = if (target.chapter > 0) rawDelta.coerceAtLeast(0) else rawDelta
						recycler.scrollBy(0, delta)
					} else {
						recycler.scrollBy(0, top)
					}
				}
				restoring = false
				notifyProgress()
			}
		}
		pendingVerticalLayoutListener = listener
		recycler.addOnLayoutChangeListener(listener)
		manager.scrollToPositionWithOffset(target.chapter, 0)
		recycler.requestLayout()
	}

	override fun onZoomIn() {
		viewBinding?.readerContainer?.zoomIn()
	}

	override fun onZoomOut() {
		viewBinding?.readerContainer?.zoomOut()
	}

	fun showBookSearch() {
		var locators: List<Locator> = emptyList()
		BookSearch.show(
			context = requireContext(),
			search = { query ->
				val found = searchBook(query)
				locators = found.map { it.first }
				found.map { it.second }
			},
			onPick = { _, index -> locators.getOrNull(index)?.let(::goTo) },
		)
	}

	/**
	 * Remote sources search only what is already loaded: fetching every chapter of a 2000-chapter web
	 * novel to grep it would hammer the site and take minutes.
	 */
	private suspend fun searchBook(query: String): List<Pair<Locator, BookSearch.Result>> {
		if (chapters.isEmpty()) return emptyList()
		val isRemote = (chapterContent as? HybridContentSource)?.hasRemote == true
		val untitled = getString(R.string.epub_untitled_chapter)
		return withContext(Dispatchers.IO) {
			if (!isRemote) ensureChaptersLoaded(chapters.indices)
			buildList {
				for ((index, chapter) in chapters.withIndex()) {
					if (size >= BookSearch.MAX_RESULTS) break
					val offsets = ArrayList<Int>()
					var searchFrom = 0
					while (offsets.size < MAX_HITS_PER_CHAPTER) {
						val match = chapter.text.indexOf(query, startIndex = searchFrom, ignoreCase = true)
						if (match < 0) break
						offsets.add(match)
						searchFrom = (match + query.length).coerceAtLeast(match + 1)
					}
					val title = chapter.title.ifEmpty { untitled }
					for ((hitIndex, match) in offsets.withIndex()) {
						if (size >= BookSearch.MAX_RESULTS) break
						val result = BookSearch.Result(
							title = if (offsets.size > 1) "$title (${hitIndex + 1}/${offsets.size})" else title,
							snippet = BookSearch.snippet(chapter.text, match, query.length),
						)
						add(Locator(index, match) to result)
					}
				}
			}
		}
	}

	private val isPagedMode get() = settings.epubReadingMode != EPUB_MODE_SCROLL

	/** Reading direction. Independent of [isPagedMode], so scroll mode can be RTL too. */
	private val isRtlPagedMode get() = settings.isEpubRtl
	private val effectiveTextAlign get() = when {
		settings.isEpubPublisherStyleEnabled -> if (isRtlPagedMode) "right" else "left"
		isRtlPagedMode && settings.epubTextAlign == "left" -> "right"
		else -> settings.epubTextAlign
	}
	private val effectiveFontSize get() = if (settings.isEpubPublisherStyleEnabled) 100 else settings.epubFontSize
	private val effectiveLineHeight get() = if (settings.isEpubPublisherStyleEnabled) 120 else settings.epubLineHeight
	private val effectiveParagraphSpacing get() =
		if (settings.isEpubPublisherStyleEnabled) 0 else settings.epubParagraphSpacing
	private val effectiveHorizontalPadding get() =
		if (settings.isEpubPublisherStyleEnabled) PUBLISHER_HORIZONTAL_PADDING_DP else settings.epubHorizontalPadding
	private val effectiveVerticalPadding get() =
		if (settings.isEpubPublisherStyleEnabled) VERTICAL_MARGIN_MAX else settings.epubVerticalPadding
	private val verticalMarginFraction get() = (effectiveVerticalPadding / VERTICAL_MARGIN_MAX.toFloat()).coerceIn(0f, 1f)
	private val verticalTopPaddingPx get(): Int {
		val maximum = pagedTopBarClearancePx +
			(PAGED_TOP_EXTRA_MARGIN_DP * resources.displayMetrics.density).toInt()
		return scrollTopClipPx + ((maximum - scrollTopClipPx) * verticalMarginFraction).toInt()
	}
	private val verticalBottomPaddingPx get() =
		(MAX_BOTTOM_MARGIN_DP * verticalMarginFraction * resources.displayMetrics.density).toInt()
	private val backgroundColor: Int get() {
		if (settings.epubTheme == EPUB_THEME_CUSTOM) {
			return ColorUtils.setAlphaComponent(settings.epubCustomBackgroundColor, 255)
		}
		val dark = when (settings.epubTheme) {
			"white", "light" -> false
			"gray", "dark" -> true
			"black" -> return Color.BLACK
			else -> resources.isNightMode
		}
		return ContextThemeWrapper(requireContext(), if (dark) materialR.style.ThemeOverlay_Material3_Dark else materialR.style.ThemeOverlay_Material3_Light)
			.getThemeColor(android.R.attr.colorBackground, if (dark) Color.BLACK else Color.WHITE)
	}
	private val foregroundColor get() = if (settings.epubTheme == EPUB_THEME_CUSTOM) {
		ColorUtils.setAlphaComponent(settings.epubCustomTextColor, 255)
	} else if (ColorUtils.calculateLuminance(backgroundColor) > .5) {
		0xFF1B1B1F.toInt()
	} else {
		0xFFE4E4E8.toInt()
	}
	private val highlightColor get() = if (settings.epubTheme == EPUB_THEME_CUSTOM) {
		ColorUtils.setAlphaComponent(settings.epubCustomHighlightColor, HIGHLIGHT_ALPHA)
	} else {
		DEFAULT_HIGHLIGHT_COLOR
	}
	private val readerTypeface get() = when {
		settings.isEpubPublisherStyleEnabled -> Typeface.SERIF
		settings.epubFontFamily == EPUB_FONT_CUSTOM -> customReaderTypeface()
		else -> Typeface.create(settings.epubFontFamily.substringBefore(',').trim().trim('\'', '"'), Typeface.NORMAL)
	}

	private fun customReaderTypeface(): Typeface {
		val file = File(requireContext().filesDir, AppSettings.EPUB_CUSTOM_FONT_FILE)
		val stamp = if (file.isFile) file.lastModified() xor file.length() else Long.MIN_VALUE
		if (stamp != cachedCustomTypefaceStamp) {
			cachedCustomTypefaceStamp = stamp
			cachedCustomTypeface = file.takeIf(File::isFile)?.let { runCatching { Typeface.createFromFile(it) }.getOrNull() }
		}
		return cachedCustomTypeface ?: Typeface.SERIF
	}
	private val textAlignment get() = when (effectiveTextAlign) {
		"center" -> Layout.Alignment.ALIGN_CENTER
		"right", "end" -> if (isRtlPagedMode) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE
		"justify" -> Layout.Alignment.ALIGN_NORMAL
		else -> Layout.Alignment.ALIGN_NORMAL
	}

	private inner class ChapterAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
		override fun getItemViewType(position: Int) = if (chapters[position].isFailed) VIEW_TYPE_ERROR else VIEW_TYPE_TEXT
		override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = if (viewType == VIEW_TYPE_ERROR) {
			ErrorHolder(parent)
		} else {
			TextHolder(createTextView(parent, false))
		}
		override fun getItemCount() = chapters.size
		override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
			when (holder) {
				is ErrorHolder -> holder.bind(position)
				is TextHolder -> {
					applyTextStyle(holder.text, false)
					holder.text.tag = TextLocation(position, 0)
					holder.text.text = styledChapterText(position)
				}
			}
			preloadAround(position)
		}
	}

	private inner class PageAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
		override fun getItemViewType(position: Int) =
			if (chapters[pages[position].chapter].isFailed) VIEW_TYPE_ERROR else VIEW_TYPE_TEXT
		override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = if (viewType == VIEW_TYPE_ERROR) {
			ErrorHolder(parent)
		} else {
			TextHolder(createTextView(parent, true))
		}
		override fun getItemCount() = pages.size
		override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
			val page = pages[position]
			if (holder is ErrorHolder) {
				holder.bind(page.chapter)
				return
			}
			holder as TextHolder
			val chapterText = styledChapterText(page.chapter)
			val visibleStart = (page.start until page.end).firstOrNull { !chapterText[it].isWhitespace() } ?: page.end
			var visibleEnd = page.end
			while (visibleEnd > visibleStart && chapterText[visibleEnd - 1].isWhitespace()) visibleEnd--
			applyTextStyle(holder.text, true)
			holder.text.tag = TextLocation(page.chapter, visibleStart)
			holder.text.text = sliceForPage(chapterText, visibleStart, visibleEnd)
		}
	}

	private class TextHolder(val text: TextView) : RecyclerView.ViewHolder(text)

	/** A chapter that failed to load, in the same message + Try again form as a failed manga page. */
	private inner class ErrorHolder(
		parent: ViewGroup,
		private val binding: ItemErrorStateBinding = ItemErrorStateBinding.inflate(layoutInflater, parent, false),
	) : RecyclerView.ViewHolder(binding.root) {

		private var chapterIndex = -1

		init {
			binding.buttonRetry.setOnClickListener { button ->
				button.isEnabled = false
				retryChapter(chapterIndex)
			}
		}

		fun bind(index: Int) {
			chapterIndex = index
			val error = chapters[index].error
			binding.root.setBackgroundColor(backgroundColor)
			with(binding.textViewError) {
				text = error?.getDisplayMessage(resources) ?: getString(R.string.chapter_no_content)
				setTextColor(foregroundColor)
				setCompoundDrawablesWithIntrinsicBounds(0, error?.getDisplayIcon() ?: R.drawable.ic_error_large, 0, 0)
			}
			with(binding.buttonRetry) {
				isEnabled = true
				setText((error?.let(ExceptionResolver::getResolveStringId) ?: 0).ifZero { R.string.try_again })
			}
		}
	}

	/**
	 * Solves what the error asks for first (a captcha, a sign-in), then loads the chapter again with
	 * a fresh set of automatic retries, like a manga page's Try again.
	 */
	private fun retryChapter(index: Int) {
		val chapter = chapters.getOrNull(index) ?: return
		viewLifecycleOwner.lifecycleScope.launch {
			chapter.error?.takeIf(ExceptionResolver::canResolve)?.let { exceptionResolver.resolve(it) }
			chapter.failedAttempts = 0
			setChapterLoading(true)
			try {
				val needsLegacyText = needsLegacyTextOnRetry(chapter)
				withContext(Dispatchers.IO) { ensureChapterLoaded(index, needsLegacyText) }
			} finally {
				setChapterLoading(false)
			}
			if (restoreLoadedPosition(index)) return@launch
			if (isPagedMode) {
				// The chapter was laid out as a single error page; paginate its real text now
				refreshReader(Locator(index, 0))
			} else {
				verticalView?.adapter?.notifyItemChanged(index)
			}
		}
	}

	private suspend fun restoreLoadedPosition(index: Int): Boolean {
		val state = pendingUnloadedPosition ?: return false
		val chapter = chapters.getOrNull(index) ?: return false
		if (chapter.id != state.chapterId || chapter.content == null || viewModel.getCurrentState()?.chapterId != chapter.id) {
			return false
		}
		paginationKey = null
		verticalView?.adapter?.notifyItemChanged(index)
		onPagesChanged(emptyList(), state)
		return true
	}

	private class HighlightColorSpan(var color: Int) : CharacterStyle(), UpdateAppearance {
		override fun updateDrawState(tp: TextPaint) {
			tp.bgColor = color
		}
	}

	private class EpubSelectableTextView(context: Context) : AppCompatTextView(
		ContextThemeWrapper(context, R.style.ThemeOverlay_Kotatsu_EpubSelectableText),
	) {
		var lockScroll = false
		private val selectionBackgroundColor = highlightColor
		private val selectionBackgroundPaint = Paint().apply { color = selectionBackgroundColor }
		private var suppressDoubleTap = false
		private var justifiedSource: Layout? = null
		private var justifiedLayout: Layout? = null
		private val boxFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
		private val boxStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
		private val boxRect = RectF()
		private val boxPath = Path()
		private val selectionClipRect = Rect()
		private val doubleTapDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
			override fun onDown(e: MotionEvent): Boolean = true

			override fun onDoubleTap(e: MotionEvent): Boolean {
				suppressDoubleTap = true
				return true
			}
		})

		init {
			setHighlightColor(Color.TRANSPARENT)
		}

		override fun onAttachedToWindow() {
			super.onAttachedToWindow()
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
				setTextSelectHandleLeft(createSelectionHandle())
				setTextSelectHandleRight(createSelectionHandle())
				setTextSelectHandle(createSelectionHandle())
			}
		}

		override fun scrollTo(x: Int, y: Int) {
			if (lockScroll) {
				if (scrollX != 0 || scrollY != 0) super.scrollTo(0, 0)
				return
			}
			super.scrollTo(x, y)
		}

		fun activeLayout(): Layout? = compatJustifiedLayout() ?: layout

		override fun onDraw(canvas: Canvas) {
			val justified = compatJustifiedLayout()
			val activeLayout = justified ?: layout
			if (activeLayout != null) {
				drawBoxes(canvas, this, activeLayout, boxFillPaint, boxStrokePaint, boxRect, boxPath)
				drawSelection(canvas, activeLayout)
			}
			if (justified == null) {
				super.onDraw(canvas)
				return
			}
			// What TextView.onDraw does for this view (top gravity, no drawables, never scrolled), minus
			// drawing its own unjustified layout. Selection is drawn above in drawSelection().
			paint.color = currentTextColor
			paint.drawableState = drawableState
			canvas.withClip(compoundPaddingLeft, 0, width - compoundPaddingRight, height - extendedPaddingBottom) {
				withTranslation(compoundPaddingLeft.toFloat(), extendedPaddingTop.toFloat()) { justified.draw(this) }
			}
		}

		private fun drawSelection(canvas: Canvas, activeLayout: Layout) {
			val selStart = selectionStart
			val selEnd = selectionEnd
			if (selStart < 0 || selEnd < 0 || selStart == selEnd) return
			val textLength = activeLayout.text.length
			if (textLength == 0) return
			val start = minOf(selStart, selEnd).coerceIn(0, textLength)
			val end = maxOf(selStart, selEnd).coerceIn(0, textLength)
			if (start >= end) return
			val firstLine = activeLayout.getLineForOffset(start)
			val lastLine = activeLayout.getLineForOffset(end)
			val padTop = extendedPaddingTop
			val hasClip = canvas.getClipBounds(selectionClipRect)
			val visibleFirst = if (hasClip) {
				maxOf(firstLine, activeLayout.getLineForVertical(selectionClipRect.top - padTop))
			} else {
				firstLine
			}
			val visibleLast = if (hasClip) {
				minOf(lastLine, activeLayout.getLineForVertical(selectionClipRect.bottom - padTop))
			} else {
				lastLine
			}
			if (visibleFirst > visibleLast) return
			val metrics = paint.fontMetrics
			canvas.withClip(compoundPaddingLeft, 0, width - compoundPaddingRight, height - extendedPaddingBottom) {
				withTranslation(compoundPaddingLeft.toFloat(), padTop.toFloat()) {
					for (line in visibleFirst..visibleLast) {
						val rangeStart = maxOf(activeLayout.getLineStart(line), start)
						val rangeEnd = minOf(activeLayout.getLineEnd(line), end)
						if (rangeStart >= rangeEnd) continue
						val x1 = correctedHorizontal(rangeStart, line)
						val x2 = selectionEndHorizontal(rangeEnd, line)
						val baseline = activeLayout.getLineBaseline(line)
						drawRect(
							minOf(x1, x2),
							baseline + metrics.ascent,
							maxOf(x1, x2),
							baseline + metrics.descent,
							selectionBackgroundPaint,
						)
					}
				}
			}
		}

		/**
		 * Android 8-14 never justify selectable text. Its DynamicLayout gives the justification mode to
		 * the line breaker - which then lets lines run up to a third of a space too long, expecting them
		 * to be squeezed back when drawn - but not to the drawing. So lines came out ragged, and the
		 * overlong ones lost their last letters past the edge. Draw a StaticLayout with the very same line
		 * breaks instead: it does justify. Android 15 fixed DynamicLayout itself.
		 */
		private fun compatJustifiedLayout(): Layout? {
			if (Build.VERSION.SDK_INT > Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
			if (justificationMode != Layout.JUSTIFICATION_MODE_INTER_WORD) return null
			// TextView swaps in a new layout on every text, width or style change, so identity is the key.
			val source = layout ?: return null
			if (source !== justifiedSource) {
				justifiedSource = source
				justifiedLayout = StaticLayout.Builder.obtain(source.text, 0, source.text.length, paint, source.width)
					.setAlignment(source.alignment)
					.setTextDirection(
						when {
							Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> textDirectionHeuristic
							textDirection == View.TEXT_DIRECTION_RTL -> TextDirectionHeuristics.RTL
							else -> TextDirectionHeuristics.FIRSTSTRONG_LTR
						},
					)
					.setLineSpacing(lineSpacingExtra, lineSpacingMultiplier)
					.setIncludePad(includeFontPadding)
					.setBreakStrategy(breakStrategy)
					.setHyphenationFrequency(hyphenationFrequency)
					.setJustificationMode(justificationMode)
					.apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) setUseLineSpacingFromFallbacks(isFallbackLineSpacing) }
					.build()
			}
			return justifiedLayout
		}

		override fun onTouchEvent(event: MotionEvent): Boolean {
			doubleTapDetector.onTouchEvent(event)
			if (suppressDoubleTap) {
				if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
					suppressDoubleTap = false
				}
				return true
			}
			return super.onTouchEvent(event)
		}

		private fun createSelectionHandle(): Drawable {
			val size = (14 * resources.displayMetrics.density).toInt()
			return GradientDrawable().apply {
				shape = GradientDrawable.OVAL
				setColor(ColorUtils.setAlphaComponent(selectionBackgroundColor, 255))
				setSize(size, size)
			}
		}

		override fun onSelectionChanged(selStart: Int, selEnd: Int) {
			super.onSelectionChanged(selStart, selEnd)
			// Draw selection in onDraw() instead of mutating spans here: setSpan/removeSpan triggers
			// TextView.spanChange() -> Editor.invalidateHandlesAndActionMode() -> Selection.setSelection(),
			// which re-enters onSelectionChanged() in an infinite loop on Android 16 (issue #206).
			invalidate()
		}

		fun correctedHorizontal(offset: Int, line: Int): Float {
			val textLayout = layout ?: return 0f
			if (line !in 0 until textLayout.lineCount) return 0f
			val horizontal = textLayout.getPrimaryHorizontal(offset)
			if (Build.VERSION.SDK_INT < 26 || justificationMode != Layout.JUSTIFICATION_MODE_INTER_WORD) return horizontal
			val lineStart = textLayout.getLineStart(line)
			val lineEnd = textLayout.getLineEnd(line)
			if (lineEnd >= text.length || text[lineEnd - 1] == '\n') return horizontal
			var visibleEnd = lineEnd
			while (visibleEnd > lineStart && text[visibleEnd - 1].isWhitespace()) visibleEnd--
			val spaces = (lineStart until visibleEnd).count { text[it] == ' ' }
			if (spaces == 0) return horizontal
			val availableWidth = (textLayout.width - lineLeadingMargin(textLayout, line)).coerceAtLeast(0)
			val extraPerSpace = (availableWidth - paint.measureText(text, lineStart, visibleEnd)) / spaces
			val spacesBefore = (lineStart until offset.coerceAtMost(visibleEnd)).count { text[it] == ' ' }
			return horizontal + textLayout.getParagraphDirection(line) * extraPerSpace * spacesBefore
		}

		private fun lineLeadingMargin(textLayout: Layout, line: Int): Int {
			val spanned = text as? Spanned ?: return 0
			val lineStart = textLayout.getLineStart(line)
			if (lineStart >= spanned.length) return 0
			val first = lineStart == 0 || spanned[lineStart - 1] == '\n'
			var total = 0
			for (span in spanned.getSpans(lineStart, lineStart + 1, LeadingMarginSpan::class.java)) {
				if (spanned.getSpanStart(span) <= lineStart && spanned.getSpanEnd(span) > lineStart) {
					total += span.getLeadingMargin(first)
				}
			}
			return total
		}

		fun selectionEndHorizontal(offset: Int, line: Int): Float {
			val textLayout = layout ?: return 0f
			if (line !in 0 until textLayout.lineCount) return 0f
			if (offset < textLayout.getLineEnd(line)) return correctedHorizontal(offset, line)
			return if (textLayout.getParagraphDirection(line) == Layout.DIR_RIGHT_TO_LEFT) {
				textLayout.getLineLeft(line)
			} else {
				textLayout.getLineRight(line)
			}
		}
	}

	private class HighlightMarker(val bookmarkId: Long) : CharacterStyle() {
		override fun updateDrawState(tp: TextPaint) = Unit
	}
	private class ParagraphSpacingSpan(private val extra: Int) : LineHeightSpan {
		override fun chooseHeight(
			text: CharSequence,
			start: Int,
			end: Int,
			spanstartv: Int,
			v: Int,
			fm: Paint.FontMetricsInt,
		) {
			// Negative extra shrinks the blank line the source markup already puts between paragraphs,
			// clamped at collapsing it entirely — past that the line would take negative height.
			val delta = if (extra < 0) -minOf(-extra, fm.descent - fm.ascent) else extra
			fm.descent += delta
			fm.bottom += delta
		}
	}
	private data class StyledCache(val source: Spanned, val key: String, val text: Spanned)
	private data class StyleSpec(
		val publisherStyle: Boolean,
		val lineHeight: Int,
		val paragraphSpacing: Int,
		val bionicReading: Boolean,
		val highlightColor: Int,
		val highlightsRevision: Int,
		val highlights: List<Bookmark>,
		val density: Float,
		val availWidthPx: Int,
		val maxImageHeightPx: Int,
	)
	private data class PaginateSpec(
		val pageHeight: Int,
		val availWidth: Int,
		val scaledTextPx: Float,
		val foregroundColor: Int,
		val typeface: Typeface,
		val lineHeight: Int,
		val textAlignment: Layout.Alignment,
		val effectiveTextAlign: String,
		val isRtl: Boolean,
		val styleSpec: StyleSpec,
	)

	private class NativeChapter(
		val id: Long,
		val title: String,
		/** Local EPUB: `file:/path/book.epub#OEBPS/ch01.xhtml`. Remote text source: the chapter path. */
		val url: String,
	) {
		@Volatile
		var content: Spanned? = null
		val text: Spanned get() = content ?: EMPTY_CHAPTER_TEXT

		@Volatile
		var legacyText: String? = null

		@Volatile
		var anchors: Map<String, Int> = emptyMap()

		@Volatile
		var footnotes: Map<String, EpubFootnote> = emptyMap()

		@Volatile
		var styledCache: StyledCache? = null

		/** Why the last load failed; null with [failedAttempts] > 0 means the source sent no text. */
		@Volatile
		var error: Throwable? = null

		@Volatile
		var failedAttempts = 0

		val isFailed: Boolean get() = content == null && failedAttempts > 0
	}

	/**
	 * Where a chapter's raw HTML, local CSS, and inline images come from. Local EPUBs read them out
	 * of a zip; remote text sources fetch them. Everything else in this reader — pagination, locators,
	 * highlights, search, progress — only ever touches [NativeChapter.text], so it stays content-agnostic.
	 */
	private interface ChapterContent : Closeable {
		/** Blocking. Throws on failure; a failed load must not be cached. */
		fun loadHtml(url: String): String

		/** Local EPUB stylesheet text, or null when missing / remote. */
		fun loadCss(chapterUrl: String, href: String): String?

		/** [ByteArray] for an embedded resource, absolute-url [String] for a remote one, or null. */
		fun imageData(chapterUrl: String, source: String): Any?

		fun resolveExternalLink(chapterUrl: String, href: String): String?
	}

	private class HybridContentSource(
		private val archives: Map<File, ZipFile>,
		private val repository: MangaRepository?,
		chapters: List<MangaChapter>,
	) : ChapterContent {

		val hasRemote: Boolean get() = repository != null
		private val lock = Any()
		@Volatile
		private var closed = false
		private val byUrl = chapters.associateBy { it.url }
		private val cssCache = ConcurrentHashMap<String, String>()

		override fun loadHtml(url: String): String {
			val uri = url.toUri()
			if (uri.isZipUri()) {
				val entryName = uri.fragment.orEmpty()
				return synchronized(lock) {
					check(!closed) { "Archive closed: $url" }
					// Throw rather than return "" on a miss: an empty string reads as a legitimately
					// empty chapter and gets cached, so one unreadable archive blanked the download for
					// good. Failing lets the next bind retry.
					val zip = checkNotNull(archives[File(uri.schemeSpecificPart)]) { "Archive not open: $url" }
					val entry = zip.getEntry(entryName) ?: zip.getEntry(entryName.removePrefix("/"))
					checkNotNull(entry) { "Missing entry $entryName in ${uri.schemeSpecificPart}" }
					zip.getInputStream(entry).bufferedReader().use { reader -> reader.readText() }
				}
			}
			if (repository == null) return ""
			return runBlocking {
				val chapter = byUrl[url] ?: return@runBlocking ""
				repository.getChapterHtml(chapter).orEmpty()
			}
		}

		override fun loadCss(chapterUrl: String, href: String): String? {
			if (closed || href.startsWith("http://", true) || href.startsWith("https://", true) || href.startsWith("data:", true)) {
				return null
			}
			val uri = chapterUrl.toUri()
			if (!uri.isZipUri()) return null
			val entryName = resolveEpubEntry(uri.fragment.orEmpty(), href)
			val cacheKey = "${uri.schemeSpecificPart}#$entryName"
			cssCache[cacheKey]?.let { return it.takeIf { s -> s.isNotEmpty() } }
			val loaded = runCatching {
				synchronized(lock) {
					if (closed) return@synchronized ""
					val archive = archives[File(uri.schemeSpecificPart)] ?: return@synchronized ""
					val entry = archive.getEntry(entryName)
						?: archive.getEntry(entryName.removePrefix("/"))
						?: return@synchronized ""
					if (entry.size > MAX_CSS_BYTES) return@synchronized ""
					archive.getInputStream(entry).use { input ->
						val bytes = input.readNBytesCompat(MAX_CSS_BYTES)
						if (bytes.size >= MAX_CSS_BYTES) "" else bytes.toString(Charsets.UTF_8)
					}
				}
			}.getOrDefault("")
			if (!closed) cssCache[cacheKey] = loaded
			return loaded.takeIf { it.isNotEmpty() }
		}

		override fun imageData(chapterUrl: String, source: String): Any? {
			// A downloaded novel keeps its illustrations as absolute urls; let coil fetch those. Inline
			// data: images too - resolving one against the site turned it into a 404.
			if (source.startsWith("http://", true) || source.startsWith("https://", true) ||
				source.startsWith("data:", true)
			) {
				return source
			}
			val uri = chapterUrl.toUri()
			if (uri.isZipUri()) {
				val entryName = resolveEpubEntry(uri.fragment.orEmpty(), source)
				return runCatching {
					synchronized(lock) {
						if (closed) return@synchronized null
						val archive = archives[File(uri.schemeSpecificPart)] ?: return@synchronized null
						val entry = archive.getEntry(entryName)
							?: archive.getEntry(entryName.removePrefix("/"))
							?: return@synchronized null
						archive.getInputStream(entry).use { it.readBytes() }
					}
				}.getOrNull()
			}
			if (repository == null) return null
			return when (val novelSource = repository.source.unwrap()) {
				is LnMangaSource -> novelSource.absoluteUrl(source)
				is MihonMangaSource -> (novelSource.catalogueSource as? HttpSource)
					?.let { resolveAgainst(it.baseUrl, source) }
				else -> null
			}
		}

		override fun resolveExternalLink(chapterUrl: String, href: String): String? {
			val uri = chapterUrl.toUri()
			if (uri.isZipUri()) {
				return href.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
			}
			if (repository == null) return null
			return when (val novelSource = repository.source.unwrap()) {
				is LnMangaSource -> novelSource.absoluteUrl(href)
				is MihonMangaSource -> (novelSource.catalogueSource as? HttpSource)
					?.let { resolveAgainst(it.baseUrl, href) }
				else -> null
			}
		}

		override fun close() {
			synchronized(lock) {
				closed = true
				archives.values.forEach { runCatching { it.close() } }
			}
		}

		private fun resolveAgainst(baseUrl: String, value: String): String = when {
			value.startsWith("http://") || value.startsWith("https://") -> value
			value.startsWith("//") -> "https:$value"
			else -> baseUrl.trimEnd('/') + "/" + value.trimStart('/')
		}

		private fun resolveEpubEntry(chapterEntry: String, source: String): String {
			val cleanSource = source.substringBefore('#').substringBefore('?')
			val baseDir = chapterEntry.replace('\\', '/').substringBeforeLast('/', "")
			return EpubParser.resolveHref(baseDir, cleanSource)
		}

		private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
			val buffer = java.io.ByteArrayOutputStream()
			val chunk = ByteArray(4096)
			while (buffer.size() < limit) {
				val read = read(chunk, 0, minOf(chunk.size, limit - buffer.size()))
				if (read < 0) break
				buffer.write(chunk, 0, read)
			}
			return buffer.toByteArray()
		}
	}

	private data class PreparedBook(val chapters: List<NativeChapter>, val content: ChapterContent)
	private data class NativePage(val chapter: Int, val start: Int, val end: Int)
	private data class Locator(val chapter: Int, val offset: Int)
	private data class TextLocation(val chapter: Int, val baseOffset: Int)
	private data class SelectedText(val chapter: Int, val start: Int, val end: Int, val text: String)
	private fun Locator.clamped(): Locator {
		if (chapters.isEmpty()) return Locator(0, 0)
		val c = chapter.coerceIn(chapters.indices)
		return Locator(c, offset.coerceIn(0, chapters[c].text.length.coerceAtLeast(1) - 1))
	}

	companion object {
		private const val EPUB_MODE_SCROLL = "scroll"
		private const val EPUB_THEME_CUSTOM = "custom"
		private const val EPUB_FONT_CUSTOM = "custom"
		private const val MAX_HITS_PER_CHAPTER = 25
		private const val PROGRESS_INTERVAL_MS = 50L
		private const val LOAD_RETRY_DELAY_MS = 3000L
		private const val MAX_AUTO_RETRIES = 3
		private const val VIEW_TYPE_TEXT = 0
		private const val VIEW_TYPE_ERROR = 1
		private const val PAGE_LOOKAHEAD = 1
		private const val PRELOAD_RADIUS = 2
		private const val SCROLL_INFO_BAR_HEIGHT_DP = 24
		private const val PAGED_TOP_BAR_FALLBACK_DP = 80
		private const val PAGED_TOP_EXTRA_MARGIN_DP = 16
		private const val REPAGINATE_DELAY_MS = 180L
		private const val COLOR_ANIMATION_MS = 180L
		private const val VERTICAL_MARGIN_MAX = 112
		private const val PUBLISHER_HORIZONTAL_PADDING_DP = 20
		private const val MAX_BOTTOM_MARGIN_DP = 96
		private const val MAX_IMAGE_HEIGHT_FRACTION = 0.75f
		private const val MAX_CSS_BYTES = 512 * 1024
		private const val LINK_THUMB_SLOP_DP = 16f
		private const val LINK_NORMAL_SLOP_DP = 6f
		private const val ACTION_DICTIONARY = 0x455001
		private const val ACTION_HIGHLIGHT = 0x455002
		private const val ACTION_REMOVE_HIGHLIGHT = 0x455003
		private const val HIGHLIGHT_ALPHA = 0x66
		private val NOTE_NUMBER_REGEX = Regex("\\d+")
		/** The highlight colour of the default themes, also used on PDF pages. */
		const val DEFAULT_HIGHLIGHT_COLOR = 0x66FFD54F

		/** Runs of letters/digits containing at least one letter - text-vide's word pattern. */
		private val BIONIC_WORD = Regex("[\\p{L}\\p{Nd}]*\\p{L}[\\p{L}\\p{Nd}]*")
		// ponytail: literal code-point ranges, not \p{IsHan}-style script names - the ICU on older
		// Android (API 28 and below) rejects those and blows up the whole class in <clinit>.
		private val BIONIC_UNSPACED_SCRIPT = Regex(
			"[\u3040-\u30FF\u3400-\u4DBF\u4E00-\u9FFF\uF900-\uFAFF" +
				"\u1100-\u11FF\uAC00-\uD7AF\u0E00-\u0EFF\u1780-\u17FF]",
		)

		private val EMPTY_CHAPTER_TEXT = SpannedString("\u2014")
	}
}

/**
 * How many leading letters of a word bionic reading bolds: the word length minus the index of the
 * first boundary it fits into, or minus the table size when it is longer than every boundary.
 * The table is text-vide's, at the default fixation point, so output matches other readers.
 */
internal fun bionicPrefixLength(wordLength: Int): Int {
	val bounds = intArrayOf(0, 4, 12, 17, 24, 29, 35, 42, 48)
	val boundary = bounds.indexOfFirst { wordLength <= it }
	val prefix = if (boundary < 0) wordLength - bounds.size else wordLength - boundary
	return prefix.coerceIn(0, wordLength)
}

internal fun resolveChapterLink(currentUrl: String, href: String, chapterUrls: List<String>): Int? {
	if (href.isBlank()) return null
	if (href.startsWith("#")) return chapterUrls.indexOf(currentUrl).takeIf { it >= 0 }
	// An epub chapter is addressed as `file+zip:///path/book.epub#OEBPS/ch1.xhtml`. Both halves come
	// straight off disk, so they may contain spaces or non-ascii that java.net.URI rejects — match on
	// plain strings, and only within the same archive so a link can't jump into another book.
	val scheme = currentUrl.substringBefore(':').lowercase()
	if (scheme == URI_SCHEME_ZIP || scheme == "file") {
		val archive = currentUrl.substringBeforeLast('#')
		val currentEntry = normalizeEpubEntry(currentUrl.substringAfterLast('#', ""))
		val rawTarget = href.substringBefore('#').substringBefore('?')
		val targetEntries = setOf(
			EpubParser.resolveHref(currentEntry.substringBeforeLast('/', ""), rawTarget),
			EpubParser.resolveHref("", rawTarget),
		)
		return chapterUrls.indexOfFirst {
			it.substringBeforeLast('#') == archive &&
				normalizeEpubEntry(it.substringAfterLast('#', "")) in targetEntries
		}.takeIf { it >= 0 }
	}
	val target = runCatching { URI(currentUrl).resolve(href).normalize().toString().substringBefore('#') }.getOrNull()
		?: return null
	return chapterUrls.indexOfFirst { url ->
		runCatching { URI(url).normalize().toString().substringBefore('#') == target }.getOrDefault(false)
	}.takeIf { it >= 0 }
}

private fun normalizeEpubEntry(value: String): String =
	EpubHtmlCompiler.decodeUriPart(value.trimStart('/')).replace('\\', '/')
