package org.koitharu.kotatsu.settings.compose

import android.content.Context
import android.content.res.Configuration
import androidx.preference.PreferenceManager
import org.koitharu.kotatsu.core.prefs.AppSettings
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.main.ui.nav.composeColorSchemeFromTheme

private const val ROND_ROUNDED = 100f
private const val ROND_DISPLAY_TITLE = 25f

/**
 * Variable-font family that mirrors the project's `gflex_variable.ttf` with the rounded
 * ROND axis enabled. Weights here are already +1 step over PixelPlayer's reference, to
 * match the project-wide font bump.
 */
@OptIn(ExperimentalTextApi::class)
private val GoogleSansRounded: FontFamily = FontFamily(
	Font(R.font.gflex_variable, weight = FontWeight.Normal, variationSettings = roundVariation(500)),
	Font(R.font.gflex_variable, weight = FontWeight.Medium, variationSettings = roundVariation(600)),
	Font(R.font.gflex_variable, weight = FontWeight.SemiBold, variationSettings = roundVariation(700)),
	Font(R.font.gflex_variable, weight = FontWeight.Bold, variationSettings = roundVariation(800)),
)

/**
 * Sharper, wider, extra-heavy Google Sans Flex static instance (`wght` 900, `wdth` 112.5,
 * `ROND` 35) shared with XML's `@font/gflex_topbar`. Reserved for standalone hero titles
 * (About, Onboarding, App Lock, Eye Reminder) and hero KPI numbers in Stats so contrast
 * stays intentional.
 */
val DropSauceHeroFont: FontFamily = FontFamily(
	Font(R.font.gflex_topbar, weight = FontWeight.Black),
)

/**
 * Medium-sharp Google Sans Flex preset (`wght` 800, `ROND` 25) built on the existing
 * variable font (0 KB added, full script coverage). Gives multi-line showcase titles
 * (Details page) the same crisp edge as [DropSauceHeroFont] without extra width.
 */
@OptIn(ExperimentalTextApi::class)
val DropSauceDisplayTitleFont: FontFamily = FontFamily(
	Font(
		R.font.gflex_variable,
		weight = FontWeight.ExtraBold,
		variationSettings = FontVariation.Settings(
			FontVariation.weight(800),
			FontVariation.Setting("ROND", ROND_DISPLAY_TITLE),
		),
	),
)

/**
 * Tracks whether the optional "Use system font" appearance override is active. Synced at app
 * startup and on activity recreation so both Compose and View/TextStyle helpers stay consistent
 * without hitting SharedPreferences during draws or recompositions.
 */
object DropSauceFonts {
	@Volatile
	private var _useSystemFont: Boolean = false

	@Volatile
	private var initialized: Boolean = false

	var useSystemFont: Boolean
		get() = _useSystemFont
		set(value) {
			_useSystemFont = value
			initialized = true
		}

	fun sync(context: Context): Boolean {
		val enabled = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
			.getBoolean(AppSettings.KEY_USE_SYSTEM_FONT, false)
		useSystemFont = enabled
		return enabled
	}

	fun isSystemFont(context: Context): Boolean = if (initialized) _useSystemFont else sync(context)
}

/**
 * Applies the sharper, wider, extra-heavy [DropSauceHeroFont] while preserving the style's
 * exact size and spacing. Falls back to bold system font when [DropSauceFonts.useSystemFont] is on.
 * Pass [tabularNumbers] = true for live-updating KPI figures so widths stay steady.
 */
fun TextStyle.asHero(tabularNumbers: Boolean = false): TextStyle = copy(
	fontFamily = if (DropSauceFonts.useSystemFont) FontFamily.Default else DropSauceHeroFont,
	fontWeight = if (DropSauceFonts.useSystemFont) FontWeight.Bold else FontWeight.Black,
	fontFeatureSettings = if (tabularNumbers) "tnum" else fontFeatureSettings,
)

/**
 * Applies [DropSauceDisplayTitleFont] (`wght` 800, `ROND` 25) while keeping the style's
 * exact size and spacing, or bold system font when [DropSauceFonts.useSystemFont] is on.
 */
