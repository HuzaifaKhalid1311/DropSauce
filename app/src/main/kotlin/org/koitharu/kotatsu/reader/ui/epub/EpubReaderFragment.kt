package org.koitharu.kotatsu.reader.ui.epub

import org.koitharu.kotatsu.core.logs.breadcrumb

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.SpannedString
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.graphics.ColorUtils
import androidx.core.net.toUri
import androidx.core.text.HtmlCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.jsoup.Jsoup
import org.json.JSONObject
import org.json.JSONArray
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.bookmarks.domain.Bookmark
import org.koitharu.kotatsu.bookmarks.domain.BookmarksRepository
import org.koitharu.kotatsu.bookmarks.domain.epubHighlight
import org.koitharu.kotatsu.bookmarks.domain.epubHighlightUrl
import eu.kanade.tachiyomi.source.online.HttpSource
import org.koitharu.kotatsu.core.exceptions.resolve.ExceptionResolver
import org.koitharu.kotatsu.core.model.isNovelSource
import org.koitharu.kotatsu.core.model.unwrap
import org.koitharu.kotatsu.core.network.BaseHttpClient
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.lnreader.model.LnMangaSource
import org.koitharu.kotatsu.mihon.model.MihonMangaSource
import org.koitharu.kotatsu.lnreader.model.absoluteUrl
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.core.util.ext.isNightMode
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.isZipUri
import org.koitharu.kotatsu.databinding.FragmentReaderEpubBinding
import org.koitharu.kotatsu.databinding.ItemErrorStateBinding
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.util.ifZero
import org.koitharu.kotatsu.reader.ui.BookSearch
import org.koitharu.kotatsu.reader.ui.DictionarySheet
import org.koitharu.kotatsu.reader.ui.ReaderInfoBarView
import org.koitharu.kotatsu.reader.ui.ReaderState
import org.koitharu.kotatsu.reader.ui.tts.ReaderTts
import org.koitharu.kotatsu.reader.ui.pager.BaseReaderAdapter
import org.koitharu.kotatsu.reader.ui.pager.BaseReaderFragment
import org.koitharu.kotatsu.reader.ui.pager.ReaderPage
import java.io.Closeable
import java.io.File
import java.text.BreakIterator
import java.time.Instant
import java.util.UUID
import java.util.zip.ZipFile
import javax.inject.Inject
import kotlin.math.ceil
import kotlin.math.roundToInt
import com.google.android.material.R as materialR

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
	lateinit var mangaRepositoryFactory: MangaRepository.Factory

	@Inject
	lateinit var tts: ReaderTts

	private var chapters: List<ReaderChapter> = emptyList()
	private var publisherHtmlView: PublisherHtmlView? = null
	private var chapterErrorView: View? = null
	private var htmlFollowedPosition: ReaderTts.Position? = null
	private var htmlFollowedView: PublisherHtmlView? = null
	private var htmlSpokenAnchor: PublisherTextAnchor? = null
	private var htmlTtsPrefetch: Job? = null
	private var htmlWarmPool: PublisherWarmPool? = null
	private var htmlDecorationsDirty = true
	private val htmlTextMaps = android.util.LruCache<Int, PublisherNativeTextMap>(7)
	private var htmlNavigationVersion = Long.MIN_VALUE
	private var htmlNavigationPending = false
	private var htmlLoadingChapter = -1
	private var htmlProgressJob: Job? = null
	private var htmlSwitchJob: Job? = null
	private var chapterContent: HybridContentSource? = null
	private var lastLocator = Locator(0, 0)
	private var loading = false
	private var progressScheduled = false
	private var scrollTopClipPx = 0
	private var pagedTopBarClearancePx = 0
	private var highlights: List<Bookmark> = emptyList()
	private var highlightsJob: Job? = null
	private var highlightMangaId = 0L
	private var cachedCustomTypeface: Typeface? = null
	private var cachedCustomTypefaceStamp = Long.MIN_VALUE
	private var isTtsPickMode = false
	override fun onCreateViewBinding(inflater: LayoutInflater, container: ViewGroup?) =
		FragmentReaderEpubBinding.inflate(inflater, container, false)

	override fun onViewBindingCreated(binding: FragmentReaderEpubBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		binding.root.post(::updateTopClearances)
		viewLifecycleOwner.lifecycleScope.launch {
			settings.observeChanges().collect { key ->
				val bookId = viewModel.getMangaOrNull()?.id ?: return@collect
				if (key == null || key == AppSettings.KEY_EPUB_BOOK_CHAPTER_TITLE + bookId) {
					if (publisherHtmlView != null) updateHtmlStyle()
					else if (chapters.isNotEmpty()) renderMode(currentLocator())
				}
			}
		}
		settings.observeAsFlow(AppSettings.KEY_EPUB_THEME) { epubTheme }
			.observe(viewLifecycleOwner) {
				updateHtmlStyle()
			}
		settings.observeAsFlow(AppSettings.KEY_EPUB_CUSTOM_BACKGROUND_COLOR) { epubCustomBackgroundColor }
			.observe(viewLifecycleOwner) { if (settings.epubTheme == EPUB_THEME_CUSTOM) updateHtmlStyle() }
		settings.observeAsFlow(AppSettings.KEY_EPUB_CUSTOM_TEXT_COLOR) { epubCustomTextColor }
			.observe(viewLifecycleOwner) { if (settings.epubTheme == EPUB_THEME_CUSTOM) updateHtmlStyle() }
		settings.observeAsFlow(AppSettings.KEY_EPUB_CUSTOM_HIGHLIGHT_COLOR) { epubCustomHighlightColor }
			.observe(viewLifecycleOwner) { if (settings.epubTheme == EPUB_THEME_CUSTOM) updateHtmlStyle() }
		settings.observeAsFlow(AppSettings.KEY_EPUB_FONT_SIZE) { epubFontSize }
			.observe(viewLifecycleOwner) { updateHtmlStyle(debounce = true) }
		settings.observeAsFlow(AppSettings.KEY_EPUB_FONT_FAMILY) { epubFontFamily }
			.observe(viewLifecycleOwner) { updateHtmlStyle(debounce = true) }
		settings.observeAsFlow(AppSettings.KEY_EPUB_CUSTOM_FONT_REVISION) { epubCustomFontRevision }
			.observe(viewLifecycleOwner) {
				cachedCustomTypeface = null
				cachedCustomTypefaceStamp = Long.MIN_VALUE
				if (settings.epubFontFamily == EPUB_FONT_CUSTOM) updateHtmlStyle(debounce = true)
			}
		settings.observeAsFlow(AppSettings.KEY_EPUB_LINE_HEIGHT) { epubLineHeight }
			.observe(viewLifecycleOwner) { updateHtmlStyle(debounce = true) }
		settings.observeAsFlow(AppSettings.KEY_EPUB_PARAGRAPH_SPACING) { epubParagraphSpacing }
			.observe(viewLifecycleOwner) { updateHtmlStyle(debounce = true) }
		settings.observeAsFlow(AppSettings.KEY_EPUB_HORIZONTAL_PADDING) { epubHorizontalPadding }
			.observe(viewLifecycleOwner) { updateHtmlStyle(debounce = true) }
		settings.observeAsFlow(AppSettings.KEY_EPUB_VERTICAL_PADDING) { epubVerticalPadding }
			.observe(viewLifecycleOwner) { updateHtmlStyle(debounce = true) }
		settings.observeAsFlow(AppSettings.KEY_EPUB_TEXT_ALIGN) { epubTextAlign }
			.observe(viewLifecycleOwner) { updateHtmlStyle() }
		settings.observeAsFlow(AppSettings.KEY_EPUB_PUBLISHER_STYLE) { isEpubPublisherStyleEnabled }
			.observe(viewLifecycleOwner) { updateHtmlStyle(debounce = true) }
		settings.observeAsFlow(AppSettings.KEY_EPUB_BIONIC_READING) { isEpubBionicReadingEnabled }
			.observe(viewLifecycleOwner) { updateHtmlStyle(debounce = true) }
		settings.observeAsFlow(AppSettings.KEY_EPUB_READING_MODE) { epubReadingMode }
			.observe(viewLifecycleOwner) {
				binding.root.requestApplyInsets()
				updateHtmlStyle()
			}
		settings.observeAsFlow(AppSettings.KEY_EPUB_RTL) { isEpubRtl }
			.observe(viewLifecycleOwner) { updateHtmlStyle() }
		settings.observeAsFlow(AppSettings.KEY_EPUB_CHAPTER_DIVIDER) { isEpubChapterDividerEnabled }
			.observe(viewLifecycleOwner) { updateHtmlStyle() }
		tts.position.observe(viewLifecycleOwner) { onTtsPositionChanged(it) }
		tts.spokenPosition.observe(viewLifecycleOwner) { followHtmlSpeech(it) }
		tts.chapterFinished.observe(viewLifecycleOwner) { onTtsChapterFinished(it) }
	}

	/** Starts speaking the current chapter from wherever the reader is right now. */
	fun startTts() {
		val locator = currentLocator().clamped()
		startTtsAt(locator.chapter, locator.offset)
	}

	/** While the TTS panel is open, a tap picks the paragraph to read from. */
	fun setTtsPickMode(value: Boolean) {
		isTtsPickMode = value
	}

	private fun startTtsAt(chapter: Int, offset: Int) {
		loadChapterForTts(chapter) { text ->
			tts.setChapter(chapter, text)
			tts.play(paragraphStart(text, offset))
			prepareNextSpeechChapter(chapter)
		}
	}

	private fun onTtsChapterFinished(chapter: Int) {
		val next = ((chapter + 1)..chapters.lastIndex)
			.firstOrNull { !chapters[it].isTableOfContents } ?: return
		val started = android.os.SystemClock.uptimeMillis()
		loadChapterForTts(next) { text ->
			if (!tts.isAttached || tts.position.value?.chapter != chapter) return@loadChapterForTts
			breadcrumb("HtmlReader") { "tts chapter handoff from=$chapter to=$next textReadyMs=${android.os.SystemClock.uptimeMillis()-started}" }
			goTo(Locator(next, 0), smooth = true)
			tts.setChapter(next, text)
			tts.play(0)
			prepareNextSpeechChapter(next)
		}
	}

	private fun prepareNextSpeechChapter(chapter: Int) {
		if (publisherHtmlView == null) return
		val next = ((chapter + 1)..chapters.lastIndex).firstOrNull { !chapters[it].isTableOfContents } ?: return
		htmlTtsPrefetch?.cancel()
		htmlTtsPrefetch = viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) { ensureHtmlTextLength(next) }
	}

	private fun followHtmlSpeech(position: ReaderTts.SpokenPosition?) {
		val web = publisherHtmlView ?: return
		if (position == null || position.chapter != web.chapter || htmlNavigationPending || !web.hasStablePosition || web.hasTextSelection) return
		val map = htmlTextMaps.get(position.chapter) ?: return
		val anchor = map.anchorAt(position.offset)
		if (anchor.index < 0 || anchor == htmlSpokenAnchor) return
		htmlSpokenAnchor = anchor
		web.followSpeechAnchor(anchor)
	}

	private fun loadChapterForTts(index: Int, onLoaded: (String) -> Unit) {
		if (chapters.getOrNull(index) == null) {
			return
		}
		viewLifecycleOwner.lifecycleScope.launch {
			val text = withContext(Dispatchers.IO) {
				ensureHtmlTextLength(index)
				htmlTextMaps.get(index)?.sourceText
			}
			if (!text.isNullOrEmpty()) onLoaded(text)
		}
	}

	private fun onTtsPositionChanged(position: ReaderTts.Position?) {
		htmlFollowedPosition = null
		htmlSpokenAnchor = null
		htmlDecorationsDirty = true
		publisherHtmlView?.let { web ->
			syncHtmlDecorations(web)
			if (position != null && position.chapter != web.chapter && !htmlNavigationPending) {
				goTo(Locator(position.chapter, position.start), smooth = true)
			}
		}
	}

	private fun paragraphStart(text: String, offset: Int): Int {
		val at = offset.coerceIn(0, text.length - 1)
		return text.lastIndexOf('\n', at).let { if (it < 0) 0 else it + 1 }
	}

	override fun onDestroyView() {
		viewModel.saveCurrentState(getCurrentState())
		destroyHtmlView()
		highlightsJob?.cancel()
		highlightsJob = null
		highlights = emptyList()
		highlightMangaId = 0L
		cachedCustomTypeface = null
		cachedCustomTypefaceStamp = Long.MIN_VALUE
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
			if (isPagedMode && publisherHtmlView != null) updateHtmlStyle()
		}
	}

	private var deferredZoomTopClearance: Int? = null

	private fun updateScrollTopClearance(measuredHeight: Int) {
		val height = if (publisherHtmlView != null && !isPagedMode && settings.isReaderFullscreenEnabled) {
			activity?.findViewById<ReaderInfoBarView>(R.id.infoBar)?.fullscreenReadingClearance() ?: measuredHeight
		} else measuredHeight
		// System bar animations must not resize the WebView halfway through
		// a native pinch. Apply the most recent inset once scale one is restored.
		if (publisherHtmlView?.isHtmlZoomActive == true) {
			deferredZoomTopClearance = height
			return
		}
		deferredZoomTopClearance = null
		if (height == scrollTopClipPx) return
		scrollTopClipPx = height
		htmlWarmPool?.resize(height)
		publisherHtmlView?.let { web ->
			(web.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
				params.topMargin = height
				web.layoutParams = params
			}
		}
		if (isPagedMode && publisherHtmlView != null) updateHtmlStyle()
	}

	override suspend fun onPagesChanged(pages: List<ReaderPage>, pendingState: ReaderState?) {
		val manga = viewModel.getMangaOrNull() ?: return
		val navigationVersion = viewModel.epubNavigationVersion
		val htmlActive = publisherHtmlView != null
		// Content refreshes are not navigation. EPUB has no BaseReaderAdapter, so
		// BaseReaderFragment can otherwise replay its old pending chapter on resume.
		if (htmlActive && htmlNavigationVersion == navigationVersion) return
		if (htmlActive && pages.isEmpty()) return
		if (htmlActive) stopReadingMomentum("new navigation version")
		val state = (if (htmlActive) viewModel.epubNavigationTarget ?: viewModel.getCurrentState()
			else viewModel.getCurrentState() ?: pendingState) ?: return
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
			withContext(Dispatchers.IO) { ensureHtmlTextLength(chapter) }
			if (navigationVersion != viewModel.epubNavigationVersion) return
			htmlNavigationVersion = navigationVersion
			htmlNavigationPending = true
			val offset = ReaderState.decodeEpubOffset(state.scroll)
				?: (locatorLength(chapter).toLong() * state.scroll.coerceIn(0, 1000) / 1000).toInt()
			breadcrumb("HtmlReader") {
				"resume chapterId=${state.chapterId} chapterIndex=$chapter page=${state.page} scroll=${state.scroll} " +
					"exactOffset=${ReaderState.decodeEpubOffset(state.scroll)} mappedOffset=$offset " +
					"textLength=${locatorLength(chapter)} mapReady=${htmlTextMaps.get(chapter) != null} " +
					"navigationVersion=$navigationVersion paged=$isPagedMode"
			}
			renderMode(
				Locator(chapter, offset),
				htmlPosition = htmlRestorePosition(Locator(chapter, offset),
					state.page.takeIf { isPagedMode && it >= 0 }, ReaderState.decodeEpubOffset(state.scroll) != null)
					.let { position -> if (state.scroll >= 0) position.copy(fraction = state.scroll.coerceIn(0, 1000) / 1000.0) else position },
			)
		} finally {
			if (publisherHtmlView?.hasStablePosition != false) setChapterLoading(false)
		}
	}

	private fun setChapterLoading(value: Boolean) {
		if (!value && publisherHtmlView?.let { it.awaitingInitialPaint && !it.chapterLoadFailed && !it.scrollRestoreFailed } == true) return
		viewBinding?.loadingIndicator?.isVisible = value
	}

	private fun observeHighlights(manga: Manga) {
		if (highlightMangaId == manga.id) return
		highlightMangaId = manga.id
		highlightsJob?.cancel()
		highlightsJob = viewLifecycleOwner.lifecycleScope.launch {
			bookmarksRepository.observeBookmarks(manga).collect { bookmarks ->
				highlights = bookmarks.filter { it.epubHighlight != null }
				htmlDecorationsDirty = true
				publisherHtmlView?.let(::syncHtmlDecorations)
			}
		}
	}

	private fun prepareBook(manga: Manga, source: List<MangaChapter>): PreparedBook {
		val items = source.map { chapter ->
			ReaderChapter(
				id = chapter.id,
				title = chapter.title.orEmpty(),
				url = chapter.url,
			)
		}
		val archives = HashMap<File, ZipFile>()
		try {
			items.mapNotNull { it.url.toUri().takeIf { u -> u.isZipUri() }?.let { u -> File(u.schemeSpecificPart) } }
				.distinct()
				.forEach { file ->
					try { archives[file] = ZipFile(file) } catch (_: java.io.IOException) { /* Retry when this chapter is opened. */ }
				}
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

	// Parse the exact native text without decoding images; only nearby chapter
	// mappings are retained. This is done on IO, not during scrolling or layout.
	private fun ensureHtmlTextLength(index: Int) {
		val chapter = chapters.getOrNull(index) ?: return
		if (htmlTextMaps.get(index) != null) return
		synchronized(chapter) {
			if (htmlTextMaps.get(index) != null) return
			val source = chapterContent ?: return
			val map = runCatching {
				PublisherNativeTextMap(parseChapter(source.loadHtml(chapter.url)))
			}.getOrNull() ?: return
			chapter.htmlTextLength = map.length
			// A cancelled old book load cannot populate a new book's cache.
			if (chapters.getOrNull(index) === chapter) htmlTextMaps.put(index, map)
		}
	}

	private fun locatorLength(index: Int): Int {
		val chapter = chapters[index]
		return chapter.htmlTextLength ?: EMPTY_CHAPTER_TEXT.length
	}

	private fun parseChapter(raw: String): Spanned {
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
			null,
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

	private fun Spanned.trimmed(): CharSequence {
		var start = 0
		var end = length
		while (start < end && this[start].isWhitespace()) start++
		while (end > start && this[end - 1].isWhitespace()) end--
		return subSequence(start, end)
	}

	private fun renderMode(locator: Locator, htmlPosition: PublisherReadingPosition? = null) {
		val container = viewBinding?.readerContainer ?: return
		if (container.width == 0 || container.height == 0) {
			val version = viewModel.epubNavigationVersion
			container.post { if (viewBinding?.readerContainer === container && version == viewModel.epubNavigationVersion)
				renderMode(locator, htmlPosition) }
			return
		}
		if (chapters.isNotEmpty()) renderHtml(container, locator.clamped(), htmlPosition)
	}

	private fun addHighlight(selection: SelectedText, showToast: Boolean = true) {
		val manga = viewModel.getMangaOrNull() ?: return
		val chapter = chapters.getOrNull(selection.chapter) ?: return
		val length = locatorLength(selection.chapter).coerceAtLeast(1)
		if (selection.start !in 0 until length || selection.end !in (selection.start + 1)..length) return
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
			scroll = (selection.start.toLong() * 1000 / length).toInt(),
			imageUrl = epubHighlightUrl(selection.end, selection.text),
			createdAt = Instant.now(),
			percent = selection.start / length.toFloat(),
		)
		viewLifecycleOwner.lifecycleScope.launch {
			withContext(Dispatchers.IO) { bookmarksRepository.addBookmark(bookmark) }
			if (showToast) Toast.makeText(requireContext(), R.string.highlight_added, Toast.LENGTH_SHORT).show()
		}
	}

	private fun highlightSentence(chapter: Int, offset: Int, text: String) {
		if (text.isEmpty()) return
		val at = offset.coerceIn(0, text.lastIndex)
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
		val selection = SelectedText(chapter, start, end, text.substring(start, end))
		// the sentence lighting up is the feedback - no toast
		if (selectedHighlight(selection) == null) addHighlight(selection, showToast = false)
	}

	private fun availableHtmlTextActions(selected: PublisherHtmlTextSelection): Set<Int> = buildSet {
		if (DictionarySheet.isWord(selected.text)) add(PublisherHtmlView.TEXT_DICTIONARY)
		val map = htmlTextMaps.get(selected.chapter)
		if (map == null) {
			add(PublisherHtmlView.TEXT_HIGHLIGHT)
		} else {
			val range = map.nativeRange(selected.start, selected.end, selected.text)
			if (range != null) {
				val selection = SelectedText(selected.chapter, range.first, range.last + 1, selected.text)
				add(if (selectedHighlight(selection) == null) PublisherHtmlView.TEXT_HIGHLIGHT else PublisherHtmlView.TEXT_REMOVE_HIGHLIGHT)
			}
		}
	}

	/** Reuse the original database and dictionary UI with a verified DOM/native range. */
	private fun onHtmlTextAction(web: PublisherHtmlView, action: Int, selected: PublisherHtmlTextSelection) {
		if (publisherHtmlView !== web) return
		if (action == PublisherHtmlView.TEXT_DICTIONARY) {
			if (DictionarySheet.isWord(selected.text)) {
				DictionarySheet.show(requireContext(), viewLifecycleOwner.lifecycleScope, httpClient, selected.text)
			}
			return
		}
		viewLifecycleOwner.lifecycleScope.launch {
			val map = withContext(Dispatchers.IO) {
				ensureHtmlTextLength(selected.chapter)
				htmlTextMaps.get(selected.chapter)
			}
			if (publisherHtmlView !== web || map == null) return@launch
			val range = map.nativeRange(selected.start, selected.end, selected.text)
			if (range == null) {
				Toast.makeText(requireContext(), R.string.epub_html_selection_unavailable, Toast.LENGTH_SHORT).show()
				return@launch
			}
			val selection = SelectedText(selected.chapter, range.first, range.last + 1,
				map.sourceText.substring(range.first, range.last + 1))
			when (action) {
				PublisherHtmlView.TEXT_HIGHLIGHT -> {
					addHighlight(selection)
				}
				PublisherHtmlView.TEXT_REMOVE_HIGHLIGHT -> selectedHighlight(selection)?.let { removeHighlight(it.pageId) }
			}
		}
	}

	internal fun isHtmlZoomTouch(rawX: Float, rawY: Float, multi: Boolean): Boolean {
		val web = publisherHtmlView ?: return false
		if (!web.usesBrowserZoom || !web.isShown || web.hasTextSelection || (!multi && !web.isHtmlZoomActive)) return false
		val origin = IntArray(2)
		web.getLocationOnScreen(origin)
		return rawX >= origin[0] && rawX < origin[0]+web.width &&
			rawY >= origin[1] && rawY < origin[1]+web.height
	}

	internal fun onHtmlContentLongPress(rawX: Float, rawY: Float): Boolean {
		if (isTtsPickMode || viewModel.isHighlightPicking.value) return false
		return publisherHtmlView?.beginManagedSelection(rawX,rawY) == true
	}

	internal fun dispatchHtmlSelectionDrag(event: android.view.MotionEvent): Boolean =
		publisherHtmlView?.dispatchManagedSelectionTouch(event) == true

	/** Intercept only text-tool taps; ordinary taps retain the reader's tap-grid behaviour. */
	fun onHtmlContentTap(rawX: Float, rawY: Float, onMiss: () -> Unit): Boolean {
		val web = publisherHtmlView ?: return false
		val origin = IntArray(2)
		web.getLocationOnScreen(origin)
		val x = rawX - origin[0]
		val y = rawY - origin[1]
		if (x < 0 || y < 0 || x >= web.width || y >= web.height) return false
		if (web.isHtmlZoomActive) return true
		if (web.dismissManagedSelection()) return true
		if (web.hasTextSelection || web.tappedHtmlLink) return true
		val speak = isTtsPickMode
		val pick = viewModel.isHighlightPicking.value
		val nearby = chapters.getOrNull(web.chapter)?.id
		val adjacent = chapters.getOrNull(web.chapter + 1)?.id
		if (!speak && !pick && highlights.none { it.chapterId == nearby || it.chapterId == adjacent }) return false
		web.pointAt(x, y) { point ->
			if (publisherHtmlView !== web) return@pointAt
			if (point == null) {
				if (!speak && !pick) onMiss()
				return@pointAt
			}
			viewLifecycleOwner.lifecycleScope.launch {
				val map = withContext(Dispatchers.IO) {
					ensureHtmlTextLength(point.chapter)
					htmlTextMaps.get(point.chapter)
				}
				if (publisherHtmlView !== web) return@launch
				val offset = map?.nativeOffset(point.anchor)
				if (offset == null || map == null) {
					if (!speak && !pick) onMiss()
					return@launch
				}
				when {
					speak && isTtsPickMode -> startTtsAt(point.chapter, offset)
					pick && viewModel.isHighlightPicking.value -> highlightSentence(point.chapter, offset, map.sourceText)
					!speak && !pick -> {
						val selected = SelectedText(point.chapter, offset, offset + 1, "")
						val marker = selectedHighlight(selected)
						if (marker != null) showRemoveHighlight(marker.pageId) else onMiss()
					}
				}
			}
		}
		return true
	}

	private fun anchorJson(anchor: PublisherTextAnchor) =
		JSONObject().put("anchor", anchor.index).put("quote", anchor.quote)

	private fun rangeJson(map: PublisherNativeTextMap, start: Int, end: Int, text: String): JSONObject? {
		val (first, last) = map.rangeAt(start, end) ?: return null
		return JSONObject().put("start", anchorJson(first)).put("end", anchorJson(last)).put("text", text)
	}

	/** Only mapped chapters near the reading window are decorated; no book-wide fetching. */
	private fun syncHtmlDecorations(web: PublisherHtmlView) {
		if (publisherHtmlView !== web || !web.hasStablePosition) return
		val marks = LinkedHashMap<Int, JSONArray>()
		for (index in (web.chapter - 1)..(web.chapter + 2)) {
			val chapter = chapters.getOrNull(index) ?: continue
			val map = htmlTextMaps.get(index) ?: continue
			for (bookmark in highlights) {
				if (bookmark.chapterId != chapter.id) continue
				val highlight = bookmark.epubHighlight ?: continue
				val range = rangeJson(map, highlight.start, highlight.end, highlight.text) ?: continue
				marks.getOrPut(index) { JSONArray() }.put(range)
			}
		}
		val position = tts.position.value
		val spoken = position?.let {
			val map = htmlTextMaps.get(it.chapter) ?: return@let null
			if (it.start < 0 || it.end > map.length || it.start >= it.end) return@let null
			rangeJson(map, it.start, it.end, map.sourceText.substring(it.start, it.end))?.let { range -> it.chapter to range }
		}
		web.setTextDecorations(marks, spoken)
		htmlDecorationsDirty = position != null && spoken == null && htmlTextMaps.get(position.chapter) == null
		if (position != null && spoken != null && position.chapter == web.chapter && !htmlNavigationPending &&
			!web.hasTextSelection && (htmlFollowedPosition != position || htmlFollowedView !== web)) {
			htmlFollowedPosition = position
			htmlFollowedView = web
			val precise = tts.spokenPosition.value
			if (precise?.chapter == position.chapter && precise.index == position.index) followHtmlSpeech(precise)
			else web.followSpoken()
		}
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
		return lastLocator.clamped()
	}

	private fun scheduleProgress() {
		if (progressScheduled) return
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
		val web = publisherHtmlView ?: return
		if (!web.hasStablePosition || htmlNavigationVersion != viewModel.epubNavigationVersion || htmlNavigationPending) return
		val state = htmlReaderState(web) ?: return
		val offset = ReaderState.decodeEpubOffset(state.scroll)
		val locator = currentLocator().clamped()
		lastLocator = locator
		viewModel.onEpubProgressChanged(state.chapterId, offset ?: locator.offset,
			(web.fraction * 1000).roundToInt(), web.pageIndex, web.pageCount, exactOffset = offset != null, navigationVersion = htmlNavigationVersion)
	}

	override fun getCurrentState(): ReaderState? {
		if (chapters.isEmpty()) return null
		publisherHtmlView?.let { web ->
			val state = htmlReaderState(web) ?: viewModel.getCurrentState()
			breadcrumb("HtmlReader") {
				"capture chapterId=${state?.chapterId} page=${state?.page} scroll=${state?.scroll} " +
					"exactOffset=${state?.let { ReaderState.decodeEpubOffset(it.scroll) }} " +
					"mapReady=${htmlTextMaps.get(web.chapter) != null} anchorUsable=${web.textAnchor()?.index} " +
					"navigationPending=$htmlNavigationPending navigationVersion=$htmlNavigationVersion " +
					"currentVersion=${viewModel.epubNavigationVersion} ${web.diagnosticPosition()}"
			}
			return state
		}
		return viewModel.getCurrentState()
	}

	override fun switchPageBy(delta: Int) {
		publisherHtmlView?.step(delta)
	}

	override fun switchPageTo(position: Int, smooth: Boolean) {
		publisherHtmlView?.let { web ->
			val fraction = if (web.pageCount > 0) position.toDouble() / (web.pageCount - 1).coerceAtLeast(1) else position / 1000.0
			web.seek(fraction, smooth && isAnimationEnabled())
		}
	}

	internal fun stopReadingMomentum(reason: String) {
		publisherHtmlView?.stopScrollMomentum(reason)
	}

	override fun scrollBy(delta: Int, smooth: Boolean): Boolean {
		return publisherHtmlView?.scrollPixels(delta) ?: false
	}

	private fun goTo(locator: Locator, smooth: Boolean = false) {
		stopReadingMomentum("locator navigation")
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
						web.open(target.chapter, htmlFraction(target), htmlRestorePosition(target), animateBoundary = smooth)
					}
				}
			} else {
				htmlNavigationPending = true
				web.open(target.chapter, htmlFraction(target), htmlRestorePosition(target), animateBoundary = smooth)
			}
		}
	}

	override fun onZoomIn() {
		viewBinding?.readerContainer?.zoomIn()
	}

	override fun onZoomOut() {
		viewBinding?.readerContainer?.zoomOut()
	}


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
				if (chapters.isNotEmpty() && publisherHtmlView == null && version == viewModel.epubNavigationVersion &&
					viewBinding?.readerContainer === container) renderHtml(container, locator, htmlRestorePosition(locator))
			}
			return
		}
		lastLocator = locator
		htmlNavigationVersion = viewModel.epubNavigationVersion
		if (publisherHtmlView == null) {
			val remoteEntries = LinkedHashMap<String, String>()
			val documents = chapters.mapIndexed { index, chapter ->
				val uri = chapter.url.toUri()
				if (uri.isZipUri() && !uri.fragment.isNullOrBlank()) {
					PublisherHtmlChapter(File(uri.schemeSpecificPart), uri.fragment.orEmpty(),
						if (chapter.isTableOfContents) "" else chapter.title)
				} else {
					val entry = "chapters/$index.html"
					remoteEntries[entry] = chapter.url
					PublisherHtmlChapter(null, entry, chapter.title)
				}
			}
			val source = chapterContent
			val remote = if (source != null && (source.hasRemote || remoteEntries.isNotEmpty())) {
				PublisherRemoteContent(remoteEntries, source::loadHtml,
					{ url -> source.resolveExternalLink(url, url) },
					{ url -> source.loadResource(url, httpClient) })
			} else null
			val downloaded = if (source?.hasRemote == true) documents.mapNotNull { chapter ->
				chapter.archive?.let { it to chapter.entry.trimStart('/') }
			}.toSet() else emptySet()
			breadcrumb("HtmlReader") {
				"content sources chapters=${documents.size} archives=${documents.mapNotNull { it.archive }.distinct().size} " +
					"archiveChapters=${documents.count { it.archive != null }} remoteChapters=${remoteEntries.size} " +
					"downloadedChapters=${downloaded.size} publisherStyle=${settings.isEpubPublisherStyleEnabled}"
			}
			container.removeAllViews()
			viewBinding?.readerContainer?.isVerticalReadingMode = true
			val create = {
				lateinit var renderer: PublisherHtmlView
				renderer = PublisherHtmlView(requireContext(), documents,
					File(requireContext().filesDir, AppSettings.EPUB_CUSTOM_FONT_FILE), {
						if (publisherHtmlView === renderer) onHtmlProgress()
						else if (renderer.warmStandby && renderer.hasStablePosition) publisherHtmlView?.let { htmlWarmPool?.schedule(it) }
					}, chapters.indices.filter { chapters[it].isTableOfContents }.toSet(),
					animatePages = { isAnimationEnabled() }, remote = remote, downloaded = downloaded)
				renderer.onTextAction = { action, selection -> onHtmlTextAction(renderer, action, selection) }
				renderer.availableTextActions = ::availableHtmlTextActions
				renderer.onPreparedBoundary = { index, fraction, animate -> htmlWarmPool?.swap(renderer, index, fraction, animate) == true }
				renderer
			}
			htmlWarmPool = PublisherWarmPool(container, create, { publisherHtmlView }, { next ->
				publisherHtmlView = next
				htmlFollowedView = null
				htmlSpokenAnchor = null
				htmlDecorationsDirty = true
				onHtmlProgress()
			}, { scrollTopClipPx }, { isRtlPagedMode }, { isAnimationEnabled() })
			(container as? EpubZoomFrame)?.onReaderInteraction = { htmlWarmPool?.finishAnimation() }
			val web = create()
			publisherHtmlView = web
			updateScrollTopClearance(scrollTopClipPx)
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
		if (htmlNavigationVersion != viewModel.epubNavigationVersion) return
		if (web.chapterLoadFailed || web.scrollRestoreFailed) {
			htmlNavigationPending = true
			setChapterLoading(false)
			showHtmlChapterError(web)
			return
		}
		if (!web.hasStablePosition) return
		clearChapterError()
		deferredZoomTopClearance?.let(::updateScrollTopClearance)
		htmlWarmPool?.schedule(web)
		setChapterLoading(false)
		htmlNavigationPending = false
		if (htmlDecorationsDirty || htmlLoadingChapter != web.chapter) syncHtmlDecorations(web)
		if (htmlLoadingChapter != web.chapter) {
			htmlProgressJob?.cancel()
			val index = web.chapter
			htmlLoadingChapter = index
			htmlProgressJob = viewLifecycleOwner.lifecycleScope.launch {
				withContext(Dispatchers.IO) { ensureHtmlTextLength(index) }
				if (publisherHtmlView === web && web.chapter == index) {
					syncHtmlDecorations(web)
					notifyProgress()
				}
				// Match the visual prefetch window; only cache text lengths, not decoded images.
				for (neighbour in listOf(index + 1, index - 1, index + 2)) {
					withContext(Dispatchers.IO) { ensureHtmlTextLength(neighbour) }
				}
				if (publisherHtmlView === web) syncHtmlDecorations(web)
			}
		}
		// Publish page turns and chapter changes immediately; a delayed UI update
		// must not leave the history tracker on the previous chapter when closing.
		if (web.pageCount > 0 || viewModel.getCurrentState()?.chapterId != chapter.id) notifyProgress()
		else if (htmlTextMaps.get(web.chapter) != null) scheduleProgress()
	}

	private fun clearChapterError() {
		chapterErrorView?.let { (it.parent as? ViewGroup)?.removeView(it) }
		chapterErrorView = null
	}

	private fun showHtmlChapterError(web: PublisherHtmlView) {
		val container = viewBinding?.readerContainer ?: return
		val index = web.chapter
		if (chapterErrorView?.tag == index) return
		clearChapterError()
		val error = web.chapterError
		val binding = ItemErrorStateBinding.inflate(layoutInflater, container, false)
		chapterErrorView = binding.root
		binding.root.tag = index
		binding.root.setBackgroundColor(backgroundColor)
		binding.root.isClickable = true
		binding.textViewError.text = error?.getDisplayMessage(resources) ?: getString(
			if (web.scrollRestoreFailed) R.string.epub_restore_retry else R.string.chapter_no_content
		)
		binding.textViewError.setTextColor(foregroundColor)
		binding.buttonRetry.setText((error?.let(ExceptionResolver::getResolveStringId) ?: 0).ifZero { R.string.try_again })
		binding.buttonRetry.setOnClickListener {
			binding.buttonRetry.isEnabled = false
			val version = viewModel.epubNavigationVersion
			viewLifecycleOwner.lifecycleScope.launch {
				error?.takeIf(ExceptionResolver::canResolve)?.let { exceptionResolver.resolve(it) }
				if (publisherHtmlView !== web || chapterErrorView !== binding.root ||
					version != viewModel.epubNavigationVersion) return@launch
				val state = viewModel.getCurrentState()?.takeIf { it.chapterId == chapters[index].id }
				val offset = state?.let { ReaderState.decodeEpubOffset(it.scroll) }
				val target = Locator(index, offset ?: lastLocator.takeIf { it.chapter == index }?.offset ?: 0)
				withContext(Dispatchers.IO) { ensureHtmlTextLength(index) }
				if (version != viewModel.epubNavigationVersion || publisherHtmlView !== web ||
					chapterErrorView !== binding.root) return@launch
				destroyHtmlView()
				setChapterLoading(true)
				val position = htmlRestorePosition(target, state?.page?.takeIf { isPagedMode && it >= 0 })
				renderHtml(container, target, if (state != null && state.scroll >= 0)
					position.copy(fraction = state.scroll.coerceIn(0, 1000) / 1000.0) else position)
			}
		}
		if (web.scrollRestoreFailed && !web.chapterLoadFailed) {
			binding.buttonSecondary.isVisible = true
			binding.buttonSecondary.setText(R.string.epub_read_chapter_start)
			binding.buttonSecondary.setOnClickListener {
				if (publisherHtmlView !== web) return@setOnClickListener
				destroyHtmlView()
				setChapterLoading(true)
				val start = Locator(index, 0)
				renderHtml(container, start, htmlRestorePosition(start))
			}
		}
		(container.parent as ViewGroup).addView(binding.root)
	}

	private fun destroyHtmlView() {
		clearChapterError()
		deferredZoomTopClearance = null
		htmlWarmPool?.clear()
		htmlWarmPool = null
		viewBinding?.readerContainer?.onReaderInteraction = null
		htmlSwitchJob?.cancel()
		htmlSwitchJob = null
		htmlProgressJob?.cancel()
		htmlProgressJob = null
		htmlLoadingChapter = -1
		htmlTtsPrefetch?.cancel()
		htmlTtsPrefetch = null
		htmlSpokenAnchor = null
		htmlFollowedView = null
		htmlFollowedPosition = null
		htmlDecorationsDirty = true
		htmlNavigationPending = false
		htmlNavigationVersion = Long.MIN_VALUE
		val web = publisherHtmlView
		publisherHtmlView = null
		web?.dispose()
	}

	private fun updateHtmlStyle(debounce: Boolean = false) {
		val web = publisherHtmlView ?: return
		viewBinding?.readerContainer?.isVerticalReadingMode = !isPagedMode
		val bg = "#%06X".format(backgroundColor and 0xFFFFFF)
		val fg = "#%06X".format(foregroundColor and 0xFFFFFF)
		// The native selection uses TextView's themed highlightColor, not the
		// separate persistent bookmark/TTS highlight colour.
		val themedText = AppCompatTextView(ContextThemeWrapper(requireContext(),
			R.style.ThemeOverlay_Kotatsu_EpubSelectableText))
		val selection = themedText.highlightColor
		val linkColor = "#%06X".format((themedText.linkTextColors?.defaultColor ?: foregroundColor) and 0xFFFFFF)
		val selectionCss = "#%06X%02X".format(selection and 0xFFFFFF, Color.alpha(selection))
		val dark = ColorUtils.calculateLuminance(backgroundColor) < .5
		val metrics = resources.displayMetrics
		// Reader dimensions are Android physical pixels. Chromium's device density
		// can differ from this activity's overridden UI density.
		fun cssLength(px: Number) = "calc(${px} * var(--dropsauce-native-pixel))"
		val marginPx = (effectiveHorizontalPadding * metrics.density).toInt()
		val margin = cssLength(marginPx)
		val publisher = settings.isEpubPublisherStyleEnabled
		val bookId = viewModel.getMangaOrNull()?.id
		val showChapterTitles = bookId?.let(settings::isEpubChapterTitleEnabled) == true
		val family = settings.epubFontFamily.substringBefore(',').trim().trim('\'', '"')
		val font = when (family) {
			EPUB_FONT_CUSTOM -> "DropSauceCustom, serif"
			"serif", "sans-serif", "monospace", "cursive", "fantasy" -> family
			else -> if (family.matches(Regex("[A-Za-z0-9 _-]+"))) {
				val fallback = when {
					family.contains("mono", ignoreCase = true) -> "monospace"
					family.startsWith("serif", ignoreCase = true) -> "serif"
					else -> "sans-serif"
				}
				"\"$family\", $fallback"
			} else "sans-serif"
		}
		val fontPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f * effectiveFontSize / 100f, metrics)
		val fontSize = cssLength(fontPx)
		val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
			textSize = fontPx
			typeface = readerTypeface
		}
		val linePx = paint.fontSpacing * effectiveLineHeight / 100f
		val lineHeight = cssLength(linePx)
		val paragraphGap = cssLength((linePx + (effectiveParagraphSpacing * metrics.density).toInt()).coerceAtLeast(0f))
		val align = when (effectiveTextAlign) {
			"justify", "center", "right", "left", "start", "end" -> effectiveTextAlign
			else -> "start"
		}
		val css = buildString {
			append("html{background-color:$bg!important;color:$fg!important;color-scheme:" + (if (dark) "dark}" else "light}"))
			append("body{background-color:$bg!important;color:$fg!important;}")
			append("::selection{background-color:$selectionCss!important;}::highlight(dropsauce-active-selection){background-color:$selectionCss;}")
			val decorationColor = "#%06X%02X".format(highlightColor and 0xFFFFFF, Color.alpha(highlightColor))
			append("[data-dropsauce-decoration]{background-color:$decorationColor!important;}")
			append("::highlight(dropsauce-bookmark){background-color:$decorationColor;}::highlight(dropsauce-spoken){background-color:$decorationColor;}")
			append(PUBLISHER_HIDE_COMMENT_FOOTER_CSS)
			// Publisher dimensions must never make artwork wider or taller than the reading viewport.
			append("body :is(img,svg,video,canvas){max-width:100%!important;max-width:min(100%,calc(100vw - 8px))!important;max-height:calc(100vh - 32px)!important;height:auto!important;object-fit:contain!important;box-sizing:border-box!important;}")
			append("body :is(figure,picture){max-width:100%!important;box-sizing:border-box!important;}")
			if (dark || settings.epubTheme == EPUB_THEME_CUSTOM) {
				append("body :is(p,div,span,section,article,blockquote,li,td,th,h1,h2,h3,h4,h5,h6,em,strong,a){color:$fg!important;background-color:transparent!important;}")
				append("body a{text-decoration:underline!important;}")
			}
			append("body a[data-dropsauce-inline-note]{color:$linkColor!important;text-decoration:underline!important;}")
			if (publisher) {
				// main uses a serif TextView baseline and retains explicit spans from the book.
				append("body{font-family:serif!important;font-size:$fontSize!important;line-height:${linePx / fontPx}!important;text-align:$align;}")
				append("body p{margin-block-start:0;margin-block-end:$paragraphGap;}")
				append("body > p:last-child{margin-block-end:0;}")
			} else {
				append("@font-face{font-family:DropSauceCustom;src:url('/" + PublisherHtmlResources.CUSTOM_FONT_PATH + "?v=" + settings.epubCustomFontRevision + "')}")
				append("body{font-family:$font!important;font-size:$fontSize!important;line-height:$lineHeight!important;}")
				// Like native reader's removal of size/typeface spans, normalise text
				// without flattening the book's images, SVG, tables or structure.
				append("body :is(p,div,span,li,blockquote,td,th,h1,h2,h3,h4,h5,h6,font,pre,code){font-family:$font!important;font-size:$fontSize!important;line-height:$lineHeight!important;}")
				if (family == "serif" && align == "justify") {
					// Match the native serif advances before Chromium distributes leftover line width.
					append("body p{letter-spacing:-0.005em!important;word-spacing:-0.025em!important;}")
				}
				// FROM_HTML_MODE_LEGACY separates paragraphs by a blank text line.
				append("body p{margin-block-start:0!important;margin-block-end:$paragraphGap!important;text-align:$align!important;text-indent:0!important;}")
				append("body > p:last-child{margin-block-end:0!important;}")
			}
			// Use the paragraph gap below boxed passages such as EPUB scenario messages.
			append("body :where(fieldset:not(:last-child)){margin-block-end:$paragraphGap;}")
			if (isPagedMode) {
				// The info bar already sits outside the WebView. Reserve the rest
				// of the native top inset and its last-line pagination allowance.
				val top = cssLength((verticalTopPaddingPx - scrollTopClipPx).coerceAtLeast(0))
				val bottom = cssLength(verticalBottomPaddingPx + ceil(linePx).toInt())
				append("html{overflow-x:auto!important;overflow-y:hidden!important;direction:ltr!important;margin:0!important;padding:0!important;overscroll-behavior:none!important;scroll-behavior:auto!important;touch-action:pan-x pan-y pinch-zoom!important;}")
				append("body{display:block!important;box-sizing:border-box!important;direction:ltr!important;margin:0!important;padding:$top $margin $bottom!important;height:var(--dropsauce-page-height,100vh)!important;min-height:0!important;max-height:none!important;width:var(--dropsauce-page-width,100vw)!important;min-width:0!important;max-width:none!important;column-count:1!important;column-width:auto!important;column-gap:${cssLength(marginPx * 2)}!important;column-fill:auto!important;overflow:visible!important;overscroll-behavior:none!important;touch-action:pan-x pan-y pinch-zoom!important;}")
				append("body p{orphans:2;widows:2;}")
				if (!publisher) append("body :is(p,div,section,article){break-inside:auto!important;orphans:1!important;widows:1!important;}")
				append("body :is(img,svg,video,canvas){max-width:100%!important;max-width:min(100%,calc(var(--dropsauce-page-width,100vw) - 8px))!important;max-height:calc(var(--dropsauce-page-height,100vh) - $top - $bottom - 8px)!important;break-inside:avoid;}")
				append("body :is(table,figure){max-width:100%!important;break-inside:avoid;}")
			} else {
				// The native scrolling chapter TextView uses 20dp top / 36dp bottom.
				append("body{box-sizing:border-box!important;margin:0!important;padding:${cssLength((20 * metrics.density).toInt())} $margin ${cssLength((36 * metrics.density).toInt())}!important;}")
			}
			if (isRtlPagedMode) append("body :is(p,li,blockquote,h1,h2,h3,h4,h5,h6){direction:rtl;}")
			if (!isPagedMode && settings.isEpubChapterDividerEnabled) append("body{border-bottom:1px solid $fg;}")
			append(if (showChapterTitles) PUBLISHER_CHAPTER_HEADING_SHOWN_CSS else PUBLISHER_CHAPTER_HEADING_HIDDEN_CSS)
			append(PUBLISHER_SCENE_BREAK_CSS)
		}
		viewBinding?.root?.setBackgroundColor(backgroundColor)
		viewBinding?.readerContainer?.setBackgroundColor(backgroundColor)
		val bold = settings.isEpubBionicReadingEnabled
		if (!web.matchesConfiguration(css, backgroundColor, isPagedMode, isRtlPagedMode, bold)) htmlWarmPool?.clear()
		web.configure(css, backgroundColor, isPagedMode, isRtlPagedMode, bold, debounce = debounce)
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
		val source = chapterContent
		val isRemote = source?.hasRemote == true
		val untitled = getString(R.string.epub_untitled_chapter)
		return withContext(Dispatchers.IO) {
			buildList {
				for ((index, chapter) in chapters.withIndex()) {
					if (size >= BookSearch.MAX_RESULTS) break
					if (chapter.isTableOfContents) continue
					// Search the same text/offsets as HTML5 history. For remote novels
					// search cached chapters and downloaded archives only, never fetch
					// every online chapter. Local text extraction does not decode images.
					val text: CharSequence = htmlTextMaps.get(index)?.sourceText
						?: if (!isRemote || chapter.url.toUri().isZipUri()) {
							runCatching { source?.loadHtml(chapter.url)?.let { parseChapter(it) } }.getOrNull()
								?: continue
						} else continue
					// Keep uncached search-result offsets valid when goTo clamps the
					// locator before loading the target chapter's anchor map.
					chapter.htmlTextLength = text.length
					val offsets = ArrayList<Int>()
					var searchFrom = 0
					while (offsets.size < MAX_HITS_PER_CHAPTER) {
						val match = text.indexOf(query, startIndex = searchFrom, ignoreCase = true)
						if (match < 0) break
						offsets.add(match)
						searchFrom = (match + query.length).coerceAtLeast(match + 1)
					}
					val title = chapter.title.ifEmpty { untitled }
					for ((hitIndex, match) in offsets.withIndex()) {
						if (size >= BookSearch.MAX_RESULTS) break
						val result = BookSearch.Result(
							title = if (offsets.size > 1) "$title (${hitIndex + 1}/${offsets.size})" else title,
							snippet = BookSearch.snippet(text, match, query.length),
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
	private class ReaderChapter(
		val id: Long,
		val title: String,
		/** Local EPUB: `file:/path/book.epub#OEBPS/ch01.xhtml`. Remote text source: the chapter path. */
		val url: String,
	) {
		@Volatile
		var htmlTextLength: Int? = null
		var isTableOfContents: Boolean = false
	}

	private class HybridContentSource(
		private val archives: MutableMap<File, ZipFile>,
		private val repository: MangaRepository?,
		chapters: List<MangaChapter>,
	) : Closeable {

		val hasRemote: Boolean get() = repository != null
		private val lock = Any()
		private var closed = false
		private val byUrl = chapters.associateBy { it.url }
		private val rawCache = object : android.util.LruCache<String, String>(8 * 1024 * 1024) {
			override fun sizeOf(key: String, value: String): Int = value.length * 2
		}

		fun loadHtml(url: String): String {
			val uri = url.toUri()
			if (uri.isZipUri() && !uri.fragment.isNullOrBlank()) {
				val entryName = uri.fragment.orEmpty()
				return synchronized(lock) {
					// Throw rather than return "" on a miss: an empty string reads as a legitimately
					// empty chapter and gets cached, so one unreadable archive blanked the download for
					// good. Failing lets the next bind retry.
					check(!closed)
					val file = File(uri.schemeSpecificPart)
					val zip = archives.getOrPut(file) { ZipFile(file) }
					val entry = zip.getEntry(entryName) ?: zip.getEntry(entryName.removePrefix("/"))
					checkNotNull(entry) { "Missing entry $entryName in ${uri.schemeSpecificPart}" }
					zip.getInputStream(entry).bufferedReader().use { reader -> reader.readText() }
				}
			}
			val repo = repository ?: return ""
			val chapter = byUrl[url] ?: return ""
			return synchronized(chapter) {
				rawCache.get(url) ?: runBlocking { repo.getChapterHtml(chapter).orEmpty() }
					.also { if (it.isNotBlank()) rawCache.put(url, it) }
			}
		}

		fun loadResource(url: String, client: OkHttpClient): okhttp3.Response =
			runBlocking { repository?.getCoverStream(url) }
				?: client.newCall(okhttp3.Request.Builder().url(url).build()).execute()

		fun resolveExternalLink(chapterUrl: String, href: String): String? {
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
			rawCache.evictAll()
			synchronized(lock) {
				closed = true
				archives.values.forEach(ZipFile::close)
			}
		}

		private fun resolveAgainst(baseUrl: String, value: String): String = when {
			value.startsWith("http://") || value.startsWith("https://") -> value
			value.startsWith("//") -> "https:$value"
			else -> baseUrl.trimEnd('/') + "/" + value.trimStart('/')
		}

	}

	private data class PreparedBook(val chapters: List<ReaderChapter>, val content: HybridContentSource)
	private data class Locator(val chapter: Int, val offset: Int)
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
		private const val SCROLL_INFO_BAR_HEIGHT_DP = 24
		private const val PAGED_TOP_BAR_FALLBACK_DP = 80
		private const val PAGED_TOP_EXTRA_MARGIN_DP = 16
		private const val VERTICAL_MARGIN_MAX = 112
		private const val PUBLISHER_HORIZONTAL_PADDING_DP = 20
		private const val MAX_BOTTOM_MARGIN_DP = 96
		private const val HIGHLIGHT_ALPHA = 0x66
		/** The highlight colour of the default themes, also used on PDF pages. */
		const val DEFAULT_HIGHLIGHT_COLOR = 0x66FFD54F

		private val EMPTY_CHAPTER_TEXT = SpannedString("\u2014")
	}
}
