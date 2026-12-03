package org.koitharu.kotatsu.reader.ui.epub

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.net.Uri
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import org.json.JSONArray
import org.koitharu.kotatsu.R
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/** One local-only Chromium surface, reused for the lifetime of the reader. */
internal class PublisherHtmlView(
	context: Context,
	chapters: List<PublisherHtmlChapter>,
	customFont: File,
	private val onProgress: () -> Unit,
	hiddenChapterIndices: Set<Int> = emptySet(),
	private val animatePages: () -> Boolean = { true },
) : WebView(context) {
	private val epubResources = PublisherHtmlResources(chapters.map { it.archive }.distinct(), customFont)
	private val originalChapterCount = chapters.size
	private val originalIndices = PublisherTocPages.visibleIndices(chapters.size, hiddenChapterIndices)
	private val urls = originalIndices.map { index -> chapters[index].let { epubResources.urlFor(it.archive, it.entry) } }
	private val positions = urls.mapIndexed { index, uri -> key(uri) to index }.toMap()
	private val scrollUrl = chapters.firstOrNull()?.let { epubResources.urlFor(it.archive, PublisherHtmlResources.SCROLL_DOCUMENT_PATH) }
	private val singleArchive = chapters.map { it.archive }.distinct().size == 1
	private val scrollUrls = JSONArray(urls.map { it.toString() }).toString()
	private val chapterTitles = originalIndices.map { chapters[it].title }
	private val scrollTitles = JSONArray(chapterTitles).toString()
	private var scrollHostLoaded = false
	private var scrollHostOpening = false
	private var scrollHostInitializing = false
	private var continuousDisabled = false
	private var scrollFraction = 0.0
	private var restorePosition: PublisherReadingPosition? = null
	private var capturedPosition: PublisherReadingPosition? = null
	private var capturedChapter = -1
	private var scrollOrigin = 0.0
	private var scrollCssWidth = 0.0
	private var scrollChapterHeight = 0.0
	private var scrollRange = 0.0
	private var lastAnchorCapture = 0L
	private var trailingAnchorQueued = false
	private var pageAnchors: List<PublisherTextAnchor?> = emptyList()
	private val pageAnchorCache = android.util.LruCache<String, List<PublisherTextAnchor?>>(5)
	private var singleAnchorQueued = false
	private var initialRestore = true
	private val startupCover = android.graphics.drawable.ColorDrawable(android.graphics.Color.WHITE)
	private val startupTime = android.os.SystemClock.elapsedRealtime()
	private fun startupLog(stage: String) {
		if (initialRestore) android.util.Log.d("HtmlReaderStartup", "$stage: ${android.os.SystemClock.elapsedRealtime() - startupTime} ms")
	}
	private fun layoutKey() = "${width}x${height}:${resources.displayMetrics.density}:${css.hashCode()}:$bionic:$rtl"
	private var snapshotQueued = false
	private var snapshotInFlight = false
	private var snapshotAgain = false
	private var scrollSeekPending = false
	private var scrollSeekGeneration = 0
	private var snapshotRetries = 0
	private val continuous get() = !paged && singleArchive && scrollUrl != null && !continuousDisabled
	private var visibleChapter: Int = -1
	val chapter: Int get() = originalIndices.getOrNull(visibleChapter) ?: -1
	val hasStablePosition: Boolean get() = ready && !disposed && visibleChapter in urls.indices
	private var ready = false
	private var documentReady = false
	private var disposed = false
	private var pending = 0.0
	private var revision = 0
	private var css = ""
	private var bionic = false
	private var paged = false
	private var rtl = false
	private var downX = 0f
	private var downY = 0f
	private var startFraction = 0.0
	private var swipe = false
	private var multiTouch = false
	private var settledPage = 0
	private var gesturePage = 0
	private var pageAnimation: ValueAnimator? = null
	private var pageTouchActive = false
	private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
	private var pageResizeGeneration = 0
	private var pageReconcileQueued = false
	private var verticalGesture = false
	private var correctingVerticalScroll = false
	private var chapterTransition: PublisherChapterTransition? = null
	private var chapterTransitionGeneration = 0
	private val defaultOverscrollMode = overScrollMode

	init {
		setTag(R.id.tag_epub_selectable_text, true)
		// Keep Chromium drawing during restore. Alpha zero can suppress the
		// compositor that applies the initial scroll. Cover the viewport instead.
		foreground = startupCover
		isHorizontalScrollBarEnabled = false
		isVerticalScrollBarEnabled = false
		settings.apply {
			// Only app-generated evaluateJavascript calls run; the resource provider's CSP
			// forbids all book scripts, frames, forms and network connections. No JS bridge.
			javaScriptEnabled = true
			allowFileAccess = false
			allowContentAccess = false
			domStorageEnabled = false
			mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
			setSupportMultipleWindows(false)
			setGeolocationEnabled(false)
			setSupportZoom(false)
			useWideViewPort = false
		}
		webViewClient = object : WebViewClient() {
			override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
				epubResources.response(request.url, request.method)

			override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
				if (!epubResources.isLocal(request.url)) return true
				if (continuous) return request.isForMainFrame || positions[key(request.url)] == null
				if (!request.isForMainFrame) return true
				val target = positions[key(request.url)] ?: return true
				if (target != visibleChapter) {
					cancelChapterTransition()
					cancelPageAnimation()
					visibleChapter = target
					restorePosition = null
					capturedPosition = null
					pageAnchors = emptyList()
					pending = 0.0
					ready = false
					documentReady = false
					revision++
				}
				return false
			}

			override fun onPageFinished(view: WebView, url: String) {
				if (disposed) return
				startupLog("document load callback")
				if (continuous) {
					if (key(Uri.parse(url)) == scrollUrl?.let(::key) && !scrollHostLoaded) initializeScrollHost()
					return
				}
				if (positions[key(Uri.parse(url))] != visibleChapter || documentReady) return
				documentReady = true
				applyStyle(pending)
			}
		}
	}

	private fun key(uri: Uri) = uri.host.orEmpty() + uri.path.orEmpty()
	private fun extent() = if (paged) width else height
	private fun maxScroll() = if (paged) {
		(computeHorizontalScrollRange() - width).coerceAtLeast(0)
	} else {
		(computeVerticalScrollRange() - height).coerceAtLeast(0)
	}
	private fun continuousCoordinate(): Double? {
		if (!ready || scrollCssWidth <= 0 || width <= 0 || scrollChapterHeight <= 0) return null
		val coordinate = scrollY.toDouble() * scrollCssWidth / width - scrollOrigin
		return coordinate.takeIf { it >= -2 && it < scrollChapterHeight }?.coerceAtLeast(0.0)
	}

	val fraction: Double get() = if (continuous) {
		val coordinate = continuousCoordinate()
		if (coordinate != null && scrollRange > 0) (coordinate / scrollRange).coerceIn(0.0, 1.0) else scrollFraction
	} else if (!ready) pending else {
		val max = maxScroll()
		if (paged) PublisherPageGeometry.fraction(settledPage, pageCount)
		else if (max == 0) 0.0 else (scrollY.toDouble() / max).coerceIn(0.0, 1.0)
	}
	val pageCount: Int get() = if (paged && ready && width > 0) {
		PublisherPageGeometry.count(maxScroll(), width)
	} else 0
	val pageIndex: Int get() = if (pageCount > 0) settledPage.coerceIn(0, pageCount - 1) else 0

	fun open(index: Int, position: Double, saved: PublisherReadingPosition? = null) {
		if (index < 0 || index > (originalChapterCount - 1)) return
		val target = PublisherTocPages.targetIndex(originalIndices, index, chapter)
		openVisible(target, if (originalIndices.getOrNull(target) == index) position else 0.0,
			saved = saved.takeIf { originalIndices.getOrNull(target) == index })
	}

	private fun openVisible(index: Int, position: Double, animateBoundary: Boolean = false, saved: PublisherReadingPosition? = null) {
		if (disposed || index !in urls.indices) return
		val target = position.coerceIn(0.0, 1.0)
		restorePosition = saved
		if (continuous) {
			openContinuous(index, target, saved)
			return
		}
		if (visibleChapter == index) {
			if (ready && saved != null) applyStyle(target) else if (ready) seek(target) else pending = target
			return
		}
		cancelChapterTransition()
		cancelPageAnimation()
		if (animateBoundary && paged && ready && animatePages() && visibleChapter >= 0) {
			val direction = if ((index > visibleChapter) != rtl) 1 else -1
			// Capture the fully aligned outgoing page, never a partial drag.
			scrollTo(pageOffset(settledPage), 0)
			val transition = PublisherChapterTransition.capture(this, direction, scrollBackground) {
				if (chapterTransition === it) chapterTransition = null
			}
			chapterTransition = transition
			if (transition != null) {
				val generation = ++chapterTransitionGeneration
				postDelayed({
					// Avoid retaining the outgoing bitmap in a delayed callback.
					if (chapterTransitionGeneration == generation) cancelChapterTransition()
				}, 6000L)
			}
		}
		revision++
		ready = false
		documentReady = false
		visibleChapter = index
		capturedPosition = null
		pageAnchors = emptyList()
		pending = target
		loadUrl(urls[index].toString())
	}

	fun configure(style: String, background: Int, paginated: Boolean, rightToLeft: Boolean, boldPrefixes: Boolean) {
		val old = fraction
		val oldPosition = precisePosition()
		val oldContinuous = continuous
		val oldChapter = visibleChapter
		setBackgroundColor(background)
		if (initialRestore) startupCover.color = background
		scrollBackground = background
		val changed = css != style || paged != paginated || rtl != rightToLeft || bionic != boldPrefixes
		if (changed) {
			cancelChapterTransition()
			cancelPageAnimation()
		}
		css = style
		paged = paginated
		rtl = rightToLeft
		bionic = boldPrefixes
		isHorizontalScrollBarEnabled = false
		isVerticalScrollBarEnabled = false
		overScrollMode = if (paged) OVER_SCROLL_NEVER else defaultOverscrollMode
		if (oldChapter >= 0 && oldContinuous != continuous) {
			revision++
			ready = false
			documentReady = false
			scrollHostLoaded = false
			scrollHostOpening = false
			scrollHostInitializing = false
			visibleChapter = -1
			openVisible(oldChapter, old, saved = oldPosition)
		} else if (changed && continuous && scrollHostLoaded) {
			val color = colorCss(background)
			evaluateJavascript("window.dsReader?.style(" + JSONObject.quote(css) + "," + JSONObject.quote(color) + "," + bionic + ")") { queueSnapshot() }
		} else if (changed && documentReady) {
			restorePosition = oldPosition ?: restorePosition
			applyStyle(old)
		}
	}

	private fun revealInitialPosition() {
		if (initialRestore && ready && !disposed) {
			startupLog("first positioned page ready")
			initialRestore = false
			foreground = null
		}
	}

	private fun colorCss(color: Int) = "#%06X".format(color and 0xFFFFFF)
	private var scrollBackground = android.graphics.Color.WHITE

	private fun openContinuous(index: Int, position: Double, saved: PublisherReadingPosition? = null) {
		startupLog("requested index=$index fraction=$position anchor=${saved?.anchor}")
		restorePosition = saved
		capturedPosition = null
		scrollOrigin = 0.0
		scrollRange = 0.0
		scrollChapterHeight = 0.0
		visibleChapter = index
		scrollFraction = position
		pending = position
		scrollSeekPending = true
		scrollSeekGeneration++
		snapshotRetries = 0
		ready = false
		if (scrollHostLoaded) {
			evaluateJavascript("window.dsReader?.seek($index,$position,${restoreJson(saved, false)})") { queueSnapshot() }
		} else if (!scrollHostOpening) {
			scrollHostOpening = true
			revision++
			loadUrl(scrollUrl.toString())
			val ticket = revision
			postDelayed({
				if (!disposed && continuous && revision == ticket && !scrollHostLoaded) fallbackToSingleChapter()
			}, 3000L)
		}
	}

	private fun initializeScrollHost() {
		if (scrollHostInitializing) return
		scrollHostInitializing = true
		val ticket = revision
		val initialSeek = scrollSeekGeneration
		val initialStyle = css
		val initialBackground = scrollBackground
		val initialBionic = bionic
		val script = PUBLISHER_SCROLL_SCRIPT + "\nwindow.dsReader.init(" + scrollUrls + "," + scrollTitles + "," + visibleChapter + "," +
			scrollFraction + "," + JSONObject.quote(css) + "," + JSONObject.quote(colorCss(scrollBackground)) + "," + bionic + "," + restoreJson(restorePosition, false) + "); true;"
		evaluateJavascript(script) { result ->
			if (disposed || ticket != revision || !continuous) return@evaluateJavascript
			scrollHostInitializing = false
			if (result != "true") { fallbackToSingleChapter(); return@evaluateJavascript }
			scrollHostLoaded = true
			scrollHostOpening = false
			startupLog("continuous host initialized")
			if (initialSeek == scrollSeekGeneration && initialStyle == css && initialBackground == scrollBackground && initialBionic == bionic) {
				queueSnapshot()
				return@evaluateJavascript
			}
			evaluateJavascript("window.dsReader.style(" + JSONObject.quote(css) + "," +
				JSONObject.quote(colorCss(scrollBackground)) + "," + bionic + ");window.dsReader.seek($visibleChapter,$scrollFraction,${restoreJson(restorePosition, false)});") {
				queueSnapshot()
			}
		}
	}

	private fun queueSnapshot() {
		if (disposed || !continuous || !scrollHostLoaded) return
		if (snapshotInFlight) {
			snapshotAgain = true
			return
		}
		if (snapshotQueued) return
		snapshotQueued = true
		postDelayed({
			snapshotQueued = false
			if (disposed || !continuous || !scrollHostLoaded) return@postDelayed
			snapshotInFlight = true
			val ticket = revision
			val seekTicket = scrollSeekGeneration
			val withAnchor = android.os.SystemClock.uptimeMillis() - lastAnchorCapture >= 350L || scrollSeekPending
			if (withAnchor) lastAnchorCapture = android.os.SystemClock.uptimeMillis()
			evaluateJavascript("window.dsReader?.snapshot($withAnchor)") { json ->
				snapshotInFlight = false
				if (disposed || !continuous || ticket != revision) return@evaluateJavascript
				if (seekTicket != scrollSeekGeneration) { queueSnapshot(); return@evaluateJavascript }
				val result = runCatching { JSONObject(json) }.getOrNull()
				val index = result?.optInt("chapter", -1) ?: -1
				if (scrollSeekPending && index == visibleChapter && result != null && !result.optBoolean("ready")) {
					// Some WebViews apply script scrolling on a later compositor frame.
					// Once the native range exists, help the same request reach its target.
					val wanted = result.optDouble("wanted", Double.NaN)
					val viewport = result.optDouble("viewportWidth", 0.0)
					if (wanted.isFinite() && viewport > 0 && width > 0) {
						val pixels = (wanted * width / viewport).roundToInt().coerceAtLeast(0)
						if (pixels <= maxScroll() + 2 && abs(scrollY - pixels) > 2) scrollTo(0, pixels.coerceAtMost(maxScroll()))
					}
				}
				if (index in urls.indices && result != null && result.optBoolean("ready")) {
					if (!scrollSeekPending || index == visibleChapter) {
						visibleChapter = index
						scrollFraction = result.optDouble("fraction", 0.0).coerceIn(0.0, 1.0)
						scrollOrigin = result.optDouble("origin", 0.0)
						scrollCssWidth = result.optDouble("viewportWidth", 0.0)
						scrollChapterHeight = result.optDouble("chapterHeight", 0.0)
						scrollRange = result.optDouble("range", scrollChapterHeight)
						val coordinate = result.optDouble("coordinate", 0.0)
						val old = capturedPosition?.takeIf { capturedChapter == index && it.layout == layoutKey() }
						// Cheap window snapshots need not replace a useful text anchor.
						if (withAnchor || old == null) {
							capturedPosition = PublisherReadingPosition(false, layoutKey(), coordinate,
								result.optInt("anchor", -1), result.optDouble("inset", 0.0), scrollFraction,
								result.optString("quote"))
							capturedChapter = index
						}
						// A short final scroll may finish inside the anchor throttle window.
						// Capture once more at rest, not on every animation frame.
						if (!withAnchor && (capturedPosition?.let { abs(it.coordinate - coordinate) > 1 } != false) && !trailingAnchorQueued) {
							trailingAnchorQueued = true
							postDelayed({
								trailingAnchorQueued = false
								if (!disposed && continuous) {
									lastAnchorCapture = 0L
									queueSnapshot()
								}
							}, 360L)
						}
						if (initialRestore) android.util.Log.d("HtmlReaderStartup", "restored index=$index coordinate=$coordinate fraction=$scrollFraction anchor=${capturedPosition?.anchor} verification=${result.optJSONObject("restore")}")
						restorePosition = null
						scrollSeekPending = false
						snapshotRetries = 0
						ready = true
						revealInitialPosition()
						onProgress()
					}
				}
				val repeat = snapshotAgain || scrollSeekPending || !ready || result?.optBoolean("ready") != true
				snapshotAgain = false
				if (repeat) {
					if (snapshotRetries++ < (if (initialRestore) 45 else 120)) queueSnapshot()
					else if (scrollSeekPending && !ready) fallbackToSingleChapter()
				}
			}
		}, 65L)
	}

	// A failed sandbox/renderer initialization must not leave a book blank. Older WebViews
	// retain the previous single-visibleChapter renderer for this reader session.
	private fun fallbackToSingleChapter() {
		if (!continuous || disposed || visibleChapter !in urls.indices) return
		startupLog("continuous initialization fallback")
		val index = visibleChapter
		val position = scrollFraction
		continuousDisabled = true
		scrollHostLoaded = false
		scrollHostOpening = false
		scrollHostInitializing = false
		scrollSeekPending = false
		visibleChapter = -1
		openVisible(index, position, saved = restorePosition)
	}

	private fun restoreJson(saved: PublisherReadingPosition?, forPages: Boolean): String = saved?.let {
		it.json().put("exact", it.paged == forPages && it.layout == layoutKey()).toString()
	} ?: "null"

	/** Current precise location; use synchronous page/scroll coordinates even if a JS callback is pending. */
	fun precisePosition(): PublisherReadingPosition? {
		if (!ready || disposed) return restorePosition
		if (visibleChapter !in urls.indices) return null
		val cached = capturedPosition?.takeIf { capturedChapter == visibleChapter && it.layout == layoutKey() && it.paged == paged }
		if (paged) {
			val anchor = pageAnchors.getOrNull(pageIndex)
			return PublisherReadingPosition(true, layoutKey(), pageIndex.toDouble(), anchor?.index ?: -1,
				0.0, fraction, anchor?.quote.orEmpty())
		}
		if (continuous) {
			if (cached == null) return null
			val coordinate = continuousCoordinate() ?: return cached
			return cached.copy(coordinate = coordinate, anchor = if (abs(coordinate - cached.coordinate) <= 3) cached.anchor else -1,
				quote = if (abs(coordinate - cached.coordinate) <= 3) cached.quote else "")
		}
		val coordinate = scrollY / resources.displayMetrics.density.toDouble()
		val anchor = cached?.takeIf { abs(it.coordinate - coordinate) <= 3 }
		return PublisherReadingPosition(false, layoutKey(), coordinate, anchor?.anchor ?: -1, anchor?.inset ?: 0.0, fraction, anchor?.quote.orEmpty())
	}

	/** Cached per-page anchors are immediately available, even on a fast close. */
	fun textAnchor(): PublisherTextAnchor? {
		if (!hasStablePosition) return null
		if (paged) return pageAnchors.getOrNull(pageIndex)
		val cached = capturedPosition?.takeIf { capturedChapter == visibleChapter && it.anchor >= 0 } ?: return null
		val coordinate = if (continuous) continuousCoordinate() ?: return null else scrollY / resources.displayMetrics.density.toDouble()
		// A throttled callback may still describe the previous line. Never save
		// that as the new location; use the live fraction until the next anchor.
		return cached.takeIf { abs(it.coordinate - coordinate) <= 8 }?.textAnchor()
	}

	private fun queueSingleAnchor() {
		if (disposed || continuous || paged || !ready || singleAnchorQueued) return
		singleAnchorQueued = true
		val ticket = revision
		postDelayed({
			singleAnchorQueued = false
			if (disposed || revision != ticket || continuous || paged || !ready) return@postDelayed
			evaluateJavascript("(function(){const p=window.__dsTextPosition;if(!p)return null;return p.capture(document,0,0,innerWidth,innerHeight,false);})()") { json ->
				if (disposed || ticket != revision || !ready || paged || continuous) return@evaluateJavascript
				val value = runCatching { JSONObject(json) }.getOrNull() ?: return@evaluateJavascript
				capturedPosition = PublisherReadingPosition(false, layoutKey(), scrollY / resources.displayMetrics.density.toDouble(),
					value.optInt("anchor", -1), value.optDouble("inset", 0.0), fraction, value.optString("quote"))
				capturedChapter = visibleChapter
				onProgress()
			}
		}, 250L)
	}

	private fun applyStyle(position: Double) {
		cancelPageAnimation()
		ready = false
		pending = position
		val ticket = ++revision
		val styleText = JSONObject.quote(css)
		val titleText = JSONObject.quote(chapterTitles.getOrNull(visibleChapter).orEmpty())
		val pageEndScript = PUBLISHER_PAGE_END_SCRIPT
		val savedPosition = restorePosition
		val savedJson = restoreJson(savedPosition, paged)
		val cacheKey = "$visibleChapter:${layoutKey()}"
		val cachedAnchors = if (paged) pageAnchorCache.get(cacheKey) else null
		val cachedCount = cachedAnchors?.size ?: -1
		pageAnchors = emptyList()
		val script = """
			(function(){
				const ns='http://www.w3.org/1999/xhtml';
				let s=document.getElementById('__dropsauce_style');
				if(!s){s=document.createElementNS(ns,'style');s.id='__dropsauce_style';
					(document.head||document.documentElement).appendChild(s);}
				s.textContent=$styleText;
				const body=document.body;
				if(!body)return;
				${PUBLISHER_COMMENT_FOOTER_SCRIPT}(body);
				${PUBLISHER_READING_ENHANCEMENTS_SCRIPT}(body,$titleText);
				const existing=body.querySelectorAll('b[data-dropsauce-bionic]');
				if(!$bionic){
					existing.forEach(e=>e.replaceWith(document.createTextNode(e.textContent)));
					if(existing.length)body.normalize();
				}else if(existing.length===0){
					const walker=document.createTreeWalker(body,NodeFilter.SHOW_TEXT);
					const nodes=[];
					while(walker.nextNode()){
						const n=walker.currentNode,p=n.parentElement;
						if(p && !p.closest('svg,math,script,style,pre,code,ruby,rt,textarea,button,[data-dropsauce-chapter-heading],[data-dropsauce-scene-break]'))nodes.push(n);
					}
					for(const n of nodes){
						const re=/[A-Za-z]+/g,t=n.nodeValue,f=document.createDocumentFragment();
						let m,last=0,changed=false;
						while((m=re.exec(t))){
							const w=m[0],bounds=[0,4,12,17,24,29,35,42,48],i=bounds.findIndex(v=>w.length<=v);
							const k=Math.max(0,Math.min(w.length,w.length-(i<0?bounds.length:i)));
							if(!k)continue;
							f.append(document.createTextNode(t.slice(last,m.index)));
							const b=document.createElementNS(ns,'b');b.setAttribute('data-dropsauce-bionic','');
							b.textContent=w.slice(0,k);f.append(b,document.createTextNode(w.slice(k)));
							last=m.index+w.length;changed=true;
						}
						if(changed){f.append(document.createTextNode(t.slice(last)));n.replaceWith(f);}
					}
				}
				const count=$pageEndScript($paged,$width,$height);
				const pageWidth=document.documentElement.clientWidth||window.innerWidth;
				const p=$PUBLISHER_TEXT_POSITION_SCRIPT;
				window.__dsTextPosition=p;
				const result={};
				const saved=$savedJson;
				if(saved&&!saved.exact&&saved.anchor>=0){
					const point=p.locate(document,saved.anchor,saved.quote||'');
					if(point){result.page=Math.floor((point.x+window.scrollX+1)/pageWidth);result.y=point.y+window.scrollY-saved.inset;}
				}
				if($paged&&count!==$cachedCount)result.anchors=p.pages(document,pageWidth,count);
				result.count=count;
				if($paged)result.geometry={viewportWidth:pageWidth,viewportHeight:document.documentElement.clientHeight,bodyHeight:body.offsetHeight,scrollWidth:document.documentElement.scrollWidth,scale:window.visualViewport?.scale};
				return result;
			})()
		""".trimIndent()
		evaluateJavascript(script) { json ->
			if (disposed || revision != ticket) return@evaluateJavascript
			startupLog("chapter style and page mapping complete")
			val anchorTarget = runCatching { JSONObject(json) }.getOrNull()
			if (paged) android.util.Log.d("HtmlReaderStartup", "pagination pages=${anchorTarget?.optInt("count")} geometry=${anchorTarget?.optJSONObject("geometry")} native=${width}x${height}")
			val anchors = anchorTarget?.optJSONArray("anchors")
			pageAnchors = if (anchors == null) cachedAnchors?.takeIf { it.size == anchorTarget?.optInt("count", -1) }.orEmpty()
			else List(anchors.length()) { i ->
				anchors.optJSONObject(i)?.let { PublisherTextAnchor(it.optInt("anchor", -1), it.optString("quote")) }
			}
			if (paged && pageAnchors.isNotEmpty() && anchors != null) pageAnchorCache.put(cacheKey, pageAnchors)
			if (!paged) {
				postDelayed({
					if (!disposed && revision == ticket) {
						ready = true
						val y = if (savedPosition?.paged == false && savedPosition.layout == layoutKey()) savedPosition.coordinate else anchorTarget?.optDouble("y", Double.NaN)
						restorePosition = null
						if (y != null && y.isFinite()) scrollTo(0, (y * resources.displayMetrics.density).roundToInt().coerceIn(0, maxScroll())) else seek(pending)
						queueSingleAnchor()
						revealInitialPosition()
						onProgress()
					}
				}, 100L)
				return@evaluateJavascript
			}
			// Wait for Chromium's new layout to reach the compositor before
			// querying the horizontal range. No fixed delay on ordinary page turns.
			var completed = false
			fun finish() {
				if (completed || disposed || revision != ticket) return
				completed = true
				ready = true
				val page = if (savedPosition?.paged == true && savedPosition.layout == layoutKey()) savedPosition.coordinate.roundToInt()
				else anchorTarget?.optInt("page", -1)?.takeIf { it >= 0 }
					?: savedPosition?.takeIf { it.paged && it.coordinate >= 0 }?.coordinate?.roundToInt()
				restorePosition = null
				if (page != null) settlePage(page, false) else seek(pending)
				revealInitialPosition()
				revealChapterWhenDrawn()
			}
			postVisualStateCallback(ticket.toLong(), object : WebView.VisualStateCallback() {
				override fun onComplete(requestId: Long) = finish()
			})
			// Some WebViews defer visual callbacks until another invalidation.
			postDelayed({ finish() }, 160L)
			invalidate()
		}
	}

	private fun cancelChapterTransition() {
		chapterTransitionGeneration++
		val transition = chapterTransition
		chapterTransition = null
		transition?.close()
	}

	private fun revealChapterWhenDrawn() {
		val transition = chapterTransition ?: return
		val ticket = revision
		fun reveal() {
			if (!disposed && ready && paged && ticket == revision && chapterTransition === transition) {
				transition.reveal()
			}
		}
		// Wait for the incoming first/last page to reach the compositor after seek.
		postVisualStateCallback(ticket.toLong(), object : WebView.VisualStateCallback() {
			override fun onComplete(requestId: Long) = reveal()
		})
		postDelayed({ reveal() }, 200L)
		invalidate()
	}

	private fun pageOffset(page: Int): Int =
		PublisherPageGeometry.offset(page, pageCount, maxScroll())

	private fun cancelPageAnimation() {
		val previous = pageAnimation
		pageAnimation = null
		previous?.cancel()
	}

	private fun settlePage(index: Int, animate: Boolean) {
		if (!ready || !paged || disposed) return
		val count = pageCount.coerceAtLeast(1)
		val targetPage = index.coerceIn(0, count - 1)
		val target = pageOffset(targetPage)
		cancelPageAnimation()
		settledPage = targetPage
		pending = PublisherPageGeometry.fraction(targetPage, count)
		if (!animate || !animatePages() || scrollX == target) {
			scrollTo(target, 0)
			onProgress()
			return
		}
		val animator = ValueAnimator.ofInt(scrollX, target).apply {
			duration = (100L + 110L * abs(target - scrollX) / width.coerceAtLeast(1)).coerceIn(100L, 210L)
			interpolator = DecelerateInterpolator()
			addUpdateListener { animation -> scrollTo(animation.animatedValue as Int, 0) }
			addListener(object : AnimatorListenerAdapter() {
				override fun onAnimationEnd(animation: Animator) {
					if (pageAnimation !== animation || disposed) return
					pageAnimation = null
					scrollTo(target, 0)
					onProgress()
				}
			})
		}
		pageAnimation = animator
		animator.start()
	}

	fun seek(position: Double, animate: Boolean = false) {
		restorePosition = null
		pending = position.coerceIn(0.0, 1.0)
		if (continuous) { if (visibleChapter >= 0) openContinuous(visibleChapter, pending); return }
		if (!ready || disposed) return
		if (paged) {
			settlePage(PublisherPageGeometry.index(pending, pageCount), animate)
			return
		}
		scrollTo(0, (maxScroll() * pending).roundToInt())
		queueSingleAnchor()
		onProgress()
	}

	fun step(delta: Int) {
		if (!ready || delta == 0 || chapterTransition != null) return
		if (continuous) { scrollBy(0, (height * 0.9 * delta).roundToInt()); return }
		if (paged) {
			val target = pageIndex + delta
			when {
				target >= pageCount && visibleChapter < urls.lastIndex -> openVisible(visibleChapter + 1, 0.0, animateBoundary = true)
				target < 0 && visibleChapter > 0 -> openVisible(visibleChapter - 1, 1.0, animateBoundary = true)
				else -> settlePage(target, true)
			}
			return
		}
		val current = scrollY
		val max = maxScroll()
		val step = (height * 0.9).roundToInt().coerceAtLeast(1)
		when {
			delta > 0 && current >= max - 2 -> openVisible(visibleChapter + 1, 0.0)
			delta < 0 && current <= 2 -> openVisible(visibleChapter - 1, 1.0)
			else -> scrollTo(0, (current + step * delta).coerceIn(0, max))
		}
	}

	fun scrollPixels(delta: Int): Boolean {
		if (!ready || paged || delta == 0) return false
		if (continuous) {
			if (!canScrollVertically(if (delta > 0) 1 else -1)) { queueSnapshot(); return false }
			scrollBy(0, delta)
			return true
		}
		if (!canScrollVertically(if (delta > 0) 1 else -1)) {
			val target = visibleChapter + if (delta > 0) 1 else -1
			if (target !in urls.indices) return false
			openVisible(target, if (delta > 0) 0.0 else 1.0)
			return true
		}
		scrollBy(0, delta)
		return true
	}

	override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
		super.onScrollChanged(l, t, oldl, oldt)
		// CSS overflow:hidden still permits programmatic scrolling (e.g. anchor
		// navigation or selection). Never let that expose space below a page.
		if (paged && t != 0 && !correctingVerticalScroll && !disposed) {
			correctingVerticalScroll = true
			try { scrollTo(l, 0) } finally { correctingVerticalScroll = false }
		}
		if (continuous) { snapshotRetries = 0; queueSnapshot() }
		else if (ready && !disposed && !paged) queueSingleAnchor()
		else if (paged && ready && !disposed && !pageTouchActive && pageAnimation == null) reconcilePage()
	}

	// Links within a chapter can scroll Chromium directly to an anchor. Snap that
	// movement back to a complete page too, without treating animation frames as progress.
	private fun reconcilePage() {
		if (pageReconcileQueued || chapterTransition != null || scrollX == pageOffset(settledPage)) return
		pageReconcileQueued = true
		val ticket = revision
		postDelayed({
			pageReconcileQueued = false
			if (!disposed && paged && ready && !pageTouchActive && pageAnimation == null && chapterTransition == null && ticket == revision) {
				val count = pageCount
				val target = PublisherPageGeometry.index(scrollX.toDouble() / maxScroll().coerceAtLeast(1), count)
				if (target != pageIndex || abs(scrollX - pageOffset(target)) > 2) settlePage(target, false)
			}
		}, 48L)
	}

	override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
		val position = if (paged && ready) pending else fraction
		val exact = precisePosition()
		super.onSizeChanged(w, h, oldw, oldh)
		if (!paged || !documentReady || disposed || w <= 0 || h <= 0 || (w == oldw && h == oldh)) return
		cancelChapterTransition()
		val generation = ++pageResizeGeneration
		val ticket = revision
		postDelayed({
			if (!disposed && paged && documentReady && ticket == revision && pageResizeGeneration == generation) {
				restorePosition = exact ?: restorePosition
				applyStyle(position)
			}
		}, 80L)
	}

	override fun onTouchEvent(event: MotionEvent): Boolean {
		if (paged && chapterTransition != null) {
			pageTouchActive = false
			swipe = false
			verticalGesture = false
			return true
		}
		when (event.actionMasked) {
			MotionEvent.ACTION_DOWN -> {
				downX = event.x; downY = event.y
				startFraction = fraction; swipe = false; multiTouch = false; verticalGesture = false
				pageTouchActive = paged && ready
				if (pageTouchActive) {
					cancelPageAnimation()
					gesturePage = pageIndex
					scrollTo(pageOffset(gesturePage), 0)
				}
			}
			MotionEvent.ACTION_POINTER_DOWN -> multiTouch = true
			MotionEvent.ACTION_MOVE -> {
				val dx = event.x - downX
				val dy = event.y - downY
				if (pageTouchActive && ready && paged && !multiTouch && !swipe && !verticalGesture &&
					maxOf(abs(dx), abs(dy)) > touchSlop) {
					val cancel = MotionEvent.obtain(event)
					cancel.action = MotionEvent.ACTION_CANCEL
					super.onTouchEvent(cancel)
					cancel.recycle()
					swipe = abs(dx) > abs(dy) * 1.15f
					verticalGesture = !swipe
					parent?.requestDisallowInterceptTouchEvent(true)
				}
				if (verticalGesture) return true
				if (swipe) {
					if (animatePages()) {
						val shift = if (rtl) dx else -dx
						val lower = pageOffset(gesturePage - 1)
						val upper = pageOffset(gesturePage + 1)
						scrollTo((pageOffset(gesturePage) + shift.roundToInt()).coerceIn(lower, upper), 0)
					}
					return true
				}
			}
			MotionEvent.ACTION_UP -> {
				pageTouchActive = false
				if (verticalGesture) {
					verticalGesture = false
					if (scrollY != 0) scrollTo(scrollX, 0)
					return true
				}
				if (swipe) {
					swipe = false
					val dx = event.x - downX
					val elapsed = event.eventTime - event.downTime
					val commit = abs(dx) >= width * .12f || (elapsed < 250L && abs(dx) >= touchSlop * 2)
					if (!multiTouch && commit) step(if ((dx < 0) != rtl) 1 else -1)
					else settlePage(gesturePage, true)
					return true
				}
				val result = super.onTouchEvent(event)
				if (paged && ready && !multiTouch) reconcilePage()
				val dy = event.y - downY
				if (ready && !continuous && !paged && !multiTouch && abs(dy) > 64 * resources.displayMetrics.density &&
					abs(dy) > abs(event.x - downX) * 1.5f) {
					if (dy < 0 && startFraction >= 0.99) openVisible(visibleChapter + 1, 0.0)
					if (dy > 0 && startFraction <= 0.01) openVisible(visibleChapter - 1, 1.0)
					if (dy < 0 && maxScroll() == 0) openVisible(visibleChapter + 1, 0.0)
				}
				return result
			}
			MotionEvent.ACTION_CANCEL -> {
				pageTouchActive = false
				if (verticalGesture) { verticalGesture = false; return true }
				if (swipe) {
					swipe = false
					settlePage(gesturePage, true)
					return true
				}
			}
		}
		return super.onTouchEvent(event)
	}

	fun dispose() {
		disposed = true
		cancelChapterTransition()
		cancelPageAnimation()
		ready = false
		revision++
		stopLoading()
		(parent as? android.view.ViewGroup)?.removeView(this)
		destroy()
		pageAnchorCache.evictAll()
		epubResources.close()
	}
}
