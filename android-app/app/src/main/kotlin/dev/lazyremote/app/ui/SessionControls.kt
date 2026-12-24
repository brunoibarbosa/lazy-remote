package dev.lazyremote.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.lazyremote.app.R
import dev.lazyremote.app.session.LiveSession
import dev.lazyremote.client.ConnectionQuality
import dev.lazyremote.client.ControlMode
import dev.lazyremote.client.Orientation
import dev.lazyremote.client.Panel
import dev.lazyremote.client.Rect
import dev.lazyremote.client.ScreenSelection
import dev.lazyremote.client.SessionView
import dev.lazyremote.client.TouchZone
import dev.lazyremote.protocol.MouseButton
import dev.lazyremote.protocol.SOURCE_COMPOSITE

/** Everything around the video that answers to the user, where the layout of [view] has room for it. */
@Composable
internal fun SessionControls(session: LiveSession, view: SessionView, onEnd: () -> Unit) {
    val layout = view.layout
    layout.topBar?.let { TopBar(it, session, view, onEnd) }
    layout.pad?.let { Trackpad(it, layout.topBar ?: it, session, view.isActive) }
    layout.strip?.let { ScrollStrip(it, layout.topBar, session, view.isActive) }
    ClickButtons(session, view)

    val source = sourceTool(session, view)
    val keyboard = keyboardTool(session, view)
    val shortcuts = shortcutsTool(session, view)
    val controlMode = controlModeTool(session, view)
    ToolButtons(
        layout.tools.zip(listOf(keyboard, shortcuts, controlMode, turnTool(session, view, Orientation.LANDSCAPE))),
        hasNames = true,
    )
    ToolButtons(
        layout.cameraSide.zip(listOf(source, immersiveTool(session, view), keyboard, shortcuts)) +
            layout.otherSide.zip(listOf(endTool(onEnd), controlMode, turnTool(session, view, Orientation.PORTRAIT))),
        layout.hasLabels,
        beside = true,
    )
}

// ---------------------------------------------------------------- buttons with an icon and a name

private class Tool(
    val icon: ImageVector,
    val name: String,
    val onClick: () -> Unit,
    val isEnabled: Boolean,
    /** What the screen reader says, when it isn't the name. */
    val description: String = name,
    /** Something that this button opened is on the screen. */
    val isOpen: Boolean = false,
    val isAlert: Boolean = false,
)

/** Which screen of the computer is on show. With a single one, there is nothing to choose but the pause. */
@Composable
private fun sourceTool(session: LiveSession, view: SessionView): Tool? {
    val isEnabled = view.isActive && !view.isPaused
    if (view.screens.list == null) return null
    if (!view.screens.selectorVisible) {
        val pause = stringResource(R.string.session_pause)
        return Tool(SessionIcons.Pause, pause, session::pauseVideo, isEnabled)
    }
    val name = view.screens.shownName()
    return Tool(
        AppIcons.Computer,
        name,
        { session.toggle(Panel.SCREENS) },
        isEnabled,
        description = stringResource(R.string.session_screens_description, name),
        isOpen = view.open == Panel.SCREENS,
    )
}

/** While a change of screen goes on, the name is already the one of the screen that was asked for. */
@Composable
private fun ScreenSelection.shownName(): String = screenName(pending ?: source)

@Composable
internal fun screenName(source: Int): String = if (source == SOURCE_COMPOSITE) {
    stringResource(R.string.session_screens_all)
} else {
    stringResource(R.string.session_screen, source)
}

@Composable
private fun immersiveTool(session: LiveSession, view: SessionView) = Tool(
    SessionIcons.Immersive,
    stringResource(R.string.session_immersive),
    session::enterImmersive,
    view.isActive,
    description = stringResource(R.string.session_immersive_description),
)

@Composable
private fun keyboardTool(session: LiveSession, view: SessionView): Tool {
    val isOpen = view.open == Panel.KEYBOARD
    return Tool(
        SessionIcons.Keyboard,
        stringResource(R.string.session_keyboard),
        { session.toggle(Panel.KEYBOARD) },
        view.isActive,
        description = stringResource(if (isOpen) R.string.session_hide_keyboard else R.string.session_show_keyboard),
        isOpen = isOpen,
    )
}

@Composable
private fun shortcutsTool(session: LiveSession, view: SessionView): Tool {
    val name = stringResource(R.string.session_shortcuts)
    val isOpen = view.open == Panel.SHORTCUTS
    return Tool(
        SessionIcons.Shortcuts,
        name,
        { session.toggle(Panel.SHORTCUTS) },
        view.isActive,
        description = if (isOpen) stringResource(R.string.session_close_shortcuts) else name,
        isOpen = isOpen,
    )
}

/** It shows the mode in use, and a tap goes to the other. */
@Composable
private fun controlModeTool(session: LiveSession, view: SessionView): Tool {
    val trackpad = stringResource(R.string.session_mode_trackpad)
    val direct = stringResource(R.string.session_mode_direct)
    val isTrackpad = view.controlMode == ControlMode.TRACKPAD
    val (now, other) = if (isTrackpad) trackpad to direct else direct to trackpad
    return Tool(
        controlModeIcon(view.controlMode),
        now,
        session::toggleControlMode,
        view.isActive,
        description = stringResource(R.string.session_mode_description, now, other),
    )
}

