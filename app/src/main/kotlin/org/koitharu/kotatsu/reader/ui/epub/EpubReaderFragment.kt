package org.koitharu.kotatsu.reader.ui.epub

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.Html
import android.text.Layout
import android.text.NoCopySpan
import android.text.Spannable
import android.text.SpannableString
import android.text.Spanned
import android.text.SpannedString
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.AbsoluteSizeSpan
import android.text.style.AlignmentSpan
import android.text.style.BackgroundColorSpan
import android.text.style.CharacterStyle
import android.text.style.ForegroundColorSpan
import android.text.style.LineBackgroundSpan
import android.text.style.LineHeightSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UpdateAppearance
import android.text.style.URLSpan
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
import androidx.core.text.HtmlCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnNextLayout
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import coil3.ImageLoader
import coil3.request.ImageRequest
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.jsoup.Jsoup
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
import java.util.zip.ZipFile
import javax.inject.Inject
import kotlin.math.ceil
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
	private var publisherHtmlView: PublisherHtmlView? = null
	private val htmlTextMaps = android.util.LruCache<Int, PublisherNativeTextMap>(7)
	private var htmlNavigationVersion = Long.MIN_VALUE
	private var htmlNavigationPending = false
	private var htmlLoadingChapter = -1
	private var htmlProgressJob: Job? = null
	private var htmlSwitchJob: Job? = null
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
	private var highlights: List<Bookmark> = emptyList()
	private var highlightsJob: Job? = null
	private var highlightMangaId = 0L
	private var cachedCustomTypeface: Typeface? = null
	private var cachedCustomTypefaceStamp = Long.MIN_VALUE
	private var ttsHighlightHost: TextView? = null
	private var isTtsPickMode = false
	private val ttsHighlightSpan = HighlightColorSpan(0)

	private val rebuildRunnable = Runnable {
		val locator = reflowLocator
		reflowLocator = null
		if (chapters.isNotEmpty()) refreshReader(locator ?: currentLocator())
	}

	override fun onCreateViewBinding(inflater: LayoutInflater, container: ViewGroup?) =
		FragmentReaderEpubBinding.inflate(inflater, container, false)

	override fun onViewBindingCreated(binding: FragmentReaderEpubBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		binding.root.post(::updateTopClearances)
		settings.observeAsFlow(AppSettings.KEY_EPUB_HTML_RENDERER) { isEpubHtmlRendererEnabled }
			.observe(viewLifecycleOwner) { if (chapters.isNotEmpty()) renderMode(currentLocator()) }
		settings.observeAsFlow(AppSettings.KEY_EPUB_HIDE_TABLE_OF_CONTENTS) { isEpubHideTableOfContentsEnabled }
			.observe(viewLifecycleOwner) {
				val web = publisherHtmlView ?: return@observe
				if (chapters.none { it.isTableOfContents }) return@observe
				val locator = currentLocator()
				val position = web.precisePosition()
				destroyHtmlView()
				renderMode(locator, htmlPosition = position)
			}
		viewLifecycleOwner.lifecycleScope.launch {
			settings.observeChanges().collect { key ->
				val bookId = viewModel.getMangaOrNull()?.id ?: return@collect
				if (key == null || key == AppSettings.KEY_EPUB_BOOK_CHAPTER_TITLE + bookId ||
					key == AppSettings.KEY_EPUB_BOOK_SCENE_BREAK + bookId) {
					if (publisherHtmlView != null) updateHtmlStyle()
					else if (chapters.isNotEmpty()) refreshReader(currentLocator())
				}
			}
		}
		settings.observeAsFlow(AppSettings.KEY_EPUB_HIDE_CHAPTER_COMMENTS) { isEpubHideChapterCommentsEnabled }
			.observe(viewLifecycleOwner) { updateHtmlStyle() }
		viewModel.isHighlightPicking.observe(viewLifecycleOwner) { if (it) useNativeForTextTools() }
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
			.observe(viewLifecycleOwner) { if (settings.epubTheme == EPUB_THEME_CUSTOM) { refreshHighlightColors(); updateHtmlStyle() } }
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
			.observe(viewLifecycleOwner) { verticalView?.invalidate(); updateHtmlStyle() }
		tts.position.observe(viewLifecycleOwner) { onTtsPositionChanged(it) }
		tts.chapterFinished.observe(viewLifecycleOwner) { onTtsChapterFinished(it) }
	}

	/** Starts speaking the current chapter from wherever the reader is right now. */
	fun startTts() {
		useNativeForTextTools()
		val locator = currentLocator().clamped()
		startTtsAt(locator.chapter, locator.offset)
	}

	/** While the TTS panel is open, a tap picks the paragraph to read from. */
	fun setTtsPickMode(value: Boolean) {
		if (value) useNativeForTextTools()
		isTtsPickMode = value
	}

	private fun startTtsAt(chapter: Int, offset: Int) {
		loadChapterForTts(chapter) { text ->
			tts.setChapter(chapter, text)
			tts.play(paragraphStart(text, offset))
		}
	}

	private fun startTtsAtTap(textView: TextView, event: MotionEvent) {
		val location = textView.tag as? TextLocation ?: return
		val offset = offsetAt(textView, event) ?: return
		startTtsAt(location.chapter, location.baseOffset + offset)
	}

	private fun onTtsChapterFinished(chapter: Int) {
		val next = chapter + 1
		if (next > chapters.lastIndex) {
			return
		}
		loadChapterForTts(next) { text ->
			goTo(Locator(next, 0), smooth = true)
			tts.setChapter(next, text)
			tts.play(0)
		}
	}

	private fun loadChapterForTts(index: Int, onLoaded: (String) -> Unit) {
		if (chapters.getOrNull(index) == null) {
			return
		}
		viewLifecycleOwner.lifecycleScope.launch {
			val text = withContext(Dispatchers.Default) {
				ensureChapterLoaded(index)
				chapters.getOrNull(index)?.content?.toString()
			}
			if (!text.isNullOrEmpty()) onLoaded(text)
		}
	}

	private fun onTtsPositionChanged(position: ReaderTts.Position?) {
		(ttsHighlightHost?.text as? Spannable)?.removeSpan(ttsHighlightSpan)
		ttsHighlightHost = null
		if (position == null) {
			return
		}
		if (bringTtsPositionIntoView(position)) {
			applyTtsHighlight(position)
		} else {
			// The page it lives on still has to be bound and laid out before it can be painted on.
			viewBinding?.root?.post { applyTtsHighlight(position) }
		}
	}

	/**
	 * Puts the spoken sentence on screen. Returns false when that needed a page turn or a jump, so
	 * the caller knows the target view does not exist yet.
	 */
	private fun bringTtsPositionIntoView(position: ReaderTts.Position): Boolean {
		val pager = pagerView ?: return true
		val target = pages.indexOfFirst {
			it.chapter == position.chapter && position.start in it.start until it.end
		}
		if (target < 0) {
			// Outside the loaded page window - the locator jump rebuilds it around the sentence.
			goTo(Locator(position.chapter, position.start), smooth = true)
			return false
		}
		if (target == pager.currentItem) {
			return true
		}
		pager.setCurrentItem(target, isAnimationEnabled())
		return false
	}

	private fun applyTtsHighlight(position: ReaderTts.Position) {
		ttsHighlightSpan.color = highlightColor
		val host = textViewAt(position.chapter, position.start) ?: return
		val location = host.tag as? TextLocation ?: return
		val spannable = host.text as? Spannable ?: return
		val start = (position.start - location.baseOffset).coerceIn(0, spannable.length)
		val end = (position.end - location.baseOffset).coerceIn(start, spannable.length)
		if (start != end) {
			spannable.setSpan(ttsHighlightSpan, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			ttsHighlightHost = host
		}
		followTtsLine(host, start)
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
		val recycler = verticalView ?: return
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

	/** Rounds a tapped offset down to the start of its paragraph, which is what a tap means here. */
	private fun paragraphStart(text: String, offset: Int): Int {
		val at = offset.coerceIn(0, text.length - 1)
		return text.lastIndexOf('\n', at).let { if (it < 0) 0 else it + 1 }
	}

	override fun onDestroyView() {
		viewModel.saveCurrentState(getCurrentState())
		destroyHtmlView()
		ttsHighlightHost = null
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
		htmlTextMaps.evictAll()
		super.onDestroyView()
	}

	override fun onCreateAdapter(): BaseReaderAdapter<*>? = null

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val density = resources.displayMetrics.density
		val scrollClearance = activity?.findViewById<View>(R.id.infoBar)?.height
			?.takeIf { it > 0 }
			?: (SCROLL_INFO_BAR_HEIGHT_DP * density).toInt()
		updateScrollTopClearance(scrollClearance)
		v.updatePadding(0, 0, 0, 0)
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
		publisherHtmlView?.let { web ->
			(web.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
				params.topMargin = height
				web.layoutParams = params
			}
		}
		recycler?.setPadding(0, height, 0, 0)
		if (first != null && childTop != null) {
			manager.scrollToPositionWithOffset(first, childTop - height)
		}
	}

	override suspend fun onPagesChanged(pages: List<ReaderPage>, pendingState: ReaderState?) {
		val manga = viewModel.getMangaOrNull() ?: return
		val navigationVersion = viewModel.epubNavigationVersion
		val htmlActive = publisherHtmlView != null
		// Content refreshes are not navigation. EPUB has no BaseReaderAdapter, so
		// BaseReaderFragment can otherwise replay its old pending chapter on resume.
		if (htmlActive && htmlNavigationVersion == navigationVersion) return
		if (htmlActive && pages.isEmpty()) return
		val state = (if (htmlActive) viewModel.epubNavigationTarget ?: viewModel.getCurrentState()
			else if (settings.isEpubHtmlRendererEnabled) viewModel.getCurrentState() ?: pendingState
			else pendingState ?: viewModel.getCurrentState()) ?: return
		observeHighlights(manga)
		val mangaChapters = manga.chapters.orEmpty()
		if (mangaChapters.isEmpty()) return
		// A local book opens straight from disk, but a novel chapter is a network fetch — the indicator
		// covers the gap. `finally` also clears it on the early returns below.
		setChapterLoading(true)
		val startup = android.os.SystemClock.elapsedRealtime()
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
			val html = wantsHtml()
			if (html) android.util.Log.d("HtmlReaderStartup", "book preparation: ${android.os.SystemClock.elapsedRealtime() - startup} ms")
			withContext(Dispatchers.IO) {
				if (html) ensureHtmlTextLength(chapter) else ensureChaptersLoaded(chapter.preloadRange())
			}
			if (html) android.util.Log.d("HtmlReaderStartup", "book and native text map ready: ${android.os.SystemClock.elapsedRealtime() - startup} ms")
			if (wantsHtml() && navigationVersion != viewModel.epubNavigationVersion) return
			if (wantsHtml()) {
				htmlNavigationVersion = navigationVersion
				htmlNavigationPending = true
			}
			val offset = ReaderState.decodeEpubOffset(state.scroll)
				?: (locatorLength(chapter).toLong() * state.scroll.coerceIn(0, 1000) / 1000).toInt()
			if (html) android.util.Log.d("HtmlReaderStartup", "resume chapter=${state.chapterId} page=${state.page} scroll=${state.scroll} nativeOffset=$offset")
			renderMode(
				Locator(chapter, offset),
				state.page.takeIf { isPagedMode },
				centered = state.page == ReaderState.EPUB_PAGE_CENTERED,
				htmlPosition = if (wantsHtml()) htmlRestorePosition(Locator(chapter, offset),
					state.page.takeIf { isPagedMode && it >= 0 }, ReaderState.decodeEpubOffset(state.scroll) != null)
					.let { position -> if (state.scroll >= 0) position.copy(fraction = state.scroll.coerceIn(0, 1000) / 1000.0) else position } else null,
			)
		} finally {
			if (publisherHtmlView?.hasStablePosition != false) setChapterLoading(false)
		}
	}

	private fun setChapterLoading(value: Boolean) {
		viewBinding?.loadingIndicator?.isVisible = value
	}

	private fun observeHighlights(manga: Manga) {
		if (highlightMangaId == manga.id) return
		highlightMangaId = manga.id
		highlightsJob?.cancel()
		highlightsJob = viewLifecycleOwner.lifecycleScope.launch {
			bookmarksRepository.observeBookmarks(manga).collect { bookmarks ->
				highlights = bookmarks.filter { it.epubHighlight != null }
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
		val tocEntries = archives.mapValues { (_, zip) -> PublisherTocPages.entries(zip) }
		items.forEach { chapter ->
			val uri = chapter.url.toUri()
			if (uri.isZipUri()) {
				chapter.isTableOfContents = uri.fragment.orEmpty().trimStart('/') in
					(tocEntries[File(uri.schemeSpecificPart)] ?: emptySet())
			}
		}
		val repository = if (manga.source.isNovelSource) {
			mangaRepositoryFactory.create(manga.source)
		} else {
			null
		}
		return PreparedBook(items, HybridContentSource(archives, repository, source))
	}

	private fun ensureChaptersLoaded(range: IntRange) {
		range.forEach(::ensureChapterLoaded)
	}

	private fun ensureChapterLoaded(index: Int) {
		val chapter = chapters.getOrNull(index) ?: return
		if (chapter.content != null) return
		synchronized(chapter) {
			if (chapter.content != null) return
			// Leave content null on failure so the next bind retries. Caching a blank chapter would
			// permanently blank it, for a remote source where one flaky request is expected and for a
			// download whose archive was momentarily unreadable alike.
			val source = chapterContent ?: return
			val result = runCatching { source.loadHtml(chapter.url) }
			val raw = result.getOrNull()
			if (raw.isNullOrBlank()) {
				chapter.error = result.exceptionOrNull()
				chapter.failedAttempts++
				return
			}
			chapter.error = null
			chapter.content = parseChapter(chapter, raw)
			chapter.htmlTextLength = chapter.content?.length
		}
	}

	// Parse the exact native text without decoding images; only nearby chapter
	// mappings are retained. This is done on IO, not during scrolling or layout.
	private fun ensureHtmlTextLength(index: Int) {
		val chapter = chapters.getOrNull(index) ?: return
		if (htmlTextMaps.get(index) != null) return
		synchronized(chapter) {
			if (htmlTextMaps.get(index) != null) return
			val source = chapterContent ?: return
			val map = runCatching {
				PublisherNativeTextMap(chapter.content ?: parseChapter(chapter, source.loadHtml(chapter.url), loadImages = false))
			}.getOrNull() ?: return
			chapter.htmlTextLength = map.length
			// A cancelled old book load cannot populate a new book's cache.
			if (chapters.getOrNull(index) === chapter) htmlTextMaps.put(index, map)
		}
	}

	private fun locatorLength(index: Int): Int {
		val chapter = chapters[index]
		return if (publisherHtmlView != null || wantsHtml()) {
			chapter.content?.length ?: chapter.htmlTextLength ?: chapter.text.length
		} else chapter.text.length
	}

	private fun parseChapter(chapter: NativeChapter, raw: String, loadImages: Boolean = true): Spanned {
		val document = Jsoup.parse(raw)
		document.select("script,style,noscript").remove()
		document.select("svg").forEach { svg ->
			val image = svg.selectFirst("image") ?: return@forEach
			val source = image.attr("href").ifBlank { image.attr("xlink:href") }
			if (source.isNotBlank()) svg.replaceWith(image.clone().tagName("img").attr("src", source))
		}
		val parsed = HtmlCompat.fromHtml(
			document.body().html(),
			HtmlCompat.FROM_HTML_MODE_LEGACY,
			if (loadImages) Html.ImageGetter { source -> loadEpubImage(chapter, source) } else null,
			null,
		).trimmed().withPlainSpaces()
		return SpannedString(parsed).takeIf { it.isNotEmpty() } ?: EMPTY_CHAPTER_TEXT
	}

	/**
	 * Justified text overflowed its line whenever the line held a no-break space (`&nbsp;`, all over
	 * web novels): Android's justifier budgets the extra width for plain spaces only, but the text
	 * engine then widens no-break spaces too, pushing the last letters past the edge. Same length, so
	 * offsets (highlights, progress, TTS) are untouched.
	 */
	private fun CharSequence.withPlainSpaces(): Spanned {
		val plain = SpannableString(toString().replace(' ', ' '))
		if (this is Spanned) TextUtils.copySpansFrom(this, 0, length, null, plain, 0)
		return plain
	}

	private fun loadEpubImage(chapter: NativeChapter, source: String): Drawable? = runCatching {
		// ByteArray for an embedded epub resource, absolute url for a remote one - coil takes either.
		val data = chapterContent?.imageData(chapter.url, source) ?: return null
		val drawable = (data as? ByteArray)
			?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
			?.let { BitmapDrawable(resources, it) }
			?: runBlocking {
				// Tag the request with the source so it goes out with that source's headers/client:
				// illustrations on Referer-checking hosts 403 on a bare request.
				imageLoader.execute(
					ImageRequest.Builder(requireContext())
						.data(data)
						.mangaSourceExtra(viewModel.getMangaOrNull()?.source)
						.build(),
				).getDrawableOrThrow()
			}
		val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: return null
		val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: return null
		val metrics = resources.displayMetrics
		val maxWidth = (metrics.widthPixels - 2 * effectiveHorizontalPadding * metrics.density).toInt().coerceAtLeast(1)
		val maxHeight = (metrics.heightPixels * MAX_IMAGE_HEIGHT_FRACTION).toInt().coerceAtLeast(1)
		val scale = minOf(1f, maxWidth / width.toFloat(), maxHeight / height.toFloat())
		drawable.setBounds(0, 0, (width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1))
		drawable
	}.getOrNull()

	private fun Spanned.trimmed(): CharSequence {
		var start = 0
		var end = length
		while (start < end && this[start].isWhitespace()) start++
		while (end > start && this[end - 1].isWhitespace()) end--
		return subSequence(start, end)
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
			viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
				try {
					ensureChapterLoaded(index)
					// A failed load stays blank and the rebind below retries it at once; pace that so a
					// dead connection doesn't become a tight request loop.
					if (chapters.getOrNull(index)?.content == null) delay(LOAD_RETRY_DELAY_MS)
				} finally {
					withContext(Dispatchers.Main) {
						loadingChapters.remove(index)
						verticalView?.adapter?.notifyItemChanged(index)
					}
				}
			}
		}
	}

	private fun scheduleReflow() {
		if (publisherHtmlView != null) { updateHtmlStyle(); return }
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
		if (publisherHtmlView != null) { updateHtmlStyle(); return }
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
		if (publisherHtmlView != null) { updateHtmlStyle(); return }
		fun update(recycler: RecyclerView?) {
			if (recycler != null) for (index in 0 until recycler.childCount) {
				(recycler.getChildAt(index) as? TextView)?.let(::applyTextAlignment)
			}
		}
		update(verticalView)
		update(pagerView?.getChildAt(0) as? RecyclerView)
	}

	private fun switchReadingMode() {
		if (publisherHtmlView != null) { updateHtmlStyle(); return }
		if (chapters.isEmpty()) return
		val locator = currentLocator()
		viewBinding?.root?.removeCallbacks(rebuildRunnable)
		reflowLocator = null
		paginationKey = null
		refreshReader(locator)
	}

	private fun refreshReader(locator: Locator) {
		if (wantsHtml() || publisherHtmlView != null) { renderMode(locator); return }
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

	/** [centered] only affects scroll mode: a page in paged mode is fixed, so it just lands on it. */
	private fun renderMode(locator: Locator, pageInChapter: Int? = null, centered: Boolean = false,
		htmlPosition: PublisherReadingPosition? = null) {
		val container = viewBinding?.readerContainer ?: return
		if (container.width == 0 || container.height == 0) {
			val version = viewModel.epubNavigationVersion
			container.post { if (viewBinding?.readerContainer === container && version == viewModel.epubNavigationVersion)
				renderMode(locator, pageInChapter, centered, htmlPosition) }
			return
		}
		if (wantsHtml()) {
			renderHtml(container, locator.clamped(), htmlPosition)
			return
		}
		if (publisherHtmlView != null) {
			if (chapters.getOrNull(locator.chapter)?.content == null && htmlSwitchJob?.isActive != true) {
				val oldView = publisherHtmlView
				htmlSwitchJob = viewLifecycleOwner.lifecycleScope.launch {
					withContext(Dispatchers.IO) { ensureChapterLoaded(locator.chapter) }
					htmlSwitchJob = null
					if (!wantsHtml() && publisherHtmlView === oldView) {
						destroyHtmlView()
						renderMode(locator, pageInChapter, centered)
					}
				}
				return
			}
			if (htmlSwitchJob?.isActive == true) return
			destroyHtmlView()
			verticalView = null
			pagerView = null
			paginationKey = null
			pageRange = null
		}
		val alreadyThere = currentLocator() == locator.clamped()
		lastLocator = locator.clamped()
		if (!isPagedMode && verticalView != null) {
			// re-emissions of the same state must not re-snap the scroll position
			if (!alreadyThere) goTo(lastLocator, centered = centered)
			return
		}
		if (isPagedMode && pagerView != null && pages.any {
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
			renderVertical(container, lastLocator, centered)
		}
	}

	private fun renderVertical(container: FrameLayout, locator: Locator, centered: Boolean) {
		viewBinding?.readerContainer?.isVerticalReadingMode = true
		chapterDividerPaint.color = foregroundColor
		val recycler = RecyclerView(requireContext()).apply {
			layoutParams = FrameLayout.LayoutParams(-1, -1)
			layoutManager = object : LinearLayoutManager(context) {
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
		positionVertical(locator, centered)
	}

	private fun renderPaged(container: FrameLayout, locator: Locator, pageInChapter: Int? = null) {
		val generation = ++renderGeneration
		val key = "${container.width}:${container.height}:$effectiveFontSize:${readerTypeface.hashCode()}:" +
			"${settings.epubCustomFontRevision}:" +
			"$effectiveLineHeight:$effectiveParagraphSpacing:$effectiveHorizontalPadding:$effectiveVerticalPadding:" +
			"$effectiveTextAlign:${settings.epubReadingMode}:${settings.isEpubRtl}:${settings.isEpubPublisherStyleEnabled}:" +
			"${settings.isEpubBionicReadingEnabled}:${nativeChapterTitlesEnabled}:${nativeSceneBreaksEnabled}"
		container.setBackgroundColor(backgroundColor)
		if (pages.isNotEmpty() && paginationKey == key && pageRange?.contains(locator.chapter) == true) {
			renderPagedReady(container, locator, pageInChapter)
			return
		}
		val range = (locator.chapter - PAGE_LOOKAHEAD).coerceAtLeast(0)..
			(locator.chapter + PAGE_LOOKAHEAD).coerceAtMost(chapters.lastIndex)
		viewLifecycleOwner.lifecycleScope.launch {
			// Load on IO before laying out on Default: remote text sources fetch here, and a network
			// call must never run on a CPU dispatcher.
			withContext(Dispatchers.IO) { ensureChaptersLoaded(range) }
			val newPages = withContext(Dispatchers.Default) { paginate(container.width, container.height, range) }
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
		extendingPages = true
		viewLifecycleOwner.lifecycleScope.launch {
			withContext(Dispatchers.IO) { ensureChaptersLoaded(target..target) }
			val added = withContext(Dispatchers.Default) { paginate(pager.width, pager.height, target..target) }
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

	private fun paginate(viewWidth: Int, viewHeight: Int, range: IntRange): List<NativePage> {
		// Callers load [range] on IO first - see renderPaged/extendPageWindow.
		val density = resources.displayMetrics.density
		val horizontal = (effectiveHorizontalPadding * density).toInt().coerceAtLeast(1)
		val verticalTop = verticalTopPaddingPx
		val verticalBottom = verticalBottomPaddingPx
		val width = (viewWidth - horizontal * 2).coerceAtLeast(1)
		val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
			color = foregroundColor
			textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, resources.displayMetrics) *
				effectiveFontSize / 100f
			typeface = readerTypeface
		}
		// A page fragment gets its own font padding when rendered. Reserving one line prevents the
		// final baseline from being clipped when the vertical margins leave a tight viewport.
		val bottomSafety = ceil(paint.fontSpacing * effectiveLineHeight / 100f).toInt()
		val height = (viewHeight - verticalTop - verticalBottom - bottomSafety).coerceAtLeast(1)
		val result = ArrayList<NativePage>()
		range.forEach { chapterIndex ->
			val chapterText = styledChapterText(chapterIndex)
			val headingHeight = nativeHeading(chapterIndex, paint, width)?.height ?: 0
			val layout = StaticLayout.Builder.obtain(chapterText, 0, chapterText.length, paint, width)
				.setAlignment(textAlignment)
				.setTextDirection(if (isRtlPagedMode) TextDirectionHeuristics.RTL else TextDirectionHeuristics.FIRSTSTRONG_LTR)
				.setIncludePad(true)
				.setLineSpacing(0f, effectiveLineHeight / 100f)
				.apply {
					if (effectiveTextAlign == "justify") {
						enableInterWordJustificationCompat()
					}
				}.build()
			var start = 0
			while (start < chapterText.length) {
				val firstLine = layout.getLineForOffset(start)
				// Only the first page reserves space for the separate chapter heading.
				val bodyHeight = if (start == 0) (height - headingHeight).coerceAtLeast(1) else height
				val bottom = (layout.getLineTop(firstLine) + bodyHeight).coerceAtMost(layout.height)
				val lastLine = layout.getLineForVertical((bottom - 1).coerceAtLeast(0))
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
		applyTextStyle(this, paged)
		setTextIsSelectable(true)
		setTag(R.id.tag_epub_selectable_text, true)
		customSelectionActionModeCallback = TextSelectionCallback(this)
		installHighlightTapHandler(this)
	}

	private val nativeChapterTitlesEnabled get() =
		viewModel.getMangaOrNull()?.id?.let(settings::isEpubChapterTitleEnabled) == true
	private val nativeSceneBreaksEnabled get() =
		viewModel.getMangaOrNull()?.id?.let(settings::isEpubSceneBreakEnabled) == true

	private fun nativeContentWidth(): Int {
		val padding = (effectiveHorizontalPadding * resources.displayMetrics.density).toInt()
		val width = viewBinding?.readerContainer?.width?.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
		return (width - 2 * padding).coerceAtLeast(1)
	}

	private fun nativeHeading(chapterIndex: Int, paint: TextPaint, width: Int): NativeChapterHeading? {
		if (!nativeChapterTitlesEnabled) return null
		val chapter = chapters[chapterIndex]
		val title = NativeReadingEnhancements.missingTitle(chapter.title, chapter.text, chapter.isTableOfContents)
			?: return null
		return NativeChapterHeading(title, paint, width)
	}

	private fun bindNativeHeading(textView: TextView, chapterIndex: Int, firstPage: Boolean) {
		val heading = if (firstPage) nativeHeading(chapterIndex, textView.paint, nativeContentWidth()) else null
		(textView as? EpubSelectableTextView)?.setChapterHeading(heading)
	}

	private fun styledChapterText(chapterIndex: Int): Spanned {
		val chapter = chapters[chapterIndex]
		val text = SpannableString(chapter.text)
		text.getSpans(0, text.length, ForegroundColorSpan::class.java).forEach(text::removeSpan)
		text.getSpans(0, text.length, BackgroundColorSpan::class.java).forEach(text::removeSpan)
		if (!settings.isEpubPublisherStyleEnabled) {
			text.getSpans(0, text.length, AlignmentSpan::class.java).forEach(text::removeSpan)
			text.getSpans(0, text.length, AbsoluteSizeSpan::class.java).forEach(text::removeSpan)
			text.getSpans(0, text.length, RelativeSizeSpan::class.java).forEach(text::removeSpan)
			text.getSpans(0, text.length, TypefaceSpan::class.java).forEach(text::removeSpan)
		}
		applyParagraphSpacing(text)
		if (settings.isEpubBionicReadingEnabled) applyBionicReading(text)
		if (nativeSceneBreaksEnabled) {
			for (range in NativeReadingEnhancements.sceneBreaks(text)) {
				val end = range.last + 1
				text.setSpan(NativeSceneMarkerSpan(), range.first, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
				text.setSpan(NativeSceneLineSpan(resources.displayMetrics.density), range.first, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			}
		}
		highlights.forEach { bookmark ->
			if (bookmark.chapterId != chapter.id) return@forEach
			val highlight = bookmark.epubHighlight ?: return@forEach
			val start = highlight.start.coerceIn(0, text.length)
			val end = highlight.end.coerceIn(start, text.length)
			if (start == end) return@forEach
			text.setSpan(HighlightColorSpan(highlightColor), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			text.setSpan(HighlightMarker(bookmark.pageId), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
		}
		return text
	}

	/**
	 * Bionic reading: bold the leading letters of every word so the eye can skim on the word shapes.
	 * The prefix length comes from [bionicPrefixLength], the table text-vide uses at its default
	 * fixation point, so the result matches other readers rather than a guessed percentage.
	 */
	private fun applyBionicReading(text: Spannable) {
		// ponytail: re-derived on every bind, like the paragraph-spacing scan above. Cache the spanned
		// copy on NativeChapter if long chapters ever stutter while scrolling.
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

	private fun applyParagraphSpacing(text: Spannable) {
		val extra = (effectiveParagraphSpacing * resources.displayMetrics.density).toInt()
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
					h.start == selection.start && h.end == selection.end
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
	private fun highlightSentenceAt(textView: TextView, event: MotionEvent) {
		val location = textView.tag as? TextLocation ?: return
		val offset = offsetAt(textView, event) ?: return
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
		val chapterId = chapters.getOrNull(selection.chapter)?.id ?: return null
		return highlights.firstOrNull { bookmark ->
			bookmark.chapterId == chapterId && bookmark.epubHighlight?.let { highlight ->
				selection.start < highlight.end && selection.end > highlight.start
			} == true
		}
	}

	private fun removeHighlight(bookmarkId: Long) {
		viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
			bookmarksRepository.removeBookmarks(setOf(bookmarkId))
		}
	}

	private fun installHighlightTapHandler(textView: TextView) {
		var pressedLink: URLSpan? = null
		val detector = GestureDetector(textView.context, object : GestureDetector.SimpleOnGestureListener() {
			override fun onDown(e: MotionEvent): Boolean = true

			override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
				val marker = findHighlightAt(textView, e) ?: return false
				showRemoveHighlight(marker.bookmarkId)
				return true
			}
		})
		textView.setOnTouchListener { _, event ->
			if (isTtsPickMode) {
				// Swallow the tap so it doesn't also turn the page or toggle the UI; RecyclerView
				// still intercepts drags, so scrolling to find a paragraph keeps working.
				if (event.actionMasked == MotionEvent.ACTION_UP) startTtsAtTap(textView, event)
				return@setOnTouchListener true
			}
			if (viewModel.isHighlightPicking.value) {
				if (event.actionMasked == MotionEvent.ACTION_UP) highlightSentenceAt(textView, event)
				return@setOnTouchListener true
			}
			when (event.actionMasked) {
				MotionEvent.ACTION_DOWN -> {
					pressedLink = findSpanAt(textView, event, URLSpan::class.java)
					if (pressedLink != null) {
						textView.parent?.requestDisallowInterceptTouchEvent(true)
						return@setOnTouchListener true
					}
				}
				MotionEvent.ACTION_UP -> pressedLink?.let { link ->
					pressedLink = null
					textView.parent?.requestDisallowInterceptTouchEvent(false)
					openLink(textView, link.url)
					return@setOnTouchListener true
				}
				MotionEvent.ACTION_CANCEL -> {
					pressedLink = null
					textView.parent?.requestDisallowInterceptTouchEvent(false)
				}
			}
			detector.onTouchEvent(event)
			pressedLink != null
		}
	}

	private fun openLink(textView: TextView, href: String) {
		val location = textView.tag as? TextLocation ?: return
		val current = chapters.getOrNull(location.chapter) ?: return
		val target = resolveChapterLink(current.url, href, chapters.map { it.url })
		if (target != null) {
			goTo(Locator(target, 0), smooth = true)
		} else {
			chapterContent?.resolveExternalLink(current.url, href)?.let(router::openExternalBrowser)
		}
	}

	private fun findHighlightAt(textView: TextView, event: MotionEvent): HighlightMarker? =
		findSpanAt(textView, event, HighlightMarker::class.java)

	private fun <T> findSpanAt(textView: TextView, event: MotionEvent, type: Class<T>): T? {
		val text = textView.text as? Spanned ?: return null
		val offset = offsetAt(textView, event) ?: return null
		return text.getSpans(offset, offset + 1, type).firstOrNull()
	}

	/** Character offset under the touch, in the text of [textView] itself. */
	private fun offsetAt(textView: TextView, event: MotionEvent): Int? {
		val text = textView.text
		if (text.isNullOrEmpty()) return null
		val layout = textView.layout ?: return null
		val x = (event.x - textView.totalPaddingLeft + textView.scrollX).toInt()
		val y = (event.y - textView.totalPaddingTop + textView.scrollY).toInt()
		if (x !in 0..layout.width || y !in 0..layout.height) return null
		val line = layout.getLineForVertical(y)
		return layout.getOffsetForHorizontal(line, x.toFloat()).coerceIn(0, text.length - 1)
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
		publisherHtmlView?.let { web ->
			val index = web.chapter.takeIf { it in chapters.indices } ?: return lastLocator.clamped()
			if (!web.hasStablePosition || htmlNavigationPending) return lastLocator.clamped()
			return Locator(index, htmlOffset(web) ?: ((locatorLength(index) - 1).coerceAtLeast(0) * web.fraction).roundToInt()).clamped()
		}
		// mid-restore the views are not at the target position yet; trust the target instead
		// so idle/pause saves and scheduled reflows never capture a transient page 0
		if (restoring) return lastLocator.clamped()
		pagerView?.let { pager ->
			return pages.getOrNull(pager.currentItem)?.let { Locator(it.chapter, it.start) } ?: lastLocator
		}
		verticalView?.let { recycler ->
			val manager = recycler.layoutManager as? LinearLayoutManager ?: return lastLocator
			val index = manager.findFirstVisibleItemPosition().takeIf { it >= 0 } ?: return lastLocator
			val child = manager.findViewByPosition(index) ?: return Locator(index, 0)
			// A failed chapter's error card has no text to point into: its start is where we are
			if (child !is TextView) return Locator(index, 0)
			val layout = child.layout ?: return lastLocator
			val headingHeight = (child as? EpubSelectableTextView)?.chapterHeadingHeight ?: 0
			val visibleOffset = (recycler.paddingTop - child.top - headingHeight).coerceIn(0, layout.height)
			val charOffset = layout.getLineStart(layout.getLineForVertical(visibleOffset))
			return Locator(index, charOffset).clamped()
		}
		return lastLocator.clamped()
	}

	private fun scheduleProgress() {
		if (restoring || progressScheduled) return
		progressScheduled = true
		viewBinding?.root?.postDelayed({
			progressScheduled = false
			notifyProgress()
		}, PROGRESS_INTERVAL_MS)
	}

	private fun htmlOffset(web: PublisherHtmlView): Int? {
		if (!web.hasStablePosition) return null
		if (web.pageCount > 0 && web.pageIndex == 0) return 0
		val anchor = web.textAnchor()
		if (anchor != null) {
			val offset = htmlTextMaps.get(web.chapter)?.nativeOffset(anchor)
			if (offset != null) return offset
		}
		return if (web.fraction <= 0.0) 0 else null
	}

	private fun htmlReaderState(web: PublisherHtmlView): ReaderState? {
		val chapter = chapters.getOrNull(web.chapter) ?: return null
		if (!web.hasStablePosition || htmlNavigationVersion != viewModel.epubNavigationVersion || htmlNavigationPending) {
			return if (htmlNavigationVersion != viewModel.epubNavigationVersion) viewModel.epubNavigationTarget ?: viewModel.getCurrentState()
			else viewModel.getCurrentState()
		}
		val offset = htmlOffset(web)
		// If the current page is artwork-only or a new map has not arrived yet,
		// preserve the actual chapter/page using the legacy fractional format,
		// rather than claiming a guessed character offset is exact.
		val scroll = offset?.let { ReaderState.encodeEpubOffset(it) } ?: (web.fraction * 1000).roundToInt().coerceIn(0, 1000)
		return ReaderState(chapter.id, web.pageIndex, scroll)
	}

	private fun notifyProgress() {
		if (chapters.isEmpty()) return
		publisherHtmlView?.let { web ->
			if (!web.hasStablePosition || htmlNavigationVersion != viewModel.epubNavigationVersion || htmlNavigationPending) return
			val state = htmlReaderState(web) ?: return
			val offset = ReaderState.decodeEpubOffset(state.scroll)
			val locator = currentLocator().clamped()
			lastLocator = locator
			viewModel.onEpubProgressChanged(state.chapterId, offset ?: locator.offset,
				(web.fraction * 1000).roundToInt(), web.pageIndex, web.pageCount, exactOffset = offset != null, navigationVersion = htmlNavigationVersion)
			return
		}
		val locator = currentLocator().clamped()
		lastLocator = locator
		val chapter = chapters[locator.chapter]
		val chapterPm = (locator.offset.toLong() * 1000 / chapter.text.length.coerceAtLeast(1)).toInt()
		val globalPage = pagerView?.currentItem ?: 0
		val firstChapterPage = if (pagerView != null) pages.indexOfFirst { it.chapter == locator.chapter }.coerceAtLeast(0) else 0
		val page = globalPage - firstChapterPage
		val pageCount = if (pagerView != null) pages.count { it.chapter == locator.chapter } else 0
		viewModel.onEpubProgressChanged(chapter.id, locator.offset, chapterPm, page, pageCount)
	}

	override fun getCurrentState(): ReaderState? {
		if (chapters.isEmpty()) return null
		publisherHtmlView?.let { web ->
			val state = htmlReaderState(web) ?: viewModel.getCurrentState()
			if (state != null) android.util.Log.d("HtmlReaderStartup", "save chapter=${state.chapterId} page=${state.page} scroll=${state.scroll} fraction=${web.fraction}")
			return state
		}
		if (wantsHtml() && verticalView == null && pagerView == null) return viewModel.getCurrentState()
		val locator = currentLocator().clamped()
		val chapter = chapters[locator.chapter]
		val firstChapterPage = pagerView?.let { pages.indexOfFirst { page -> page.chapter == locator.chapter } } ?: 0
		val page = pagerView?.currentItem?.minus(firstChapterPage)?.coerceAtLeast(0) ?: 0
		return ReaderState(
			chapter.id,
			page,
			ReaderState.encodeEpubOffset(locator.offset),
		)
	}

	override fun switchPageBy(delta: Int) {
		publisherHtmlView?.let { it.step(delta); return }
		pagerView?.let {
			it.setCurrentItem((it.currentItem + delta).coerceIn(0, pages.lastIndex), isAnimationEnabled())
			return
		}
		verticalView?.smoothScrollBy(0, (verticalView?.height ?: 0) * 9 / 10 * delta)
	}

	override fun switchPageTo(position: Int, smooth: Boolean) {
		publisherHtmlView?.let { web ->
			val fraction = if (web.pageCount > 0) position.toDouble() / (web.pageCount - 1).coerceAtLeast(1) else position / 1000.0
			web.seek(fraction, smooth && isAnimationEnabled()); return
		}
		pagerView?.let {
			val chapter = pages.getOrNull(it.currentItem)?.chapter ?: return
			val first = pages.indexOfFirst { page -> page.chapter == chapter }.coerceAtLeast(0)
			val count = pages.count { page -> page.chapter == chapter }
			it.setCurrentItem(first + position.coerceIn(0, count - 1), smooth && isAnimationEnabled())
			return
		}
		val chapter = currentLocator().chapter
		val offset = (chapters[chapter].text.length.toLong() * position.coerceIn(0, 1000) / 1000).toInt()
		goTo(Locator(chapter, offset), smooth)
	}

	override fun scrollBy(delta: Int, smooth: Boolean): Boolean {
		publisherHtmlView?.let { return it.scrollPixels(delta) }
		val recycler = verticalView ?: return false
		if (!recycler.canScrollVertically(delta)) return false
		if (smooth) recycler.smoothScrollBy(0, delta) else recycler.scrollBy(0, delta)
		return true
	}

	private fun goTo(locator: Locator, smooth: Boolean = false, centered: Boolean = false) {
		lastLocator = locator.clamped()
		publisherHtmlView?.let { web ->
			val target = lastLocator
			if (htmlTextMaps.get(target.chapter) == null) {
				htmlNavigationPending = true
				val version = viewModel.epubNavigationVersion
				viewLifecycleOwner.lifecycleScope.launch {
					withContext(Dispatchers.IO) { ensureHtmlTextLength(target.chapter) }
					if (publisherHtmlView === web && lastLocator == target && version == viewModel.epubNavigationVersion) {
						htmlNavigationPending = true
						web.open(target.chapter, htmlFraction(target), htmlRestorePosition(target))
					}
				}
			} else {
				htmlNavigationPending = true
				web.open(target.chapter, htmlFraction(target), htmlRestorePosition(target))
			}
			return
		}
		if (pagerView != null) {
			val page = pages.indexOfFirst { it.chapter == lastLocator.chapter && lastLocator.offset in it.start until it.end }
			if (page >= 0) {
				pagerView?.setCurrentItem(page, smooth && isAnimationEnabled())
			} else {
				renderMode(lastLocator)
			}
		} else {
			positionVertical(lastLocator, centered)
		}
	}

	private fun positionVertical(locator: Locator, centered: Boolean = false) {
		val target = locator.clamped()
		val recycler = verticalView ?: return
		val manager = recycler.layoutManager as LinearLayoutManager
		lastLocator = target
		restoring = true
		recycler.doOnNextLayout {
			val textView = manager.findViewByPosition(target.chapter) as? TextView
			val layout = textView?.layout
			if (layout != null) {
				val length = textView.text.length
				val offset = target.offset.coerceIn(0, length)
				val top = layout.getLineTop(layout.getLineForOffset(offset))
				if (centered) {
					// Centre the whole highlight starting here; a highlight taller than the screen keeps its
					// start at the top. Not loaded yet (fresh open race) → centres just its first line.
					val chapterId = chapters.getOrNull(target.chapter)?.id
					val end = highlights.firstNotNullOfOrNull { bookmark ->
						bookmark.epubHighlight?.takeIf { bookmark.chapterId == chapterId && it.start == offset }?.end
					} ?: (offset + 1)
					val bottom = layout.getLineBottom(layout.getLineForOffset((end - 1).coerceIn(offset, length)))
					val viewport = recycler.height - recycler.paddingTop
					val margin = ((viewport - (bottom - top)) / 2).coerceAtLeast(0)
					recycler.scrollBy(0, textView.totalPaddingTop + top - margin)
				} else {
					val headingHeight = (textView as? EpubSelectableTextView)?.chapterHeadingHeight ?: 0
					recycler.scrollBy(0, top + if (top > 0) headingHeight else 0)
				}
			}
			restoring = false
			notifyProgress()
		}
		manager.scrollToPositionWithOffset(target.chapter, 0)
	}

	override fun onZoomIn() {
		viewBinding?.readerContainer?.zoomIn()
	}

	override fun onZoomOut() {
		viewBinding?.readerContainer?.zoomOut()
	}

	private fun wantsHtml() = settings.isEpubHtmlRendererEnabled && chapters.isNotEmpty() &&
		chapters.all { it.url.toUri().isZipUri() && !it.url.toUri().fragment.isNullOrBlank() }

	private fun htmlFraction(locator: Locator): Double =
		locator.offset.toDouble() / (locatorLength(locator.chapter) - 1).coerceAtLeast(1)

	private fun htmlRestorePosition(locator: Locator, pageHint: Int? = null, exact: Boolean = true): PublisherReadingPosition {
		val anchor = if (exact && locator.offset > 0) htmlTextMaps.get(locator.chapter)?.anchorAt(locator.offset) else null
		return PublisherReadingPosition(isPagedMode, "", (pageHint ?: if (locator.offset == 0) 0 else -1).toDouble(),
			anchor?.index ?: -1, 0.0, htmlFraction(locator), anchor?.quote.orEmpty())
	}

	private fun renderHtml(container: FrameLayout, locator: Locator, saved: PublisherReadingPosition? = null) {
		if (publisherHtmlView == null && saved == null && htmlTextMaps.get(locator.chapter) == null) {
			if (htmlSwitchJob?.isActive == true) return
			val version = viewModel.epubNavigationVersion
			htmlSwitchJob = viewLifecycleOwner.lifecycleScope.launch {
				withContext(Dispatchers.IO) { ensureHtmlTextLength(locator.chapter) }
				htmlSwitchJob = null
				if (wantsHtml() && publisherHtmlView == null && version == viewModel.epubNavigationVersion &&
					viewBinding?.readerContainer === container) renderHtml(container, locator, htmlRestorePosition(locator))
			}
			return
		}
		lastLocator = locator
		htmlNavigationVersion = viewModel.epubNavigationVersion
		if (publisherHtmlView == null) {
			val local = chapters.map { chapter ->
				val uri = chapter.url.toUri()
				PublisherHtmlChapter(File(uri.schemeSpecificPart), uri.fragment.orEmpty(),
					if (chapter.isTableOfContents) "" else chapter.title)
			}
			renderGeneration++
			restoring = false
			viewBinding?.root?.removeCallbacks(rebuildRunnable)
			reflowLocator = null
			colorAnimator?.cancel()
			verticalView = null
			pagerView = null
			pages = emptyList()
			paginationKey = null
			pageRange = null
			container.removeAllViews()
			viewBinding?.readerContainer?.isVerticalReadingMode = true
			val web = PublisherHtmlView(requireContext(), local,
				File(requireContext().filesDir, AppSettings.EPUB_CUSTOM_FONT_FILE), ::onHtmlProgress,
				if (settings.isEpubHideTableOfContentsEnabled) chapters.indices.filter { chapters[it].isTableOfContents }.toSet() else emptySet(),
				animatePages = { isAnimationEnabled() })
			publisherHtmlView = web
			container.addView(web, FrameLayout.LayoutParams(-1, -1).apply { topMargin = scrollTopClipPx })
			updateHtmlStyle()
			htmlNavigationPending = true
			web.open(locator.chapter, saved?.fraction ?: htmlFraction(locator), saved ?: htmlRestorePosition(locator))
		} else {
			val web = publisherHtmlView ?: return
			if (saved != null || web.chapter != locator.chapter || currentLocator() != locator) {
				htmlNavigationPending = true
				web.open(locator.chapter, saved?.fraction ?: htmlFraction(locator), saved ?: htmlRestorePosition(locator))
			}
		}
	}

	private fun onHtmlProgress() {
		val web = publisherHtmlView ?: return
		val chapter = chapters.getOrNull(web.chapter) ?: return
		if (!web.hasStablePosition || htmlNavigationVersion != viewModel.epubNavigationVersion) return
		setChapterLoading(false)
		htmlNavigationPending = false
		if (htmlLoadingChapter != web.chapter) {
			htmlProgressJob?.cancel()
			val index = web.chapter
			htmlLoadingChapter = index
			htmlProgressJob = viewLifecycleOwner.lifecycleScope.launch {
				withContext(Dispatchers.IO) { ensureHtmlTextLength(index) }
				if (publisherHtmlView === web && web.chapter == index) notifyProgress()
				// Match the visual prefetch window; only cache text lengths, not decoded images.
				for (neighbour in listOf(index + 1, index - 1, index + 2)) {
					withContext(Dispatchers.IO) { ensureHtmlTextLength(neighbour) }
				}
			}
		}
		// Publish page turns and chapter changes immediately; a delayed UI update
		// must not leave the history tracker on the previous chapter when closing.
		if (web.pageCount > 0 || viewModel.getCurrentState()?.chapterId != chapter.id) notifyProgress()
		else if (htmlTextMaps.get(web.chapter) != null) scheduleProgress()
	}

	private fun destroyHtmlView() {
		htmlSwitchJob?.cancel()
		htmlSwitchJob = null
		htmlProgressJob?.cancel()
		htmlProgressJob = null
		htmlLoadingChapter = -1
		htmlNavigationPending = false
		htmlNavigationVersion = Long.MIN_VALUE
		val web = publisherHtmlView
		publisherHtmlView = null
		web?.dispose()
	}

	private fun useNativeForTextTools() {
		if (publisherHtmlView == null) return
		val locator = currentLocator()
		settings.isEpubHtmlRendererEnabled = false
		renderMode(locator)
	}

	private fun updateHtmlStyle() {
		val web = publisherHtmlView ?: return
		val bg = "#%06X".format(backgroundColor and 0xFFFFFF)
		val fg = "#%06X".format(foregroundColor and 0xFFFFFF)
		val highlight = "#%06X".format(highlightColor and 0xFFFFFF)
		val dark = ColorUtils.calculateLuminance(backgroundColor) < .5
		val margin = settings.epubHorizontalPadding.coerceIn(0, 64)
		val vertical = (settings.epubVerticalPadding.coerceIn(0, 112) / 2)
		val publisher = settings.isEpubPublisherStyleEnabled
		val bookId = viewModel.getMangaOrNull()?.id
		val showChapterTitles = bookId?.let(settings::isEpubChapterTitleEnabled) == true
		val formatSceneBreaks = bookId?.let(settings::isEpubSceneBreakEnabled) == true
		val font = when (settings.epubFontFamily) {
			EPUB_FONT_CUSTOM -> "DropSauceCustom, serif"
			"sans-serif" -> "sans-serif"
			"monospace" -> "monospace"
			else -> "serif"
		}
		val align = when (effectiveTextAlign) {
			"justify", "center", "right", "left", "start", "end" -> effectiveTextAlign
			else -> "start"
		}
		val css = buildString {
			append("html{background-color:$bg!important;color:$fg!important;color-scheme:" + (if (dark) "dark}" else "light}"))
			append("body{background-color:$bg!important;color:$fg!important;}")
			append("::selection{background:$highlight;color:$fg}")
			if (settings.isEpubHideChapterCommentsEnabled) append(PUBLISHER_HIDE_COMMENT_FOOTER_CSS)
			// Publisher dimensions must never make artwork wider or taller than the reading viewport.
			append("body :is(img,svg,video,canvas){max-width:100%!important;max-width:min(100%,calc(100vw - 8px))!important;max-height:calc(100vh - 32px)!important;height:auto!important;object-fit:contain!important;box-sizing:border-box!important;}")
			append("body :is(figure,picture){max-width:100%!important;box-sizing:border-box!important;}")
			if (dark || settings.epubTheme == EPUB_THEME_CUSTOM) {
				append("body :is(p,div,span,section,article,blockquote,li,td,th,h1,h2,h3,h4,h5,h6,em,strong,a){color:$fg!important;background-color:transparent!important;}")
				append("body a{text-decoration:underline!important;}")
			}
			if (!publisher) {
				append("@font-face{font-family:DropSauceCustom;src:url('/" + PublisherHtmlResources.CUSTOM_FONT_PATH + "?v=" + settings.epubCustomFontRevision + "')}")
				append("body{font-family:$font!important;font-size:" + (16f * settings.epubFontSize / 100f) + "px!important;line-height:" + (settings.epubLineHeight / 100f) + "!important;}")
				append("body :is(p,div,span,li,blockquote,td,th){font-family:$font!important;line-height:" + (settings.epubLineHeight / 100f) + "!important;}")
				append("body p{font-size:1em!important;text-align:$align!important;margin-block-end:" + settings.epubParagraphSpacing.coerceAtLeast(-16) + "px!important;}")
			}
			if (isPagedMode) {
				// Use a compact, symmetric margin scale in HTML pagination. The WebView
				// already excludes the persistent info bar, so don't reserve it again.
				val pageVertical = (vertical / 3).coerceIn(0, 18)
				append("html{overflow-x:auto!important;overflow-y:hidden!important;direction:ltr!important;margin:0!important;padding:0!important;overscroll-behavior:none!important;scroll-behavior:auto!important;touch-action:none!important;}")
				append("body{display:block!important;box-sizing:border-box!important;direction:ltr!important;margin:0!important;padding:" + pageVertical + "px " + margin + "px!important;height:var(--dropsauce-page-height,100vh)!important;min-height:0!important;max-height:none!important;width:var(--dropsauce-page-width,100vw)!important;min-width:0!important;max-width:none!important;column-count:1!important;column-width:auto!important;column-gap:" + (margin * 2) + "px!important;column-fill:auto!important;overflow:visible!important;overscroll-behavior:none!important;touch-action:none!important;}")
				append("body p{orphans:2;widows:2;}")
				if (!publisher) append("body :is(p,div,section,article){break-inside:auto!important;orphans:1!important;widows:1!important;}")
				append("body :is(img,svg,video,canvas){max-width:100%!important;max-width:min(100%,calc(var(--dropsauce-page-width,100vw) - 8px))!important;max-height:calc(var(--dropsauce-page-height,100vh) - " + (pageVertical * 2 + 8) + "px)!important;break-inside:avoid;}")
				append("body :is(table,figure){max-width:100%!important;break-inside:avoid;}")
			} else if (!publisher) {
				append("body{box-sizing:border-box!important;margin:0!important;padding:" + vertical + "px " + margin + "px!important;}")
			}
			if (isRtlPagedMode) append("body :is(p,li,blockquote,h1,h2,h3,h4,h5,h6){direction:rtl;}")
			if (!isPagedMode && settings.isEpubChapterDividerEnabled) append("body{border-bottom:1px solid $fg;}")
			append(if (showChapterTitles) PUBLISHER_CHAPTER_HEADING_SHOWN_CSS else PUBLISHER_CHAPTER_HEADING_HIDDEN_CSS)
			if (formatSceneBreaks) append(PUBLISHER_SCENE_BREAK_CSS)
		}
		viewBinding?.root?.setBackgroundColor(backgroundColor)
		viewBinding?.readerContainer?.setBackgroundColor(backgroundColor)
		web.configure(css, backgroundColor, isPagedMode, isRtlPagedMode, settings.isEpubBionicReadingEnabled)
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
					bindNativeHeading(holder.text, position, true)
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
			applyTextStyle(holder.text, true)
			bindNativeHeading(holder.text, page.chapter, page.start == 0)
			holder.text.tag = TextLocation(page.chapter, visibleStart)
			holder.text.text = chapterText.subSequence(visibleStart, page.end)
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
				withContext(Dispatchers.IO) { ensureChapterLoaded(index) }
			} finally {
				setChapterLoading(false)
			}
			if (isPagedMode) {
				// The chapter was laid out as a single error page; paginate its real text now
				refreshReader(Locator(index, 0))
			} else {
				verticalView?.adapter?.notifyItemChanged(index)
			}
		}
	}
	private class HighlightColorSpan(var color: Int) : CharacterStyle(), UpdateAppearance {
		override fun updateDrawState(tp: TextPaint) {
			tp.bgColor = color
		}
	}

	private class EpubSelectableTextView(context: Context) : AppCompatTextView(
		ContextThemeWrapper(context, R.style.ThemeOverlay_Kotatsu_EpubSelectableText),
	) {
		private var chapterHeading: NativeChapterHeading? = null
		val chapterHeadingHeight: Int get() = chapterHeading?.height ?: 0

		// Called immediately after applyTextStyle resets the normal padding on every bind.
		fun setChapterHeading(heading: NativeChapterHeading?) {
			chapterHeading = heading
			setPadding(paddingLeft, paddingTop + chapterHeadingHeight, paddingRight, paddingBottom)
			invalidate()
		}

		private val selectionBackgroundColor = highlightColor
		private var selectionBackgroundSpan: SelectionBackgroundSpan? = null
		private var suppressDoubleTap = false
		private var justifiedSource: Layout? = null
		private var justifiedLayout: Layout? = null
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

		override fun onDraw(canvas: Canvas) {
			chapterHeading?.draw(canvas, currentTextColor, compoundPaddingLeft,
				paddingTop - chapterHeadingHeight, (width - compoundPaddingLeft - compoundPaddingRight).coerceAtLeast(1))
			val justified = compatJustifiedLayout() ?: return super.onDraw(canvas)
			// What TextView.onDraw does for this view (top gravity, no drawables, never scrolled), minus
			// drawing its own unjustified layout. Selection is our LineBackgroundSpan, so it draws too.
			paint.color = currentTextColor
			paint.drawableState = drawableState
			canvas.withClip(compoundPaddingLeft, 0, width - compoundPaddingRight, height - extendedPaddingBottom) {
				withTranslation(compoundPaddingLeft.toFloat(), extendedPaddingTop.toFloat()) { justified.draw(this) }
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
			val spannable = text as? Spannable ?: return
			selectionBackgroundSpan?.let(spannable::removeSpan)
			selectionBackgroundSpan = null
			if (selStart < 0 || selEnd < 0 || selStart == selEnd) return
			val span = SelectionBackgroundSpan(this, selectionBackgroundColor, selStart, selEnd)
			selectionBackgroundSpan = span
			spannable.setSpan(
				span,
				minOf(selStart, selEnd),
				maxOf(selStart, selEnd),
				Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
			)
		}

		fun correctedHorizontal(offset: Int, line: Int): Float {
			val textLayout = layout ?: return 0f
			val horizontal = textLayout.getPrimaryHorizontal(offset)
			if (Build.VERSION.SDK_INT < 26 || justificationMode != Layout.JUSTIFICATION_MODE_INTER_WORD) return horizontal
			val lineStart = textLayout.getLineStart(line)
			val lineEnd = textLayout.getLineEnd(line)
			if (lineEnd >= text.length || text[lineEnd - 1] == '\n') return horizontal
			var visibleEnd = lineEnd
			while (visibleEnd > lineStart && text[visibleEnd - 1].isWhitespace()) visibleEnd--
			val spaces = (lineStart until visibleEnd).count { text[it] == ' ' }
			if (spaces == 0) return horizontal
			val extraPerSpace = (textLayout.width - paint.measureText(text, lineStart, visibleEnd)) / spaces
			val spacesBefore = (lineStart until offset.coerceAtMost(visibleEnd)).count { text[it] == ' ' }
			return horizontal + textLayout.getParagraphDirection(line) * extraPerSpace * spacesBefore
		}

		fun selectionEndHorizontal(offset: Int, line: Int): Float {
			val textLayout = layout ?: return 0f
			if (offset < textLayout.getLineEnd(line)) return correctedHorizontal(offset, line)
			return if (textLayout.getParagraphDirection(line) == Layout.DIR_RIGHT_TO_LEFT) {
				textLayout.getLineLeft(line)
			} else {
				textLayout.getLineRight(line)
			}
		}
	}

	private class SelectionBackgroundSpan(
		private val textView: EpubSelectableTextView,
		color: Int,
		start: Int,
		end: Int,
	) : LineBackgroundSpan, NoCopySpan {
		private val selectionStart = minOf(start, end)
		private val selectionEnd = maxOf(start, end)
		private val backgroundPaint = Paint().apply { this.color = color }

		override fun drawBackground(
			canvas: Canvas,
			paint: Paint,
			left: Int,
			right: Int,
			top: Int,
			baseline: Int,
			bottom: Int,
			text: CharSequence,
			start: Int,
			end: Int,
			lineNumber: Int,
		) {
			val rangeStart = maxOf(start, selectionStart)
			val rangeEnd = minOf(end, selectionEnd)
			if (rangeStart >= rangeEnd) return
			val x1 = textView.correctedHorizontal(rangeStart, lineNumber)
			val x2 = textView.selectionEndHorizontal(rangeEnd, lineNumber)
			val metrics = paint.fontMetrics
			canvas.drawRect(
				minOf(x1, x2),
				baseline + metrics.ascent,
				maxOf(x1, x2),
				baseline + metrics.descent,
				backgroundPaint,
			)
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
	private class NativeChapter(
		val id: Long,
		val title: String,
		/** Local EPUB: `file:/path/book.epub#OEBPS/ch01.xhtml`. Remote text source: the chapter path. */
		val url: String,
	) {
		@Volatile
		var content: Spanned? = null
		@Volatile
		var htmlTextLength: Int? = null
		var isTableOfContents: Boolean = false
		val text: Spanned get() = content ?: EMPTY_CHAPTER_TEXT

		/** Why the last load failed; null with [failedAttempts] > 0 means the source sent no text. */
		@Volatile
		var error: Throwable? = null

		@Volatile
		var failedAttempts = 0

		val isFailed: Boolean get() = content == null && failedAttempts > 0
	}

	/**
	 * Where a chapter's raw HTML and its inline images come from. Local EPUBs read them out of a zip;
	 * remote text sources fetch them. Everything else in this reader — pagination, locators, highlights,
	 * search, progress — only ever touches [NativeChapter.text], so it stays content-agnostic.
	 */
	private interface ChapterContent : Closeable {
		/** Blocking. Throws on failure; a failed load must not be cached. */
		fun loadHtml(url: String): String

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
		private val byUrl = chapters.associateBy { it.url }

		override fun loadHtml(url: String): String {
			val uri = url.toUri()
			if (uri.isZipUri()) {
				val entryName = uri.fragment.orEmpty()
				return synchronized(lock) {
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
				return synchronized(lock) {
					val archive = archives[File(uri.schemeSpecificPart)] ?: return null
					val entry = archive.getEntry(entryName)
						?: archive.getEntry(entryName.removePrefix("/"))
						?: return null
					archive.getInputStream(entry).use { it.readBytes() }
				}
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
			synchronized(lock) { archives.values.forEach(ZipFile::close) }
		}

		private fun resolveAgainst(baseUrl: String, value: String): String = when {
			value.startsWith("http://") || value.startsWith("https://") -> value
			value.startsWith("//") -> "https:$value"
			else -> baseUrl.trimEnd('/') + "/" + value.trimStart('/')
		}

		private fun resolveEpubEntry(chapterEntry: String, source: String): String {
			val cleanSource = source.substringBefore('#').substringBefore('?').replace(" ", "%20")
			return URI("/${chapterEntry.replace('\\', '/')}").resolve(cleanSource).normalize().path.removePrefix("/")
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
		return Locator(c, offset.coerceIn(0, locatorLength(c).coerceAtLeast(1) - 1))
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
		private const val ACTION_DICTIONARY = 0x455001
		private const val ACTION_HIGHLIGHT = 0x455002
		private const val ACTION_REMOVE_HIGHLIGHT = 0x455003
		private const val HIGHLIGHT_ALPHA = 0x66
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
	java.net.URLDecoder.decode(value.trimStart('/'), Charsets.UTF_8).replace('\\', '/')