fun TextStyle.asDisplayTitle(tabularNumbers: Boolean = false): TextStyle = copy(
	fontFamily = if (DropSauceFonts.useSystemFont) FontFamily.Default else DropSauceDisplayTitleFont,
	fontWeight = if (DropSauceFonts.useSystemFont) FontWeight.Bold else FontWeight.ExtraBold,
	fontFeatureSettings = if (tabularNumbers) "tnum" else fontFeatureSettings,
)

private fun roundVariation(weight: Int) = FontVariation.Settings(
	FontVariation.weight(weight),
	FontVariation.Setting("ROND", ROND_ROUNDED),
)

private fun buildTypography(family: FontFamily): Typography {
	val noPadding = PlatformTextStyle(includeFontPadding = false)
	return Typography(
		displayLarge = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Bold,
			fontSize = 48.sp, lineHeight = 56.sp, letterSpacing = 0.sp,
			platformStyle = noPadding,
		),
		displayMedium = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Bold,
			fontSize = 36.sp, lineHeight = 44.sp, letterSpacing = 0.sp,
			platformStyle = noPadding,
		),
		displaySmall = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Normal,
			fontSize = 30.sp, lineHeight = 38.sp, letterSpacing = 0.sp,
			platformStyle = noPadding,
		),
		headlineLarge = TextStyle(
			fontFamily = family, fontWeight = FontWeight.SemiBold,
			fontSize = 32.sp, lineHeight = 40.sp, letterSpacing = 0.sp,
			platformStyle = noPadding,
		),
		headlineMedium = TextStyle(
			fontFamily = family, fontWeight = FontWeight.SemiBold,
			fontSize = 28.sp, lineHeight = 36.sp, letterSpacing = 0.sp,
			platformStyle = noPadding,
		),
		headlineSmall = TextStyle(
			fontFamily = family, fontWeight = FontWeight.SemiBold,
			fontSize = 24.sp, lineHeight = 32.sp, letterSpacing = 0.sp,
			platformStyle = noPadding,
		),
		titleLarge = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Normal,
			fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = 0.sp,
			platformStyle = noPadding,
		),
		titleMedium = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Medium,
			fontSize = 18.sp, lineHeight = 24.sp, letterSpacing = 0.15.sp,
			platformStyle = noPadding,
		),
		titleSmall = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Medium,
			fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp,
			platformStyle = noPadding,
		),
		bodyLarge = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Normal,
			fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.5.sp,
			platformStyle = noPadding,
		),
		bodyMedium = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Normal,
			fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.25.sp,
			platformStyle = noPadding,
		),
		bodySmall = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Normal,
			fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.4.sp,
			platformStyle = noPadding,
		),
		labelLarge = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Medium,
			fontSize = 16.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp,
			platformStyle = noPadding,
		),
		labelMedium = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Medium,
			fontSize = 14.sp, lineHeight = 16.sp, letterSpacing = 0.5.sp,
			platformStyle = noPadding,
		),
		labelSmall = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Medium,
			fontSize = 11.sp, lineHeight = 16.sp, letterSpacing = 0.5.sp,
			platformStyle = noPadding,
		),
	)
}

private val BumpedTypography: Typography = buildTypography(GoogleSansRounded)

/**
 * Standard Material 3 system typography (un-bumped sizes and default system [FontFamily.Default])
 * so enabling "Use system font" matches both the device's typeface and its standard font sizing
 * (and scales natively with Android's system font size setting via sp).
 */