internal fun controlModeIcon(mode: ControlMode): ImageVector = when (mode) {
    ControlMode.TRACKPAD -> SessionIcons.Trackpad
    ControlMode.DIRECT -> SessionIcons.DirectTouch
}

@Composable
private fun turnTool(session: LiveSession, view: SessionView, to: Orientation) = Tool(
    if (to == Orientation.LANDSCAPE) SessionIcons.PhoneLying else SessionIcons.PhoneStanding,
    stringResource(if (to == Orientation.LANDSCAPE) R.string.session_landscape else R.string.session_portrait),
    { session.turnTo(to) },
    view.isActive && view.canTurn,
)

@Composable
private fun endTool(onEnd: () -> Unit) = Tool(
    SessionIcons.End,
    stringResource(R.string.session_end),
    onEnd,
    isEnabled = true,
    description = stringResource(R.string.session_end_description),
    isAlert = true,
)

/** Buttons of the same width. [beside] is for the ones on the sides of the video, which have a little more air. */
@Composable
private fun ToolButtons(buttons: List<Pair<Rect, Tool?>>, hasNames: Boolean, beside: Boolean = false) {
    val width = buttons.firstOrNull()?.first?.w ?: return
    val letters = if (hasNames) nameLetters(buttons.mapNotNull { (_, tool) -> tool?.name }, width) else null
    buttons.forEach { (place, tool) -> if (tool != null) ToolButton(place, tool, letters, top = if (beside) 4.dp else 0.dp) }
}

/** The icon with the name under it, if there is room for [letters]. */
@Composable
private fun ToolButton(place: Rect, tool: Tool, letters: TextStyle?, top: Dp) {
    val colors = MaterialTheme.colorScheme
    val color = when {
        tool.isOpen -> colors.primary
        tool.isAlert -> colors.error
        else -> colors.onSurface
    }
    SessionButton(tool.onClick, Modifier.at(place), tool.isEnabled, tool.description) { isDown ->
        val behind = when {
            isDown -> colors.outlineVariant
            tool.isOpen -> colors.surfaceContainerHigh
            else -> Color.Transparent
        }
        Column(
            modifier = Modifier.fillMaxSize().padding(top = if (letters != null) top else 0.dp),
            verticalArrangement = if (letters != null) Arrangement.spacedBy(2.dp) else Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(56.dp, 30.dp).background(behind, CircleShape), contentAlignment = Alignment.Center) {
                Icon(tool.icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = color)
            }
            if (letters != null) ButtonName(tool.name, place.w, letters, color)
        }
    }
}

// ---------------------------------------------------------------- the bar of the portrait mode

/** The screen on show, how the connection is and the end. Without room for the three, the connection becomes an icon. */
@Composable
private fun TopBar(place: Rect, session: LiveSession, view: SessionView, onEnd: () -> Unit) {
    Layout(
        modifier = Modifier.at(place).padding(horizontal = 8.dp),
        content = {
            Box { SourceButton(session, view) }
            Box { Quality(view, asIcon = false) }
            Box { Quality(view, asIcon = true) }
            EndButton(onEnd)
        },
    ) { (source, text, icon, end), constraints ->
        val height = constraints.maxHeight
        val loose = constraints.copy(minWidth = 0)
        val atEnd = end.measure(loose)
        val room = constraints.maxWidth - atEnd.width
        val fits = source.maxIntrinsicWidth(height) + text.maxIntrinsicWidth(height) <= room
        val quality = (if (fits) text else icon).measure(loose.copy(maxWidth = room.coerceAtLeast(0)))
        val atStart = source.measure(loose.copy(maxWidth = (room - quality.width).coerceAtLeast(0)))
        layout(constraints.maxWidth, height) {
            atStart.place(0, 0)
            quality.place(atStart.width, 0)
            atEnd.place(constraints.maxWidth - atEnd.width, 0)
        }
    }
}

@Composable
private fun SourceButton(session: LiveSession, view: SessionView) {
    val tool = sourceTool(session, view) ?: return
    val hasList = view.screens.selectorVisible
    BarButton(tool, end = if (hasList) 4.dp else 6.dp) {
        if (!hasList) Icon(tool.icon, contentDescription = null, modifier = Modifier.size(iconSize(20.dp)))
        Text(
            text = tool.name,
            style = SessionText.Title,
            maxLines = 1,
            // Without its end, the name of a screen would be the same as the others.
            modifier = Modifier
                .weight(1f, fill = false)
                .padding(start = if (hasList) 0.dp else 6.dp)
                .shrinkLineToFit(),
        )
        if (hasList) {
            Icon(SessionIcons.ChevronDown, contentDescription = null, modifier = Modifier.size(iconSize(24.dp)))
        }
    }
}

