package dev.chanooh.alert.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class AlertSemanticColors(
    val critical: Color,
    val criticalContainer: Color,
    val urgent: Color,
    val urgentContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val info: Color,
    val infoContainer: Color,
    val success: Color,
    val successContainer: Color,
    val mutedBannerBg: Color,
    val mutedBannerFg: Color
)

private val LightAlertSemanticColors = AlertSemanticColors(
    critical = Color(0xFFDC2626),
    criticalContainer = Color(0xFFFEE2E2),
    urgent = Color(0xFFEA580C),
    urgentContainer = Color(0xFFFFEDD5),
    warning = Color(0xFFB45309),
    warningContainer = Color(0xFFFEF3C7),
    info = Color(0xFF0284C7),
    infoContainer = Color(0xFFE0F2FE),
    success = Color(0xFF15803D),
    successContainer = Color(0xFFDCFCE7),
    mutedBannerBg = Color(0xFFEDE9FE),
    mutedBannerFg = Color(0xFF5B21B6)
)

private val DarkAlertSemanticColors = AlertSemanticColors(
    critical = Color(0xFFF87171),
    criticalContainer = Color(0xFF451418),
    urgent = Color(0xFFFB923C),
    urgentContainer = Color(0xFF431D09),
    warning = Color(0xFFFACC15),
    warningContainer = Color(0xFF3F3108),
    info = Color(0xFF38BDF8),
    infoContainer = Color(0xFF0B2F44),
    success = Color(0xFF4ADE80),
    successContainer = Color(0xFF0C331E),
    mutedBannerBg = Color(0xFF281F44),
    mutedBannerFg = Color(0xFFD8B4FE)
)

val LocalAlertColors = staticCompositionLocalOf { LightAlertSemanticColors }

private val LightColors = lightColorScheme(
    primary = Color(0xFF2563EB),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF1E3A8A),
    secondary = Color(0xFF475569),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE2E8F0),
    onSecondaryContainer = Color(0xFF1E293B),
    background = Color(0xFFF4F6FA),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE9EEF5),
    onSurfaceVariant = Color(0xFF475569),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8FAFC),
    surfaceContainer = Color(0xFFF1F5F9),
    surfaceContainerHigh = Color(0xFFE8EEF5),
    surfaceContainerHighest = Color(0xFFDEE6F0),
    outline = Color(0xFFCBD5E1),
    outlineVariant = Color(0xFFE2E8F0),
    error = Color(0xFFDC2626),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF60A5FA),
    onPrimary = Color(0xFF0A192F),
    primaryContainer = Color(0xFF1E3A5F),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = Color(0xFF94A3B8),
    onSecondary = Color(0xFF0F172A),
    secondaryContainer = Color(0xFF273142),
    onSecondaryContainer = Color(0xFFE2E8F0),
    background = Color(0xFF0C1017),
    onBackground = Color(0xFFE6EDF5),
    surface = Color(0xFF141923),
    onSurface = Color(0xFFE6EDF5),
    surfaceVariant = Color(0xFF1F2735),
    onSurfaceVariant = Color(0xFF9AA8BC),
    surfaceContainerLowest = Color(0xFF0B0F16),
    surfaceContainerLow = Color(0xFF131922),
    surfaceContainer = Color(0xFF18202C),
    surfaceContainerHigh = Color(0xFF202A38),
    surfaceContainerHighest = Color(0xFF293546),
    outline = Color(0xFF374357),
    outlineVariant = Color(0xFF253041),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF451418),
    onErrorContainer = Color(0xFFFECACA)
)

@Composable
fun AlertTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColors else LightColors
    val semanticColors = if (darkTheme) DarkAlertSemanticColors else LightAlertSemanticColors

    CompositionLocalProvider(LocalAlertColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = MaterialTheme.typography,
            content = content
        )
    }
}
