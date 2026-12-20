package io.github.fourkings6114.iptv.ui.theme

import android.app.ActivityManager
import android.content.pm.PackageManager
import android.os.PowerManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import io.github.fourkings6114.iptv.R
import io.github.fourkings6114.iptv.data.AccentPreset
import io.github.fourkings6114.iptv.data.AppFontScale
import io.github.fourkings6114.iptv.data.AppLanguage

val VazirmatnFamily = FontFamily(
    Font(R.font.vazirmatn_regular, FontWeight.Normal),
    Font(R.font.vazirmatn_medium, FontWeight.Medium),
    Font(R.font.vazirmatn_semibold, FontWeight.SemiBold),
    Font(R.font.vazirmatn_bold, FontWeight.Bold),
)

/**
 * True pitch-black OLED Cinema palette (#000000 canvas turns AMOLED sub-pixels off to save battery).
 */
@Immutable
data class OledPalette(
    val bg: Color = Color(0xFF000000),
    val bgElevated: Color = Color(0xFF080A10),
    val card: Color = Color(0xFF0E121C),
    val cardHighlight: Color = Color(0xFF151B29),
    val glass: Color = Color(0xE6080B12),
    val glassLight: Color = Color(0x99151B29),
    val stroke: Color = Color(0x14FFFFFF),
    val strokeStrong: Color = Color(0x2BFFFFFF),
    val textPrimary: Color = Color(0xFFF3F6FC),
    val textSecondary: Color = Color(0xFFA0AEC0),
    val textMuted: Color = Color(0xFF64748B),
    val accent: Color = Color(0xFF38BDF8),
    val accentSecondary: Color = Color(0xFF818CF8),
    val liveRed: Color = Color(0xFFEF4444),
    val gold: Color = Color(0xFFFBBF24),
    val emerald: Color = Color(0xFF10B981),
    val rose: Color = Color(0xFFFB7185),
)

val LocalOledPalette = staticCompositionLocalOf { OledPalette() }
val LocalAppLanguage = staticCompositionLocalOf { AppLanguage.FA }
val LocalReducedMotion = staticCompositionLocalOf { false }
val LocalLightweightUi = staticCompositionLocalOf { false }
/** True on Android TV / Google TV, where D-pad focus feedback is useful. */
val LocalLeanbackDevice = staticCompositionLocalOf { false }

private val FourKingsTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = VazirmatnFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 34.sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = VazirmatnFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 30.sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = VazirmatnFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 26.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = VazirmatnFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 17.sp,
        lineHeight = 24.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = VazirmatnFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 22.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = VazirmatnFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = VazirmatnFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.5.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = VazirmatnFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = VazirmatnFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = VazirmatnFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = VazirmatnFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = VazirmatnFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 10.sp,
        lineHeight = 14.sp,
    ),
)

@Composable
fun FourKingsTheme(
    language: AppLanguage = AppLanguage.FA,
    accent: AccentPreset = AccentPreset.SAPPHIRE,
    appFontScale: AppFontScale = AppFontScale.NORMAL,
    reducedMotion: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val isLeanbackDevice = remember(context) {
        runCatching { context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) }
            .getOrDefault(false)
    }
    val isLowRamDevice = remember(context) {
        runCatching { context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true }
            .getOrDefault(false)
    }
    val baseDensity = LocalDensity.current
    val scaledDensity = remember(baseDensity.density, baseDensity.fontScale, appFontScale) {
        val effFont = (baseDensity.fontScale * appFontScale.scale).coerceIn(0.78f, 1.85f)
        Density(density = baseDensity.density, fontScale = effFont)
    }
    val osPowerSave = remember(context) {
        runCatching { context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true }
            .getOrDefault(false)
    }
    val lightweightUi = reducedMotion || osPowerSave || isLowRamDevice
    val primary = Color(accent.primaryHex)
    val secondary = Color(accent.secondaryHex)
    val palette = remember(primary, secondary) {
        OledPalette(accent = primary, accentSecondary = secondary)
    }

    val onPrimaryColor = if (primary.luminance() > 0.32f) Color(0xFF040812) else Color.White
    val onSecondaryColor = if (secondary.luminance() > 0.32f) Color(0xFF040812) else Color.White

    val colorScheme = darkColorScheme(
        primary = primary,
        onPrimary = onPrimaryColor,
        primaryContainer = primary.copy(alpha = 0.18f),
        onPrimaryContainer = primary,
        secondary = secondary,
        onSecondary = onSecondaryColor,
        secondaryContainer = secondary.copy(alpha = 0.18f),
        onSecondaryContainer = secondary,
        background = palette.bg,
        onBackground = palette.textPrimary,
        surface = palette.bgElevated,
        onSurface = palette.textPrimary,
        surfaceVariant = palette.card,
        onSurfaceVariant = palette.textSecondary,
        surfaceContainerLowest = palette.bg,
        surfaceContainerLow = palette.bgElevated,
        surfaceContainer = palette.card,
        surfaceContainerHigh = palette.cardHighlight,
        outline = palette.strokeStrong,
        outlineVariant = palette.stroke,
        error = palette.liveRed,
        onError = Color.White,
    )

    val layoutDir = if (language.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(
        LocalOledPalette provides palette,
        LocalAppLanguage provides language,
        LocalLayoutDirection provides layoutDir,
        LocalDensity provides scaledDensity,
        LocalReducedMotion provides (reducedMotion || osPowerSave),
        LocalLightweightUi provides lightweightUi,
        LocalLeanbackDevice provides isLeanbackDevice,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = FourKingsTypography,
            content = content,
        )
    }
}
