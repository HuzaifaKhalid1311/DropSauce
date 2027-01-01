package org.koitharu.kotatsu.core.ui

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.app.ActivityCompat
import androidx.core.view.OnApplyWindowInsetsListener
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dagger.hilt.android.EntryPointAccessors
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.koitharu.kotatsu.BuildConfig
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.ExceptionResolver
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.topbar.SelectionBarHost
import org.koitharu.kotatsu.core.ui.topbar.TopBarState
import org.koitharu.kotatsu.core.ui.topbar.TopBarTitleStyle
import org.koitharu.kotatsu.core.ui.util.ActivityRecreationHandle
import org.koitharu.kotatsu.core.ui.util.PredictiveBackCallback
import org.koitharu.kotatsu.core.ui.util.predictiveBackTarget
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.core.util.ext.getThemeDrawable
import org.koitharu.kotatsu.core.util.ext.isWebViewUnavailable
import org.koitharu.kotatsu.core.util.ext.withHiddenStatusBar
import org.koitharu.kotatsu.main.ui.protect.ScreenshotPolicyHelper
import org.koitharu.kotatsu.settings.compose.DropSauceFonts

abstract class BaseActivity :
	AppCompatActivity(),
	OnApplyWindowInsetsListener,
	ScreenshotPolicyHelper.ContentContainer {

	/** Opt out on root/lock screens that should keep the platform back-to-home or instant close. */
	protected open val useExpressiveBackTransition: Boolean
		get() = true

	private var isAmoledTheme = false

	/** What a screen without a layout of its own is drawn in: hand it to [setContentView], alone or inside a frame. */
	protected val composeView by lazy(LazyThreadSafetyMode.NONE) {
		ComposeView(this).apply {
			id = R.id.composeView
			setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		}
	}

	protected lateinit var exceptionResolver: ExceptionResolver
		private set

	/** Shows what is selected on this screen, see [org.koitharu.kotatsu.core.ui.list.SelectionController]. */
	@JvmField
	val selectionBar = SelectionBarHost(this)

	/** Null on a screen that draws its own top bar or has none. */
	var topBar: TopBarState? = null
		private set

	protected lateinit var entryPoint: BaseActivityEntryPoint

	private val statusBarPrefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
		if (key == AppSettings.KEY_HIDE_STATUS_BAR) {
			applyStatusBarVisibility(entryPoint.settings.isStatusBarHidden)
			ViewCompat.requestApplyInsets(window.decorView)
		}
	}

	override fun attachBaseContext(newBase: Context) {
		entryPoint = EntryPointAccessors.fromApplication<BaseActivityEntryPoint>(newBase.applicationContext)
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
			AppCompatDelegate.setApplicationLocales(entryPoint.settings.appLocales)
		}
		super.attachBaseContext(newBase.withUiScale(entryPoint.settings.uiScalePercent))
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		val settings = entryPoint.settings
		isAmoledTheme = settings.isAmoledTheme
		setTheme(settings.colorScheme.styleResId)
		if (isAmoledTheme) {
			setTheme(R.style.ThemeOverlay_Kotatsu_Amoled)
		}
		val useSystemFont = settings.isSystemFontEnabled
		DropSauceFonts.useSystemFont = useSystemFont
		if (useSystemFont) {
			setTheme(R.style.ThemeOverlay_Kotatsu_SystemFont)
		}
		// The window keeps the background of the theme it was created with: installSplashScreen() creates it on
		// Android 12L and below before these themes, which left OLED black only where views draw their own background.
		window.setBackgroundDrawable(getThemeDrawable(android.R.attr.windowBackground))
		putDataToExtras(intent)
		exceptionResolver = entryPoint.exceptionResolverFactory.create(this)
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && useExpressiveBackTransition) {
			overrideActivityTransition(
				OVERRIDE_TRANSITION_CLOSE,
				R.anim.activity_back_enter,
				R.anim.activity_back_exit,
				getThemeColor(android.R.attr.colorBackground),
			)
		}
		maybePlayRecreateFadeIn()
		settings.subscribe(statusBarPrefListener)
		applyStatusBarVisibility(settings.isStatusBarHidden)
	}

	override fun onDestroy() {
		if (::entryPoint.isInitialized) {
			entryPoint.settings.unsubscribe(statusBarPrefListener)
		}
		super.onDestroy()
	}

	override fun onWindowFocusChanged(hasFocus: Boolean) {
		super.onWindowFocusChanged(hasFocus)
		if (hasFocus) {
			applyStatusBarVisibility(entryPoint.settings.isStatusBarHidden)
		}
	}

	private fun applyStatusBarVisibility(hidden: Boolean) {
		if (this is BaseFullscreenActivity) {
			return
		}
		val controller = WindowCompat.getInsetsController(window, window.decorView)
		if (hidden) {
			controller.hide(WindowInsetsCompat.Type.statusBars())
			controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
		} else {
			controller.show(WindowInsetsCompat.Type.statusBars())
		}
	}

	/**
	 * When this activity is being recreated in place by a theme/colour-scheme change there is no
	 * enter transition, so the new screen visibly settles into place. Fade the whole window in briefly
	 * to mask that one-off jank. Normal navigation and configuration changes (rotation) don't set the
	 * flag, so they're unaffected.
	 */
	private fun maybePlayRecreateFadeIn() {
		if (!ActivityRecreationHandle.isAnimatedRecreateInProgress) {
			return
		}
		val decor = window.decorView
		decor.alpha = 0.4f
		decor.animate()
			.alpha(1f)
			.setDuration(RECREATE_FADE_DURATION_MS)
			.withEndAction { decor.alpha = 1f }
			.start()
	}

	override fun onPostCreate(savedInstanceState: Bundle?) {
		super.onPostCreate(savedInstanceState)
		// Once and here, so that whatever a page opens on top of a selection later goes first
		onBackPressedDispatcher.addCallback(selectionBar)
	}

	override fun onNewIntent(intent: Intent) {
		putDataToExtras(intent)
		super.onNewIntent(intent)
	}

	@Deprecated("Its insets would not be handled", level = DeprecationLevel.ERROR)
	override fun setContentView(layoutResID: Int) = throw UnsupportedOperationException()

	/** [view] is an inflated layout or, for a screen that is Compose only, [composeView]. */
	override fun setContentView(view: View?) {
		checkNotNull(view)
		// Compose puts its own insets listener on a ComposeView, so ours needs a view around it.
		val host = if (view is ComposeView) FrameLayout(this).apply { addView(view) } else view
		super.setContentView(host)
		ViewCompat.setOnApplyWindowInsetsListener(host) { _, insets ->
			onApplyWindowInsets(view, if (entryPoint.settings.isStatusBarHidden) insets.withHiddenStatusBar() else insets)
		}
	}

	/** Makes the state of this screen's Compose top bar. Its title is the activity's, so [setTitle] still changes it. */
	protected fun createTopBar(
		@DrawableRes navigationIcon: Int = R.drawable.ic_arrow_back,
		isCollapsing: Boolean = true,
		titleStyle: TopBarTitleStyle = TopBarTitleStyle.FIT,
	): TopBarState = TopBarState(
		title = title?.toString().orEmpty(),
		navigationIcon = navigationIcon,
		isCollapsing = isCollapsing,
		titleStyle = titleStyle,
		onNavigateUp = { onSupportNavigateUp() },
	).also {
		topBar = it
		// The keyboard takes the first Back and a selection the next, then this closes the search
		val searchBack = object : PredictiveBackCallback(false) {
			override val backPreviewTarget get() = predictiveBackTarget()

			override fun onBackConfirmed() {
				it.search?.close()
			}
		}
		onBackPressedDispatcher.addCallback(this, searchBack)
		it.onSearchOpenChanged = { isOpen -> searchBack.isEnabled = isOpen }
	}

	override fun onTitleChanged(title: CharSequence?, color: Int) {
		super.onTitleChanged(title, color)
		topBar?.title = title?.toString().orEmpty()
	}

	override fun dispatchKeyEvent(event: KeyEvent): Boolean {
		if (event.keyCode == KeyEvent.KEYCODE_MENU && topBar?.hasOverflow == true) {
			if (event.action == KeyEvent.ACTION_UP) topBar?.openOverflow()
			return true
		}
		return super.dispatchKeyEvent(event)
	}

	override fun onSupportNavigateUp(): Boolean {
		val fm = supportFragmentManager
		if (fm.isStateSaved) {
			return false
		}
		if (fm.backStackEntryCount > 0) {
			fm.popBackStack()
		} else {
			dispatchNavigateUp()
		}
		return true
	}

	override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
		if (BuildConfig.DEBUG) {
			if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
				ActivityCompat.recreate(this)
				return true
			} else if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
				throw RuntimeException("Test crash")
			}
		}
		return super.onKeyDown(keyCode, event)
	}

	override fun finish() {
		if (useExpressiveBackTransition && !isFinishing) roundClosingWindow()
		super.finish()
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE && useExpressiveBackTransition) {
			@Suppress("DEPRECATION")
			overridePendingTransition(R.anim.activity_back_enter, R.anim.activity_back_exit)
		}
	}

	// A quick Back can skip the system's rounded preview. Clear only the corners of
	// the final frame so the window stays opaque during normal use.
	private fun roundClosingWindow() {
		val decor = window.peekDecorView() ?: return
		if (!decor.isLaidOut || isTaskRoot) return
		window.setFormat(PixelFormat.TRANSLUCENT)
		val radius = resources.displayMetrics.density * 28f
		val mask = Path().apply {
			addRoundRect(0f, 0f, decor.width.toFloat(), decor.height.toFloat(), radius, radius, Path.Direction.CW)
			fillType = Path.FillType.INVERSE_WINDING
		}
		decor.overlay.add(object : ColorDrawable() {
			private val clear = Paint(Paint.ANTI_ALIAS_FLAG).apply {
				xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
			}

			override fun draw(canvas: Canvas) = canvas.drawPath(mask, clear)
		}.apply { setBounds(0, 0, decor.width, decor.height) })
	}

	protected open fun dispatchNavigateUp() {
		val upIntent = parentActivityIntent
		if (upIntent != null) {
			if (!navigateUpTo(upIntent)) {
				startActivity(upIntent)
			}
		} else {
			finishAfterTransition()
		}
	}

	override fun isNsfwContent(): Flow<Boolean> = flowOf(false)

	private fun putDataToExtras(intent: Intent?) {
		intent?.putExtra(AppRouter.KEY_DATA, intent.data)
	}

	protected fun setContentViewWebViewSafe(viewProducer: () -> View): Boolean {
		return try {
			setContentView(viewProducer())
			true
		} catch (e: Exception) {
			if (e.isWebViewUnavailable()) {
				Toast.makeText(this, R.string.web_view_unavailable, Toast.LENGTH_LONG).show()
				finishAfterTransition()
				false
			} else {
				throw e
			}
		}
	}

	private companion object {

		private const val RECREATE_FADE_DURATION_MS = 100L
	}
}