private val SystemTypography: Typography = run {
	val family = FontFamily.Default
	val noPadding = PlatformTextStyle(includeFontPadding = false)
	Typography(
		displayLarge = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Bold,
			fontSize = 48.sp, lineHeight = 56.sp, letterSpacing = 0.sp,
			platformStyle = noPadding,
		),
		displayMedium = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Bold,
			fontSize = 36.sp, lineHeight = 44.sp, letterSpacing = 0.sp,
			platformStyle = noPadding,
		),
		displaySmall = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Normal,
			fontSize = 30.sp, lineHeight = 38.sp, letterSpacing = 0.sp,
			platformStyle = noPadding,
		),
		headlineLarge = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Normal,
			fontSize = 32.sp, lineHeight = 40.sp, letterSpacing = 0.sp,
			platformStyle = noPadding,
		),
		headlineMedium = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Normal,
			fontSize = 28.sp, lineHeight = 36.sp, letterSpacing = 0.sp,
			platformStyle = noPadding,
		),
		headlineSmall = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Normal,
			fontSize = 24.sp, lineHeight = 32.sp, letterSpacing = 0.sp,
			platformStyle = noPadding,
		),
		titleLarge = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Normal,
			fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = 0.sp,
			platformStyle = noPadding,
		),
		titleMedium = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Medium,
			fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.15.sp,
			platformStyle = noPadding,
		),
		titleSmall = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Medium,
			fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp,
			platformStyle = noPadding,
		),
		bodyLarge = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Normal,
			fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.5.sp,
			platformStyle = noPadding,
		),
		bodyMedium = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Normal,
			fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.25.sp,
			platformStyle = noPadding,
		),
		bodySmall = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Normal,
			fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.4.sp,
			platformStyle = noPadding,
		),
		labelLarge = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Medium,
			fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp,
			platformStyle = noPadding,
		),
		labelMedium = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Medium,
			fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.5.sp,
			platformStyle = noPadding,
		),
		labelSmall = TextStyle(
			fontFamily = family, fontWeight = FontWeight.Medium,
			fontSize = 11.sp, lineHeight = 16.sp, letterSpacing = 0.5.sp,
			platformStyle = noPadding,
		),
	)
}

/**
 * The app's corner scale, mirroring the Views side (`ShapeAppearance.Kotatsu.Corner*` in
 * styles.xml) so a Compose dialog and an XML bottom sheet round identically.
 *
 * Compose's own defaults are medium=12dp / large=16dp, which is *not* what the rest of the app
 * uses — without this, every Compose card and sheet was subtly squarer than its Views twin.
 */
private val DropSauceShapes = Shapes(
	extraSmall = RoundedCornerShape(4.dp),
	small = RoundedCornerShape(8.dp),
	medium = RoundedCornerShape(16.dp),
	large = RoundedCornerShape(24.dp),
	extraLarge = RoundedCornerShape(28.dp),
)

/**
 * MaterialExpressiveTheme wrapper that pulls colors from the host Android theme and uses
 * the project's rounded variable-font typography. Use this at the top of any
 * Compose subtree we host inside an existing Fragment/Activity so it inherits
 * the user's chosen theme (Dynamic, Monet, AMOLED, etc).
 *
 * Going through [MaterialExpressiveTheme] (rather than plain `MaterialTheme`) is what gives every
 * material3 component in the app the Expressive spring motion and shapes by default — sheets,
 * dialogs, switches, sliders, chips and the nav bar all pick it up with no per-screen work.
 * Read the springs back out via `MaterialTheme.motionScheme` instead of hand-writing `spring(...)`.
 */
@Composable
fun DropSauceTheme(content: @Composable () -> Unit) {
	val ctx = LocalContext.current
	val isDark = (LocalConfiguration.current.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
		Configuration.UI_MODE_NIGHT_YES
	val scheme = remember(ctx, isDark) { composeColorSchemeFromTheme(ctx, isDark) }
	// Match Android Views' crisp sparkle-ripple contrast (M3's default 10% press alpha is barely
	// visible on dark/OLED surfaces, and without LocalContentColor Compose defaults ripples to black).
	@Suppress("DEPRECATION")
	val rippleConfig = remember(isDark) {
		RippleConfiguration(
			rippleAlpha = RippleAlpha(
				draggedAlpha = 0.16f,
				focusedAlpha = 0.12f,
				hoveredAlpha = 0.08f,
				pressedAlpha = if (isDark) 0.22f else 0.16f,
			),
		)
	}
	val useSystemFont = DropSauceFonts.isSystemFont(ctx)
	MaterialExpressiveTheme(
		colorScheme = scheme,
		motionScheme = MotionScheme.expressive(),
		shapes = DropSauceShapes,
		typography = if (useSystemFont) SystemTypography else BumpedTypography,
	) {
		CompositionLocalProvider(
			LocalContentColor provides scheme.onSurface,
			LocalRippleConfiguration provides rippleConfig,
			content = content,
		)
	}
}
