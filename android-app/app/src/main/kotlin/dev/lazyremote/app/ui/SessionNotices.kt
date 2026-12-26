package dev.lazyremote.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.lazyremote.app.R
import dev.lazyremote.app.session.LiveSession
import dev.lazyremote.client.Confirmation
import dev.lazyremote.client.ControlMode
import dev.lazyremote.client.Notice as SessionNotice
import dev.lazyremote.client.ScreenMode
import dev.lazyremote.client.SessionView
import dev.lazyremote.client.VideoPlace
import kotlin.math.roundToInt

/**
 * What is over the video: why the image isn't current, what the session tells the user for a moment, the panel of
 * shortcuts and the button that ends the zoom. With a trackpad on the screen, the notices go to the top of it, where
 * they don't cover the image.
 */
@Composable
internal fun OverVideo(session: LiveSession, view: SessionView, attempt: Attempt?, onEnd: () -> Unit) {
    val video = view.layout.video
    val notice = view.notice
    val pad = view.layout.pad
    val strip = view.layout.strip
    val panel = view.layout.shortcuts?.takeIf { it.y < video.area.bottom }
    Stacked(
        place = video,
        hasPanel = panel != null,
        atTop = { view.confirmation?.let { Confirmed(it, view.mode) } },
        state = { view.covered?.let { StateMessage(it, session, view, attempt, onEnd) } },
        atBottom = {
            if (panel != null) ShortcutsOverVideo(session, panel, video.area)
            if (view.hasZoomButton) ZoomButton(session, Modifier.align(Alignment.BottomEnd))
        },
        message = {
            when {
                view.exitHint -> ExitHint(view.hasKeyboard)
                view.isRecovering -> Recovering()
                notice != null && pad == null -> NoticeOnVideo(session, notice)
            }
        },
    )
    if (notice != null && pad != null) {
        Box(Modifier.at(pad.copy(w = (strip ?: pad).right - pad.x))) { NoticeOnPad(session, notice) }
    }
}

/**
 * Puts the [message] on top of what is [atBottom], and the [state] in the middle of the video, or of what the panel
 * leaves of it. All of them have the image's middle in theirs. When the panel leaves too little, the state waits for it
 * to close, and the image stays dark behind it. What is [atTop] is short, so it gives way to a state that needs its
 * place.
 */
@Composable
private fun Stacked(
    place: VideoPlace,
    hasPanel: Boolean,
    atTop: @Composable () -> Unit,
    state: @Composable () -> Unit,
    atBottom: @Composable BoxScope.() -> Unit,
    message: @Composable () -> Unit,
) {
    val area = place.area
    val centred = place.centred
    Layout(
        modifier = Modifier.at(area),
        content = {
            Box { atTop() }
            Box(content = atBottom)
            Box { state() }
            Box { message() }
        },
    ) { (atTop, atBottom, state, message), constraints ->
        val height = constraints.maxHeight
        val base = atBottom.measure(constraints.copy(minHeight = 0))
        val left = height - base.height
        val room = if (hasPanel) left else height
        val width = centred.w.roundToInt()
        val middle = (centred.middleX - area.x).roundToInt()
        val covering =
            if (hasPanel && left < MIN_STATE.roundToPx()) null
            else state.measure(Constraints(maxWidth = width, maxHeight = room))
        val text = message.measure(Constraints(maxWidth = width, maxHeight = height))
        val short = atTop.measure(Constraints(maxWidth = width, maxHeight = height))
        val shortY = (centred.y - area.y).roundToInt()
        val isTaken = covering != null && covering.height > 0 && shortY + short.height > (room - covering.height) / 2
        layout(constraints.maxWidth, height) {
            if (!isTaken) short.place(middle - short.width / 2, shortY)
            base.place(0, left)
            covering?.place(middle - covering.width / 2, (room - covering.height) / 2)
            text.place(middle - text.width / 2, (left - text.height).coerceAtLeast(0))
        }
    }
}

/** With less room than this above the panel, nobody could read why the image isn't current. */
private val MIN_STATE = 96.dp

@Composable
private fun ZoomButton(session: LiveSession, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(24.dp)
    SessionButton(
        onClick = session::resetZoom,
        modifier = modifier.padding(end = 12.dp, bottom = 12.dp).clickedByMouse(session).shadow(FLOATING, shape),
        description = stringResource(R.string.zoom_reset_description),
    ) { isDown ->
        Box(
            modifier = Modifier
                .background(if (isDown) colors.outlineVariant else colors.surfaceContainer, shape)
                .heightIn(min = 48.dp)
                .padding(horizontal = 17.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) { Text(stringResource(R.string.zoom_reset), style = SessionText.Body) }
    }
}

// ---------------------------------------------------------------- at the top of the video

/** The answer to a change of the mode of control or of the size of the image. */
@Composable
private fun Confirmed(value: Confirmation, mode: ScreenMode) {
    Message(Modifier.padding(top = if (mode == ScreenMode.PORTRAIT) 12.dp else 20.dp)) {
        when (value) {
            is Confirmation.Mode -> {
                MessageIcon(controlModeIcon(value.mode), gap = 10.dp)
                val isTrackpad = value.mode == ControlMode.TRACKPAD
                val text = if (isTrackpad) R.string.mode_notice_trackpad else R.string.mode_notice_direct
                Text(stringResource(text), style = SessionText.Body)
            }
            is Confirmation.Zoom -> Text("${value.percent}%", style = SessionText.Body)
        }
    }
}

@Composable
private fun MessageIcon(icon: ImageVector, gap: Dp) {
    // The circle of the information goes as far as the sides of its icon, and the other drawings don't.
    val margin = if (icon == AppIcons.Info) 2.dp else 0.dp
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(end = gap).size(20.dp).padding(margin),
    )
}

