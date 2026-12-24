package dev.lazyremote.client

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How far the cursor goes with each slide on the trackpad. */
enum class CursorSpeed(val factor: Float) {
    SLOWEST(0.5f),
    SLOW(0.75f),
    NORMAL(1f),
    FAST(1.5f),
    FASTEST(2f),
}

/** The look of the screens outside the session, which is always dark. */
enum class ThemeChoice { SYSTEM, LIGHT, DARK }

/** What the user chose on the settings screen. */
data class AppSettings(
    val autoImmersive: Boolean = false,
    val cursorSpeed: CursorSpeed = CursorSpeed.NORMAL,
    val theme: ThemeChoice = ThemeChoice.SYSTEM,
)

/** Reads and writes the settings. A value it does not know, or cannot read, counts as the default. */
class SettingsRepository(private val storage: KeyValueStorage) {
    private val current = MutableStateFlow(read())

    /** The choices in force, also when the phone could not keep the last one. */
    val settings: StateFlow<AppSettings> = current.asStateFlow()

    /** Applies the change at once and writes it, without waiting for the app to close. */
    fun update(change: (AppSettings) -> AppSettings) {
        val next = change(current.value)
        current.value = next
        storage.write(
            mapOf(
                AUTO_IMMERSIVE to next.autoImmersive.toString(),
                CURSOR_SPEED to next.cursorSpeed.name,
                THEME to next.theme.name,
            ),
        )
    }

    private fun read(): AppSettings {
        val defaults = AppSettings()
        val speed = storage.read(CURSOR_SPEED)
        val theme = storage.read(THEME)
        return AppSettings(
            autoImmersive = storage.read(AUTO_IMMERSIVE)?.toBooleanStrictOrNull() ?: defaults.autoImmersive,
            cursorSpeed = CursorSpeed.entries.firstOrNull { it.name == speed } ?: defaults.cursorSpeed,
            theme = ThemeChoice.entries.firstOrNull { it.name == theme } ?: defaults.theme,
        )
    }

    private companion object {
        const val AUTO_IMMERSIVE = "auto_immersive"
        const val CURSOR_SPEED = "cursor_speed"
        const val THEME = "theme"
    }
}

/** Whether a screen is drawn dark: the session and the QR reader always are. */
fun ThemeChoice.isDark(systemDark: Boolean, alwaysDark: Boolean = false): Boolean = alwaysDark || when (this) {
    ThemeChoice.SYSTEM -> systemDark
    ThemeChoice.LIGHT -> false
    ThemeChoice.DARK -> true
}