@Composable
private fun EndButton(onEnd: () -> Unit) {
    val tool = endTool(onEnd)
    val color = MaterialTheme.colorScheme.error
    BarButton(tool) {
        Icon(tool.icon, contentDescription = null, modifier = Modifier.size(iconSize(20.dp)), tint = color)
        Text(
            text = tool.name,
            style = SessionText.Body,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

@Composable
private fun BarButton(tool: Tool, end: Dp = 12.dp, content: @Composable RowScope.() -> Unit) {
    val lighter = MaterialTheme.colorScheme.surfaceContainerHigh
    SessionButton(tool.onClick, Modifier.fillMaxHeight(), tool.isEnabled, tool.description) { isDown ->
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .padding(vertical = 4.dp)
                .background(if (isDown) lighter else Color.Transparent, RoundedCornerShape(12.dp))
                .padding(start = 12.dp, end = end),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

@Composable
private fun Quality(view: SessionView, asIcon: Boolean) {
    val (icon, id) = when {
        !view.isActive -> SessionIcons.SignalNone to R.string.session_quality_none
        view.quality == ConnectionQuality.GOOD -> SessionIcons.SignalGood to R.string.session_quality_good
        view.quality == ConnectionQuality.SLOW -> SessionIcons.SignalSlow to R.string.session_quality_slow
        else -> return
    }
    val text = stringResource(id)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Box(Modifier.fillMaxHeight().padding(horizontal = 6.dp), contentAlignment = Alignment.CenterStart) {
        if (asIcon) {
            Icon(icon, contentDescription = text, modifier = Modifier.size(iconSize(18.dp)), tint = muted)
        } else {
            Text(text, style = SessionText.Detail, color = muted, maxLines = 1)
        }
    }
}

// ---------------------------------------------------------------- the trackpad and what goes with it

/** The trackpad reaches as far as the side of the window, where [row] begins, although it isn't drawn there. */
@Composable
private fun Trackpad(place: Rect, row: Rect, session: LiveSession, isActive: Boolean) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .at(place)
            .enabledLook(isActive)
            .background(colors.surfaceContainer, CardShape)
            .semantics(mergeDescendants = true) {},
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.shrinkToFit().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            for (id in listOf(R.string.session_pad_move, R.string.session_pad_click)) {
                Text(
                    text = stringResource(id),
                    style = SessionText.Body,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
    Box(Modifier.touchZone(session, TouchZone.PAD, place.copy(x = row.x, w = place.right - row.x)))
}

/** With a [row], the strip reaches as far as the side of the window. */
@Composable
private fun ScrollStrip(place: Rect, row: Rect?, session: LiveSession, isActive: Boolean) {
    val colors = MaterialTheme.colorScheme
    val name = stringResource(R.string.session_scroll)
    val muted = colors.onSurfaceVariant
    Box(
        modifier = Modifier
            .at(place)
            .enabledLook(isActive)
            .background(colors.surfaceContainer, CardShape)
            // What takes the finger, over it, already says all this.
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.fillMaxHeight().padding(vertical = if (row == null) 6.dp else 10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(SessionIcons.ChevronUp, contentDescription = null, modifier = Modifier.size(24.dp), tint = muted)
            ButtonName(name, place.w, nameLetters(listOf(name), place.w), muted)
            Icon(SessionIcons.ChevronDown, contentDescription = null, modifier = Modifier.size(24.dp), tint = muted)
        }
    }

    val up = CustomAccessibilityAction(stringResource(R.string.session_scroll_up)) {
        session.act { touch.scrollStep(up = true) }
        true
    }
    val down = CustomAccessibilityAction(stringResource(R.string.session_scroll_down)) {
        session.act { touch.scrollStep(up = false) }
        true
    }
    val touched = if (row == null) place else place.copy(w = row.right - place.x)
    Box(
        Modifier.at(touched).scrollZone(session).clearAndSetSemantics {
            contentDescription = name
            if (isActive) customActions = listOf(up, down) else disabled()
        },
    )
}

@Composable
private fun ClickButtons(session: LiveSession, view: SessionView) {
    val left = view.layout.leftClick ?: return
    val right = view.layout.rightClick ?: return
    val names = listOf(stringResource(R.string.session_click_left), stringResource(R.string.session_click_right))
    val letters = SessionText.Body.fitting(names, left.w - with(LocalDensity.current) { 16.dp.toPx() })
    ClickButton(left, names[0], letters, MouseButton.LEFT, session, view.isActive)
    ClickButton(right, names[1], letters, MouseButton.RIGHT, session, view.isActive)
}

/** Holds a button of the mouse down while a finger is on it. */
@Composable
private fun ClickButton(
    place: Rect,
    name: String,
    letters: TextStyle,
    button: MouseButton,
    session: LiveSession,
    isActive: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    var isDown by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .at(place)
            .enabledLook(isActive)
            .background(if (isDown) colors.outlineVariant else colors.surfaceContainerHigh, RoundedCornerShape(14.dp))
            .holdsButton(session, button, isActive) { isDown = it }
            .clearAndSetSemantics {
                contentDescription = name
                role = Role.Button
                if (isActive) {
                    onClick {
                        session.act { touch.click(button) }
                        true
                    }
                } else {
                    disabled()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(name, style = letters, maxLines = 1)
    }
}
