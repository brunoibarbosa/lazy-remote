package dev.lazyremote.app.ui

import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import dev.lazyremote.app.session.LiveSession
import dev.lazyremote.client.Finger
import dev.lazyremote.client.Rect
import dev.lazyremote.client.SessionTouch
import dev.lazyremote.client.TouchSample
import dev.lazyremote.client.TouchZone
import dev.lazyremote.protocol.MouseButton
import kotlin.math.roundToInt

/**
 * A [place] of the window whose fingers move the cursor. They belong to it until the last one leaves the screen,
 * wherever they go. A mouse has its own way to the session.
 */
internal fun Modifier.touchZone(session: LiveSession, zone: TouchZone, place: Rect): Modifier =
    at(place).pointerInput(session, zone, place) {
        val origin = Offset(place.x.roundToInt().toFloat(), place.y.roundToInt().toFloat())
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (session.isMouseGesture) return@awaitEachGesture
            if (!session.act { touch.begin(zone, down.uptimeMillis, down.finger(origin)) }) return@awaitEachGesture
            try {
                followFingers(session, zone, origin)
            } finally {
                // The screen can change in the middle of a gesture, and nothing may stay pressed.
                session.act { touch.cancel(zone) }
            }
        }
    }

/** Hands the session every move of a gesture until it ends. It returns without an end when Android takes the fingers. */
private suspend fun AwaitPointerEventScope.followFingers(session: LiveSession, zone: TouchZone, origin: Offset) {
    /** Returns how long the finger still has to be still for something to happen, if at all. */
    fun tell(what: SessionTouch.() -> Unit): Long? = session.act {
        touch.what()
        touch.holdRemainingMs(zone, SystemClock.uptimeMillis())
    }

    var holdMs = tell {}
    while (true) {
        val event = when (val wait = holdMs) {
            null -> awaitPointerEvent()
            // At least 1 ms, so that a touch that already waits in line goes first.
            else -> withTimeoutOrNull(wait.coerceAtLeast(1L)) { awaitPointerEvent() }
        }
        if (event == null) {
            holdMs = tell { hold(zone, SystemClock.uptimeMillis()) }
            continue
        }
        // When Android takes the touch, as for its Back, Compose lifts the fingers already consumed.
        val taken = event.changes.any { it.isConsumed }
        event.changes.forEach { it.consume() }
        val down = event.changes.filter { it.pressed }
        if (down.isEmpty()) {
            if (!taken) tell { end(zone, event.changes.first().uptimeMillis) }
            return
        }
        holdMs = tell { move(zone, down.samples(origin)) }
    }
}

private fun PointerInputChange.finger(origin: Offset): Finger = finger(position, origin)

private fun PointerInputChange.finger(at: Offset, origin: Offset) = Finger(id.value, at.x + origin.x, at.y + origin.y)

/**
 * The positions that one event brings, oldest first. Android groups the ones that a busy app didn't read in time; the
 * grouped ones only matter with one finger, to tell a slide from a hold.
 */
@OptIn(ExperimentalComposeUiApi::class)
private fun List<PointerInputChange>.samples(origin: Offset): List<TouchSample> {
    val grouped = singleOrNull()?.let { finger ->
        finger.historical.map { TouchSample(it.uptimeMillis, listOf(finger.finger(it.position, origin))) }
    }
    return grouped.orEmpty() + TouchSample(first().uptimeMillis, map { it.finger(origin) })
}

/** The strip that turns the wheel. The finger that began there goes on scrolling outside it. */
internal fun Modifier.scrollZone(session: LiveSession): Modifier = pointerInput(session) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (session.isMouseGesture) return@awaitEachGesture
        session.act { touch.stripBegin(down.uptimeMillis, down.position.y, size.height.toFloat()) }
        try {
            while (true) {
                val event = awaitPointerEvent()
                val finger = event.changes.firstOrNull { it.id == down.id } ?: break
                val taken = finger.isConsumed
                event.changes.forEach { it.consume() }
                if (!finger.pressed) {
                    if (!taken) session.act { touch.stripEnd(finger.uptimeMillis) }
                    break
                }
                session.act { touch.stripMove(finger.position.y) }
            }
        } finally {
            session.act { touch.stripCancel() }
        }
    }
}

/** Holds a [button] of the mouse down for as long as something is on it. */
internal fun Modifier.holdsButton(
    session: LiveSession,
    button: MouseButton,
    enabled: Boolean,
    onDown: (Boolean) -> Unit,
): Modifier = pointerInput(session, button, enabled) {
    if (!enabled) return@pointerInput
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false).consume()
        onDown(true)
        session.act { touch.clickDown(button) }
        try {
            do {
                val event = awaitPointerEvent()
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        } finally {
            session.act { touch.clickUp(button) }
            onDown(false)
        }
    }
}

/** A tap, or a press as long as the one that locks a modifier, which is shorter than the usual one of Android. */
internal fun Modifier.tapOrHold(
    onDown: (Boolean) -> Unit,
    onTap: () -> Unit,
    onHold: () -> Unit,
): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown()
        onDown(true)
        try {
            var lost = false
            val up = withTimeoutOrNull(LOCK_MS) { waitForUpOrCancellation().also { lost = it == null } }
            when {
                up != null -> onTap()
                !lost -> {
                    onHold()
                    waitForUpOrCancellation()
                }
            }
        } finally {
            onDown(false)
        }
    }
}

private const val LOCK_MS = 350L

/** Closes what is over the session. The touch ends here: nothing underneath gets it. */
internal fun Modifier.closesOnTouch(onClose: () -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown().consume()
        onClose()
    }
}

/** Keeps the touches from what is underneath and from what is around. */
internal fun Modifier.stopsTouches(): Modifier = pointerInput(Unit) {
    awaitEachGesture { awaitFirstDown().consume() }
}
