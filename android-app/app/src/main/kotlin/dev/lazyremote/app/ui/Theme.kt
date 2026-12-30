package dev.lazyremote.app.ui

import android.app.Activity
import android.app.UiModeManager
import android.graphics.drawable.ColorDrawable
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import dev.lazyremote.client.ThemeChoice
import dev.lazyremote.client.isDark

private val DarkColors = scheme(
    base = darkColorScheme(),
    primary = Color(0xFF5FD3B2),
    onPrimary = Color(0xFF06251C),
    inversePrimary = Color(0xFF0D7359),
    background = Color(0xFF0F1214),
    text = Color(0xFFE9EDEF),
    muted = Color(0xFFA4AEB6),
    card = Color(0xFF191E21),
    raised = Color(0xFF242A2E),
    line = Color(0xFF3A4248),
    error = Color(0xFFFFA297),
    onError = Color(0xFF3B0A05),
)

private val LightColors = scheme(
    base = lightColorScheme(),
    primary = Color(0xFF0D7359),
    onPrimary = Color(0xFFFFFFFF),
    inversePrimary = Color(0xFF5FD3B2),
    background = Color(0xFFF6F7F8),
    text = Color(0xFF1A1D20),
    muted = Color(0xFF58616A),
    card = Color(0xFFFFFFFF),
    raised = Color(0xFFE8EBED),
    line = Color(0xFFD3D8DC),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
)

/** The colors of the approved designs. Surfaces take no tint: cards and menus are told apart by their own color. */
private fun scheme(
    base: ColorScheme,
    primary: Color,
    onPrimary: Color,
    inversePrimary: Color,
    background: Color,
    text: Color,
    muted: Color,
    card: Color,
    raised: Color,
    line: Color,
    error: Color,
    onError: Color,
): ColorScheme = base.copy(
    primary = primary,
    onPrimary = onPrimary,
    primaryContainer = primary,
    onPrimaryContainer = onPrimary,
    inversePrimary = inversePrimary,
    secondary = muted,
    onSecondary = background,
    secondaryContainer = raised,
    onSecondaryContainer = text,
    tertiary = primary,
    onTertiary = onPrimary,
    tertiaryContainer = raised,
    onTertiaryContainer = text,
    background = background,
    onBackground = text,
    surface = background,
    onSurface = text,
    surfaceVariant = raised,
    onSurfaceVariant = muted,
    surfaceTint = background,
    inverseSurface = text,
    inverseOnSurface = background,
    error = error,
    onError = onError,
    // It is also the color of every card, and the texts on something take their color from the one under them.
    errorContainer = card,
    onErrorContainer = text,
    outline = muted,
    outlineVariant = line,
    surfaceBright = card,
    surfaceDim = background,
    surfaceContainerLowest = background,
    surfaceContainerLow = card,
    surfaceContainer = card,
    surfaceContainerHigh = raised,
    surfaceContainerHighest = raised,
)

/** The letters of the approved designs have one weight and no extra space between them. */
private val Letters = Typography().run {
    fun TextStyle.plain() = copy(fontWeight = FontWeight.Normal, letterSpacing = 0.sp)
    copy(
        headlineSmall = headlineSmall.plain(),
        titleLarge = titleLarge.plain(),
        titleMedium = titleMedium.plain(),
        bodyLarge = bodyLarge.plain(),
        bodyMedium = bodyMedium.plain(),
        bodySmall = bodySmall.plain(),
        labelLarge = labelLarge.plain(),
    )
}

/** The theme of the screens outside the session, as chosen in the settings. */
@Composable
fun LazyRemoteTheme(choice: ThemeChoice, content: @Composable () -> Unit) {
    val dark = choice.isDark(isSystemInDarkTheme())
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, typography = Letters, content = content)
}

/** The session and the QR reader are always dark, whatever the chosen theme. */
@Composable
fun SessionTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkColors, typography = Letters, content = content)
}

/** Paints the window as the screen on show, and picks the icons of the system bars that are visible over it. */
@Composable
fun SystemBars(dark: Boolean) {
    val view = LocalView.current
    val window = (LocalContext.current as? Activity)?.window ?: return
    val background = (if (dark) DarkColors else LightColors).background.toArgb()
    SideEffect {
        window.setBackgroundDrawable(ColorDrawable(background))
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
}

/** From Android 12 on the system keeps the choice too, so the window that opens the app already has it. */
@Composable
fun NightMode(choice: ThemeChoice) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val context = LocalContext.current
    LaunchedEffect(choice) {
        val mode = when (choice) {
            ThemeChoice.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
            ThemeChoice.LIGHT -> UiModeManager.MODE_NIGHT_NO
            ThemeChoice.DARK -> UiModeManager.MODE_NIGHT_YES
        }
        context.getSystemService(UiModeManager::class.java).setApplicationNightMode(mode)
    }
}
