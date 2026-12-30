package org.koitharu.kotatsu.reader.ui

import android.animation.ObjectAnimator
import android.app.assist.AssistContent
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.os.SystemClock
import android.view.ViewGroup
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.core.net.toUri
import dagger.Lazy
import org.koitharu.kotatsu.core.ui.menu.MenuPopup
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.core.view.marginBottom
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import androidx.lifecycle.lifecycleScope
import androidx.transition.Fade
import androidx.transition.Slide
import androidx.transition.Transition
import androidx.transition.TransitionListenerAdapter
import androidx.transition.TransitionManager
import androidx.transition.TransitionSet
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import coil3.ImageLoader
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.R as materialR
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.bookmarks.domain.Bookmark
import org.koitharu.kotatsu.bookmarks.domain.PdfHighlight
import org.koitharu.kotatsu.bookmarks.domain.epubHighlight
import org.koitharu.kotatsu.bookmarks.domain.pdfHighlight
import org.koitharu.kotatsu.core.exceptions.resolve.DialogErrorObserver
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.network.BaseHttpClient
import org.koitharu.kotatsu.core.os.NetworkState
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ReaderMode
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.core.ui.BaseFullscreenActivity
import org.koitharu.kotatsu.core.ui.util.setScaledVisible
import org.koitharu.kotatsu.core.ui.widgets.ZoomControlListener
import org.koitharu.kotatsu.core.util.IdlingDetector
import org.koitharu.kotatsu.core.util.ShareHelper
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.isPdfUri
import org.koitharu.kotatsu.core.util.ext.isRtl
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.core.util.ext.hasGlobalPoint
import org.koitharu.kotatsu.core.util.ext.toPdfUri
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import org.koitharu.kotatsu.core.util.ext.measureHeight
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.postDelayed
import org.koitharu.kotatsu.core.util.ext.resolveDp
import org.koitharu.kotatsu.core.util.ext.toUriOrNull
import org.koitharu.kotatsu.core.util.ext.zipWithPrevious
import org.koitharu.kotatsu.databinding.ActivityReaderBinding
import org.koitharu.kotatsu.details.ui.pager.ChaptersPagesViewModel
import org.koitharu.kotatsu.details.ui.pager.pages.PagesSavedObserver
import org.koitharu.kotatsu.local.data.input.PdfPages
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.local.data.isEpub
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.reader.data.TapGridSettings
import org.koitharu.kotatsu.reader.domain.TapGridArea
import org.koitharu.kotatsu.reader.domain.UpscaleEffect
import org.koitharu.kotatsu.reader.ui.upscale.UpscalePreviewDialog
import org.koitharu.kotatsu.reader.ui.config.ReaderConfigSheet
import org.koitharu.kotatsu.reader.ui.epub.EpubReaderFragment
import org.koitharu.kotatsu.reader.ui.tts.ReaderTts
import org.koitharu.kotatsu.reader.ui.tts.showTtsSettingsDialog
import org.koitharu.kotatsu.reader.ui.tts.ReaderTtsService
import org.koitharu.kotatsu.reader.ui.pager.PdfPageLayer
import org.koitharu.kotatsu.reader.ui.pager.ReaderPage
import org.koitharu.kotatsu.reader.ui.pager.ReaderUiState
import org.koitharu.kotatsu.reader.ui.pager.SpeechBubbleZoom
import org.koitharu.kotatsu.reader.ui.tapgrid.TapGridDispatcher
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject

