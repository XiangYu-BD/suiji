package com.autoledger.suiji.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.autoledger.suiji.data.model.ThemeMode

val SuijiBlue = Color(0xFF1E6BF1)
val SuijiBlueDark = Color(0xFF1450B8)
val SuijiGreen = Color(0xFF16A34A)
val SuijiOrange = Color(0xFFEA580C)
val SuijiRed = Color(0xFFDC2626)

@Immutable
data class SuijiPalette(
    val isDark: Boolean,
    val bg: Color,
    val card: Color,
    val subtleCard: Color,
    val chipBg: Color,
    val divider: Color,
    val track: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val muted: Color,
    val accentBlue: Color,
    val blueSoft: Color,
    val greenSoft: Color,
    val greenText: Color,
    val amberSoft: Color,
    val orangeSoft: Color,
    val redSoft: Color,
    val redText: Color,
    val selectedRowBg: Color
)

private val LightPalette = SuijiPalette(
    isDark = false,
    bg = Color(0xFFF4F7FB),
    card = Color.White,
    subtleCard = Color(0xFFF8FAFC),
    chipBg = Color(0xFFF1F5F9),
    divider = Color(0xFFF1F5F9),
    track = Color(0xFFE2E8F0),
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF334155),
    muted = Color(0xFF64748B),
    accentBlue = Color(0xFF1450B8),
    blueSoft = Color(0xFFEFF6FF),
    greenSoft = Color(0xFFDCFCE7),
    greenText = Color(0xFF166534),
    amberSoft = Color(0xFFFFFBEB),
    orangeSoft = Color(0xFFFFEDD5),
    redSoft = Color(0xFFFEE2E2),
    redText = Color(0xFF991B1B),
    selectedRowBg = Color(0xFFEFF6FF)
)

private val DarkPalette = SuijiPalette(
    isDark = true,
    bg = Color(0xFF0B0F17),
    card = Color(0xFF151C28),
    subtleCard = Color(0xFF1C2536),
    chipBg = Color(0xFF222E42),
    divider = Color(0xFF243044),
    track = Color(0xFF293548),
    textPrimary = Color(0xFFF1F5F9),
    textSecondary = Color(0xFFCBD5E1),
    muted = Color(0xFF94A3B8),
    accentBlue = Color(0xFF60A5FA),
    blueSoft = Color(0xFF172A4D),
    greenSoft = Color(0xFF123322),
    greenText = Color(0xFF4ADE80),
    amberSoft = Color(0xFF30230D),
    orangeSoft = Color(0xFF3B2110),
    redSoft = Color(0xFF3B181C),
    redText = Color(0xFFFCA5A5),
    selectedRowBg = Color(0xFF172A4D)
)

val LocalSuijiColors = staticCompositionLocalOf { LightPalette }

val SuijiColors: SuijiPalette
    @Composable
    @ReadOnlyComposable
    get() = LocalSuijiColors.current

val SuijiBg: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalSuijiColors.current.bg

val SuijiMuted: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalSuijiColors.current.muted

private val SuijiLightColorScheme = lightColorScheme(
    primary = SuijiBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE3EEFF),
    onPrimaryContainer = Color(0xFF0A2E6E),
    secondary = Color(0xFF0EA5E9),
    onSecondary = Color.White,
    background = Color(0xFFF4F7FB),
    onBackground = Color(0xFF0F172A),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFEEF2F7),
    onSurfaceVariant = Color(0xFF475569),
    surfaceContainerHigh = Color(0xFFF3F6FC)
)

private val SuijiDarkColorScheme = darkColorScheme(
    primary = Color(0xFF4D91FF),
    onPrimary = Color(0xFF071A3D),
    primaryContainer = Color(0xFF172E59),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = Color(0xFF38BDF8),
    onSecondary = Color(0xFF082F49),
    background = Color(0xFF0B0F17),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF151C28),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = Color(0xFFCBD5E1),
    surfaceContainerHigh = Color(0xFF1A2233),
    outline = Color(0xFF334155)
)

@Composable
fun isSuijiDarkTheme(mode: ThemeMode): Boolean {
    return when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
}

@Composable
fun SuijiTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val palette = if (darkTheme) DarkPalette else LightPalette
    val scheme = if (darkTheme) SuijiDarkColorScheme else SuijiLightColorScheme
    CompositionLocalProvider(LocalSuijiColors provides palette) {
        MaterialTheme(
            colorScheme = scheme,
            content = content
        )
    }
}
