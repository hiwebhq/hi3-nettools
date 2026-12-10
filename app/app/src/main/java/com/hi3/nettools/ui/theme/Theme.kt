package com.hi3.nettools.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Hi3-Nettools visual identity (shared with the web dashboard): a light-blue
 * accent on deep near-black in dark mode, clean blue-on-white light mode, and a
 * dim-red-on-true-black Stealth mode for low-profile field work.
 */

// Brand palette
private val SkyBlue = Color(0xFF4FC3F7)
private val SkyBlueDeep = Color(0xFF0288D1)
private val Aqua = Color(0xFF80DEEA)
private val Indigo = Color(0xFF7C9CFF)
private val DangerRed = Color(0xFFFF6B6B)

// Dark surfaces (GitHub ink)
private val Ink = Color(0xFF0D1117)
private val Ink2 = Color(0xFF161B22)
private val Ink3 = Color(0xFF1E2733)
private val Mist = Color(0xFFE6EDF3)

// Risk-badge colors, exposed for the tool list dots/badges.
object Risk {
    val safe = SkyBlue
    val active = Color(0xFFFFC06B)
    val offensive = DangerRed
}

private val NettoolsDark = darkColorScheme(
    primary = SkyBlue,
    onPrimary = Color(0xFF002534),
    primaryContainer = Color(0xFF123A4D),
    onPrimaryContainer = Color(0xFFBDE7FB),
    secondary = Aqua,
    onSecondary = Color(0xFF00363D),
    tertiary = Indigo,
    background = Ink,
    onBackground = Mist,
    surface = Ink2,
    onSurface = Mist,
    surfaceVariant = Ink3,
    onSurfaceVariant = Color(0xFFB6C2CF),
    outline = Color(0xFF55606E),
    error = DangerRed,
    onError = Color(0xFF2A0000),
)

private val NettoolsLight = lightColorScheme(
    primary = SkyBlueDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC9E8FB),
    onPrimaryContainer = Color(0xFF00344A),
    secondary = Color(0xFF00838F),
    tertiary = Color(0xFF4F5BD5),
    background = Color(0xFFF5F9FC),
    onBackground = Color(0xFF0D1117),
    surface = Color.White,
    onSurface = Color(0xFF0D1117),
    surfaceVariant = Color(0xFFE1ECF4),
    onSurfaceVariant = Color(0xFF42505C),
    outline = Color(0xFF8CA0B0),
    error = Color(0xFFC62828),
)

private val StealthRed = Color(0xFFFF4D4D)
private val NettoolsStealth = darkColorScheme(
    primary = StealthRed,
    onPrimary = Color(0xFF1A0000),
    primaryContainer = Color(0xFF3A0D0D),
    onPrimaryContainer = Color(0xFFFFC9C9),
    secondary = Color(0xFFD98A8A),
    tertiary = Color(0xFFB36B6B),
    background = Color(0xFF000000),
    onBackground = Color(0xFFE09A9A),
    surface = Color(0xFF0A0404),
    onSurface = Color(0xFFCF8686),
    surfaceVariant = Color(0xFF140808),
    onSurfaceVariant = Color(0xFFA86D6D),
    outline = Color(0xFF5A3030),
    error = Color(0xFFFF6B6B),
)

@Composable
fun NettoolsTheme(themeMode: Int, content: @Composable () -> Unit) {
    // 0 = dark, 1 = light, 2 = stealth, 3 = auto (follow the system setting).
    val scheme = when (themeMode) {
        1 -> NettoolsLight
        2 -> NettoolsStealth
        3 -> if (isSystemInDarkTheme()) NettoolsDark else NettoolsLight
        else -> NettoolsDark
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