@AndroidEntryPoint
class ReaderActivity :
    BaseFullscreenActivity<ActivityReaderBinding>(),
    TapGridDispatcher.OnGridTouchListener,
    ReaderConfigSheet.Callback,
    ReaderControlDelegate.OnInteractionListener,
    ReaderNavigationCallback,
    IdlingDetector.Callback,
    ZoomControlListener,
    PdfPageLayer.Host {

    @Inject
    lateinit var settings: AppSettings

    @Inject
    lateinit var tapGridSettings: TapGridSettings

    @Inject
    lateinit var pageSaveHelperFactory: PageSaveHelper.Factory

    @Inject
    lateinit var scrollTimerFactory: ScrollTimer.Factory

    @Inject
    lateinit var screenOrientationHelper: ScreenOrientationHelper

    private val idlingDetector = IdlingDetector(TimeUnit.SECONDS.toMillis(10), this)

    private val viewModel: ReaderViewModel by viewModels()

    override val readerMode: ReaderMode?
        get() = readerManager.currentMode

    private lateinit var scrollTimer: ScrollTimer

    @Inject
    lateinit var tts: ReaderTts

    @Inject
    @BaseHttpClient
    lateinit var httpClient: Lazy<OkHttpClient>

    @Inject
    lateinit var imageLoader: ImageLoader

    @Inject
    lateinit var networkState: NetworkState

    private val topBarState = ReaderTopBarState()
    private val actionsState by lazy(LazyThreadSafetyMode.NONE) {
        ReaderActionsState(viewBinding.toolbarDocked ?: viewBinding.appbarTop, settings, imageLoader, networkState)
    }

    // The two are used as if they were in the layout
    private val ActivityReaderBinding.actionsView: ReaderActionsState
        get() = actionsState

    /** Null on wide screens, which have the actions in the top bar. */
    private val ActivityReaderBinding.toolbarDocked: View?
        get() = readerDock.takeIf { hasDock }

    private val hasDock by lazy(LazyThreadSafetyMode.NONE) {
        val config = resources.configuration
        val isLandscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
        config.screenWidthDp < if (isLandscape) 600 else 840
    }

    private lateinit var pageSaveHelper: PageSaveHelper
    private lateinit var touchHelper: TapGridDispatcher
    private var bubbleZoom: SpeechBubbleZoom? = null
    private var guide: SpeechBubbleZoom.Guide? = null
    private var bubbleJob: Job? = null
    private lateinit var controlDelegate: ReaderControlDelegate
    private var gestureInsets: Insets = Insets.NONE
    private var dockedToolbarHeight = 0
    private var isPanelOffsetAnimating = false
    private var touchingReaderPill = false
    private var isTtsPillPickMode = false
    // Set when a long-press action consumed the gesture; the remainder of the touch stream is
    // delivered to the content as ACTION_CANCEL so the pager doesn't scroll under the opened sheet.
    private var isTouchCancelled = false
    // the PDF page with selected text, and the page and handle a finger is dragging
    private var pdfSelection: PdfPageLayer? = null
    private var pdfDragLayer: PdfPageLayer? = null
    private var pdfDragHandle = PdfPageLayer.HANDLE_NONE
    private lateinit var readerManager: ReaderManager
    private lateinit var toast: ReaderToast
    private lateinit var infoBar: ReaderInfoBar
    private var isLoadingCardShown by mutableStateOf(true)
    private val hideUiRunnable = Runnable { setUiIsVisible(false) }
    private var isScrollPausedByEyeReminder = false
    private var isTtsPausedByEyeReminder = false
    private var isTimerFabShown = false
    private var cornerBottomMargin = 0
    private var spreadButtonShift = 0
    private var isSpreadWhole by mutableStateOf(false)
    private val playerPill by lazy { PlayerPillState(viewBinding.groupTimerFab) }
    private val guidedPill by lazy { GuidedPillState(viewBinding.guidedReading) }
    private val scrollSpeed by lazy { ScrollSpeedState(viewBinding.scrollSpeedPanel, settings, scrollTimer) }

    // Tracks whether the foldable device is in an unfolded state (half-opened or flat)
    private var isFoldUnfolded: Boolean = false

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_SCROLL_RUNNING, scrollTimer.isActive.value)
        super.onSaveInstanceState(outState)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(ActivityReaderBinding.inflate(layoutInflater))
        toast = ReaderToast(viewBinding.toastView)
        infoBar = ReaderInfoBar(viewBinding.infoBar)
        viewBinding.layoutLoading.setContent { DropSauceTheme { ReaderLoadingCard(isLoadingCardShown) } }
        readerManager = ReaderManager(supportFragmentManager, viewBinding.container, settings)
        setupReaderBars()
        touchHelper = TapGridDispatcher(viewBinding.root, this)
        scrollTimer = scrollTimerFactory.create(resources, this, this)
        pageSaveHelper = pageSaveHelperFactory.create(this)
        controlDelegate = ReaderControlDelegate(resources, settings, tapGridSettings, this)
        viewBinding.zoomControl.setContent { ZoomControl(this) }
        viewBinding.actionsView.listener = this
        onBackPressedDispatcher.addCallback(this, closeSpeedPanel)
        playerPill.onFold = { setSpeedPanelVisible(false) }
        viewBinding.groupTimerFab.setContent {
            PlayerPill(
                state = playerPill,
                onPlayClick = ::onPlayPauseClick,
                onSkipClick = tts::skip,
                onPickClick = { setTtsPillPickMode(!isTtsPillPickMode) },
                onSpeedClick = { setSpeedPanelVisible(!closeSpeedPanel.isEnabled) },
            )
        }
        viewBinding.scrollSpeedPanel.setContent { ScrollSpeedPanel(scrollSpeed) }
        viewBinding.guidedReading.setContent { GuidedPill(guidedPill) }
        viewBinding.spreadControl.setContent {
            SpreadButton(viewBinding.spreadControl, isSpreadWhole) { readerManager.currentReader?.toggleWholeSpread() }
        }
        // Fires on every layout pass, so it also follows a pill that appears, hides or grows.
        viewBinding.root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateSpreadButtonPosition() }
        idlingDetector.bindToLifecycle(this)
        screenOrientationHelper.applySettings()
        viewModel.isBookmarkAdded.observe(this) {
            viewBinding.actionsView.isBookmarkAdded = it
            updateTopBarButtons()
        }
        viewModel.isHighlightPicking.observe(this) {
            viewBinding.actionsView.isHighlightPicking = it
            if (it) {
                if (isTtsPillPickMode) setTtsPillPickMode(false)
                toast.show(R.string.tap_sentence_to_highlight)
            } else if (isTtsPillPickMode) {
                toast.show(R.string.tts_tap_hint)
            } else {
                toast.hidePersistent()
            }
        }
        // Only rotation retains the enabled flag here. A fresh reader restores it later, paused.
        if (viewModel.isAutoscrollEnabled.value && savedInstanceState?.getBoolean(STATE_SCROLL_RUNNING) == true) {
            scrollTimer.setActive(true)
        }
        scrollTimer.isActive.observe(this) { updateScrollTimerButton() }
        settings.observeAsFlow(AppSettings.KEY_EPUB_READING_MODE) { epubReadingMode }.observe(this) {
            updateScrollTimerButton()
        }
        settings.observeAsFlow(AppSettings.KEY_GUIDED_READING) { isGuidedReadingEnabled }.observe(this) {
            syncGuidedReading(resetMode = true)
        }
        settings.observeAsFlow(AppSettings.KEY_READER_TTS_FAB) { isReaderTtsFabVisible }.observe(this) { enabled ->
            syncTtsEnabled(enabled)
        }
        tts.position.observe(this) {
            if (!isTtsFab() && isTtsPillPickMode) {
                setTtsPillPickMode(false)
            } else {
                updateScrollTimerButton()
            }
        }
        tts.isPlaying.observe(this) {
            updateScrollTimerButton()
            if (it) {
                disableAutoscroll()
                ReaderTtsService.start(this, viewModel.getMangaOrNull())
            }
        }

        val loadingErrorObserver = DialogErrorObserver(
            host = viewBinding.container,
            fragment = null,
            resolver = exceptionResolver,
            onResolved = { isResolved ->
                viewModel.loadingError.value = null
                if (isResolved) {
                    viewModel.reload()
                } else if (viewModel.content.value.pages.isEmpty()) {
                    dispatchNavigateUp()
                }
            },
        )
        viewModel.loadingError.observe(this) { if (it != null) loadingErrorObserver.emit(it) }
        viewModel.onError.observeEvent(
            this,
            SnackbarErrorObserver(
                host = viewBinding.container,
                fragment = null,
                resolver = exceptionResolver,
                onResolved = null,
            ),
        )
        viewModel.readerMode.observe(this, Lifecycle.State.STARTED, this::onInitReader)
        settings.observeChanges().filter { it == AppSettings.KEY_READER_CROP }.observe(this) { updatePageTools() }
        // A downloaded title only finds its online copy once the details finish loading.
        viewModel.mangaDetails.map { it?.sourceManga?.isLocal == false }.distinctUntilChanged()
            .observe(this) { viewBinding.actionsView.isBrowserEnabled = it }
        settings.observeAsFlow(AppSettings.KEY_EPUB_RTL) { isEpubRtl }.observe(this) {
            if (readerManager.isEpub) viewBinding.actionsView.setSliderReversed(it)
        }
        viewModel.onPageSaved.observeEvent(this, PagesSavedObserver(viewBinding.container))
        viewModel.onPageReadyToShare.observeEvent(this) { ShareHelper(this).shareImage(it) }
        viewModel.uiState.zipWithPrevious().observe(this, this::onUiStateChanged)
        combine(
            viewModel.isLoading,
            viewModel.content.map { it.pages.isNotEmpty() }.distinctUntilChanged(),
            ::Pair,
        ).flowOn(Dispatchers.Default)
            .observe(this, this::onLoadingStateChanged)
        viewModel.isKeepScreenOnEnabled.observe(this, this::setKeepScreenOn)
        viewModel.isInfoBarEnabled.observe(this, ::onReaderBarChanged)
        viewModel.isAskingIncognito.observe(this) { if (it) askForIncognitoMode() }
        viewModel.onShowToast.observeEvent(this) { msgId ->
            Snackbar.make(viewBinding.container, msgId, Snackbar.LENGTH_SHORT)
                .setAnchorView(viewBinding.toolbarDocked)
                .show()
        }
        viewModel.readerSettingsProducer.observe(this) {
            infoBar.applyColorScheme(isBlackOnWhite = it.background.isLight(this))
        }
        viewModel.isZoomControlsEnabled.observe(this) { viewBinding.zoomControl.isVisible = it }
        viewModel.pageSpread.observe(this, ::onPageSpreadChanged)
        UpscaleEffect.activePages.map { it.isNotEmpty() }.distinctUntilChanged()
            .observe(this) { topBarState.isUpscaleVisible = it }
        viewModel.onOpenChapterInBrowser.observeEvent(this) { url ->
            val manga = viewModel.getMangaOrNull()
            router.openBrowser(url = url, source = manga?.source, title = manga?.title)
        }

        observeWindowLayout()
        if (settings.isEyeReminderEnabled) setupEyeReminder()

        // Two-page mode follows its switches in reader settings. Only while started: the switches are
        // flipped with this screen in the background, where swapping the reader would crash, so the
        // change is picked up on the way back instead.
        settings.observe(AppSettings.KEY_READER_DOUBLE_PAGES, AppSettings.KEY_READER_DOUBLE_FOLDABLE)
            .observe(this, Lifecycle.State.STARTED) { applyDoubleModeAuto() }
    }

    private fun setupEyeReminder() {
        val overlay = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            translationZ = 64 * resources.displayMetrics.density // above the app bars
            setContent {
                DropSauceTheme {
                    val visible by viewModel.isEyeReminderVisible.collectAsState()
                    EyeReminderOverlay(
                        visible = visible,
                        intervalSeconds = settings.eyeReminderIntervalSeconds,
                        onDismiss = ::dismissEyeReminder,
                    )
                }
            }
        }
        viewBinding.root.addView(
            overlay,
            CoordinatorLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        // Counts only while the reader is on screen; the clock starts again after each dismiss.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val interval = settings.eyeReminderIntervalSeconds
                EyeReminderClock.onReaderShown()
                try {
                    while (true) {
                        viewModel.isEyeReminderVisible.first { !it }
                        val start = SystemClock.elapsedRealtime()
                        try {
                            delay(interval * 1000L - EyeReminderClock.readMs)
                        } finally {
                            EyeReminderClock.readMs += SystemClock.elapsedRealtime() - start
                        }
                        EyeReminderClock.readMs = 0
                        isScrollPausedByEyeReminder = scrollTimer.isActive.value
                        isTtsPausedByEyeReminder = tts.isPlaying.value
                        scrollTimer.setActive(false)
                        tts.pause()
                        touchHelper.cancelHold()
                        dismissBubble(animate = false)
                        viewModel.isEyeReminderVisible.value = true
                    }
                } finally {
                    EyeReminderClock.onReaderHidden()
                }
            }
        }
    }

    private fun dismissEyeReminder() {
        viewModel.isEyeReminderVisible.value = false
        if (isScrollPausedByEyeReminder && viewModel.isAutoscrollEnabled.value) scrollTimer.setActive(true)
        if (isTtsPausedByEyeReminder) tts.play()
        isScrollPausedByEyeReminder = false
        isTtsPausedByEyeReminder = false
    }

    override fun getParentActivityIntent(): Intent? {
        val manga = viewModel.getMangaOrNull() ?: return null
        return AppRouter.detailsIntent(this, manga)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        if (!touchingReaderPill) scrollTimer.onUserInteraction()
        idlingDetector.onUserInteraction()
    }

    override fun onPause() {
        touchHelper.cancelHold()
        guide?.overview()
        dismissBubble(animate = false)
        super.onPause()
        viewModel.onPause()
    }

    override fun onStart() {
        super.onStart()
        viewModel.onStart()
    }

    override fun onStop() {
        super.onStop()
        viewModel.onStop()
    }

    override fun onDestroy() {
        viewBinding.root.removeCallbacks(pillHint)
        guide?.close()
        guide = null
        // Backgrounding the reader keeps speaking; leaving it does not. A rotation is neither.
        if (isFinishing) {
            tts.stop()
            ReaderTtsService.stop(this)
        }
        super.onDestroy()
    }

    override fun onProvideAssistContent(outContent: AssistContent) {
        super.onProvideAssistContent(outContent)
        viewModel.getMangaOrNull()?.publicUrl?.toUriOrNull()?.let { outContent.webUri = it }
    }

    override fun isNsfwContent(): Flow<Boolean> = viewModel.isMangaNsfw

    override fun onIdle() {
        viewModel.saveCurrentState(readerManager.currentReader?.getCurrentState())
    }

    override fun onZoomIn() {
        readerManager.currentReader?.onZoomIn()
    }

    override fun onZoomOut() {
        readerManager.currentReader?.onZoomOut()
    }

    private fun onPlayPauseClick() {
        if (isTtsFab()) toggleOrStartTts()
        else if (viewModel.isAutoscrollEnabled.value) scrollTimer.setActive(!scrollTimer.isActive.value)
    }

    private fun setTtsPillPickMode(enabled: Boolean) {
        val active = enabled && isTtsFab()
        if (isTtsPillPickMode == active) return
        isTtsPillPickMode = active
        if (active) {
            if (viewModel.isHighlightPicking.value) viewModel.isHighlightPicking.value = false
            toast.show(R.string.tts_tap_hint)
        } else if (!viewModel.isHighlightPicking.value) {
            toast.hide()
        }
        updateScrollTimerButton()
        syncTtsPickMode()
    }

    private fun syncTtsPickMode() {
        val active = isTtsFab() && isTtsPillPickMode
        (readerManager.currentReader as? EpubReaderFragment)?.setTtsPickMode(active)
    }

    private fun syncTtsEnabled(enabled: Boolean) {
        if (enabled) {
            if (readerManager.isEpub) disableAutoscroll()
        } else {
            setTtsPillPickMode(false)
            tts.stop()
            ReaderTtsService.stop(this)
        }
        updateScrollTimerButton()
    }

    private fun toggleOrStartTts() {
        if (tts.isAttached) {
            tts.toggle()
        } else {
            val reader = readerManager.currentReader as? EpubReaderFragment ?: return
            settings.isReaderTtsFabVisible = true
            reader.startTts()
        }
    }

    /** The spread button shares the corner: it sits beside a pill, or above the zoom buttons when there is none. */
    private fun updateSpreadButtonPosition() {
        val button = viewBinding.spreadControl
        val gap = resources.getDimensionPixelOffset(R.dimen.margin_small)
        val pill = listOf(viewBinding.groupTimerFab, viewBinding.guidedReading).firstOrNull { it.isVisible }
        val bottom = cornerBottomMargin + when {
            // Its fixed size: measuring a hidden button would compose it.
            pill != null -> (pill.height - resources.resolveDp(48)) / 2
            viewBinding.zoomControl.isVisible -> viewBinding.zoomControl.measureHeight() + gap
            else -> 0
        }
        if (button.marginBottom != bottom) {
            // Posted: a layout can't be requested from within a layout pass.
            button.post { button.updateLayoutParams<ViewGroup.MarginLayoutParams> { bottomMargin = bottom } }
        }
        val shift = if (pill == null) 0 else (pill.width + gap) * if (button.isRtl) 1 else -1
        if (shift == spreadButtonShift) return
        spreadButtonShift = shift
        ObjectAnimator.ofFloat(button, View.TRANSLATION_X, shift.toFloat()).apply {
            setAutoCancel(true)
            duration = if (isAnimationsEnabled && button.isVisible) FAB_FADE_DURATION else 0L
            start()
        }
    }

    /** [isWhole] is null when the current page isn't a split wide page. */
    private fun onPageSpreadChanged(isWhole: Boolean?) {
        viewBinding.spreadControl.setScaledVisible(isWhole != null)
        // Shrinking away keeps the icon it had.
        if (isWhole != null) isSpreadWhole = isWhole
    }

    private fun onInitReader(mode: ReaderMode?) {
        if (mode == null) {
            return
        }
        readerManager.isEpub = viewModel.getMangaOrNull()?.isEpub == true
        if (settings.isAutoscrollEnabled(readerManager.isEpub) && !isTtsFab()) {
            viewModel.isAutoscrollEnabled.value = true
        } else {
            disableAutoscroll()
        }
        if (readerManager.currentMode != mode) {
            readerManager.replace(mode)
        }
        syncGuidedReading(resetMode = true)
        // The reader fragment is still being swapped in, so currentMode may not reflect [mode] yet.
        updatePageTools(mode)
        updateTopBarButtons()
        if (viewBinding.appbarTop.isVisible) {
            lifecycle.postDelayed(TimeUnit.SECONDS.toMillis(1), hideUiRunnable)
        }
        viewBinding.actionsView.setSliderReversed(
            if (readerManager.isEpub) settings.isEpubRtl else mode == ReaderMode.REVERSED,
        )
    }

    /**
     * Keeps Guided Reading strictly driven by the persisted app-wide toggle.
     * On EPUB/PDF pages it simply stays dormant without flipping the user's setting off.
     */
    private fun syncGuidedReading(resetMode: Boolean = false) {
        // Not readerManager's mode: that one is unknown until the reader fragment is in place
        val mode = viewModel.readerMode.value
        val isEpub = viewModel.getMangaOrNull()?.isEpub == true
        val isPdf = viewModel.getCurrentPage()?.url?.toUri()?.isPdfUri() == true
        val active = settings.isGuidedReadingEnabled && !isEpub && mode != null && mode != ReaderMode.WEBTOON && !isPdf
        if (active) {
            val current = guide
            if (current == null) {
                disableAutoscroll()
                dismissBubble(false)
                guidedPill.resetExpanded()
                guide = zoomController().Guide(
                    guidedPill,
                    lifecycleScope,
                    { settings.speechBubbleSize },
                    ::switchPageBy,
                ).apply { reset(viewModel.uiState.value?.chapter?.id, mode, viewModel.getMangaOrNull()?.tags) }
                updateTimerPanelOffset(animate = false)
                schedulePillHint()
            } else if (resetMode) {
                current.reset(viewModel.uiState.value?.chapter?.id, mode, viewModel.getMangaOrNull()?.tags)
            }
        } else {
            guide?.close()
            guide = null
        }
        updateScrollTimerButton()
    }

    private fun onLoadingStateChanged(value: Pair<Boolean, Boolean>) {
        val (isLoading, hasPages) = value
        val showLoadingLayout = isLoading && !hasPages
        if (viewBinding.layoutLoading.isVisible != showLoadingLayout) {
            val transition = Fade().addTarget(viewBinding.layoutLoading)
            TransitionManager.beginDelayedTransition(viewBinding.root, transition)
            viewBinding.layoutLoading.isVisible = showLoadingLayout
            isLoadingCardShown = showLoadingLayout
        }
        if (isLoading && hasPages) {
            if (!toast.isShowingTemporary) {
                toast.show(R.string.loading_)
            }
        } else if (viewModel.isHighlightPicking.value) {
            toast.show(R.string.tap_sentence_to_highlight)
        } else if (isTtsPillPickMode) {
            toast.show(R.string.tts_tap_hint)
        } else {
            toast.hidePersistent()
        }
        updateTopBarButtons()
    }

    private fun zoomController() = bubbleZoom ?: SpeechBubbleZoom(viewBinding.root, viewBinding.container).also {
        onBackPressedDispatcher.addCallback(this, it)
        bubbleZoom = it
    }

    override fun onBubbleHold(rawX: Float, rawY: Float, showAt: Long): Boolean {
        if (readerMode == null || readerManager.isEpub || !isReaderResumed() || !settings.isSpeechBubbleZoomEnabled) return false
        if (pdfLayerAt(rawX, rawY) != null || viewModel.getCurrentPage()?.url?.toUri()?.isPdfUri() == true) return false
        val zoom = zoomController()
        bubbleJob = lifecycleScope.launch {
            if (zoom.show(rawX, rawY, showAt, settings.speechBubbleSize)) {
                viewBinding.root.hapticFeedback(HapticEffect.LONG_PRESS)
            }
        }
        // A miss must not fall through to a tap zone or its long-press action.
        return true
    }

    override fun onBubbleCancel() {
        dismissBubble()
    }

    private fun dismissBubble(animate: Boolean = true) {
        bubbleJob?.cancel()
        bubbleJob = null
        bubbleZoom?.dismiss(animate)
    }

    override fun onGridTouch(area: TapGridArea, horizontalFraction: Float): Boolean {
        if (!isReaderResumed()) return false
        return if (readerManager.isEpub) {
            if (settings.isEpubPagedTapGesturesEnabled && settings.epubReadingMode != EPUB_MODE_SCROLL) {
                // RTL pages advance leftwards, so the side zones swap.
                val forward = if (settings.isEpubRtl) -1 else 1
                when {
                    horizontalFraction < 1f / 3f -> switchPageBy(-forward)
                    horizontalFraction > 2f / 3f -> switchPageBy(forward)
                    else -> toggleUiVisibility()
                }
            } else {
                toggleUiVisibility()
            }
            true
        } else {
            controlDelegate.onGridTouch(area)
        }
    }

    override fun onGridLongTouch(area: TapGridArea): Boolean {
        if (settings.isSpeechBubbleZoomEnabled) return false
        val handled = !readerManager.isEpub && isReaderResumed() && controlDelegate.onGridLongTouch(area)
        // The finger is still down when the long-press action fires (e.g. the config sheet opens),
        // and the ongoing gesture keeps feeding the pager underneath — any drift after the
        // long-press scrolls the page abruptly. Cancel the rest of this gesture for the content.
        if (handled) {
            isTouchCancelled = true
        }
        return handled
    }

    override fun onProcessTouch(rawX: Int, rawY: Int): Boolean {
        if (touchingReaderPill || viewBinding.guidedReading.hasGlobalPoint(rawX, rawY)) return false
        // Guided Reading keeps its place on this page: the next arrow continues after the last stop.
        dismissBubble()
        // the gesture insets are window-relative, raw coordinates are screen-relative (split-screen)
        val location = IntArray(2)
        viewBinding.root.getLocationOnScreen(location)
        val x = rawX - location[0]
        val y = rawY - location[1]
        return if (
            x <= gestureInsets.left ||
            y <= gestureInsets.top ||
            x >= viewBinding.root.width - gestureInsets.right ||
            y >= viewBinding.root.height - gestureInsets.bottom ||
            viewBinding.zoomControl.hasGlobalPoint(rawX, rawY) ||
            viewBinding.spreadControl.hasGlobalPoint(rawX, rawY) ||
            viewBinding.appbarTop.hasGlobalPoint(rawX, rawY) ||
            viewBinding.toolbarDocked?.hasGlobalPoint(rawX, rawY) == true
        ) {
            false
        } else {
            val touchables = window.peekDecorView()?.touchables
            touchables?.none {
                it.hasGlobalPoint(rawX, rawY) && it.getTag(R.id.tag_epub_selectable_text) != true
            } != false && !window.decorView.hasReaderTouchTarget(rawX, rawY)
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (viewModel.isEyeReminderVisible.value) return super.dispatchTouchEvent(ev)
        if (dispatchPdfHandleDrag(ev)) return true
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            val x = ev.rawX.toInt()
            val y = ev.rawY.toInt()
            val panel = viewBinding.scrollSpeedPanel
            touchingReaderPill = viewBinding.groupTimerFab.hasGlobalPoint(x, y) || panel.hasGlobalPoint(x, y)
            if (!touchingReaderPill && panel.isVisible) setSpeedPanelVisible(false)
            removePillCaption()
        } else if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
            touchingReaderPill = false
        }
        val held = touchHelper.dispatchTouchEvent(ev, bubbleZoom?.isEnabled == true)
        if (!touchingReaderPill) scrollTimer.onTouchEvent(ev)
        if (held && ev.actionMasked == MotionEvent.ACTION_MOVE) return true
        if (held || isTouchCancelled) {
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                isTouchCancelled = false
            }
            val cancel = MotionEvent.obtain(ev)
            cancel.action = MotionEvent.ACTION_CANCEL
            val result = super.dispatchTouchEvent(cancel)
            cancel.recycle()
            return result
        }
        return super.dispatchTouchEvent(ev)
    }

    /** Dragging a selection handle on a PDF page, or the finger still down after the long-press that selected. */
    private fun dispatchPdfHandleDrag(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            pdfDragLayer = pdfSelection
            pdfDragHandle = pdfSelection?.handleAt(ev.rawX, ev.rawY) ?: PdfPageLayer.HANDLE_NONE
        }
        val layer = pdfDragLayer
        if (pdfDragHandle == PdfPageLayer.HANDLE_NONE || layer == null) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> layer.dragHandle(pdfDragHandle, ev.rawX, ev.rawY)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                layer.onDragEnd()
                pdfDragLayer = null
                pdfDragHandle = PdfPageLayer.HANDLE_NONE
            }
        }
        // right after the long-press the usual path runs on: it keeps the page from moving under the finger
        return !isTouchCancelled
    }

    override fun onContentTap(rawX: Float, rawY: Float): Boolean {
        pdfSelection?.let {
            it.clearSelection()
            return true
        }
        if (viewModel.pdfSearchQuery.value != null) {
            viewModel.pdfSearchQuery.value = null // the first tap after a search clears its marks
            return true
        }
        if (!isReaderResumed()) return false
        val wasPillPicking = isTtsPillPickMode
        if ((readerManager.currentReader as? EpubReaderFragment)?.onContentTap(rawX, rawY) == true) {
            if (wasPillPicking) {
                setTtsPillPickMode(false)
            }
            return true
        }
        return pdfLayerAt(rawX, rawY)?.onTap(rawX, rawY) == true
    }

    override fun onContentLongPress(rawX: Float, rawY: Float): Boolean {
        if (!isReaderResumed()) return false
        val layer = pdfLayerAt(rawX, rawY) ?: return false
        if (!layer.onLongPress(rawX, rawY)) return false
        // the finger is still down: moving it stretches the selection once it arrives, and never scrolls the page
        pdfDragLayer = layer
        pdfDragHandle = PdfPageLayer.HANDLE_END
        isTouchCancelled = true
        return true
    }

    private fun pdfLayerAt(rawX: Float, rawY: Float): PdfPageLayer? =
        viewBinding.container.findPdfLayer(rawX, rawY)

    private fun View.findPdfLayer(x: Float, y: Float): PdfPageLayer? {
        if (!isShown) return null
        (getTag(R.id.tag_pdf_layer) as? PdfPageLayer)?.let { return it.takeIf { it.containsScreenPoint(x, y) } }
        if (this is ViewGroup) {
            for (i in childCount - 1 downTo 0) {
                getChildAt(i).findPdfLayer(x, y)?.let { return it }
            }
        }
        return null
    }

    override val pdfHighlights: Flow<List<Bookmark>>
        get() = viewModel.pdfHighlights

    override val pdfSearchQuery: Flow<String?>
        get() = viewModel.pdfSearchQuery

    override fun onPdfSelectionChanged(layer: PdfPageLayer, isActive: Boolean) {
        if (isActive) {
            pdfSelection?.takeIf { it !== layer }?.clearSelection()
            pdfSelection = layer
        } else if (pdfSelection === layer) {
            pdfSelection = null
        }
    }

    override fun onPdfLink(chapterId: Long, file: File, link: PdfPages.Link) {
        val uri = link.uri
        if (uri != null) {
            router.openExternalBrowser(uri.toString())
        } else if (link.pageIndex != PdfPages.NO_PAGE) {
            openPdfPage(chapterId, file, link.pageIndex)
        }
    }

    /** Page [pageIndex] of the PDF [file], counted from the start of the file, opened from [chapterId]. */
    private fun openPdfPage(chapterId: Long, file: File, pageIndex: Int) {
        // pages are matched by their place in the file, which holds wherever the chapters start
        val target = file.toPdfUri(pageIndex).toString()
        val position = viewModel.content.value.pages.indexOfFirst { it.url == target }
        if (position >= 0) {
            readerManager.currentReader?.switchPageTo(position, true)
            return
        }
        // a PDF split by its contents: the target sits in whichever chapter holds that page
        val chapter = viewModel.mangaDetails.value?.allChapters?.firstNotNullOfOrNull { chapter ->
            PdfPages.chapterPages(chapter.url)?.takeIf { pageIndex in it }?.let { chapter to it }
        }
        if (chapter != null) {
            jumpToChapter(chapter.first.id, pageIndex - chapter.second.first, scroll = 0, isPeekPreferred = false)
        } else {
            switchToPage(chapterId, pageIndex)
        }
    }

    override fun onPdfDictionary(word: String) {
        DictionarySheet.show(this, lifecycleScope, httpClient, word)
    }

    override fun onPdfAddHighlight(chapterId: Long, pageIndex: Int, highlight: PdfHighlight) {
        viewModel.addPdfHighlight(chapterId, pageIndex, highlight)
    }

    override fun onPdfRemoveHighlight(bookmarkId: Long) {
        viewModel.removeHighlight(bookmarkId)
    }

    /** Page [index] of the chapter, scrolled to when it is loaded, opened otherwise. */
    private fun switchToPage(chapterId: Long, index: Int) {
        val position = viewModel.content.value.pages.indexOfFirst { it.chapterId == chapterId && it.index == index }
        if (position >= 0) {
            readerManager.currentReader?.switchPageTo(position, true)
        } else {
            jumpToChapter(chapterId, index, scroll = 0, isPeekPreferred = true)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (viewModel.isEyeReminderVisible.value) return super.onKeyDown(keyCode, event)
        return controlDelegate.onKeyDown(keyCode, event) || super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        return controlDelegate.onKeyUp(keyCode) || super.onKeyUp(keyCode, event)
    }

    override fun onChapterSelected(chapter: MangaChapter): Boolean {
        jumpToChapter(chapter.id, page = 0, scroll = 0, isPeekPreferred = false)
        return true
    }

    override fun onBookmarkSelected(bookmark: Bookmark): Boolean {
        if (bookmark.pdfHighlight != null) {
            // the highlight's own id is not a page id: find the page by its index
            switchToPage(bookmark.chapterId, bookmark.page)
            return true
        }
        return if (bookmark.epubHighlight != null) {
            jumpToChapter(
                bookmark.chapterId,
                page = ReaderState.EPUB_PAGE_CENTERED,
                scroll = ReaderState.encodeEpubOffset(bookmark.page),
                isPeekPreferred = true,
                epubHighlightId = bookmark.pageId,
            )
            true
        } else {
            onPageSelectedImpl(ReaderPage(bookmark.toMangaPage(), bookmark.page, bookmark.chapterId), isPeekPreferred = true)
        }
    }

    override fun onPageSelected(page: ReaderPage): Boolean = onPageSelectedImpl(page, isPeekPreferred = false)

    private fun onPageSelectedImpl(page: ReaderPage, isPeekPreferred: Boolean): Boolean {
        lifecycleScope.launch(Dispatchers.Default) {
            val pages = viewModel.content.value.pages
            val index = pages.indexOfFirst { it.chapterId == page.chapterId && it.id == page.id }
            if (index != -1) {
                withContext(Dispatchers.Main) {
                    readerManager.currentReader?.switchPageTo(index, true)
                }
            } else withContext(Dispatchers.Main) {
                jumpToChapter(page.chapterId, page.index, scroll = 0, isPeekPreferred = isPeekPreferred)
            }
        }
        return true
    }

    /**
     * Routes an explicit chapter jump through the progress guard: normal continuation switches
     * as usual, jumps away from the saved progress either peek (keeping history untouched) or
     * ask the user. [isPeekPreferred] (bookmarks) resolves ambiguous jumps to a silent peek.
     */
    private fun jumpToChapter(chapterId: Long, page: Int, scroll: Int, isPeekPreferred: Boolean, epubHighlightId: Long? = null) {
        lifecycleScope.launch {
            when (viewModel.getChapterOpenMode(chapterId)) {
                ChaptersPagesViewModel.ChapterOpenMode.NORMAL -> {
                    viewModel.setPeekMode(false)
                    viewModel.switchChapter(chapterId, page, scroll, epubHighlightId)
                }

                ChaptersPagesViewModel.ChapterOpenMode.ASK -> if (isPeekPreferred) {
                    viewModel.setPeekMode(true)
                    viewModel.switchChapter(chapterId, page, scroll, epubHighlightId)
                } else {
                    showChapterJumpDialog(
                        activity = this@ReaderActivity,
                        onPeek = {
                            viewModel.setPeekMode(true)
                            viewModel.switchChapter(chapterId, page, scroll)
                        },
                        onMoveProgress = {
                            viewModel.setPeekMode(false)
                            viewModel.switchChapter(chapterId, page, scroll)
                        },
                        onDisable = { viewModel.disableChapterJumpDialog() },
                    )
                }
            }
        }
    }

    override fun onReaderModeChanged(mode: ReaderMode) {
        viewModel.saveCurrentState(readerManager.currentReader?.getCurrentState())
        viewModel.switchMode(mode)
    }

    private fun applyDoubleModeAuto() {
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        // Auto double-page on foldable when device is unfolded (half-opened or flat)
        val autoFoldable = settings.isReaderDoubleOnFoldable && isFoldUnfolded
        val manualLandscape = settings.isReaderDoubleOnLandscape && isLandscape
        readerManager.setDoubleReaderMode(autoFoldable || manualLandscape)
    }

    private fun setKeepScreenOn(isKeep: Boolean) {
        if (isKeep) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun setupReaderBars() {
        val dock = viewBinding.toolbarDocked
        // Translucent, while the floating bar at the bottom is opaque.
        viewBinding.appbarTop.setBackgroundColor(getThemeColor(materialR.attr.colorSurface, TOP_READER_BAR_ALPHA))
        viewBinding.appbarTop.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        viewBinding.appbarTop.setContent {
            DropSauceTheme {
                ReaderTopBar(
                    state = topBarState,
                    onBackClick = ::onSupportNavigateUp,
                    onLongClick = ::onTopBarLongClick,
                    onSearchClick = ::openBookSearch,
                    onUpscaleClick = ::showUpscalePreview,
                    onMenuClick = ::openMenu,
                    actions = if (dock == null) {
                        { ReaderActions(actionsState, isInTopBar = true) }
                    } else {
                        null
                    },
                )
            }
        }
        viewBinding.readerDock.isVisible = dock != null
        if (dock != null) {
            viewBinding.readerDock.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            viewBinding.readerDock.setContent {
                DropSauceTheme { ReaderDock(actionsState) }
            }
        }
    }

    private fun updateTopBarButtons() {
        topBarState.isSearchVisible = readerManager.isEpub || PdfPages.isTextSupported && currentPdfFile() != null
    }

    private fun setUiIsVisible(isUiVisible: Boolean) {
        if (viewBinding.appbarTop.isVisible != isUiVisible) {
            var isAnimated = false
            if (isAnimationsEnabled) {
                val transition = TransitionSet()
                    .setOrdering(TransitionSet.ORDERING_TOGETHER)
                    .addTransition(Slide(Gravity.TOP).addTarget(viewBinding.appbarTop))
                    .addTransition(Fade().addTarget(viewBinding.infoBar))
                viewBinding.toolbarDocked?.let {
                    transition.addTransition(Slide(Gravity.BOTTOM).addTarget(it))
                }
                // Re-dispatching insets changes the reader's own padding and the toolbar margins,
                // which forces a full re-layout of the page view *while* the bars are sliding —
                // that is the stutter. Hold it back until the slide is done.
                transition.addListener(object : TransitionListenerAdapter() {
                    override fun onTransitionEnd(transition: Transition) {
                        viewBinding.root.requestApplyInsets()
                    }
                })
                TransitionManager.beginDelayedTransition(viewBinding.root, transition)
                isAnimated = true
            }
            val isFullscreen = settings.isReaderFullscreenEnabled
            viewBinding.appbarTop.isVisible = isUiVisible
            viewBinding.toolbarDocked?.isVisible = isUiVisible
            viewBinding.infoBar.isGone = isUiVisible || (!viewModel.isInfoBarEnabled.value)
            infoBar.isTimeVisible = isFullscreen
            updateScrollTimerButton()
            updateTimerPanelOffset(animate = isAnimated)
            systemUiController.setSystemUiVisible(isUiVisible || !isFullscreen)
            if (!isAnimated) {
                viewBinding.root.requestApplyInsets()
            }
        }
    }

    override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
        gestureInsets = insets.getInsets(WindowInsetsCompat.Type.systemGestures())
        val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val tappableInsets = insets.getInsets(WindowInsetsCompat.Type.tappableElement())
        val screenPadding = resources.getDimensionPixelSize(R.dimen.screen_padding)
        cornerBottomMargin = tappableInsets.bottom + screenPadding
        for (pill in arrayOf(viewBinding.groupTimerFab, viewBinding.guidedReading)) {
            pill.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = cornerBottomMargin
                marginEnd = systemBars.right + screenPadding
            }
        }
        viewBinding.spreadControl.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            marginEnd = systemBars.right + screenPadding
        }
        viewBinding.appbarTop.updatePadding(left = systemBars.left, top = systemBars.top, right = systemBars.right)
        viewBinding.toolbarDocked?.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            val dockedMargin = resources.getDimensionPixelSize(R.dimen.screen_padding)
            bottomMargin = tappableInsets.bottom + dockedMargin
            rightMargin = systemBars.right + dockedMargin
            leftMargin = systemBars.left + dockedMargin
        }
        viewBinding.toolbarDocked?.let { docked ->
            dockedToolbarHeight = maxOf(dockedToolbarHeight, docked.height)
            updateTimerPanelOffset(animate = false)
        }
        // The info bar must hug the real top edge: BaseActivity inflates the top inset with the
        // hidden status bar's height (so toolbars keep their place), but this bar replaces the
        // status bar, so pad it with the actual visible inset only.
        viewBinding.infoBar.updatePadding(
            top = ViewCompat.getRootWindowInsets(v)
                ?.getInsets(WindowInsetsCompat.Type.systemBars())?.top
                ?: systemBars.top,
        )
        infoBar.updateCutoutInsets()
        val innerInsets = Insets.of(
            systemBars.left,
            if (viewBinding.appbarTop.isVisible) viewBinding.appbarTop.height else systemBars.top,
            systemBars.right,
            viewBinding.toolbarDocked?.takeIf { it.isVisible }?.height ?: systemBars.bottom,
        )
        return WindowInsetsCompat.Builder(insets)
            .setInsets(WindowInsetsCompat.Type.systemBars(), innerInsets)
            .build()
    }

    override fun switchPageBy(delta: Int) {
        readerManager.currentReader?.switchPageBy(delta)
    }

    override fun switchChapterBy(delta: Int) {
        viewModel.switchChapterBy(delta)
    }

    override fun openMenu() {
        val currentMode = readerManager.currentMode ?: return
        viewBinding.root.post {
            viewModel.saveCurrentState(readerManager.currentReader?.getCurrentState())
            router.showReaderConfigSheet(currentMode)
        }
    }

    override fun scrollBy(delta: Int, smooth: Boolean): Boolean {
        return readerManager.currentReader?.scrollBy(delta, smooth) == true
    }

    override fun toggleUiVisibility() {
        setUiIsVisible(!viewBinding.appbarTop.isVisible)
    }

    override fun isReaderResumed(): Boolean {
        val reader = readerManager.currentReader ?: return false
        return reader.isResumed && supportFragmentManager.fragments.lastOrNull() === reader
    }

    override fun onBookmarkClick() {
        // Novels have no pages to bookmark: the button arms highlight pick mode instead.
        if (readerManager.isEpub) {
            viewModel.isHighlightPicking.value = !viewModel.isHighlightPicking.value
            return
        }
        // Only buzz when adding a bookmark (not when removing one).
        if (viewModel.isBookmarkAdded.value != true) {
            viewBinding.root.hapticFeedback(HapticEffect.CONFIRM)
        }
        viewModel.toggleBookmark()
    }

    override fun onSavePageClick() {
        viewModel.saveCurrentPage(pageSaveHelper)
    }

    override fun onSharePageClick() {
        viewModel.shareCurrentPage(pageSaveHelper)
    }

    override fun onScrollTimerClick() {
        if (viewModel.isAutoscrollEnabled.value) return disableAutoscroll()
        if (isTtsFab()) {
            settings.isReaderTtsFabVisible = false
            syncTtsEnabled(false)
        } else if (!readerManager.isEpub && settings.isGuidedReadingEnabled) {
            settings.isGuidedReadingEnabled = false
            syncGuidedReading()
        }
        settings.setAutoscrollEnabled(readerManager.isEpub, true)
        viewModel.isAutoscrollEnabled.value = true
        updateScrollTimerButton()
    }

    private fun disableAutoscroll() {
        if (!viewModel.isAutoscrollEnabled.value) return
        settings.setAutoscrollEnabled(readerManager.isEpub, false)
        viewModel.isAutoscrollEnabled.value = false
        scrollTimer.setActive(false)
        updateScrollTimerButton()
    }

    override fun onTextToSpeechSettingsClick() {
        if (readerManager.currentReader is EpubReaderFragment) showTtsSettingsDialog(this, tts, settings)
    }

	private fun openBookSearch() {
		if (readerManager.isEpub) {
			(readerManager.currentReader as? EpubReaderFragment)?.showBookSearch()
			return
		}
		val file = currentPdfFile() ?: return
		val chapterId = viewModel.getCurrentState()?.chapterId ?: return
		var pages: List<Int> = emptyList()
		BookSearch.show(
			context = this,
			initialQuery = viewModel.pdfSearchQuery.value.orEmpty(),
			search = { query ->
				val hits = searchPdf(file, query)
				pages = hits.map { it.pageIndex }
				hits.map { hit ->
					val title = getString(R.string.pdf_search_page, hit.pageIndex + 1)
					BookSearch.Result(
						title = if (hit.matches > 1) "$title (${hit.match}/${hit.matches})" else title,
						snippet = BookSearch.snippet(hit.text, hit.start, query.length),
					)
				}
			},
			onPick = { query, index ->
				viewModel.pdfSearchQuery.value = query
				openPdfPage(chapterId, file, pages[index])
			},
		)
	}

	// shortcut: searches the PDF of the open chapter only, so a folder of PDFs is searched file by file
	private suspend fun searchPdf(file: File, query: String) = withContext(Dispatchers.IO) {
		runCatchingCancellable { PdfPages.search(file, query, BookSearch.MAX_RESULTS) }
			.onFailure { it.printStackTraceDebug() }.getOrNull().orEmpty()
	}

	/** The PDF file the open page comes from, null when it isn't a PDF. */
	private fun currentPdfFile(): File? {
		val uri = viewModel.getCurrentPage()?.url?.toUri()?.takeIf { it.isPdfUri() } ?: return null
		return PdfPages.parseUri(uri).first
	}

	private fun showUpscalePreview() {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			UpscalePreviewDialog.show(supportFragmentManager)
		}
	}

    override fun toggleScreenOrientation() {
        if (screenOrientationHelper.toggleScreenOrientation()) {
            Snackbar.make(
                viewBinding.container,
                if (screenOrientationHelper.isLocked) {
                    R.string.screen_rotation_locked
                } else {
                    R.string.screen_rotation_unlocked
                },
                Snackbar.LENGTH_SHORT,
            ).setAnchorView(viewBinding.toolbarDocked)
                .show()
        }
    }

    override fun switchPageTo(index: Int) {
        if (readerManager.isEpub) {
            // slider scrubs through the chapter as a percentage
            readerManager.currentReader?.switchPageTo(index, true)
            return
        }
        onPageSelected(getPageAt(index) ?: return)
    }

    override fun getPageAt(index: Int): ReaderPage? {
        // EPUB chapters are one scrolling document - there are no per-page images to resolve.
        if (readerManager.isEpub) {
            return null
        }
        val page = viewModel.getCurrentChapterPages()?.getOrNull(index) ?: return null
        val chapterId = viewModel.getCurrentState()?.chapterId ?: return null
        return ReaderPage(page, index, chapterId)
    }

    override fun onOpenInBrowserClick() {
        val chapterId = viewModel.getCurrentState()?.chapterId ?: return
        viewModel.openChapterInBrowser(chapterId)
    }

    override fun onToggleCropClick() {
        val mode = readerMode ?: return
        settings.setPagesCropEnabled(mode, !settings.isPagesCropEnabled(mode))
    }

    private fun updatePageTools(mode: ReaderMode? = readerMode) = viewBinding.actionsView.setPageTools(
        isEnabled = !readerManager.isEpub,
        isCropActive = mode != null && settings.isPagesCropEnabled(mode),
    )

    /**
     * Holding the top bar offers the chapter currently being read in the built-in browser — the
     * same action the chapters list already offers on a selected chapter.
     */
    private fun onTopBarLongClick() {
        val chapterId = viewModel.getCurrentState()?.chapterId ?: return
        if (viewModel.getSourceMangaOrNull()?.isLocal != false) return // no online copy to open
        val bar = viewBinding.appbarTop
        bar.hapticFeedback(HapticEffect.LONG_PRESS)
        val location = IntArray(2).also(bar::getLocationInWindow)
        val bounds = Rect(bar.paddingLeft, bar.paddingTop, bar.width - bar.paddingRight, bar.height)
        bounds.offset(location[0], location[1])
        MenuPopup(bar, bounds).run {
            inflate(R.menu.opt_browser)
            setOnMenuItemClickListener { item ->
                (item.itemId == R.id.action_browser).also { isHandled ->
                    if (isHandled) viewModel.openChapterInBrowser(chapterId)
                }
            }
            show()
        }
    }

    private fun onReaderBarChanged(isBarEnabled: Boolean) {
        viewBinding.infoBar.isVisible = isBarEnabled && viewBinding.appbarTop.isGone
    }

    private fun onUiStateChanged(pair: Pair<ReaderUiState?, ReaderUiState?>) {
        val (previous: ReaderUiState?, uiState: ReaderUiState?) = pair
        if (previous?.currentPage != uiState?.currentPage || previous?.chapter?.id != uiState?.chapter?.id) {
            syncGuidedReading(resetMode = true)
        }
        topBarState.title = uiState?.mangaName ?: getString(R.string.loading_)
        title = topBarState.title // for the system
        infoBar.update(uiState)
        if (uiState == null) {
            topBarState.subtitle = ""
            topBarState.isPeek = false
            viewBinding.actionsView.setSliderValue(0, 1)
            viewBinding.actionsView.isSliderEnabled = false
            viewBinding.actionsView.isScrubPreviewEnabled = false
            return
        }
        viewBinding.actionsView.isSliderSmooth = uiState.isEpub && !uiState.isEpubPaged
        viewBinding.actionsView.isHighlightMode = uiState.isEpub
        // Only trade Material's value label for the thumbnail when the pages are really resolvable;
        // otherwise the scrub would show neither.
        viewBinding.actionsView.isScrubPreviewEnabled = uiState.isSliderAvailable() &&
            getPageAt(uiState.currentPage) != null
        val chapterTitle = uiState.getChapterTitle(resources)
        val prevChapterTitle = previous?.getChapterTitle(resources)
        topBarState.subtitle = if (uiState.incognito) getString(R.string.incognito_mode) else chapterTitle
        topBarState.isPeek = uiState.isPeek && !uiState.incognito
        if (
            chapterTitle != prevChapterTitle &&
            chapterTitle.isNotEmpty()
        ) {
            toast.showTemporary(chapterTitle, TOAST_DURATION)
        }
        if (uiState.isSliderAvailable()) {
            viewBinding.actionsView.setSliderValue(
                value = uiState.currentPage,
                max = uiState.totalPages - 1,
            )
        } else {
            viewBinding.actionsView.setSliderValue(0, 1)
        }
        viewBinding.actionsView.isSliderEnabled = uiState.isSliderAvailable()
        viewBinding.actionsView.isNextEnabled = uiState.hasNextChapter()
        viewBinding.actionsView.isPrevEnabled = uiState.hasPreviousChapter()
    }

    /**
     * Keeps the autoscroll panel just above the docked toolbar. CoordinatorLayout's
     * `dodgeInsetEdges` used to do this, but dodging is resolved in a single layout pass — it
     * teleported the panel instead of animating it. Driving translationY ourselves lets it glide
     * in step with the toolbar's slide.
     */
    private fun updateTimerPanelOffset(animate: Boolean) {
        // Tablet layouts anchor the panel to the top app bar, so there is nothing to dodge.
        if (viewBinding.toolbarDocked == null) return
        // The floating button rides along: with the dock up it would otherwise sit behind it.
        val panels = listOf<View>(
            viewBinding.groupTimerFab,
            viewBinding.guidedReading,
            viewBinding.spreadControl,
        )
        // Hiding the system bars makes insets settle over several frames, and every one of those
        // callbacks lands here. Without this guard they snap translationY straight to the target
        // mid-flight, so the panel appears to jump while the toolbar is still sliding.
        if (!animate && isPanelOffsetAnimating) return
        val target = if (viewBinding.appbarTop.isVisible) {
            -(dockedToolbarHeight + resources.getDimensionPixelSize(R.dimen.screen_padding)).toFloat()
        } else {
            0f
        }
        panels.forEach { it.animate().cancel() }
        // That cancel also drops the floating button's fade, which left it stuck see-through: finish it.
        viewBinding.groupTimerFab.run {
            alpha = 1f
            isVisible = isTimerFabShown
        }
        if (animate && isAnimationsEnabled) {
            isPanelOffsetAnimating = true
            panels.forEach { panel ->
                panel.animate()
                    .translationY(target)
                    .setDuration(PANEL_SLIDE_DURATION)
                    // same curve the toolbar's Slide uses, so the two travel as one
                    .setInterpolator(AccelerateDecelerateInterpolator())
                    .withEndAction { isPanelOffsetAnimating = false }
                    .start()
            }
        } else {
            isPanelOffsetAnimating = false
            panels.forEach { it.translationY = target }
        }
    }

    private val closeSpeedPanel = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            setSpeedPanelVisible(false)
        }
    }

    private fun setSpeedPanelVisible(visible: Boolean) {
        if (visible == closeSpeedPanel.isEnabled) return
        viewBinding.scrollSpeedPanel.isVisible = visible
        closeSpeedPanel.isEnabled = visible
        if (!visible && !settings.hasSeenReaderPillHint) schedulePillHint()
    }

    // The previous manga fragment can still be attached while a mode change is pending.
    private fun isContinuousScroll() =
        if (readerManager.isEpub) settings.epubReadingMode == EPUB_MODE_SCROLL else viewModel.readerMode.value == ReaderMode.WEBTOON

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) schedulePillHint()
    }

    private var pillCaption: View? = null

    private fun removePillCaption() {
        pillCaption?.let { viewBinding.root.removeView(it) }
        pillCaption = null
    }

    private val pillHint = Runnable {
        if (!hasWindowFocus() || settings.hasSeenReaderPillHint) return@Runnable
        val pill = when {
            guide != null -> guidedPill
            isTimerFabShown -> playerPill
            else -> return@Runnable
        }
        if (!pill.host.isShown || closeSpeedPanel.isEnabled) return@Runnable
        settings.hasSeenReaderPillHint = true
        pill.previewFold()
        val caption = readerPillHint(pill.host)
        viewBinding.root.addView(caption)
        pillCaption = caption
        caption.postDelayed(::removePillCaption, 3800L)
    }

    private fun schedulePillHint() {
        if (settings.hasSeenReaderPillHint || (guide == null && !isTimerFabShown)) return
        viewBinding.root.removeCallbacks(pillHint)
        viewBinding.root.postDelayed(pillHint, 400L)
    }

    private fun updateScrollTimerButton() {
        val button = viewBinding.groupTimerFab
        val isTts = isTtsFab()
        val scrolling = viewModel.isAutoscrollEnabled.value
        val isButtonVisible = isTts || scrolling
        if (isButtonVisible && (!isTimerFabShown || playerPill.isTts != isTts)) {
            playerPill.resetExpanded()
        }
        viewBinding.actionsView.setTimerActive(scrolling)
        playerPill.isTts = isTts
        playerPill.isPicking = isTts && isTtsPillPickMode
        playerPill.isPlaying = if (isTts) tts.isPlaying.value else scrollTimer.isActive.value
        playerPill.canSkip = tts.isAttached
        playerPill.isScrolling = scrolling
        if (scrolling) {
            playerPill.isContinuous = isContinuousScroll()
            scrollSpeed.bind(playerPill.isContinuous)
        } else {
            setSpeedPanelVisible(false)
        }
        // Compare against where the button is heading, not isVisible: mid fade-out it is still
        // visible, so a "show" arriving then was dropped and the fade finished hiding it for good.
        if (isTimerFabShown == isButtonVisible) {
            return
        }
        isTimerFabShown = isButtonVisible
        if (isButtonVisible) schedulePillHint()
        // Nothing to fade before the view is attached: ViewPropertyAnimator would never run its
        // end action, leaving the button stuck at whatever the layout started it as.
        if (!isAnimationsEnabled || !button.isAttachedToWindow) {
            button.animate().cancel()
            button.alpha = 1f
            button.isVisible = isButtonVisible
            return
        }
        // Fade the FAB with its own animator instead of staging another delayed transition:
        // this runs from inside the panel-slide and toolbar-slide code paths, and a second
        // beginDelayedTransition() on the same scene root cancels the one the caller just
        // queued — which is what made the bottom area flash instead of animating.
        button.animate().cancel()
        if (isButtonVisible) {
            if (!button.isVisible) button.alpha = 0f
            button.isVisible = true
            button.animate().alpha(1f).setDuration(FAB_FADE_DURATION).start()
        } else {
            button.animate().alpha(0f).setDuration(FAB_FADE_DURATION).withEndAction {
                button.isVisible = false
                button.alpha = 1f
            }.start()
        }
    }

    /**
     * The TTS face of the FAB is sticky: once speech has been started it stays for the whole session
     * (paused, between chapters) and on every novel until it is explicitly stopped.
     */
    private fun isTtsFab() = tts.isPlaying.value || tts.isAttached ||
        (readerManager.isEpub && settings.isReaderTtsFabVisible)

    // Observe foldable window layout to auto-enable double-page if configured
    private fun observeWindowLayout() {
        WindowInfoTracker.getOrCreate(this)
            .windowLayoutInfo(this)
            .onEach { info ->
                val fold = info.displayFeatures.filterIsInstance<FoldingFeature>()
                    .firstOrNull { it.orientation == FoldingFeature.Orientation.VERTICAL }
                val unfolded = when (fold?.state) {
                    FoldingFeature.State.HALF_OPENED, FoldingFeature.State.FLAT -> true
                    else -> false
                }
                if (unfolded != isFoldUnfolded) {
                    isFoldUnfolded = unfolded
                    applyDoubleModeAuto()
                }
            }
            .launchIn(lifecycleScope)
    }

    private fun askForIncognitoMode() {
        showIncognitoModeDialog(
            activity = this,
            onResult = { incognito, dontAskAgain -> viewModel.setIncognitoMode(incognito, dontAskAgain) },
            onCancel = { finishAfterTransition() },
        )
    }

    companion object {

        private const val STATE_SCROLL_RUNNING = "scroll_running"
        private const val TOAST_DURATION = 3500L
        private const val FAB_FADE_DURATION = 200L
        // matches androidx.transition's default duration, so the panel and the toolbar move together
        private const val PANEL_SLIDE_DURATION = 300L
		private const val EPUB_MODE_SCROLL = "scroll"

        private const val TOP_READER_BAR_ALPHA = 0.7f
    }
}
