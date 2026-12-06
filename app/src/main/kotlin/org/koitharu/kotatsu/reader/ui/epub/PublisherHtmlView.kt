package org.koitharu.kotatsu.reader.ui.epub

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.net.Uri
import android.view.ActionMode
import android.view.ContextThemeWrapper
import android.view.Menu
import android.view.MenuItem
import android.graphics.Rect
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.VelocityTracker
import android.widget.OverScroller
import android.view.animation.DecelerateInterpolator
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import org.json.JSONArray
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.logs.AppLogger
import org.koitharu.kotatsu.core.logs.breadcrumb
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/** One local-only Chromium surface, reused for the lifetime of the reader. */
internal data class PublisherHtmlTextSelection(val chapter: Int, val start: PublisherTextAnchor, val end: PublisherTextAnchor, val text: String)
internal data class PublisherHtmlTextPoint(val chapter: Int, val anchor: PublisherTextAnchor)

internal class PublisherHtmlView(
	context: Context,
	chapters: List<PublisherHtmlChapter>,
	customFont: File,
	private val onProgress: () -> Unit,
	hiddenChapterIndices: Set<Int> = emptySet(),
	private val animatePages: () -> Boolean = { true },
	private val remote: PublisherRemoteContent? = null,
	downloaded: Set<Pair<File, String>> = emptySet(),
) : WebView(ContextThemeWrapper(context, R.style.ThemeOverlay_Kotatsu_EpubHtmlSelectableText)) {
	private val epubResources = PublisherHtmlResources(chapters.mapNotNull { it.archive }.distinct(), customFont, remote, downloaded)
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
	private var completedPagedLayout: String? = null
	private var logicalPages: PublisherLogicalPages? = null
	private val pageAnchorCache = android.util.LruCache<String, List<PublisherTextAnchor?>>(5)
	private var singleAnchorQueued = false
	private var singleCssWidth = 0.0
	private var initialRestore = true
	private var initialRevealRequest: Pair<Int, Int>? = null
	private var afterInitialDraw: (() -> Unit)? = null
	val awaitingInitialPaint: Boolean get() = continuous && initialRestore
	private val startupCover = android.graphics.drawable.ColorDrawable(android.graphics.Color.WHITE)
	private fun layoutKey() = "${width}x${height}:${resources.displayMetrics.density}:${css.hashCode()}:$bionic:$rtl"
	private var snapshotQueued = false
	private var snapshotInFlight = false
	private var snapshotAgain = false
	private var scrollSeekPending = false
	private var scrollSeekGeneration = 0
	private var scrollSeekStartedAt = 0L
	private var snapshotRetries = 0
	private var lastDiagnosticSample = 0L
	private val continuous get() = !paged && epubResources.supportsContinuous && scrollUrl != null && !continuousDisabled
	private var visibleChapter: Int = -1
	val chapter: Int get() = originalIndices.getOrNull(visibleChapter) ?: -1
	private val failedChapterRequests = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
	val chapterError: Throwable? get() = urls.getOrNull(visibleChapter)?.let(epubResources::remoteChapterEntry)?.let { remote?.failure(it) }
	val chapterLoadFailed: Boolean get() = visibleChapter in failedChapterRequests ||
		urls.getOrNull(visibleChapter)?.let(epubResources::remoteChapterEntry)?.let { remote?.failed(it) } == true
	var scrollRestoreFailed = false
		private set
	val hasStablePosition: Boolean get() = ready && !disposed && nativeZoom == null && zoomRecoveryPosition == null && zoomAction == null && !previewActive && !sliderJumpPending &&
		(!paged || completedPagedLayout == layoutKey()) && visibleChapter in urls.indices && !chapterLoadFailed
	private var ready = false
	private var documentReady = false
	private var disposed = false
	private var pending = 0.0
	private var revision = 0
	private var css = ""
	private var styleRequest: Runnable? = null
	private var styleRequestCount = 0
	private var previewAnchor: PublisherReadingPosition? = null
	private var previewActive = false
	private var previewCss: String? = null
	private var previewQueued = false
	private var previewInFlight = false
	private var previewGeneration = 0
	// DOM columns and reading history are independent of the physical zoomed
	// scroll extent. The browser's visualViewport is the authority for zoom.
	private data class NativeZoom(val position: PublisherReadingPosition, val pages: PublisherLogicalPages?,
		val baseX: Int, val baselineRange: Int, val chapter: Int, val baselineWidth: Int,
		var actual: Double = 1.0, var target: Float? = null, var attempts: Int = 0,
		var verifying: Boolean = false, var unitSamples: Int = 0, var touchActive: Boolean = false,
		var generation: Int = 0, var gestureStarted: Long = 0L, var gestureSamples: Int = 0,
		var panClamps: Int = 0)
	private var nativeZoom: NativeZoom? = null
	private var zoomCheck: Runnable? = null
	private var zoomAction: (() -> Unit)? = null
	private var zoomRecoveryPosition: PublisherReadingPosition? = null
	private var zoomRecoveryAttempts = 0
	private var continuousZoomRecoveryVerified = false
	private var browserTouchStarted = false
	private var browserZoomAnimator: ValueAnimator? = null
	private var browserZoomPreparing = false
	private var zoomLayoutDirty = false
	private var correctingZoomPan = false
	private var zoomPanCheckQueued = false
	private var zoomGestureNumber = 0
	private var zoomFrameProbe: android.view.Choreographer.FrameCallback? = null
	private var zoomFrameCount = 0
	private var zoomMaxFrameGap = 0L
	private var zoomLateFrameGaps = 0

	val isHtmlZoomActive: Boolean get() = nativeZoom != null || zoomRecoveryPosition != null
	val usesBrowserZoom: Boolean get() = paged || continuous
	private val canUseBrowserZoom get() = !disposed && !warmStandby && ready && !previewActive &&
		!scrollSeekPending && !hasTextSelection && usesBrowserZoom

	private fun setBrowserZoomEnabled(enabled: Boolean) {
		settings.displayZoomControls = false
		if (settings.builtInZoomControls != enabled) settings.builtInZoomControls = enabled
		if (settings.supportZoom() != enabled) settings.setSupportZoom(enabled)
	}

	private fun beginBrowserZoom(): NativeZoom? {
		nativeZoom?.let { return it }
		if (!canUseBrowserZoom || !hasStablePosition) return null
		val saved = precisePosition()?.copy(fraction = fraction) ?: return null
		val pages = if (paged) logicalPages ?: return null else null
		stopScrollMomentum("browser zoom")
		prefetchRequest?.let(::removeCallbacks)
		prefetchRequest = null
		prefetchGeneration++
		prefetchTask?.cancel(true)
		lastPrefetchChapter = -1
		pageResizeGeneration++
		parkForBoundary()
		velocityTracker?.recycle()
		velocityTracker = null
		pageTouchActive = false
		swipe = false
		verticalGesture = false
		val state = NativeZoom(saved,pages,if (paged) pageOffset(pageIndex) else 0,maxScroll(),visibleChapter,width)
		nativeZoom = state
		speechQuery++
		if (continuous) {
			scrollSeekGeneration++
			evaluateJavascript("window.dsReader?.freezeZoom(true)",null)
		}
		setBrowserZoomEnabled(true)
		breadcrumb("HtmlReader") { "browser zoom begin chapter=$chapter mode=$diagnosticMode page=$pageIndex range=${state.baselineRange}" }
		return state
	}

	// Discrete button/double-tap requests only; real pinches go to Chromium.
	fun adjustBrowserZoom(multiplier: Float, toggle: Boolean = false): Boolean {
		if (!canUseBrowserZoom || zoomRecoveryPosition != null) return false
		val state = beginBrowserZoom() ?: return false
		if (state.touchActive) return true
		val base = state.target?.toDouble() ?: state.actual
		val target = if (toggle) (if (base > 1.01) 1f else 2f)
			else (base*multiplier).toFloat().coerceIn(1f,2.5f)
		animateBrowserScale(state,target)
		return true
	}

	fun resetBrowserZoom() {
		nativeZoom?.let { requestBrowserScale(it,1f) }
	}

	private fun cancelBrowserZoomAnimation() {
		val old = browserZoomAnimator
		browserZoomPreparing = false
		browserZoomAnimator = null
		old?.cancel()
		if (old != null) stopZoomFrameProbe()
	}

	// Animate discrete zoom requests on the display clock without querying JS
	// on every frame. Pinches cancel this animation and stay browser-owned.
	private fun animateBrowserScale(state: NativeZoom,target: Float) {
		cancelBrowserZoomAnimation()
		zoomCheck?.let(::removeCallbacks)
		zoomCheck = null
		state.target = target
		state.attempts = 0
		state.unitSamples = 0
		val generation = ++state.generation
		browserZoomPreparing = true
		readVisualScale { measured ->
			if (disposed || nativeZoom !== state || state.touchActive || generation != state.generation) return@readVisualScale
			browserZoomPreparing = false
			val start = measured.takeIf { it.isFinite() && it > 0 } ?: state.actual
			state.actual = start
			if (PublisherZoomGeometry.reached(start,target)) {
				updateNativeZoom(state)
				return@readVisualScale
			}
			var requested = start
			val animation = ValueAnimator.ofFloat(start.toFloat(),target).apply {
				duration = 220L
				interpolator = android.view.animation.DecelerateInterpolator()
				addUpdateListener {
					if (nativeZoom !== state || state.touchActive || generation != state.generation) return@addUpdateListener
					val next = (it.animatedValue as Float).toDouble()
					if (kotlin.math.abs(next-requested) >= 0.005 || it.animatedFraction >= 1f) {
						if (runCatching { zoomBy((next/requested).toFloat().coerceIn(0.01f,100f)) }.isSuccess) requested = next
					}
				}
				addListener(object : android.animation.AnimatorListenerAdapter() {
					override fun onAnimationEnd(animation: android.animation.Animator) {
						if (browserZoomAnimator !== animation) return
						browserZoomAnimator = null
						stopZoomFrameProbe()
						if (!disposed && nativeZoom === state && generation == state.generation) {
							scheduleZoomCheck(state,40L)
						}
					}
				})
			}
			browserZoomAnimator = animation
			startZoomFrameProbe()
			breadcrumb("HtmlReader") { "browser zoom animation chapter=$chapter from=$start target=$target durationMs=220" }
			animation.start()
		}
	}

	private fun requestBrowserScale(state: NativeZoom,target: Float) {
		cancelBrowserZoomAnimation()
		zoomCheck?.let(::removeCallbacks)
		zoomCheck = null
		state.target = target
		state.attempts = 0
		state.unitSamples = 0
		state.generation++
		if (!state.touchActive) updateNativeZoom(state)
	}

	private fun readVisualScale(callback: (Double) -> Unit) {
		evaluateJavascript("window.visualViewport ? window.visualViewport.scale : null") { raw ->
			callback(raw?.toDoubleOrNull() ?: Double.NaN)
		}
	}

	private fun scheduleZoomCheck(state: NativeZoom, delay: Long = 60L) {
		if (disposed || nativeZoom !== state || state.touchActive || browserZoomPreparing || browserZoomAnimator != null || zoomCheck != null) return
		val check = Runnable {
			zoomCheck = null
			updateNativeZoom(state)
		}
		zoomCheck = check
		postDelayed(check,delay)
	}

	private fun updateNativeZoom(state: NativeZoom) {
		if (disposed || nativeZoom !== state || state.touchActive || browserZoomPreparing || browserZoomAnimator != null || state.verifying || zoomCheck != null) return
		state.verifying = true
		val generation = state.generation
		readVisualScale { measured ->
			if (disposed || nativeZoom !== state) return@readVisualScale
			state.verifying = false
			if (state.touchActive || browserZoomPreparing || browserZoomAnimator != null) return@readVisualScale
			if (generation != state.generation) { updateNativeZoom(state); return@readVisualScale }
			if (measured.isFinite() && measured > 0) state.actual = measured
			constrainZoomPage(state)
			val target = state.target
			val range = maxScroll()
			val atUnit = PublisherZoomGeometry.isUnit(measured)
			val rangeRestored = PublisherZoomGeometry.rangeRestored(range,state.baselineRange)
			if (target == null && !atUnit && measured.isFinite() && measured > 1.02) {
				breadcrumb("HtmlReader") { "browser pinch settled chapter=$chapter scale=$measured page=$pageIndex" }
				diagnoseZoom(measured.toFloat(),0f,0f)
				return@readVisualScale
			}
			if ((target == null || target <= 1f) && atUnit && (rangeRestored || !paged || zoomLayoutDirty)) {
				state.unitSamples++
				if (state.unitSamples < 2) scheduleZoomCheck(state,40L)
				else finishNativeZoom(state)
				return@readVisualScale
			}
			state.unitSamples = 0
			if (target != null && target > 1f && PublisherZoomGeometry.reached(measured,target)) {
				state.target = null
				state.attempts = 0
				breadcrumb("HtmlReader") { "browser button zoom settled chapter=$chapter scale=$measured" }
				diagnoseZoom(measured.toFloat(),0f,0f)
				return@readVisualScale
			}
			if (state.attempts >= 5) {
				if (atUnit && (rangeRestored || !paged)) finishNativeZoom(state)
				else recoverNativeZoom(state,"verification exhausted")
				return@readVisualScale
			}
			state.attempts++
			val factor = PublisherZoomGeometry.requestFactor(state.actual,target ?: 1f)
			val completed = measured.isFinite() && measured > 0 && runCatching { zoomBy(factor) }.isSuccess
			breadcrumb("HtmlReader") { "native zoom requested=${target ?: 1f} actual=$measured factor=$factor requestCompleted=$completed attempt=${state.attempts} nativeRange=$range baseline=${state.baselineRange} chapter=$chapter" }
			scheduleZoomCheck(state)
		}
	}

	// Chromium owns the gesture and rendering, but its scroll range spans all
	// columns. Keep the native viewport within the page captured on entry.
	// Only correct an actual boundary violation, never ordinary in-page pan.
	private fun constrainZoomPage(state: NativeZoom) {
		val pages = state.pages ?: return
		if (disposed || nativeZoom !== state || !paged || correctingZoomPan ||
			zoomLayoutDirty || width != state.baselineWidth || width <= 0) return
		val bounds = PublisherZoomGeometry.pagePanBounds(pages,
			state.position.coordinate.roundToInt(),state.baselineWidth,maxScroll(),width)
		val target = scrollX.coerceIn(bounds.first,bounds.last)
		if (target == scrollX) return
		state.panClamps++
		correctingZoomPan = true
		try { scrollTo(target,scrollY) } finally { correctingZoomPan = false }
	}

	// Scale callbacks can precede the compositor's updated scroll range.
	// Coalesce a follow-up on the next display frame; scrolling itself is
	// constrained immediately. No JS polling or extra zoom requests.
	private fun queueZoomPanCheck() {
		if (zoomPanCheckQueued || disposed || nativeZoom?.pages == null) return
		zoomPanCheckQueued = true
		postOnAnimation {
			zoomPanCheckQueued = false
			nativeZoom?.let(::constrainZoomPage)
		}
	}

	private fun cancelBrowserMotion() {
		// A pinch release can leave native momentum running. Stop it before
		// our exact scale-one anchor restore, without starting a tap.
		val time = now()
		val event = MotionEvent.obtain(time,time,MotionEvent.ACTION_DOWN,width/2f,height/2f,0)
		super.onTouchEvent(event)
		event.action = MotionEvent.ACTION_CANCEL
		super.onTouchEvent(event)
		event.recycle()
	}

	private fun finishNativeZoom(state: NativeZoom) {
		if (nativeZoom !== state || disposed) return
		zoomCheck?.let(::removeCallbacks)
		zoomCheck = null
		val action = zoomAction
		zoomAction = null
		cancelBrowserMotion()
		if (paged && state.pages != null) {
			logicalPages = state.pages
			settledPage = state.position.coordinate.roundToInt().coerceIn(0,state.pages.count-1)
			pending = state.position.fraction
			scrollTo(state.baseX,0)
		}
		nativeZoom = null
		setBrowserZoomEnabled(usesBrowserZoom)
		breadcrumb("HtmlReader") { "native zoom reset chapter=$chapter actual=${state.actual} page=$settledPage pages=$pageCount range=${maxScroll()}" }
		if (continuous) {
			// Keep navigation deferred until the unzoomed anchor seek settles.
			zoomLayoutDirty = false
			zoomRecoveryPosition = state.position
			continuousZoomRecoveryVerified = true
			zoomAction = action
			evaluateJavascript("window.dsReader?.freezeZoom(false)",null)
			openContinuous(state.chapter,state.position.fraction,state.position)
		} else if (zoomLayoutDirty) {
			zoomLayoutDirty = false
			restorePosition = state.position.copy(layout = "")
			zoomAction = action
			applyStyle(state.position.fraction)
		} else if (action != null) {
			val ticket = revision
			action()
			if (!disposed && revision == ticket && hasStablePosition) onProgress()
		} else {
			onProgress()
			drainSpeech()
			schedulePagedPrefetch()
		}
	}

	private fun recoverNativeZoom(state: NativeZoom, reason: String) {
		if (disposed || nativeZoom !== state) return
		zoomCheck?.let(::removeCallbacks)
		zoomCheck = null
		zoomLayoutDirty = false
		zoomRecoveryPosition = state.position
		zoomRecoveryAttempts = 0
		continuousZoomRecoveryVerified = false
		nativeZoom = null
		ready = false
		documentReady = false
		restorePosition = state.position
		pending = state.position.fraction
		revision++
		setBrowserZoomEnabled(false)
		breadcrumb("HtmlReader") { "native zoom recovery chapter=$chapter reason=$reason actual=${state.actual} coordinate=${state.position.coordinate} pages=${state.pages?.count}" }
		if (continuous) {
			scrollHostLoaded = false
			scrollHostOpening = false
			scrollHostInitializing = false
			openContinuous(state.chapter,state.position.fraction,state.position)
		} else loadUrl(urls[visibleChapter].toString())
	}

	private fun leaveNativeZoom(action: () -> Unit): Boolean {
		if (zoomRecoveryPosition != null) {
			zoomAction = action
			return true
		}
		val state = nativeZoom ?: return false
		zoomAction = action
		requestBrowserScale(state,1f)
		return true
	}

	private fun startZoomFrameProbe() {
		stopZoomFrameProbe(false)
		zoomGestureNumber++
		if (!AppLogger.isRecording) return
		zoomFrameCount = 0
		zoomMaxFrameGap = 0L
		zoomLateFrameGaps = 0
		val clock = android.view.Choreographer.getInstance()
		val probe = object : android.view.Choreographer.FrameCallback {
			private var previous = 0L
			override fun doFrame(frameTimeNanos: Long) {
				if (disposed || zoomFrameProbe !== this) return
				if (previous != 0L) {
					val gap = frameTimeNanos-previous
					zoomMaxFrameGap = maxOf(zoomMaxFrameGap,gap)
					if (gap > 25_000_000L) zoomLateFrameGaps++
				}
				previous = frameTimeNanos
				zoomFrameCount++
				clock.postFrameCallback(this)
			}
		}
		zoomFrameProbe = probe
		clock.postFrameCallback(probe)
	}

	private fun stopZoomFrameProbe(report: Boolean = true) {
		val probe = zoomFrameProbe ?: return
		zoomFrameProbe = null
		android.view.Choreographer.getInstance().removeFrameCallback(probe)
		if (report) breadcrumb("HtmlReader") {
			"zoom ui frame clock chapter=$chapter gesture=$zoomGestureNumber callbacks=$zoomFrameCount maxGapMs=${zoomMaxFrameGap/1_000_000.0} gapsOver25ms=$zoomLateFrameGaps"
		}
	}

	private fun browserTouch(event: MotionEvent): Boolean {
		val state = nativeZoom ?: return true
		when (event.actionMasked) {
			MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
				cancelBrowserZoomAnimation()
				if (!state.touchActive) {
					state.gestureStarted = now(); state.gestureSamples = 0
					state.panClamps = 0
					startZoomFrameProbe()
				}
				state.touchActive = true
				state.target = null
				state.generation++
				state.attempts = 0
				state.unitSamples = 0
				zoomCheck?.let(::removeCallbacks)
				zoomCheck = null
			}
		}
		if (event.actionMasked == MotionEvent.ACTION_MOVE) state.gestureSamples += 1+event.historySize
		super.onTouchEvent(event)
		constrainZoomPage(state)
		if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
			breadcrumb("HtmlReader") { "browser zoom gesture end chapter=$chapter elapsedMs=${now()-state.gestureStarted} samples=${state.gestureSamples} pagePanClamps=${state.panClamps}" }
			stopZoomFrameProbe()
			state.touchActive = false
			browserTouchStarted = false
			parent?.requestDisallowInterceptTouchEvent(false)
			if (zoomAction != null) state.target = 1f
			scheduleZoomCheck(state,40L)
		}
		return true
	}

	private fun enterBrowserPinch(event: MotionEvent): Boolean {
		if (event.pointerCount != 2) return false
		val wasStarted = browserTouchStarted
		beginBrowserZoom() ?: return false
		parent?.requestDisallowInterceptTouchEvent(true)
		// Zoom is already enabled before DOWN. Preserve the original stream
		// unless a one-finger page/scroll gesture has already cancelled it.
		if (wasStarted) return browserTouch(event)
		val i = if (event.actionIndex == 0) 1 else 0
		val properties = MotionEvent.PointerProperties().also { event.getPointerProperties(i,it) }
		val coords = MotionEvent.PointerCoords().also { event.getPointerCoords(i,it) }
		val down = MotionEvent.obtain(event.downTime,event.eventTime,MotionEvent.ACTION_DOWN,1,
			arrayOf(properties),arrayOf(coords),event.metaState,event.buttonState,
			event.xPrecision,event.yPrecision,event.deviceId,event.edgeFlags,event.source,event.flags)
		super.onTouchEvent(down)
		down.recycle()
		browserTouchStarted = true
		return browserTouch(event)
	}

	private var styleRequestedAt = 0L
	private var chapterOpenedAt = 0L
	var warmStandby = false
	var onPreparedBoundary: ((Int, Double, Boolean) -> Boolean)? = null
	val canPrepareNeighbours get() = paged && hasStablePosition && !hasTextSelection && !warmStandby && scaleX == 1f && scaleY == 1f
	fun adjacentChapter(delta: Int): Int? = originalIndices.getOrNull(visibleChapter + delta)
	fun parkForBoundary() {
		cancelChapterTransition()
		cancelPageAnimation()
		speechRequest = null
		speechQuery++
		if (paged && ready) scrollTo(pageOffset(pageIndex), 0)
	}
	fun prepareLike(source: PublisherHtmlView) {
		configure(source.css, source.scrollBackground, source.paged, source.rtl, source.bionic)
	}
	fun matchesConfiguration(style: String, background: Int, paginated: Boolean, rightToLeft: Boolean, boldPrefixes: Boolean): Boolean =
		!previewActive && styleRequest == null && css == style && scrollBackground == background && paged == paginated &&
			rtl == rightToLeft && bionic == boldPrefixes

	fun matchesPreparedLayout(source: PublisherHtmlView): Boolean =
		paged && source.paged && layoutKey() == source.layoutKey() && css == source.css && scrollBackground == source.scrollBackground

	fun preparedFor(source: PublisherHtmlView, chapter: Int, fraction: Double): Boolean =
		warmStandby && hasStablePosition && this.chapter == chapter && matchesPreparedLayout(source) &&
			pageIndex == PublisherPageGeometry.index(fraction, pageCount)

	private val prefetchExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
	private var prefetchTask: java.util.concurrent.Future<*>? = null
	private var prefetchRequest: Runnable? = null
	@Volatile private var prefetchGeneration = 0
	private var lastPrefetchChapter = -1
	private fun now() = android.os.SystemClock.uptimeMillis()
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
	private var gestureStartX = 0
	private var interruptedPage: Int? = null
	private var velocityTracker: VelocityTracker? = null
	private val flingMin = ViewConfiguration.get(context).scaledMinimumFlingVelocity
	private val flingMax = ViewConfiguration.get(context).scaledMaximumFlingVelocity
	// RecyclerView uses the platform spline fling with the device's velocity
	// limits. Own continuous drags/flings rather than stack Chromium's physics
	// on top of our virtual chapter window. Relative deltas survive rebasing.
	private val scrollFling = OverScroller(context)
	private var scrollFlingLast = 0
	private var scrollFlingStarted = 0L
	private var scrollFlingDistance = 0L
	private var continuousTracker: VelocityTracker? = null
	private var continuousPointer = -1
	private var continuousDownY = 0f
	private var continuousLastY = 0f
	private var continuousRemainder = 0f
	private var continuousInterruptedFling = false
	// Slight launch calibration for the WebView/virtual-frame path. Preserve
	// native touch distance, friction and ViewConfiguration's hard velocity cap.
	private val continuousFlingGain = 1.12f
	private var continuousDragging = false
	private var continuousConsumed = false
	private val scrollFlingFrame = object : Runnable {
		override fun run() {
			if (disposed || !continuous || !ready || scrollSeekPending || hasTextSelection) {
				stopScrollMomentum("reader state changed")
				return
			}
			if (!scrollFling.computeScrollOffset()) {
				stopScrollMomentum("completed")
				queueSnapshot()
				return
			}
			val next = scrollFling.currY
			val dy = next - scrollFlingLast
			scrollFlingLast = next
			val before = scrollY
			scrollTo(0, PublisherScrollMotion.advance(before, dy, maxScroll()))
			scrollFlingDistance += (scrollY - before).toLong()
			if (dy != 0 && scrollY == before && !canScrollVertically(if (dy > 0) 1 else -1)) {
				stopScrollMomentum("window edge")
				queueSnapshot()
			} else postOnAnimation(this)
		}
	}

	fun stopScrollMomentum(reason: String = "navigation") {
		removeCallbacks(scrollFlingFrame)
		if (!scrollFling.isFinished) scrollFling.forceFinished(true)
		if (scrollFlingStarted != 0L) {
			breadcrumb("HtmlReader") { "continuous fling stop reason=$reason elapsedMs=${now()-scrollFlingStarted} distance=$scrollFlingDistance chapter=$chapter" }
			scrollFlingStarted = 0L
		}
		continuousTracker?.recycle()
		continuousTracker = null
		continuousPointer = -1
		continuousDragging = false
		continuousRemainder = 0f
	}

	private fun startContinuousFling(rawVelocity: Float) {
		val velocity = PublisherScrollMotion.velocity(rawVelocity, flingMin, flingMax, continuousFlingGain)
		if (velocity == 0 || !canScrollVertically(if (velocity > 0) 1 else -1)) return
		scrollFling.forceFinished(true)
		scrollFlingLast = 0
		scrollFlingStarted = now()
		scrollFlingDistance = 0L
		scrollFling.fling(0, 0, 0, velocity, 0, 0, -Int.MAX_VALUE / 4, Int.MAX_VALUE / 4)
		breadcrumb("HtmlReader") { "continuous fling start chapter=$chapter raw=$rawVelocity velocity=$velocity gain=$continuousFlingGain min=$flingMin max=$flingMax friction=${ViewConfiguration.getScrollFriction()} projected=${scrollFling.finalY}" }
		postOnAnimation(scrollFlingFrame)
	}

	// Let Chromium receive a normal tap/long-press until vertical touch slop
	// is crossed. Cancel that stream before it can start its own fling.
	private fun continuousTouch(event: MotionEvent): Boolean {
		when (event.actionMasked) {
			MotionEvent.ACTION_DOWN -> {
				continuousInterruptedFling = !scrollFling.isFinished
				stopScrollMomentum("touch")
				continuousConsumed = false
				continuousPointer = event.getPointerId(0)
				continuousDownY = event.y
				continuousLastY = event.y
				continuousTracker = VelocityTracker.obtain().apply { addMovement(event) }
				return super.onTouchEvent(event)
			}
			MotionEvent.ACTION_POINTER_DOWN -> {
				val consumed = continuousConsumed
				stopScrollMomentum("multitouch")
				continuousConsumed = consumed
				return if (consumed) true else super.onTouchEvent(event)
			}
			MotionEvent.ACTION_MOVE -> {
				continuousTracker?.addMovement(event)
				val i = event.findPointerIndex(continuousPointer)
				if (i < 0) return if (continuousConsumed) true else super.onTouchEvent(event)
				val y = event.getY(i)
				val dy = y - continuousDownY
				val slop = if (continuousInterruptedFling) 0 else touchSlop
				if (!continuousDragging && abs(dy) > slop) {
					val cancel = MotionEvent.obtain(event)
					cancel.action = MotionEvent.ACTION_CANCEL
					super.onTouchEvent(cancel)
					browserTouchStarted = false
					cancel.recycle()
					continuousDragging = true
					continuousConsumed = true
					continuousLastY = continuousDownY + if (dy > 0f) slop else -slop
					parent?.requestDisallowInterceptTouchEvent(true)
				}
				if (continuousDragging) {
					val amount = continuousLastY - y + continuousRemainder
					val pixels = amount.toInt()
					continuousRemainder = amount - pixels
					continuousLastY = y
					scrollTo(0, PublisherScrollMotion.advance(scrollY, pixels, maxScroll()))
					return true
				}
			}
			MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
				// An event stream can contain DOWN/UP with no intermediate MOVE.
				// Don't let such a fast vertical gesture launch an uncapped WebView fling.
				if (!continuousConsumed && continuousPointer >= 0 && event.actionMasked == MotionEvent.ACTION_UP &&
					abs(event.y-continuousDownY) > (if (continuousInterruptedFling) 0 else touchSlop)) {
					val cancel = MotionEvent.obtain(event)
					cancel.action = MotionEvent.ACTION_CANCEL
					super.onTouchEvent(cancel)
					browserTouchStarted = false
					cancel.recycle()
					continuousDragging = true
					continuousConsumed = true
					val dy = event.y-continuousDownY
					val slop = if (continuousInterruptedFling) 0 else touchSlop
					val pixels = (-dy + if (dy > 0f) slop else -slop).roundToInt()
					scrollTo(0, PublisherScrollMotion.advance(scrollY, pixels, maxScroll()))
				}
				val consumed = continuousConsumed
				val dragging = continuousDragging
				val velocity = if (dragging && event.actionMasked == MotionEvent.ACTION_UP) {
					continuousTracker?.addMovement(event)
					continuousTracker?.computeCurrentVelocity(1000)
					-(continuousTracker?.getYVelocity(continuousPointer) ?: 0f)
				} else 0f
				stopScrollMomentum("gesture end")
				continuousConsumed = false
				continuousInterruptedFling = false
				if (consumed) {
					if (dragging) startContinuousFling(velocity)
					queueSnapshot()
					return true
				}
			}
		}
		return if (continuousConsumed) true else super.onTouchEvent(event)
	}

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
	private var selectionMode: ActionMode? = null
	private var managedSelection: PublisherManagedSelection? = null
	private var selectionPage: Int? = null
	private var sliderJumpPending = false
	private var bookmarkDecorations = JSONObject()
	private var spokenDecoration: JSONObject? = null
	private var paintedDecorations: String? = null
	private var speechQuery = 0
	private var speechRequest: PublisherTextAnchor? = null
	private var speechInFlight = false
	var onTextAction: ((Int, PublisherHtmlTextSelection) -> Unit)? = null
	var availableTextActions: ((PublisherHtmlTextSelection) -> Set<Int>)? = null
	private var selectionActions: Set<Int>? = null
	private var selectionQuery = 0
	val hasTextSelection get() = selectionMode != null || managedSelection?.active == true
	var supportsTextDecorations: Boolean? = null
		private set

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
			builtInZoomControls = false
			displayZoomControls = false
			useWideViewPort = false
			textZoom = 100 // Reader CSS already includes the Android sp scale.
		}
		webViewClient = object : WebViewClient() {
			override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
				val response = epubResources.response(request.url, request.method)
				positions[key(request.url)]?.let { index ->
					if (response.statusCode >= 400) failedChapterRequests.add(index) else failedChapterRequests.remove(index)
					post { if (!disposed && visibleChapter == index && chapterLoadFailed) onProgress() }
				}
				return response
			}

			override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
				if (!epubResources.isLocal(request.url)) return true
				if (continuous) return request.isForMainFrame || positions[key(request.url)] == null
				if (!request.isForMainFrame) return true
				val target = positions[key(request.url)] ?: return true
				if (isHtmlZoomActive) {
					leaveNativeZoom { openVisible(target,0.0) }
					return true
				}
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

			override fun onScaleChanged(view: WebView, oldScale: Float, newScale: Float) {
				super.onScaleChanged(view,oldScale,newScale)
				queueZoomPanCheck()
			}

			override fun onPageFinished(view: WebView, url: String) {
				if (disposed) return
				// Engine capability is independent of chapter revisions: applyStyle
				// advances revision before this callback returns on single chapters.
				evaluateJavascript("!!window.CSS?.highlights && typeof window.Highlight==='function'") { supported ->
					if (!disposed) supportsTextDecorations = supported == "true"
				}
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

	// Preserve Chromium's floating toolbar, native handles, copy and share.
	override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? {
		if (nativeZoom != null || zoomRecoveryPosition != null || managedSelection?.active == true) return null
		if (type != ActionMode.TYPE_FLOATING) return super.startActionMode(callback, type)
		return super.startActionMode(object : ActionMode.Callback2() {
			override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
				if (!callback.onCreateActionMode(mode, menu)) return false
				stopScrollMomentum("selection")
				selectionMode = mode
				selectionActions = null
				if (paged && ready) {
					cancelPageAnimation()
					velocityTracker?.recycle()
					velocityTracker = null
					selectionPage = pageIndex
					pinSelectionPage()
					evaluateJavascript("window.__dsTextPosition?.lockPage(document,$pageIndex)", null)
				}
				parent?.requestDisallowInterceptTouchEvent(true)
				addTextActions(menu)
				refreshTextActions(mode)
				return true
			}
			override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
				callback.onPrepareActionMode(mode, menu)
				addTextActions(menu)
				refreshTextActions(mode)
				return true
			}
			override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
				val action = item.itemId
				if (action !in TEXT_DICTIONARY..TEXT_REMOVE_HIGHLIGHT) return callback.onActionItemClicked(mode, item)
				readSelection { selection ->
					if (selection != null) onTextAction?.invoke(action, selection)
					if (selectionMode === mode) mode.finish()
				}
				return true
			}
			override fun onDestroyActionMode(mode: ActionMode) {
				if (selectionMode === mode) {
					pinSelectionPage()
					selectionPage = null
					if (paged && !disposed) evaluateJavascript(
						"(function(){const p=window.__dsTextPosition,r=p?.selectionDiagnostics(document);p?.unlockPage(document);return r;})()"
					) { result -> breadcrumb("HtmlReader") { "selection geometry chapter=$chapter stats=$result" } }
					selectionMode = null
					selectionActions = null
					selectionQuery++
				}
				parent?.requestDisallowInterceptTouchEvent(false)
				callback.onDestroyActionMode(mode)
				if (paged && ready) reconcilePage()
			}
			override fun onGetContentRect(mode: ActionMode, view: android.view.View, outRect: Rect) {
				if (callback is ActionMode.Callback2) callback.onGetContentRect(mode, view, outRect)
				else super.onGetContentRect(mode, view, outRect)
			}
		}, type)
	}

	fun beginManagedSelection(rawX: Float, rawY: Float): Boolean {
		// Retain Chromium's context actions for links, images and editable fields.
		val type = hitTestResult?.type
		if (type == WebView.HitTestResult.IMAGE_TYPE || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE ||
			type == WebView.HitTestResult.SRC_ANCHOR_TYPE || type == WebView.HitTestResult.EDIT_TEXT_TYPE) return false
		val controller = managedSelection ?: PublisherManagedSelection(this).also { managedSelection = it }
		return controller.begin(rawX, rawY)
	}
	fun dispatchManagedSelectionTouch(event: MotionEvent): Boolean = managedSelection?.onTouch(event) == true
	fun dismissManagedSelection(): Boolean = managedSelection?.clear() == true

	fun prepareManagedSelection() {
		selectionMode?.finish()
		stopScrollMomentum("managed selection")
		cancelPageAnimation()
		velocityTracker?.recycle()
		velocityTracker = null
		pageTouchActive = false
		swipe = false
		verticalGesture = false
		if (paged && ready) {
			selectionPage = pageIndex
			pinSelectionPage()
		}
		parent?.requestDisallowInterceptTouchEvent(true)
	}

	fun startManagedActionMode(callback: ActionMode.Callback2): ActionMode? =
		super.startActionMode(callback, ActionMode.TYPE_FLOATING)

	fun managedSelectionQuery(operation: String, id: Int, side: Int, x: Float, y: Float,
		callback: (JSONObject?) -> Unit) {
		val w = width.coerceAtLeast(1)
		val cx = "$x*innerWidth/$w"
		val cy = "$y*innerWidth/$w"
		val call = if (continuous) when (operation) {
			"begin" -> "window.dsReader?.managedBegin($id,$cx,$cy)"
			"drag" -> "window.dsReader?.managedDrag($id,$side,$cx,$cy)"
			else -> "window.dsReader?.managedState($id,${JSONObject.quote(operation)})"
		} else {
			val method = when (operation) {
				"begin" -> "beginManaged(document,$id,$cx,$cy,${if (paged) selectionPage ?: pageIndex else -1},0,innerHeight)"
				"drag" -> "dragManaged(document,$id,$side,$cx,$cy,0,innerHeight)"
				"end" -> "endManagedDrag(document,$id)"
				"all" -> "allManaged(document,$id)"
				else -> "managedState(document,$id)"
			}
			val scrollMax = if (paged) "0" else "Math.max(0,document.documentElement.scrollHeight-innerHeight)"
			"(function(){const value=window.__dsTextPosition?.$method;return value?Object.assign(value,{chapter:$visibleChapter,viewportWidth:innerWidth,scrollMin:0,scrollMax:$scrollMax}):null;})()"
		}
		queryText(call,callback)
	}

	fun managedSelectionValue(value: JSONObject): PublisherHtmlTextSelection? {
		val index = originalIndices.getOrNull(value.optInt("chapter",-1)) ?: return null
		val start = value.optJSONObject("start")?.anchorValue() ?: return null
		val end = value.optJSONObject("end")?.anchorValue() ?: return null
		val text = value.optString("text")
		return if (text.isBlank() || start.index < 0 || end.index < start.index) null
			else PublisherHtmlTextSelection(index,start,end,text)
	}

	fun scrollManagedSelectionBy(delta: Int, lower: Int, upper: Int): Boolean {
		if (paged || !ready || disposed || managedSelection?.active != true || delta == 0) return false
		val before = scrollY
		// Never jump backward to a boundary when the selected short chapter
		// is already visible alongside another chapter.
		val target = if (delta > 0) minOf(PublisherScrollMotion.advance(before,delta,maxScroll()), maxOf(before,upper))
			else maxOf(PublisherScrollMotion.advance(before,delta,maxScroll()),minOf(before,lower))
		scrollTo(0,target.coerceIn(0,maxScroll()))
		return scrollY != before
	}
	fun canScrollManagedSelection(): Boolean = !paged && ready && !disposed

	fun clearManagedSelection(id: Int) {
		if (disposed) return
		val script = if (continuous) "window.dsReader?.managedClear($id)" else
			"window.__dsTextPosition?.managedClear(document,$id)"
		evaluateJavascript(script,null)
		pinSelectionPage()
		selectionPage = null
		if (paged && ready) reconcilePage()
		drainSpeech()
	}

	private fun pinSelectionPage() {
		val page = selectionPage ?: return
		if (disposed || !paged || !ready || correctingVerticalScroll) return
		val x = pageOffset(page)
		if (scrollX == x && scrollY == 0) return
		correctingVerticalScroll = true
		try { scrollTo(x, 0) } finally { correctingVerticalScroll = false }
	}

	private fun addTextActions(menu: Menu) {
		fun add(id: Int, title: Int) {
			val item = menu.findItem(id) ?: menu.add(Menu.NONE, id, Menu.NONE, title)
				.also { it.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM) }
			item.isVisible = selectionActions?.contains(id) != false
		}
		add(TEXT_DICTIONARY, R.string.dictionary)
		add(TEXT_HIGHLIGHT, R.string.highlight)
		add(TEXT_REMOVE_HIGHLIGHT, R.string.remove_highlight_action)
	}

	private fun refreshTextActions(mode: ActionMode) {
		val ticket = ++selectionQuery
		readSelection { selection ->
			if (selectionMode !== mode || ticket != selectionQuery || disposed) return@readSelection
			val actions = selection?.let { availableTextActions?.invoke(it) } ?: emptySet()
			if (actions != selectionActions) {
				selectionActions = actions
				mode.invalidate()
			}
		}
	}

	private fun JSONObject.anchorValue(): PublisherTextAnchor =
		PublisherTextAnchor(optInt("anchor", -1), optString("quote"))

	private fun queryText(script: String, callback: (JSONObject?) -> Unit) {
		if (!hasStablePosition || scrollSeekPending) { callback(null); return }
		val ticket = revision
		val seek = scrollSeekGeneration
		evaluateJavascript(script) { raw ->
			if (disposed || ticket != revision || seek != scrollSeekGeneration || !hasStablePosition) callback(null)
			else callback(runCatching { JSONObject(raw) }.getOrNull())
		}
	}

	private fun readSelection(callback: (PublisherHtmlTextSelection?) -> Unit) {
		val script = if (continuous) "window.dsReader?.selectedRange()" else
			"(function(){const s=window.__dsTextPosition?.selection(document);return s?Object.assign(s,{chapter:$visibleChapter}):null;})()"
		queryText(script) { value ->
			val index = originalIndices.getOrNull(value?.optInt("chapter", -1) ?: -1)
			val start = value?.optJSONObject("start")?.anchorValue()
			val end = value?.optJSONObject("end")?.anchorValue()
			val selected = value?.optString("text").orEmpty()
			callback(if (index != null && start != null && end != null && selected.isNotBlank())
				PublisherHtmlTextSelection(index, start, end, selected) else null)
		}
	}

	fun pointAt(x: Float, y: Float, callback: (PublisherHtmlTextPoint?) -> Unit) {
		val w = width.coerceAtLeast(1)
		val script = if (continuous) "window.dsReader?.pointAt($x*innerWidth/$w,$y*innerWidth/$w)" else
			"(function(){const a=window.__dsTextPosition?.point(document,$x*innerWidth/$w,$y*innerWidth/$w);return a?Object.assign(a,{chapter:$visibleChapter}):null;})()"
		queryText(script) { value ->
			val index = originalIndices.getOrNull(value?.optInt("chapter", -1) ?: -1)
			val anchor = value?.anchorValue()
			callback(if (index != null && anchor != null && anchor.index >= 0) PublisherHtmlTextPoint(index, anchor) else null)
		}
	}

	fun setTextDecorations(bookmarks: Map<Int, JSONArray>, spoken: Pair<Int, JSONObject>?) {
		bookmarkDecorations = JSONObject().apply {
			for ((index, ranges) in bookmarks) {
				val visible = originalIndices.indexOf(index)
				if (visible >= 0) put(visible.toString(), ranges)
			}
		}
		spokenDecoration = spoken?.let { (index, range) ->
			val visible = originalIndices.indexOf(index)
			if (visible < 0) null else JSONObject().put("chapter", visible).put("range", range)
		}
		paintTextDecorations()
	}

	private fun paintTextDecorations() {
		if (!hasStablePosition) return
		val marks = bookmarkDecorations.toString()
		val spoken = spokenDecoration?.toString() ?: "null"
		val key = "$revision:$visibleChapter:$marks:$spoken"
		if (paintedDecorations == key) return
		paintedDecorations = key
		val script = if (continuous) "window.dsReader?.setDecorations($marks,$spoken)" else {
			val current = bookmarkDecorations.optJSONArray(visibleChapter.toString())?.toString() ?: "[]"
			val utterance = spokenDecoration?.takeIf { it.optInt("chapter") == visibleChapter }
				?.optJSONObject("range")?.toString() ?: "null"
			"window.__dsTextPosition?.decorate(document,$current,$utterance)"
		}
		evaluateJavascript(script, null)
	}

	/** Resolve at most one spoken point at a time. The newest point wins over
	 * intermediate callbacks from fast speech or repeated skip presses. */
	fun followSpeechAnchor(anchor: PublisherTextAnchor) {
		speechRequest = anchor
		speechQuery++
		drainSpeech()
	}

	private fun drainSpeech() {
		if (speechInFlight || !hasStablePosition || hasTextSelection || scrollSeekPending) return
		val anchor = speechRequest ?: return
		speechRequest = null
		speechInFlight = true
		val ticket = speechQuery
		val layout = revision
		val started = now()
		val json = JSONObject.quote(anchor.quote)
		val script = if (continuous) "window.dsReader?.speechTarget($visibleChapter,${anchor.index},$json)"
		else "window.__dsTextPosition?.followAnchor(document,${anchor.index},$json,0,0,document.documentElement.clientWidth||innerWidth,innerHeight,$paged)"
		queryText(script) { result ->
			speechInFlight = false
			if (!disposed && layout == revision && ticket == speechQuery && hasStablePosition && !hasTextSelection) {
				val target = result?.optInt("page", -1) ?: -1
				if (target >= 0 && target != pageIndex) {
					breadcrumb("HtmlReader") { "tts page follow chapter=$chapter anchor=${anchor.index} from=$pageIndex to=$target lookupMs=${now()-started}" }
					settlePage(target, true)
				} else if (!paged) {
					val y = result?.optDouble("y", Double.NaN) ?: Double.NaN
					val cssWidth = result?.optDouble("viewportWidth", if (continuous) scrollCssWidth else singleCssWidth) ?: 0.0
					if (y.isFinite() && cssWidth > 0 && width > 0) {
						scrollTo(0, (y * width / cssWidth).roundToInt().coerceIn(0, maxScroll()))
						if (continuous) queueSnapshot() else queueSingleAnchor()
					}
				}
			}
			drainSpeech()
		}
	}

	fun followSpoken() {
		if (!hasStablePosition || hasTextSelection || scrollSeekPending) return
		val item = spokenDecoration?.takeIf { it.optInt("chapter") == visibleChapter }?.optJSONObject("range") ?: return
		if (continuous) {
			evaluateJavascript("window.dsReader?.followSpoken()") { queueSnapshot() }
			return
		}
		queryText("window.__dsTextPosition?.follow(document,$item,0,0,innerWidth,innerHeight,$paged)") { result ->
			if (result == null || hasTextSelection || !hasStablePosition) return@queryText
			if (paged) {
				val page = result.optInt("page", -1)
				if (page >= 0 && page != pageIndex) settlePage(page, true)
			} else {
				val y = result.optDouble("y", Double.NaN)
				if (y.isFinite()) {
					val scale = if (singleCssWidth > 0 && width > 0) width / singleCssWidth else resources.displayMetrics.density.toDouble()
					scrollTo(0, (y * scale).roundToInt().coerceIn(0, maxScroll()))
				}
			}
		}
	}

	private val diagnosticMode get() = if (paged) "paged" else if (continuous) "continuous" else "single-chapter"

	/** Numeric reader state only: never include chapter text, quotes, URLs or headers. */
	/** Numeric-only zoom probes; no page text or image URLs enter the log. */
	fun diagnoseZoom(scale: Float, tx: Float, ty: Float) {
		if (!AppLogger.isRecording || disposed || !ready) return
		val ticket = revision
		evaluateJavascript("(function(){const v=window.visualViewport,r=document.documentElement;return {dpr:devicePixelRatio,visualScale:v?.scale,visualWidth:v?.width,visualHeight:v?.height,innerWidth,innerHeight,rootWidth:r.clientWidth,rootHeight:r.clientHeight,scrollWidth:r.scrollWidth,scrollHeight:r.scrollHeight};})()") { result ->
			if (!disposed && ticket == revision) breadcrumb("HtmlReader") {
				"zoom geometry chapter=$chapter mode=$diagnosticMode scale=$scale tx=$tx ty=$ty nativeWidth=$width nativeHeight=$height hardware=$isHardwareAccelerated x=$scrollX y=$scrollY logicalPages=$pageCount logicalRange=${logicalPages?.maxOffset} physicalRange=${maxScroll()} browser=$result"
			}
		}
	}

	fun diagnosticPosition(): String =
		"mode=$diagnosticMode chapter=$chapter visible=$visibleChapter stable=$hasStablePosition " +
			"seekPending=$scrollSeekPending page=$pageIndex fraction=$fraction y=$scrollY max=${maxScroll()} " +
			"origin=$scrollOrigin chapterHeight=$scrollChapterHeight range=$scrollRange " +
			"liveCoordinate=${continuousCoordinate()} capturedChapter=$capturedChapter " +
			"capturedCoordinate=${capturedPosition?.coordinate} anchor=${capturedPosition?.anchor}"

	private fun key(uri: Uri) = uri.host.orEmpty() + uri.path.orEmpty()
	private fun extent() = if (paged) width else height
	private fun maxScroll() = if (paged) {
		(computeHorizontalScrollRange() - width).coerceAtLeast(0)
	} else {
		(computeVerticalScrollRange() - height).coerceAtLeast(0)
	}
	private fun singleCoordinate(): Double = scrollY / (if (singleCssWidth > 0 && width > 0) width / singleCssWidth else resources.displayMetrics.density.toDouble())

	private fun continuousCoordinate(): Double? {
		if (!ready || scrollCssWidth <= 0 || width <= 0 || scrollChapterHeight <= 0) return null
		val coordinate = scrollY.toDouble() * scrollCssWidth / width - scrollOrigin
		return coordinate.takeIf { it >= -2 && it < scrollChapterHeight }?.coerceAtLeast(0.0)
	}

	val fraction: Double get() = nativeZoom?.position?.fraction ?: zoomRecoveryPosition?.fraction ?: if (continuous) {
		val coordinate = continuousCoordinate()
		if (coordinate != null && scrollRange > 0) (coordinate / scrollRange).coerceIn(0.0, 1.0) else scrollFraction
	} else if (!ready) pending else {
		val max = maxScroll()
		if (paged) PublisherPageGeometry.fraction(settledPage, pageCount)
		else if (max == 0) 0.0 else (scrollY.toDouble() / max).coerceIn(0.0, 1.0)
	}
	val pageCount: Int get() = if (paged && (ready || zoomRecoveryPosition != null)) logicalPages?.count ?: 0 else 0
	val pageIndex: Int get() = if (pageCount > 0) settledPage.coerceIn(0, pageCount - 1) else 0

	fun open(index: Int, position: Double, saved: PublisherReadingPosition? = null, animateBoundary: Boolean = false) {
		if (index < 0 || index > (originalChapterCount - 1)) return
		val target = PublisherTocPages.targetIndex(originalIndices, index, chapter)
		openVisible(target, if (originalIndices.getOrNull(target) == index) position else 0.0,
			animateBoundary = animateBoundary, saved = saved.takeIf { originalIndices.getOrNull(target) == index })
	}

	private fun openVisible(index: Int, position: Double, animateBoundary: Boolean = false, saved: PublisherReadingPosition? = null) {
		if (disposed || index !in urls.indices) return
		if (leaveNativeZoom { openVisible(index, position, animateBoundary, saved) }) return
		managedSelection?.clear()
		styleRequest?.let { removeCallbacks(it); it.run() }
		selectionMode?.finish()
		speechRequest = null
		speechQuery++
		sliderJumpPending = false
		val target = position.coerceIn(0.0, 1.0)
		if (canPrepareNeighbours && abs(index - visibleChapter) == 1 &&
			(target == 0.0 || target == 1.0) && (saved == null || saved.anchor < 0) &&
			onPreparedBoundary?.invoke(originalIndices[index], target, animateBoundary) == true) return
		chapterOpenedAt = now()
		breadcrumb("HtmlReader") {
			"open mode=$diagnosticMode chapter=${originalIndices.getOrNull(index)} visible=$index " +
				"fraction=$target anchor=${saved?.anchor} coordinate=${saved?.coordinate} " +
				"singleArchive=$singleArchive scrollHostAvailable=${scrollUrl != null} " +
				"continuousDisabled=$continuousDisabled remoteChapters=${remote?.hasChapters == true}"
		}
		scrollRestoreFailed = false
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
			val captureStarted = now()
			val transition = PublisherChapterTransition.capture(this, direction, scrollBackground) {
				if (chapterTransition === it) chapterTransition = null
			}
			breadcrumb("HtmlReader") { "chapter bitmap capture elapsedMs=${now()-captureStarted} success=${transition != null}" }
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

	// Coalesce typography requests like the native reader. Keep the existing
	// document and its reading anchor valid until the latest request commits.
	fun configure(style: String, background: Int, paginated: Boolean, rightToLeft: Boolean, boldPrefixes: Boolean,
		debounce: Boolean = false) {
		if (matchesConfiguration(style,background,paginated,rightToLeft,boldPrefixes)) return
		if (leaveNativeZoom { configure(style, background, paginated, rightToLeft, boldPrefixes, debounce) }) return
		styleRequest?.let(::removeCallbacks)
		styleRequest = null
		if (!previewActive && style == css && paged == paginated && rtl == rightToLeft && bionic == boldPrefixes &&
			background == scrollBackground) {
			styleRequestCount = 0
			return
		}
		if (debounce && documentReady && ready && paged == paginated && rtl == rightToLeft && bionic == boldPrefixes) {
			if (styleRequestCount == 0) styleRequestedAt = now()
			if (!previewActive) {
				managedSelection?.clear()
				selectionMode?.finish()
				stopScrollMomentum("formatting preview")
				previewAnchor = precisePosition()
				previewActive = true
				cancelPageAnimation()
			}
			previewCss = style
			queueStylePreview()
			styleRequestCount++
			val task = Runnable {
				styleRequest = null
				breadcrumb("HtmlReader") { "style commit requests=$styleRequestCount waitMs=${now()-styleRequestedAt} chapter=$chapter mode=$diagnosticMode" }
				styleRequestCount = 0
				applyConfiguration(style, background, paginated, rightToLeft, boldPrefixes)
			}
			styleRequest = task
			postDelayed(task, 180L)
			return
		}
		styleRequestCount = 0
		applyConfiguration(style, background, paginated, rightToLeft, boldPrefixes)
	}

	/** Latest-value preview, without calculating the whole chapter anchor list. */
	private fun queueStylePreview() {
		if (!previewActive || previewQueued || previewInFlight || disposed) return
		previewQueued = true
		val ticket = previewGeneration
		postDelayed({
			previewQueued = false
			if (!previewActive || disposed || previewInFlight) return@postDelayed
			if (ticket != previewGeneration) { queueStylePreview(); return@postDelayed }
			val style = previewCss ?: return@postDelayed
			previewCss = null
			previewInFlight = true
			val started = now()
			val saved = previewAnchor
			val cssJson = JSONObject.quote(style)
			val script = if (continuous) {
				"window.dsReader?.style($cssJson,${JSONObject.quote(colorCss(scrollBackground))},$bionic)"
			} else {
				val anchor = saved?.anchor ?: -1
				val quote = JSONObject.quote(saved?.quote.orEmpty())
				"""
				(function(){
				 const s=document.getElementById('__dropsauce_style'),p=window.__dsTextPosition;
				 if(!s||!p)return null;
				 s.textContent=$cssJson;
				 const count=$PUBLISHER_PAGE_END_SCRIPT($paged,$width,$height);
				 p.invalidateGeometry(document);
				 const point=$anchor>=0?p.locate(document,$anchor,$quote):null;
				 const w=document.documentElement.clientWidth||innerWidth;
				 if($paged){
				   const page=point?Math.floor((point.x+scrollX+1)/w):Math.round(${saved?.fraction ?: pending}*Math.max(0,count-1));
				   scrollTo(Math.max(0,page*w),0);
				 }else if(point)scrollTo(0,Math.max(0,point.y+scrollY-${saved?.inset ?: 0.0}));
				 return {count};
				})()
				""".trimIndent()
			}
			evaluateJavascript(script) {
				previewInFlight = false
				if (!disposed && previewActive) {
					if (ticket == previewGeneration) breadcrumb("HtmlReader") { "style preview chapter=$chapter elapsedMs=${now()-started}" }
					queueStylePreview()
				}
			}
		}, 32L)
	}

	private fun applyConfiguration(style: String, background: Int, paginated: Boolean, rightToLeft: Boolean, boldPrefixes: Boolean) {
		stopScrollMomentum("layout change")
		val wasPreview = previewActive
		val oldPosition = previewAnchor ?: precisePosition()
		val old = oldPosition?.fraction ?: fraction
		previewActive = false
		previewAnchor = null
		previewCss = null
		previewGeneration++
		val oldContinuous = continuous
		val oldChapter = visibleChapter
		setBackgroundColor(background)
		if (initialRestore) startupCover.color = background
		scrollBackground = background
		val changed = wasPreview || css != style || paged != paginated || rtl != rightToLeft || bionic != boldPrefixes
		if (changed) {
			managedSelection?.clear()
			selectionMode?.finish()
			sliderJumpPending = false
			cancelChapterTransition()
			cancelPageAnimation()
		}
		css = style
		paged = paginated
		setBrowserZoomEnabled(usesBrowserZoom)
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

	/** One worker and a small byte budget; never block a foreground page turn. */
	private fun schedulePagedPrefetch() {
		if (warmStandby || !paged || remote == null || disposed || !ready || visibleChapter == lastPrefetchChapter) return
		prefetchRequest?.let(::removeCallbacks)
		val index = visibleChapter
		val task = Runnable {
			prefetchRequest = null
			if (warmStandby || disposed || !hasStablePosition || !paged || visibleChapter != index) return@Runnable
			lastPrefetchChapter = index
			val ticket = ++prefetchGeneration
			prefetchTask?.cancel(true)
			val targets = listOf(index + 1, index - 1).filter { it in urls.indices }
			prefetchTask = prefetchExecutor.submit {
				for (neighbour in targets) {
					val active = { ticket == prefetchGeneration && !Thread.currentThread().isInterrupted }
					if (!active()) break
					val started = now()
					val assets = runCatching { epubResources.prefetch(urls[neighbour], active) }.getOrDefault(0)
					breadcrumb("HtmlReader") { "paged prefetch index=$neighbour assets=$assets cacheBytes=${remote.preparedBytes()} elapsedMs=${now()-started}" }
				}
			}
		}
		prefetchRequest = task
		postDelayed(task, 400L)
	}

	private fun awaitInitialContinuousDraw(ticket: Int, seekTicket: Int) {
		val request = ticket to seekTicket
		if (initialRevealRequest == request) return
		initialRevealRequest = request
		fun current() = awaitingInitialPaint && ready && !disposed && ticket == revision &&
			seekTicket == scrollSeekGeneration && !scrollSeekPending

		postVisualStateCallback(ticket.toLong(), object : WebView.VisualStateCallback() {
			override fun onComplete(requestId: Long) {
				if (!current()) return
				// Chromium promises that its next draw contains the requested visual state.
				afterInitialDraw = {
					if (current()) {
						revealInitialPosition()
						breadcrumb("HtmlReader") { "continuous first frame drawn chapter=$chapter elapsedMs=${now()-scrollSeekStartedAt}" }
						onProgress()
					}
				}
				invalidate()
			}
		})
		invalidate()
		postDelayed({
			if (current() && isShown && hasWindowFocus()) {
				restorePosition = capturedPosition
				fallbackToSingleChapter("first frame draw timeout")
			}
		}, 3000L)
	}

	override fun onDraw(canvas: android.graphics.Canvas) {
		super.onDraw(canvas)
		val drawn = afterInitialDraw ?: return
		afterInitialDraw = null
		post { drawn() }
	}

	private fun revealInitialPosition() {
		if (initialRestore && ready && !disposed) {
			initialRestore = false
			foreground = null
		}
	}

	private fun colorCss(color: Int) = "#%06X".format(color and 0xFFFFFF)
	private var scrollBackground = android.graphics.Color.WHITE

	private fun openContinuous(index: Int, position: Double, saved: PublisherReadingPosition? = null) {
		stopScrollMomentum("chapter seek")
		restorePosition = saved
		capturedPosition = null
		scrollOrigin = 0.0
		scrollRange = 0.0
		scrollChapterHeight = 0.0
		visibleChapter = index
		scrollFraction = position
		pending = position
		scrollSeekPending = true
		val seekTicket = ++scrollSeekGeneration
		scrollSeekStartedAt = now()
		snapshotAgain = false
		snapshotRetries = 0
		lastAnchorCapture = 0L
		ready = false
		breadcrumb("HtmlReader") { "continuous seek start generation=$seekTicket chapter=$chapter fraction=$position nativeY=$scrollY" }
		if (scrollHostLoaded) {
			evaluateJavascript("window.dsReader?.seek($index,$position,${restoreJson(saved, false)})") { queueSnapshot() }
		} else if (!scrollHostOpening) {
			scrollHostOpening = true
			revision++
			loadUrl(scrollUrl.toString())
			val ticket = revision
			postDelayed({
				if (!disposed && continuous && revision == ticket && !scrollHostLoaded) fallbackToSingleChapter("host load timeout")
			}, 3000L)
		}
	}

	private fun initializeScrollHost() {
		if (scrollHostInitializing) return
		if (zoomRecoveryPosition != null && !continuousZoomRecoveryVerified) {
			// Do not start iframe geometry or history restoration at a residual
			// scale after recreating the host. Verify the new document first.
			scrollHostInitializing = true
			val ticket = revision
			readVisualScale { measured ->
				if (disposed || ticket != revision || !continuous) return@readVisualScale
				if (PublisherZoomGeometry.isUnit(measured)) {
					setBrowserZoomEnabled(usesBrowserZoom)
					continuousZoomRecoveryVerified = true
					scrollHostInitializing = false
					initializeScrollHost()
				} else if (++zoomRecoveryAttempts <= 5) {
					setBrowserZoomEnabled(true)
					runCatching { zoomBy(0.5f) }
					postDelayed({
						if (!disposed && ticket == revision && continuous) {
							scrollHostInitializing = false
							initializeScrollHost()
						}
					},100L)
				} else {
					scrollHostInitializing = false
					setBrowserZoomEnabled(false)
					zoomAction = null
					scrollRestoreFailed = true
					breadcrumb("HtmlReader") { "continuous zoom recovery failed chapter=$chapter actual=$measured" }
					onProgress()
				}
			}
			return
		}
		scrollHostInitializing = true
		val ticket = revision
		val initialSeek = scrollSeekGeneration
		val initialStyle = css
		val initialBackground = scrollBackground
		val initialBionic = bionic
		val script = PUBLISHER_SCROLL_SCRIPT + "\nwindow.dsReader.init(" + scrollUrls + "," + scrollTitles + "," + visibleChapter + "," +
			scrollFraction + "," + JSONObject.quote(css) + "," + JSONObject.quote(colorCss(scrollBackground)) + "," + bionic + "," + restoreJson(restorePosition, false) + "," + (remote?.hasChapters == true) + "); true;"
		evaluateJavascript(script) { result ->
			if (disposed || ticket != revision || !continuous) return@evaluateJavascript
			scrollHostInitializing = false
			if (result != "true") { fallbackToSingleChapter("host script initialization failed"); return@evaluateJavascript }
			scrollHostLoaded = true
			scrollHostOpening = false
			breadcrumb("HtmlReader") { "continuous host initialized chapter=$chapter" }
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
		if (disposed || !continuous || !scrollHostLoaded || sliderJumpPending || previewActive || nativeZoom != null) return
		if (snapshotInFlight) {
			snapshotAgain = true
			return
		}
		if (snapshotQueued) return
		snapshotQueued = true
		postDelayed({
			snapshotQueued = false
			if (disposed || !continuous || !scrollHostLoaded || sliderJumpPending || previewActive || nativeZoom != null) return@postDelayed
			snapshotInFlight = true
			val ticket = revision
			val seekTicket = scrollSeekGeneration
			val withAnchor = android.os.SystemClock.uptimeMillis() - lastAnchorCapture >= 350L || scrollSeekPending
			if (withAnchor) lastAnchorCapture = android.os.SystemClock.uptimeMillis()
			evaluateJavascript("window.dsReader?.snapshot($withAnchor,${AppLogger.isRecording && withAnchor})") { json ->
				snapshotInFlight = false
				if (disposed || !continuous || ticket != revision) return@evaluateJavascript
				if (seekTicket != scrollSeekGeneration || sliderJumpPending || previewActive || nativeZoom != null) {
					if (seekTicket != scrollSeekGeneration && scrollSeekPending) breadcrumb("HtmlReader") { "continuous snapshot discarded generation=$seekTicket current=$scrollSeekGeneration" }
					queueSnapshot(); return@evaluateJavascript
				}
				val result = runCatching { JSONObject(json) }.getOrNull()
				val index = result?.optInt("chapter", -1) ?: -1
				// JS may have restored the anchor while Android still draws at scrollY=0.
				// Reuse the normal pending-seek reconciliation before reporting readiness.
				if (initialRestore && scrollSeekPending && index == visibleChapter && result?.optBoolean("ready") == true) {
					val wanted = result.optDouble("origin") + result.optDouble("coordinate")
					val viewport = result.optDouble("viewportWidth")
					if (wanted.isFinite() && viewport > 0 && width > 0 &&
						abs(scrollY - wanted * width / viewport) > 2) {
						result.put("ready", false).put("wanted", wanted)
					}
				}
				if (scrollSeekPending && (snapshotRetries == 0 || snapshotRetries % 20 == 0) && result?.optBoolean("ready") != true) {
					breadcrumb("HtmlReader") {
						"restore pending retries=$snapshotRetries chapter=$chapter targetFraction=$pending " +
							"wanted=${result?.optDouble("wanted")} coordinate=${result?.optDouble("coordinate")} " +
							"height=${result?.optDouble("chapterHeight")} nativeY=$scrollY nativeMax=${maxScroll()}"
					}
				}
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
						val chapterChanged = visibleChapter != index
						val wasSeeking = scrollSeekPending
						val previousHeight = scrollChapterHeight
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
						restorePosition = null
						scrollSeekPending = false
						if (wasSeeking) breadcrumb("HtmlReader") { "continuous seek settled generation=$seekTicket chapter=$chapter elapsedMs=${now()-scrollSeekStartedAt} retries=$snapshotRetries nativeY=$scrollY" }
						snapshotRetries = 0
						ready = true
						if (zoomRecoveryPosition != null) {
							zoomRecoveryPosition = null
							zoomLayoutDirty = false
							continuousZoomRecoveryVerified = false
							breadcrumb("HtmlReader") { "continuous zoom anchor restored chapter=$chapter coordinate=$coordinate" }
						}
						zoomAction?.let { action ->
							zoomAction = null
							action()
							if (disposed || revision != ticket || seekTicket != scrollSeekGeneration || !ready) return@evaluateJavascript
						}
						if (AppLogger.isRecording) {
							val now = android.os.SystemClock.uptimeMillis()
							if (wasSeeking || chapterChanged || abs(previousHeight - scrollChapterHeight) > 2 ||
								(withAnchor && now - lastDiagnosticSample >= 1000L)) {
								lastDiagnosticSample = now
								breadcrumb("HtmlReader") {
									"snapshot restored=$wasSeeking chapterChanged=$chapterChanged previousHeight=$previousHeight " +
										"coordinate=$coordinate ${diagnosticPosition()} debug=${result.optJSONObject("debug")}"
								}
							}
						}
						if (initialRestore) awaitInitialContinuousDraw(ticket, seekTicket)
						paintTextDecorations()
						onProgress()
					}
				}
				val repeat = snapshotAgain || scrollSeekPending || !ready || result?.optBoolean("ready") != true
				snapshotAgain = false
				if (repeat) {
					if (snapshotRetries++ < (if (remote?.hasChapters == true) 460 else if (initialRestore) 45 else 120)) queueSnapshot()
					else if (scrollSeekPending && !ready) fallbackToSingleChapter("restore snapshot timeout")
				}
			}
		}, 65L)
	}

	// A failed sandbox/renderer initialization must not leave a book blank. Older WebViews
	// retain the previous single-visibleChapter renderer for this reader session.
	private fun fallbackToSingleChapter(reason: String) {
		if (!continuous || disposed || visibleChapter !in urls.indices) return
		if (zoomRecoveryPosition != null) {
			zoomAction = null
			scrollRestoreFailed = true
			breadcrumb("HtmlReader") { "continuous zoom restoration failed reason=$reason chapter=$chapter" }
			onProgress()
			return
		}
		val index = visibleChapter
		val position = scrollFraction
		breadcrumb("HtmlReader") { "fallback reason=$reason retries=$snapshotRetries ${diagnosticPosition()}" }
		continuousDisabled = true
		setBrowserZoomEnabled(false)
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
		nativeZoom?.let { return it.position }
		zoomRecoveryPosition?.let { return it }
		if (previewActive) return previewAnchor ?: restorePosition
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
		val coordinate = singleCoordinate()
		val anchor = cached?.takeIf { abs(it.coordinate - coordinate) <= 3 }
		return PublisherReadingPosition(false, layoutKey(), coordinate, anchor?.anchor ?: -1, anchor?.inset ?: 0.0, fraction, anchor?.quote.orEmpty())
	}

	/** Cached per-page anchors are immediately available, even on a fast close. */
	fun textAnchor(): PublisherTextAnchor? {
		if (!hasStablePosition) return null
		if (paged) return pageAnchors.getOrNull(pageIndex)
		val cached = capturedPosition?.takeIf { capturedChapter == visibleChapter && it.anchor >= 0 } ?: return null
		val coordinate = if (continuous) continuousCoordinate() ?: return null else singleCoordinate()
		// A throttled callback may still describe the previous line. Never save
		// that as the new location; use the live fraction until the next anchor.
		return cached.takeIf { abs(it.coordinate - coordinate) <= 8 }?.textAnchor()
	}

	private fun queueSingleAnchor() {
		if (disposed || continuous || paged || !ready || nativeZoom != null || singleAnchorQueued) return
		singleAnchorQueued = true
		val ticket = revision
		postDelayed({
			singleAnchorQueued = false
			if (disposed || revision != ticket || continuous || paged || !ready) return@postDelayed
			evaluateJavascript("(function(){const p=window.__dsTextPosition;if(!p)return null;const root=document.scrollingElement||document.documentElement;const key=innerWidth+':'+root.scrollHeight;if(window.__dsAnchorGeometry!==key){p.invalidateGeometry(document);window.__dsAnchorGeometry=key;}return Object.assign(p.capture(document,0,0,innerWidth,innerHeight,false),{coordinate:window.scrollY,viewportWidth:innerWidth});})()") { json ->
				if (disposed || ticket != revision || !ready || paged || continuous) return@evaluateJavascript
				val value = runCatching { JSONObject(json) }.getOrNull() ?: return@evaluateJavascript
				val cssWidth = value.optDouble("viewportWidth", 0.0)
				val coordinate = value.optDouble("coordinate", Double.NaN)
				if (!cssWidth.isFinite() || cssWidth <= 0 || !coordinate.isFinite()) return@evaluateJavascript
				singleCssWidth = cssWidth
				capturedPosition = PublisherReadingPosition(false, layoutKey(), coordinate,
					value.optInt("anchor", -1), value.optDouble("inset", 0.0), fraction, value.optString("quote"))
				capturedChapter = visibleChapter
				onProgress()
			}
		}, 250L)
	}

	private fun applyStyle(position: Double) {
		if (nativeZoom != null && leaveNativeZoom { applyStyle(position) }) return
		managedSelection?.clear()
		paintedDecorations = null
		cancelPageAnimation()
		ready = false
		scrollRestoreFailed = false
		pending = position
		val ticket = ++revision
		val layoutStarted = now()
		val styleText = JSONObject.quote(css)
		val titleText = JSONObject.quote(chapterTitles.getOrNull(visibleChapter).orEmpty())
		val pageEndScript = PUBLISHER_PAGE_END_SCRIPT
		val savedPosition = restorePosition
		val savedJson = restoreJson(savedPosition, paged)
		val requestedLayout = layoutKey()
		val cacheKey = "$visibleChapter:$requestedLayout"
		val cachedAnchors = if (paged) pageAnchorCache.get(cacheKey) else null
		val cachedCount = cachedAnchors?.size ?: -1
		pageAnchors = emptyList()
		val script = """
			(function(){
				const started=performance.now(),ns='http://www.w3.org/1999/xhtml';
				let s=document.getElementById('__dropsauce_style');
				if(!s){s=document.createElementNS(ns,'style');s.id='__dropsauce_style';
					(document.head||document.documentElement).appendChild(s);}
				if(s.textContent!==$styleText)s.textContent=$styleText;
				const body=document.body;
				if(!body)return;
				const structural=window.__dsStructure!==($titleText+':'+$bionic);
				if(structural){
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
				window.__dsStructure=$titleText+':'+$bionic;
				}
				const prepared=performance.now();
				const count=$pageEndScript($paged,$width,$height);
				const laidOut=performance.now();
				const pageWidth=document.documentElement.clientWidth||window.innerWidth;
				const p=window.__dsTextPosition||($PUBLISHER_TEXT_POSITION_SCRIPT);
				window.__dsTextPosition=p;
				if(structural)p.invalidate(document);else p.invalidateGeometry(document);
				const result={};
				const saved=$savedJson;
				if(saved&&!saved.exact&&saved.anchor>=0){
					const point=p.locate(document,saved.anchor,saved.quote||'');
					if(point){result.page=Math.floor((point.x+window.scrollX+1)/pageWidth);result.y=point.y+window.scrollY-saved.inset;}
				}
				if($paged&&count!==$cachedCount)result.anchors=p.pages(document,pageWidth,count);
				result.count=count;
				result.visualScale=window.visualViewport?.scale??null;
				result.timing={structure:prepared-started,layout:laidOut-prepared,anchors:performance.now()-laidOut,structural,cache:count===$cachedCount};
				return result;
			})()
		""".trimIndent()
		evaluateJavascript(script) { json ->
			if (disposed || revision != ticket) return@evaluateJavascript
			val anchorTarget = runCatching { JSONObject(json) }.getOrNull()
			breadcrumb("HtmlReader") { "layout result chapter=$chapter mode=$diagnosticMode elapsedMs=${now()-layoutStarted} count=${anchorTarget?.optInt("count")} timings=${anchorTarget?.optJSONObject("timing")}" }
			val anchors = anchorTarget?.optJSONArray("anchors")
			pageAnchors = if (anchors == null) cachedAnchors?.takeIf { it.size == anchorTarget?.optInt("count", -1) }.orEmpty()
			else List(anchors.length()) { i ->
				anchors.optJSONObject(i)?.let { PublisherTextAnchor(it.optInt("anchor", -1), it.optString("quote")) }
			}
			if (paged && pageAnchors.isNotEmpty() && anchors != null) pageAnchorCache.put(cacheKey, pageAnchors)
			if (!paged) {
				restoreSingleScroll(ticket, savedPosition, savedJson)
				return@evaluateJavascript
			}
			// Wait for Chromium's new layout to reach the compositor before
			// querying the horizontal range. No fixed delay on ordinary page turns.
			var completed = false
			var zoomVerified = false
			fun finish() {
				if (completed || disposed || revision != ticket) return
				completed = true
				if (requestedLayout != layoutKey()) {
					restorePosition = savedPosition?.copy(layout = "")
					applyStyle(position)
					return
				}
				val measuredAtLayout = anchorTarget?.optDouble("visualScale",Double.NaN) ?: Double.NaN
				// A delayed compositor or a publisher viewport must not install a
				// magnified native range as our normal pagination baseline.
				if (!zoomVerified && zoomRecoveryPosition == null && measuredAtLayout.isFinite() && !PublisherZoomGeometry.isUnit(measuredAtLayout)) {
					zoomRecoveryPosition = savedPosition ?: PublisherReadingPosition(true,"",
						PublisherPageGeometry.index(position,anchorTarget?.optInt("count",1) ?: 1).toDouble(),
						-1,0.0,position,"")
					zoomRecoveryAttempts = 0
				}
				val recovering = zoomRecoveryPosition
				if (recovering != null) {
					readVisualScale { measured ->
						if (disposed || revision != ticket || zoomRecoveryPosition !== recovering) return@readVisualScale
						val columns = anchorTarget?.optInt("count",0) ?: 0
						val candidate = PublisherLogicalPages.fromLayout(columns,maxScroll(),width)
						val correctRange = PublisherZoomGeometry.rangeRestored(maxScroll(),candidate.maxOffset)
						if (PublisherZoomGeometry.isUnit(measured) && correctRange) {
							setBrowserZoomEnabled(usesBrowserZoom)
							// If assets or a resize genuinely changed the layout on reload,
							// restore the text anchor rather than the old numeric page.
							if (recovering.layout == requestedLayout && logicalPages?.count != candidate.count) {
								val anchored = recovering.copy(layout = "")
								zoomRecoveryPosition = anchored
								restorePosition = anchored
								applyStyle(anchored.fraction)
								return@readVisualScale
							}
							zoomRecoveryPosition = null
							zoomLayoutDirty = false
							zoomRecoveryAttempts = 0
							breadcrumb("HtmlReader") { "native zoom recovered chapter=$chapter actual=$measured pages=${candidate.count}" }
							zoomVerified = true
							completed = false
							finish()
						} else if (++zoomRecoveryAttempts <= 3) {
							setBrowserZoomEnabled(true)
							runCatching { zoomBy(0.5f) }
							breadcrumb("HtmlReader") { "native zoom recovery retry chapter=$chapter actual=$measured attempt=$zoomRecoveryAttempts" }
							postDelayed({
								if (!disposed && revision == ticket && zoomRecoveryPosition === recovering) {
									restorePosition = recovering
									applyStyle(recovering.fraction)
								}
							},100L)
						} else {
							// Use the existing native-reader fallback rather than
							// accepting a corrupted page count or saving bad progress.
							setBrowserZoomEnabled(false)
							restorePosition = recovering
							zoomRecoveryPosition = null
							zoomAction = null
							scrollRestoreFailed = true
							breadcrumb("HtmlReader") { "native zoom recovery failed chapter=$chapter actual=$measured" }
							onProgress()
						}
					}
					return
				}
				logicalPages = PublisherLogicalPages.capture(maxScroll(),width)
				completedPagedLayout = requestedLayout
				ready = true
				breadcrumb("HtmlReader") { "paged ready chapter=$chapter layoutMs=${now()-layoutStarted} openMs=${now()-chapterOpenedAt} pages=$pageCount standby=$warmStandby" }
				val page = if (savedPosition?.paged == true && savedPosition.layout == layoutKey()) savedPosition.coordinate.roundToInt()
				else anchorTarget?.optInt("page", -1)?.takeIf { it >= 0 }
					?: savedPosition?.takeIf { it.paged && it.coordinate >= 0 }?.coordinate?.roundToInt()
				restorePosition = null
				if (page != null) settlePage(page, false) else seek(pending)
				revealInitialPosition()
				paintTextDecorations()
				drainSpeech()
				revealChapterWhenDrawn()
				schedulePagedPrefetch()
				zoomAction?.let { action ->
					zoomAction = null
					action()
					if (!disposed && revision == ticket && hasStablePosition) onProgress()
				}
			}
			postVisualStateCallback(ticket.toLong(), object : WebView.VisualStateCallback() {
				override fun onComplete(requestId: Long) = finish()
			})
			// Some WebViews defer visual callbacks until another invalidation.
			postDelayed({ finish() }, 160L)
			invalidate()
		}
	}

	/**
	 * JS can report a text position before the compositor exposes a matching native
	 * scroll range. Re-measure after layout, then confirm the actual scroll before
	 * exposing the position to history. Never publish a transient zero on timeout.
	 */
	private fun restoreSingleScroll(ticket: Int, saved: PublisherReadingPosition?, savedJson: String) {
		val started = android.os.SystemClock.uptimeMillis()
		val timeout = if (remote?.hasChapters == true) 30000L else 8000L
		var previousRange = -1
		var previousTarget = -1
		var previousCssWidth = 0.0
		var stableSamples = 0
		var attempts = 0
		val script = """
			(function(){
			 const root=document.scrollingElement||document.documentElement,p=window.__dsTextPosition,saved=$savedJson;
			 const viewport=window.innerWidth,range=Math.max(0,root.scrollHeight-root.clientHeight);
			 let y=null;
			 if(saved&&!saved.paged&&saved.exact&&Number.isFinite(saved.coordinate))y=saved.coordinate;
			 else if(saved&&saved.anchor>=0&&p){
			   const point=p.locate(document,saved.anchor,saved.quote||'');
			   if(point)y=point.y+window.scrollY-(saved.inset||0);
			 }
			 const pendingImages=Array.from(document.images).some(img=>img.loading!=='lazy'&&!img.complete);
			 return {viewport,range,y,settled:document.readyState==='complete'&&!pendingImages&&document.fonts?.status!=='loading'};
			})()
		""".trimIndent()
		fun sample() {
			if (disposed || revision != ticket || paged || continuous) return
			if (chapterLoadFailed) {
				onProgress()
				return
			}
			if (android.os.SystemClock.uptimeMillis() - started >= timeout) {
				breadcrumb("HtmlReader") { "single restore timed out attempts=$attempts requestedFraction=$pending ${diagnosticPosition()}" }
				scrollRestoreFailed = true
				onProgress()
				return
			}
			attempts++
			evaluateJavascript(script) { json ->
				if (disposed || revision != ticket || paged || continuous) return@evaluateJavascript
				val result = runCatching { JSONObject(json) }.getOrNull()
				val cssWidth = result?.optDouble("viewport", 0.0) ?: 0.0
				val cssRange = result?.optDouble("range", Double.NaN) ?: Double.NaN
				val nativeRange = maxScroll()
				val scale = if (cssWidth > 0 && width > 0) width / cssWidth else 0.0
				val geometryReady = PublisherScrollRestore.rangeReady(cssRange, scale, nativeRange, height,
					result?.optBoolean("settled") == true) &&
					(nativeRange > 0 || pending < .02)
				val anchorY = result?.optDouble("y", Double.NaN) ?: Double.NaN
				val target = if (geometryReady) PublisherScrollRestore.target(nativeRange, scale, anchorY, pending) else -1
				if (geometryReady && target >= 0) {
					singleCssWidth = cssWidth
					val alreadyAtTarget = abs(scrollY - target) <= 2
					stableSamples = if (alreadyAtTarget && abs(previousRange - nativeRange) <= 2 &&
						abs(previousTarget - target) <= 2 && abs(previousCssWidth - cssWidth) <= .5) stableSamples + 1 else 0
					if (!alreadyAtTarget) scrollTo(0, target)
					previousRange = nativeRange
					previousTarget = target
					previousCssWidth = cssWidth
					if (stableSamples >= 2) {
						ready = true
						restorePosition = null
						breadcrumb("HtmlReader") { "single restore verified target=$target cssY=$anchorY attempts=$attempts ${diagnosticPosition()}" }
						queueSingleAnchor()
						revealInitialPosition()
						paintTextDecorations()
						onProgress()
						return@evaluateJavascript
					}
				} else stableSamples = 0
				if (attempts == 1 || attempts % 20 == 0) breadcrumb("HtmlReader") {
					"single restore waiting attempts=$attempts cssRange=$cssRange nativeRange=$nativeRange " +
						"cssWidth=$cssWidth target=$target y=$scrollY requestedFraction=$pending anchor=${saved?.anchor}"
				}
				postDelayed({ sample() }, 80L)
			}
		}
		postDelayed({ sample() }, 80L)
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
				breadcrumb("HtmlReader") { "chapter reveal chapter=$chapter elapsedMs=${now()-chapterOpenedAt} page=$pageIndex" }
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

	private fun pageOffset(page: Int): Int = logicalPages?.offset(page) ?: 0

	private fun cancelPageAnimation() {
		val previous = pageAnimation
		pageAnimation = null
		previous?.cancel()
	}

	private fun settlePage(index: Int, animate: Boolean, velocity: Float = 0f) {
		if (!ready || !paged || disposed) return
		if (nativeZoom != null || previewActive) return
		val count = pageCount.coerceAtLeast(1)
		val targetPage = index.coerceIn(0, count - 1)
		val target = pageOffset(targetPage)
		val before = scrollX
		breadcrumb("HtmlReader") { "page settle chapter=$chapter from=$before target=$target page=$targetPage velocity=$velocity animate=$animate count=$count" }
		cancelPageAnimation()
		settledPage = targetPage
		pending = PublisherPageGeometry.fraction(targetPage, count)
		if (!animate || !animatePages() || scrollX == target) {
			scrollTo(target, 0)
			onProgress()
			return
		}
		val animator = ValueAnimator.ofInt(scrollX, target).apply {
			duration = PublisherPageGesture.duration(target - scrollX, width, velocity)
			interpolator = DecelerateInterpolator()
			addUpdateListener { animation -> scrollTo(animation.animatedValue as Int, 0) }
			addListener(object : AnimatorListenerAdapter() {
				override fun onAnimationEnd(animation: Animator) {
					if (pageAnimation !== animation || disposed) return
					pageAnimation = null
					scrollTo(target, 0)
					breadcrumb("HtmlReader") { "page settled chapter=$chapter page=$targetPage actual=$scrollX target=$target" }
					onProgress()
				}
			})
		}
		pageAnimation = animator
		animator.start()
	}

	fun seek(position: Double, animate: Boolean = false) {
		managedSelection?.clear()
		if (leaveNativeZoom { seek(position, animate) }) return
		if (previewActive || continuous && (!ready || scrollSeekPending)) return
		selectionMode?.finish()
		restorePosition = null
		pending = position.coerceIn(0.0, 1.0)
		if (continuous) { jumpContinuousSlider(pending); return }
		if (!ready || disposed) return
		if (paged) {
			settlePage(PublisherPageGeometry.index(pending, pageCount), animate)
			return
		}
		scrollTo(0, (maxScroll() * pending).roundToInt())
		queueSingleAnchor()
		onProgress()
	}

	/** A slider jump is not a restore. Do not restart or repeatedly pin a fling. */
	private fun jumpContinuousSlider(position: Double) {
		if (!ready || disposed || scrollSeekPending || visibleChapter !in urls.indices) return
		val ticket = ++scrollSeekGeneration
		val layout = revision
		val index = visibleChapter
		sliderJumpPending = true
		evaluateJavascript("window.dsReader?.sliderTarget($index,$position)") { raw ->
			if (disposed || layout != revision || ticket != scrollSeekGeneration || !continuous) return@evaluateJavascript
			val result = runCatching { JSONObject(raw) }.getOrNull()
			val y = result?.optDouble("y", Double.NaN) ?: Double.NaN
			val viewport = result?.optDouble("viewportWidth", 0.0) ?: 0.0
			if (y.isFinite() && viewport > 0 && width > 0) {
				val target = (y * width / viewport).roundToInt().coerceIn(0, maxScroll())
				val before = scrollY
				capturedPosition = null
				capturedChapter = -1
				lastAnchorCapture = 0L
				// One native position update only. Leave Chromium's existing
				// fling untouched; no replacement fling or restoration retries.
				scrollTo(0, target)
				breadcrumb("HtmlReader") { "slider jump chapter=$chapter fraction=$position before=$before target=$target actual=$scrollY" }
				if (AppLogger.isRecording) {
					for (delay in listOf(80L, 200L, 400L)) postDelayed({
						if (!disposed && layout == revision && ticket == scrollSeekGeneration) {
							breadcrumb("HtmlReader") { "slider continuation delayMs=$delay target=$target actual=$scrollY" }
						}
					}, delay)
				}
			}
			sliderJumpPending = false
			queueSnapshot()
		}
	}

	fun step(delta: Int) {
		managedSelection?.clear()
		if (leaveNativeZoom { step(delta) }) return
		if (!ready || delta == 0 || chapterTransition != null) return
		if (continuous) { stopScrollMomentum("step"); scrollBy(0, (height * 0.9 * delta).roundToInt()); return }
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
		if (!hasStablePosition || paged || scrollSeekPending || hasTextSelection || delta == 0) return false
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
		if (!paged) managedSelection?.viewportChanged()
		nativeZoom?.let { state ->
			constrainZoomPage(state)
			return
		}
		if (previewActive || zoomRecoveryPosition != null) return
		if (paged && selectionPage != null) {
			pinSelectionPage()
			return
		}
		// CSS overflow:hidden still permits programmatic scrolling (e.g. anchor
		// navigation or selection). Never let that expose space below a page.
		if (paged && t != 0 && !correctingVerticalScroll && !disposed) {
			correctingVerticalScroll = true
			try { scrollTo(l, 0) } finally { correctingVerticalScroll = false }
		}
		if (continuous) {
			if (!scrollSeekPending) snapshotRetries = 0
			queueSnapshot()
		}
		else if (ready && !disposed && !paged) queueSingleAnchor()
		else if (paged && ready && !disposed && !pageTouchActive && pageAnimation == null) reconcilePage()
	}

	// Links within a chapter can scroll Chromium directly to an anchor. Snap that
	// movement back to a complete page too, without treating animation frames as progress.
	private fun reconcilePage() {
		if (nativeZoom != null || zoomRecoveryPosition != null || previewActive || hasTextSelection || pageReconcileQueued || chapterTransition != null || scrollX == pageOffset(settledPage)) return
		pageReconcileQueued = true
		val ticket = revision
		postDelayed({
			pageReconcileQueued = false
			if (!disposed && paged && ready && nativeZoom == null && !previewActive && !hasTextSelection && !pageTouchActive && pageAnimation == null && chapterTransition == null && ticket == revision) {
				val target = logicalPages?.index(scrollX) ?: 0
				if (target != pageIndex || abs(scrollX - pageOffset(target)) > 2) settlePage(target, false)
			}
		}, 48L)
	}

	override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
		val position = if (paged && ready) pending else fraction
		// Dimensions have already changed at this callback: do not mistake the
		// previous page coordinate for an exact position in the new layout.
		val exact = precisePosition()?.copy(layout = "")
		val standbyBoundary = if (position >= .5) 1.0 else 0.0
		if (w != oldw || h != oldh) managedSelection?.clear()
		super.onSizeChanged(w, h, oldw, oldh)
		if (isHtmlZoomActive) {
			if (w != oldw || h != oldh) {
				zoomLayoutDirty = true
				breadcrumb("HtmlReader") { "zoom viewport resize deferred chapter=$chapter old=${oldw}x$oldh new=${w}x$h" }
			}
			return
		}
		if (!paged || !documentReady || disposed || w <= 0 || h <= 0 || (w == oldw && h == oldh)) return
		cancelChapterTransition()
		val generation = ++pageResizeGeneration
		val ticket = revision
		postDelayed({
			if (!disposed && paged && documentReady && ticket == revision && pageResizeGeneration == generation) {
				restorePosition = if (warmStandby) null else exact ?: restorePosition
				applyStyle(if (warmStandby) standbyBoundary else position)
			}
		}, 80L)
	}

	override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
		if (!hasWindowFocus) managedSelection?.dismissMagnifier()
		if (!hasWindowFocus && !disposed && continuous) stopScrollMomentum("window focus lost")
		super.onWindowFocusChanged(hasWindowFocus)
	}

	var tappedHtmlLink = false
		private set

	override fun onTouchEvent(event: MotionEvent): Boolean {
		when (event.actionMasked) {
			MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL -> tappedHtmlLink = false
			MotionEvent.ACTION_UP -> tappedHtmlLink = hitTestResult?.type in listOf(
				WebView.HitTestResult.SRC_ANCHOR_TYPE, WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE)
		}
		if (zoomRecoveryPosition != null) return true
		if (nativeZoom != null) return browserTouch(event)
		if (event.actionMasked == MotionEvent.ACTION_DOWN) browserTouchStarted = ready && !previewActive && !scrollSeekPending && chapterTransition == null
		if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && canUseBrowserZoom && enterBrowserPinch(event)) return true
		if (managedSelection?.active == true) {
			// Deliver cancellation of the initiating Chromium touch stream.
			if (event.actionMasked == MotionEvent.ACTION_CANCEL) super.onTouchEvent(event)
			return true
		}
		if (hasTextSelection) {
			pinSelectionPage()
			pageTouchActive = false
			swipe = false
			verticalGesture = false
			return super.onTouchEvent(event)
		}
		if (continuous && !paged && ready && !previewActive && !scrollSeekPending) return continuousTouch(event)
		if (continuous && (!ready || scrollSeekPending || previewActive)) return true
		if (paged && chapterTransition != null) {
			pageTouchActive = false
			swipe = false
			verticalGesture = false
			return true
		}
		if (paged) {
			if (event.actionMasked == MotionEvent.ACTION_DOWN) {
				velocityTracker?.recycle()
				velocityTracker = VelocityTracker.obtain()
			}
			velocityTracker?.addMovement(event)
		}
		when (event.actionMasked) {
			MotionEvent.ACTION_DOWN -> {
				downX = event.x; downY = event.y
				startFraction = fraction; swipe = false; multiTouch = false; verticalGesture = false
				pageTouchActive = paged && ready
				if (pageTouchActive) {
					interruptedPage = if (pageAnimation != null) pageIndex else null
					cancelPageAnimation()
					gestureStartX = scrollX
					gesturePage = logicalPages?.index(scrollX) ?: 0
					breadcrumb("HtmlReader") { "page down chapter=$chapter page=$gesturePage x=$gestureStartX interrupted=$interruptedPage" }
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
					browserTouchStarted = false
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
						scrollTo((gestureStartX + shift.roundToInt()).coerceIn(lower, upper), 0)
					}
					return true
				}
			}
			MotionEvent.ACTION_UP -> {
				pageTouchActive = false
				if (verticalGesture) {
					verticalGesture = false
					velocityTracker?.recycle()
					velocityTracker = null
					interruptedPage?.let { settlePage(it, true) }
					interruptedPage = null
					if (scrollY != 0) scrollTo(scrollX, 0)
					return true
				}
				if (swipe) {
					swipe = false
					val dx = event.x - downX
					velocityTracker?.computeCurrentVelocity(1000, flingMax.toFloat())
					val vx = velocityTracker?.xVelocity ?: 0f
					velocityTracker?.recycle()
					velocityTracker = null
					val delta = if (multiTouch) 0 else PublisherPageGesture.direction(dx, vx, width, touchSlop, flingMin, rtl)
					val target = gesturePage + delta
					breadcrumb("HtmlReader") { "page swipe chapter=$chapter base=$gesturePage dx=$dx velocity=$vx delta=$delta x=$scrollX count=$pageCount" }
					interruptedPage = null
					when {
						target >= pageCount && visibleChapter < urls.lastIndex -> openVisible(visibleChapter + 1, 0.0, animateBoundary = true)
						target < 0 && visibleChapter > 0 -> openVisible(visibleChapter - 1, 1.0, animateBoundary = true)
						else -> settlePage(target, true, vx)
					}
					return true
				}
				velocityTracker?.recycle()
				velocityTracker = null
				val result = super.onTouchEvent(event)
				val interrupted = interruptedPage
				interruptedPage = null
				if (paged && ready && !multiTouch && !hasTextSelection) {
					if (interrupted != null) settlePage(interrupted, true) else reconcilePage()
				}
				val dy = event.y - downY
				if (ready && !paged && !multiTouch && abs(dy) > 64 * resources.displayMetrics.density &&
					abs(dy) > abs(event.x - downX) * 1.5f &&
					(startFraction >= 0.95 || fraction >= 0.95 || !canScrollVertically(if (dy < 0) 1 else -1))) {
					breadcrumb("HtmlReader") { "boundary gesture dy=$dy startFraction=$startFraction ${diagnosticPosition()}" }
				}
				if (ready && !continuous && !paged && !multiTouch && abs(dy) > 64 * resources.displayMetrics.density &&
					abs(dy) > abs(event.x - downX) * 1.5f) {
					if (dy < 0 && startFraction >= 0.99) openVisible(visibleChapter + 1, 0.0)
					if (dy > 0 && startFraction <= 0.01) openVisible(visibleChapter - 1, 1.0)
					if (dy < 0 && maxScroll() == 0) openVisible(visibleChapter + 1, 0.0)
				}
				return result
			}
			MotionEvent.ACTION_CANCEL -> {
				velocityTracker?.recycle()
				velocityTracker = null
				interruptedPage = null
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

	fun dispose(clearRemote: Boolean = true) {
		managedSelection?.clear()
		managedSelection = null
		stopScrollMomentum("dispose")
		cancelBrowserZoomAnimation()
		stopZoomFrameProbe(false)
		zoomCheck?.let(::removeCallbacks)
		zoomCheck = null
		zoomAction = null
		zoomRecoveryPosition = null
		nativeZoom = null
		styleRequest?.let(::removeCallbacks)
		styleRequest = null
		previewActive = false
		previewGeneration++
		prefetchRequest?.let(::removeCallbacks)
		prefetchGeneration++
		prefetchTask?.cancel(true)
		prefetchExecutor.shutdownNow()
		velocityTracker?.recycle()
		velocityTracker = null
		if (clearRemote) remote?.clearPrepared()
		onPreparedBoundary = null
		selectionMode?.finish()
		selectionMode = null
		selectionPage = null
		sliderJumpPending = false
		onTextAction = null
		availableTextActions = null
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

	companion object {
		const val TEXT_DICTIONARY = 0x44530001
		const val TEXT_HIGHLIGHT = 0x44530002
		const val TEXT_REMOVE_HIGHLIGHT = 0x44530003
	}
}