private var isUiScaleLogged = false

/**
 * Scale the whole UI by overriding the display density, mirroring the system "Display size" setting:
 * every dp, sp and image across the app shrinks or grows with it. [scalePercent] is the Appearance >
 * UI scale slider and applies on top of [autoUiScale], so its default of 100 means "looks like the
 * reference device" on every screen rather than "no scaling".
 */
private fun Context.withUiScale(scalePercent: Int): Context {
	val current = resources.configuration
	val scale = autoUiScale(current.smallestScreenWidthDp) * scalePercent / 100f
	val densityDpi = (current.densityDpi * scale).roundToInt().coerceAtLeast(1)
	if (!isUiScaleLogged) {
		// Sizing reports are the one thing a screenshot can't diagnose - this line names the canvas.
		isUiScaleLogged = true
		Log.i(
			"UiScale",
			"sw=${current.smallestScreenWidthDp}dp dpi=${current.densityDpi} " +
				"slider=$scalePercent% -> scale=$scale dpi=$densityDpi",
		)
	}
	if (densityDpi == current.densityDpi) return this
	// The dp measurements have to follow the density, or resource qualifiers (sw600dp, w840dp) and
	// Compose's LocalConfiguration keep reporting the pre-scale canvas.
	val dpRatio = current.densityDpi / densityDpi.toFloat()
	val config = Configuration(current)
	config.densityDpi = densityDpi
	config.screenWidthDp = (current.screenWidthDp * dpRatio).roundToInt()
	config.screenHeightDp = (current.screenHeightDp * dpRatio).roundToInt()
	config.smallestScreenWidthDp = (current.smallestScreenWidthDp * dpRatio).roundToInt()
	return createConfigurationContext(config)
}