// ---------------------------------------------------------------- at the bottom of the video

@Composable
private fun Recovering() {
    Message(Modifier.padding(horizontal = 12.dp).padding(bottom = 20.dp)) {
        CircularProgressIndicator(Modifier.padding(start = 3.dp, end = 11.dp).size(14.dp), strokeWidth = 1.5.dp)
        HuggingText(stringResource(R.string.video_recovering))
    }
}

/** How to leave the immersive mode. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExitHint(hasKeyboard: Boolean) {
    Message(Modifier.padding(horizontal = 12.dp).padding(bottom = 20.dp), maxWidth = 640.dp) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.session_immersive), style = SessionText.Body)
            HuggingText(
                stringResource(if (hasKeyboard) R.string.immersive_exit_keyboard else R.string.immersive_exit),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun NoticeOnVideo(session: LiveSession, notice: SessionNotice) {
    if (notice is SessionNotice.Devices) {
        Message(
            modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 16.dp),
            shape = CardShape,
            maxWidth = 560.dp,
            padding = PaddingValues(start = 16.dp, top = 4.dp, end = 20.dp, bottom = 4.dp),
        ) {
            if (notice.keyboard) DeviceIcon(SessionIcons.Keyboard)
            if (notice.mouse) DeviceIcon(SessionIcons.Mouse)
            DevicesText(session, notice)
        }
    } else {
        Message(Modifier.padding(horizontal = 12.dp).padding(bottom = 20.dp)) {
            MessageIcon(notice.icon(), gap = 10.dp)
            HuggingText(notice.text())
        }
    }
}

@Composable
private fun DeviceIcon(icon: ImageVector) {
    Icon(icon, contentDescription = null, modifier = Modifier.padding(end = 12.dp).size(24.dp))
}

// ---------------------------------------------------------------- at the top of the trackpad

@Composable
private fun NoticeOnPad(session: LiveSession, notice: SessionNotice) {
    val isDevices = notice is SessionNotice.Devices
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(FLOATING, CardShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, CardShape)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = if (isDevices) 4.dp else 16.dp)
            .announced(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (notice is SessionNotice.Devices) {
            DevicesText(session, notice, Modifier.fillMaxWidth())
        } else {
            MessageIcon(notice.icon(), gap = 12.dp)
            Text(notice.text(), style = SessionText.Body)
        }
    }
}

// ---------------------------------------------------------------- what they say

/** What was connected to the phone, and the way into the immersive mode, in another line if it doesn't fit. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DevicesText(session: LiveSession, notice: SessionNotice.Devices, modifier: Modifier = Modifier) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center,
    ) {
        // As high as the button beside it, so that it doesn't touch the side of the card when it is above it.
        Box(Modifier.heightIn(min = 48.dp).padding(end = 25.dp), contentAlignment = Alignment.CenterStart) {
            Text(notice.text(), style = SessionText.Body)
        }
        SessionButton(
            onClick = session::enterImmersive,
            modifier = Modifier.clickedByMouse(session),
            description = stringResource(R.string.session_immersive_description),
        ) { isDown ->
            val color = MaterialTheme.colorScheme.primary
            Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(R.string.session_immersive),
                    style = SessionText.Body,
                    color = if (isDown) color.copy(alpha = 0.7f) else color,
                )
            }
        }
    }
}

private fun SessionNotice.icon(): ImageVector = when (this) {
    SessionNotice.SlowConnection -> SessionIcons.SlowConnection
    SessionNotice.PausedImage -> SessionIcons.Pause
    else -> AppIcons.Info
}

@Composable
private fun SessionNotice.text(): String = stringResource(
    when (this) {
        SessionNotice.Overview -> R.string.notice_overview
        SessionNotice.SmallScreen -> R.string.notice_small_screen
        SessionNotice.ScreenGone -> R.string.notice_screen_gone
        SessionNotice.CtrlAltDel -> R.string.notice_ctrl_alt_del
        SessionNotice.PausedImage -> R.string.notice_paused_image
        SessionNotice.SlowConnection -> R.string.notice_slow_connection
        is SessionNotice.Devices -> when {
            !mouse -> R.string.notice_keyboard
            !keyboard -> R.string.notice_mouse
            else -> R.string.notice_keyboard_and_mouse
        }
    },
)
