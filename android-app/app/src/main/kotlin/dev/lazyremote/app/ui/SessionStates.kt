package dev.lazyremote.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.lazyremote.app.R
import dev.lazyremote.app.session.LiveSession
import dev.lazyremote.client.ScreenMode
import dev.lazyremote.client.SessionView
import dev.lazyremote.client.StateNotice
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Which attempt to come back goes on, and of how many. */
internal data class Attempt(val number: Int, val total: Int)

/**
 * Says what happens to the video. In a video too low for all of it, what is said gives way, and the button doesn't.
 * [attempt] is null while the phone waits for the network to come back.
 */
@Composable
internal fun StateMessage(
    state: StateNotice,
    session: LiveSession,
    view: SessionView,
    attempt: Attempt?,
    onEnd: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val rest = Modifier.weight(1f, fill = false)
            when (state) {
                StateNotice.FIRST_FRAME -> Waiting(rest, stringResource(R.string.video_loading))
                StateNotice.SWITCHING -> Waiting(rest, stringResource(R.string.video_switching))
                StateNotice.PROTECTED -> Explained(
                    rest,
                    SessionIcons.Protected,
                    stringResource(R.string.video_protected_title),
                    stringResource(R.string.video_protected),
                )
                StateNotice.PAUSED -> {
                    Explained(
                        rest,
                        SessionIcons.Pause,
                        stringResource(R.string.video_paused),
                        // After a failure of the capture there is nothing to point at.
                        if (view.canPoint) stringResource(R.string.video_paused_control) else null,
                        size = 28.dp,
                        gap = 2.dp,
                        hasButton = true,
                    )
                    ResumeButton(session)
                }
                StateNotice.CAPTURE_FAILED -> {
                    Explained(
                        rest,
                        AppIcons.Warning,
                        stringResource(R.string.video_capture_failed),
                        iconColor = colors.error,
                        hasButton = true,
                    )
                    EndSessionButton(session, onEnd)
                }
                StateNotice.RECONNECTING -> {
                    // The other modes have a button for it that is always there.
                    val hasButton = view.mode == ScreenMode.IMMERSIVE
                    Explained(
                        rest,
                        SessionIcons.Reconnect,
                        stringResource(R.string.video_reconnecting_title),
                        if (attempt == null) {
                            stringResource(R.string.video_waiting_network)
                        } else {
                            stringResource(R.string.video_reconnecting, attempt.number, attempt.total)
                        },
                        gap = 4.dp,
                        hasButton = hasButton,
                    )
                    if (hasButton) EndSessionButton(session, onEnd)
                }
            }
        }
    }
}

@Composable
private fun Waiting(modifier: Modifier, text: String) {
    Column(modifier.shrinkToFit().announced(), horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(Modifier.padding(bottom = 14.dp).size(24.dp), strokeWidth = 2.dp)
        Text(text, style = SessionText.Title, textAlign = TextAlign.Center)
    }
}

/**
 * An icon, what happened and what it means. [size] is the icon's and [gap] the space under it. Without room for all of
 * it, large letters shrink to the usual size. If that isn't enough, the icon leaves, and then the [meaning]. The
 * [title] always stays.
 */
@Composable
private fun Explained(
    modifier: Modifier,
    icon: ImageVector,
    title: String,
    meaning: String? = null,
    size: Dp = 24.dp,
    gap: Dp = 14.dp,
    iconColor: Color = MaterialTheme.colorScheme.onSurface,
    /** Whether a button comes right under it. */
    hasButton: Boolean = false,
) {
    // What turns the letters that the user chose into the usual ones. Letters that are already small stay as they are.
    val letters = SessionText.Body.fontSize
    val smallest = min(1f, letters.value.dp / with(LocalDensity.current) { letters.toDp() })
    Layout(
        // The screen reader says all of it, also what has no room to show.
        modifier = modifier.announced().clearAndSetSemantics {
            text = AnnotatedString(listOfNotNull(title, meaning).joinToString(". "))
        },
        content = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconColor,
                modifier = Modifier.padding(bottom = gap).size(size),
            )
            Text(title, style = SessionText.Title, textAlign = TextAlign.Center)
            if (meaning != null) {
                Text(meaning, Modifier.padding(top = 4.dp), style = SessionText.Body, textAlign = TextAlign.Center)
            }
        },
    ) { parts, constraints ->
        val usual = min(440.dp.roundToPx(), constraints.maxWidth)
        val widest = constraints.maxWidth
        val space = if (hasButton) 8.dp.roundToPx() else 0
        val choices = listOf(
            Choice(parts, usual, if (hasButton) 20.dp.roundToPx() else 0),
            Choice(parts.drop(1), widest, space),
            Choice(parts.subList(1, 2), widest, space),
        )
        val choice = choices.firstOrNull { it.scale(constraints.maxHeight) >= smallest } ?: choices.last()
        val scale = choice.scale(constraints.maxHeight)
        val shown = choice.parts.map { it.measure(Constraints(maxWidth = choice.width)) }
        val width = shown.maxOf { it.width }
        val height = shown.sumOf { it.height }
        layout((width * scale).roundToInt(), (height * scale).roundToInt() + choice.space) {
            var top = 0
            for (part in shown) {
                val left = Alignment.CenterHorizontally.align(part.width, width, layoutDirection)
                val y = top
                part.placeWithLayer(0, 0) {
                    scaleX = scale
                    scaleY = scale
                    translationX = left * scale
                    translationY = y * scale
                    transformOrigin = TransformOrigin(0f, 0f)
                }
                top += part.height
            }
        }
    }
}

/** What to show of a message, in lines of up to [width] pixels, and the [space] between it and what comes under it. */
private class Choice(val parts: List<Measurable>, val width: Int, val space: Int) {
    /** How much smaller it has to be to fit in this [height]. */
    fun scale(height: Int): Float =
        (max(0, height - space) / max(1f, parts.sumOf { it.maxIntrinsicHeight(width) }.toFloat())).coerceAtMost(1f)
}

@Composable
private fun ResumeButton(session: LiveSession) {
    val colors = MaterialTheme.colorScheme
    WideButton(
        SessionIcons.Play,
        stringResource(R.string.session_resume),
        colors.onPrimary,
        Modifier.background(colors.primary, CircleShape),
        gap = 8.dp,
        session,
        session::resumeVideo,
    )
}

@Composable
private fun EndSessionButton(session: LiveSession, onEnd: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val look = Modifier
        .background(colors.surfaceContainerHigh, CircleShape)
        .border(1.dp, colors.outline, CircleShape)
    val text = stringResource(R.string.session_end_description)
    WideButton(SessionIcons.End, text, colors.error, look, gap = 12.dp, session, onEnd)
}

@Composable
private fun WideButton(
    icon: ImageVector,
    text: String,
    color: Color,
    look: Modifier,
    /** Between the icon and the text. */
    gap: Dp,
    session: LiveSession,
    onClick: () -> Unit,
) {
    SessionButton(onClick, Modifier.clickedByMouse(session).then(look)) { isDown ->
        Row(
            modifier = Modifier
                .background(if (isDown) color.copy(alpha = 0.12f) else Color.Transparent, CircleShape)
                .heightIn(min = 48.dp)
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = color)
            Text(text, Modifier.padding(start = gap), color = color, style = SessionText.Body)
        }
    }
}
