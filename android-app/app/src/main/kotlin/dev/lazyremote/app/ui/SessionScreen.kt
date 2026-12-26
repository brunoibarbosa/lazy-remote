package dev.lazyremote.app.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat.Type
import androidx.core.view.WindowInsetsControllerCompat
import dev.lazyremote.app.session.LiveSession
import dev.lazyremote.client.Orientation
import dev.lazyremote.client.Panel
import dev.lazyremote.client.ReturnText
import dev.lazyremote.client.ScreenMode
import dev.lazyremote.client.SessionView

/**
 * The screen of a [session]. What is on it and where comes ready in [SessionView], in pixels of the window: here is
 * only how each thing looks, and what it tells the session when the user touches it.
 *
 * What opens over the session stays in the same window. In another one, Android would bring its bars back and put the
 * image somewhere else.
 */
@Composable
internal fun SessionScreen(
    session: LiveSession,
    attempt: Attempt?,
    endText: ReturnText,
    onEnd: () -> Unit,
    onTiming: OnTiming,
) {
    val view = session.view
    PhoneFollows(view)
    DragFeedback(session)

    val colors = MaterialTheme.colorScheme
    val background = if (view.mode == ScreenMode.IMMERSIVE) Color.Black else colors.background
    // Without a connection there is nobody to lose anything, and the end doesn't ask.
    val askToEnd = { if (view.isActive) session.toggle(Panel.END) else onEnd() }
    CompositionLocalProvider(
        // The places already say what is on the left and what is on the right.
        LocalLayoutDirection provides LayoutDirection.Ltr,
        LocalContentColor provides colors.onSurface,
    ) {
        Box(Modifier.fillMaxSize().background(background)) {
            val isCovered = view.open == Panel.SCREENS || view.open == Panel.END
            Box(Modifier.fillMaxSize().hiddenFromReader(isCovered)) {
                view.reserved.forEach { Box(Modifier.at(it).systemGestureExclusion()) }
                SessionVideo(session, view, background, onTiming)
                SessionControls(session, view, askToEnd)
                view.layout.shortcuts?.takeIf { it.y >= view.layout.video.area.bottom }
                    ?.let { ShortcutsInPlace(session, it) }
                view.layout.keys?.let { SpecialKeys(it, session, view) }
                if (view.open == Panel.KEYBOARD) ImeField(session)
                OverVideo(session, view, attempt, askToEnd)
            }
            if (view.open == Panel.SCREENS) ScreenList(session, view)
            if (view.open == Panel.END) EndDialog(endText, onCancel = session::close, onEnd = onEnd)
        }
    }
}

/** What is under something that asks for an answer is out of reach for the screen reader too. */
private fun Modifier.hiddenFromReader(isCovered: Boolean): Modifier =
    if (isCovered) clearAndSetSemantics {} else this

/** A finger covers the mark of the drag that it began, so the phone vibrates. */
@Composable
private fun DragFeedback(session: LiveSession) {
    val haptics = LocalHapticFeedback.current
    DisposableEffect(session, haptics) {
        session.onDragStart = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
        onDispose { session.onDragStart = {} }
    }
}

// ---------------------------------------------------------------- what the session asks of the phone

/** Turns the screen, hides the bars of Android and keeps the screen on, as the session wants, while it is here. */
@Composable
private fun PhoneFollows(view: SessionView) {
    val activity = LocalContext.current as? Activity ?: return
    KeepsScreenOn(activity.window)
    SideEffect { activity.requestedOrientation = view.orientation.asRequest() }
    DisposableEffect(activity) {
        onDispose {
            // An activity that Android makes again hands the session over to the next one, with the screen as it is.
            if (!activity.isChangingConfigurations) activity.requestedOrientation = null.asRequest()
        }
    }

    val bars = remember(activity) { WindowCompat.getInsetsController(activity.window, activity.window.decorView) }
    val hides = view.mode != ScreenMode.PORTRAIT
    val isFocused = LocalWindowInfo.current.isWindowFocused
    // Another window, or the phone's keyboard, can bring them back.
    LaunchedEffect(bars, hides, isFocused, view.open) {
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hides) bars.hide(Type.systemBars()) else bars.show(Type.systemBars())
    }
    DisposableEffect(bars) { onDispose { bars.show(Type.systemBars()) } }
}

/**
 * Nobody touches the phone while only watching, and that must not turn its screen off.
 *
 * The [window] asks for it, and not a view: when the user comes back to the app, Android takes what a view asks at that
 * moment as asked by the window for good, and the screen would stay on after the session.
 */
@Composable
internal fun KeepsScreenOn(window: Window) {
    DisposableEffect(window) {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
}

private fun Orientation?.asRequest(): Int = when (this) {
    // Both ways of lying down, also when the user turned auto-rotate off.
    Orientation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    Orientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    null -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
}
