package dev.lazyremote.app.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import dev.lazyremote.client.ThemeChoice
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * Declares an empty activity, where a test puts one screen by itself: without the view model, and so without anything
 * that could reach the network. The test also asks for the native graphics mode: in the default one, after the tests of
 * the whole app, Compose sometimes never gets idle.
 */
class EmptyActivity : ExternalResource() {
    override fun before() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }
}

/** A screen outside the session, in the [theme] and with letters [fontScale] times the usual ones. */
@Composable
internal fun Outside(theme: ThemeChoice = ThemeChoice.DARK, fontScale: Float = 1f, content: @Composable () -> Unit) {
    val density = LocalDensity.current.density
    CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
        LazyRemoteTheme(theme) { Surface(Modifier.fillMaxSize()) { content() } }
    }
}

/** How a text is laid out, with the color that it is drawn in. */
internal fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
    val results = mutableListOf<TextLayoutResult>()
    performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
    return results.single()
}

internal fun SemanticsNodeInteraction.textColor(): Color = textLayout().layoutInput.style.color
