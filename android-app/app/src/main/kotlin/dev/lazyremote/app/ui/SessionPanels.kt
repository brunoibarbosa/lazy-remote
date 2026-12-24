package dev.lazyremote.app.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.lazyremote.app.R
import dev.lazyremote.app.session.LiveSession
import dev.lazyremote.client.Rect
import dev.lazyremote.client.ReturnText
import dev.lazyremote.client.SessionView
import dev.lazyremote.client.Shortcut
import dev.lazyremote.client.endDialogText
import dev.lazyremote.protocol.SOURCE_COMPOSITE
import kotlin.math.max
import kotlin.math.roundToInt

// ---------------------------------------------------------------- shortcuts

/** The panel in the place of the trackpad and of the buttons that click. */
@Composable
internal fun ShortcutsInPlace(session: LiveSession, place: Rect) {
    Shortcuts(session, Modifier.at(place), width = with(LocalDensity.current) { place.w.toDp() }, isBeside = false)
}

/** The panel over the bottom of the [video], no larger than [place] and next to the button that opens it. */
@Composable
internal fun ShortcutsOverVideo(session: LiveSession, place: Rect, video: Rect) {
    with(LocalDensity.current) {
        val width = place.w.toDp()
        Shortcuts(
            session,
            Modifier
                .padding(start = (place.x - video.x).toDp(), bottom = (video.bottom - place.bottom).toDp())
                .width(width)
                .heightIn(max = place.h.toDp())
                .clickedByMouse(session)
                .shadow(FLOATING, CardShape),
            width,
            isBeside = width >= BESIDE * fontScale,
        )
    }
}

/** From this width on, the groups fit beside each other. */
private val BESIDE = 440.dp

private class ShortcutGroup(val name: Int, val shortcuts: List<Pair<Shortcut, Int>>)

private val GROUPS = listOf(
    ShortcutGroup(
        R.string.shortcuts_edit,
        listOf(
            Shortcut.COPY to R.string.shortcut_copy,
            Shortcut.PASTE to R.string.shortcut_paste,
            Shortcut.UNDO to R.string.shortcut_undo,
            Shortcut.SELECT_ALL to R.string.shortcut_select_all,
        ),
    ),
    ShortcutGroup(
        R.string.shortcuts_windows,
        listOf(
            Shortcut.SWITCH_WINDOW to R.string.shortcut_switch_window,
            Shortcut.TASK_VIEW to R.string.shortcut_task_view,
            Shortcut.DESKTOP to R.string.shortcut_desktop,
            Shortcut.START_MENU to R.string.shortcut_start_menu,
        ),
    ),
)

/** The names on the keys of each shortcut, in the order in which they go down. */
private val KEYS = mapOf(
    Shortcut.COPY to listOf("Ctrl", "C"),
    Shortcut.PASTE to listOf("Ctrl", "V"),
    Shortcut.UNDO to listOf("Ctrl", "Z"),
    Shortcut.SELECT_ALL to listOf("Ctrl", "A"),
    Shortcut.SWITCH_WINDOW to listOf("Alt", "Tab"),
    Shortcut.TASK_VIEW to listOf("Win", "Tab"),
    Shortcut.DESKTOP to listOf("Win", "D"),
    Shortcut.START_MENU to listOf("Win"),
)

/** [isBeside] puts the groups beside each other, and not one under the other. */
@Composable
private fun Shortcuts(session: LiveSession, modifier: Modifier, width: Dp, isBeside: Boolean) {
    val colors = MaterialTheme.colorScheme
    val names = GROUPS.flatMap { group -> group.shortcuts.map { (_, name) -> stringResource(name) } }
    val inside = width - PANEL_MARGIN * 2
    val button = ((if (isBeside) (inside - GROUP_GAP) / 2 else inside) - BUTTON_GAP) / 2
    val letters = SessionText.Body.fittingWords(names, with(LocalDensity.current) { (button - BUTTON_MARGIN * 2).toPx() })
    Column(modifier.clip(CardShape).background(colors.surfaceContainer).stopsTouches()) {
        Row(Modifier.padding(horizontal = PANEL_MARGIN), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.session_shortcuts),
                style = SessionText.Title,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            SessionButton(session::close, description = stringResource(R.string.session_close_shortcuts)) { isDown ->
                val behind = if (isDown) colors.surfaceContainerHigh else Color.Transparent
                Box(Modifier.size(48.dp).background(behind, CardShape), contentAlignment = Alignment.Center) {
                    Icon(SessionIcons.Close, contentDescription = null, modifier = Modifier.size(24.dp))
                }
            }
        }
        val scroll = rememberScrollState()
        val content = Modifier
            .scrollMark(scroll, colors.onSurfaceVariant)
            .verticalScroll(scroll)
            .padding(start = PANEL_MARGIN, top = if (isBeside) 0.dp else 14.dp, end = PANEL_MARGIN, bottom = 12.dp)
        val gap = Arrangement.spacedBy(GROUP_GAP)
        if (isBeside) {
            Row(content, horizontalArrangement = gap) {
                GROUPS.forEach { Group(session, it, letters, Modifier.weight(1f)) }
            }
        } else {
            Column(content, verticalArrangement = gap) { GROUPS.forEach { Group(session, it, letters) } }
        }
    }
}

private val PANEL_MARGIN = 12.dp
private val GROUP_GAP = 16.dp
private val BUTTON_GAP = 8.dp
private val BUTTON_MARGIN = 14.dp

@Composable
private fun Group(session: LiveSession, group: ShortcutGroup, letters: TextStyle, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(group.name),
            style = SessionText.Body,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        group.shortcuts.chunked(2).forEach { pair ->
            // The two of a line have the height of the taller one.
            Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(BUTTON_GAP)) {
                pair.forEach { (shortcut, name) -> ShortcutButton(session, shortcut, stringResource(name), letters) }
            }
        }
    }
}

@Composable
private fun RowScope.ShortcutButton(session: LiveSession, shortcut: Shortcut, name: String, letters: TextStyle) {
    val colors = MaterialTheme.colorScheme
    val keys = KEYS.getValue(shortcut)
    val spoken = keys.joinToString(stringResource(R.string.shortcut_plus))
    SessionButton(
        onClick = { session.act { shortcut(shortcut) } },
        modifier = Modifier.weight(1f).fillMaxHeight(),
        description = stringResource(R.string.shortcut_description, name, spoken),
    ) { isDown ->
        val behind = if (isDown) colors.outlineVariant else colors.surfaceContainerHigh
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(behind, RoundedCornerShape(14.dp))
                .heightIn(min = 56.dp)
                .padding(horizontal = BUTTON_MARGIN, vertical = 10.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(name, style = letters)
            Text(keys.joinToString(" + "), style = SessionText.Small, color = colors.onSurfaceVariant)
        }
    }
}

/** Shows which part of the content is on the screen, when it isn't all there. */
private fun Modifier.scrollMark(scroll: ScrollState, color: Color): Modifier = drawWithContent {
    drawContent()
    val hidden = scroll.maxValue
    if (hidden == 0 || hidden == Int.MAX_VALUE) return@drawWithContent
    val part = size.height / (size.height + hidden)
    val width = 3.dp.toPx()
    val height = size.height * part
    drawRoundRect(
        color = color.copy(alpha = 0.7f),
        topLeft = Offset(size.width - 5.dp.toPx() - width / 2, (size.height - height) * scroll.value / hidden),
        size = Size(width, height),
        cornerRadius = CornerRadius(width / 2),
    )
}

// ---------------------------------------------------------------- what asks for an answer

/**
 * What takes the place of the session until the user picks something, touches outside it or presses Esc. The keys of a
 * keyboard connected to the phone walk through its options, already from the first one: no Tab is needed to get there.
 */
@Composable
private fun OverSession(onClose: () -> Unit, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val focus = LocalFocusManager.current
    val start = remember { FocusRequester() }
    // The focus starts on the whole of it, where it doesn't show, and never comes back from the options.
    var isAtStart by remember { mutableStateOf(true) }
    LaunchedEffect(start) { start.requestFocus() }
    Box(
        modifier = modifier
            .fillMaxSize()
            .closesOnTouch(onClose)
            .onKeyEvent { event ->
                val direction = event.direction()
                when {
                    event.type != KeyEventType.KeyDown -> false
                    event.key == Key.Escape -> true.also { onClose() }
                    direction == null -> false
                    else -> true.also { focus.moveFocus(if (isAtStart) FocusDirection.Next else direction) }
                }
            }
            .focusRequester(start)
            .onFocusChanged { if (it.hasFocus && !it.isFocused) isAtStart = false }
            .focusProperties { canFocus = isAtStart }
            .focusable(),
        content = content,
    )
}

private fun KeyEvent.direction(): FocusDirection? = when (key) {
    Key.Tab -> if (isShiftPressed) FocusDirection.Previous else FocusDirection.Next
    Key.DirectionUp -> FocusDirection.Up
    Key.DirectionDown -> FocusDirection.Down
    Key.DirectionLeft -> FocusDirection.Left
    Key.DirectionRight -> FocusDirection.Right
    else -> null
}

// ---------------------------------------------------------------- the list of screens

/** The screens of the computer to choose from, and the pause. A touch outside it only closes it. */
@Composable
internal fun ScreenList(session: LiveSession, view: SessionView) {
    val screens = view.screens
    val list = screens.list ?: return
    val shown = screens.pending ?: screens.source
    val title = stringResource(R.string.session_screens_title)
    OverSession(onClose = session::close) {
        Column(
            modifier = Modifier
                .besideItsButton(view)
                .shadow(FLOATING, CardShape)
                .background(MaterialTheme.colorScheme.surfaceContainer, CardShape)
                .stopsTouches()
                .semantics {
                    paneTitle = title
                    dismiss {
                        session.close()
                        true
                    }
                }
                .verticalScroll(rememberScrollState())
                .widthIn(min = 240.dp)
                .width(IntrinsicSize.Max)
                .padding(vertical = 8.dp),
        ) {
            ListRow(screenName(SOURCE_COMPOSITE), isChosen = shown == SOURCE_COMPOSITE) {
                session.select(SOURCE_COMPOSITE)
            }
            list.monitors.forEach { monitor ->
                val note = if (monitor.primary) stringResource(R.string.session_screen_primary) else null
                ListRow(screenName(monitor.index), isChosen = shown == monitor.index, note = note) {
                    session.select(monitor.index)
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            ListRow(stringResource(R.string.session_pause), icon = SessionIcons.Pause, onClick = session::pauseVideo)
        }
    }
}

@Composable
private fun ListRow(
    text: String,
    isChosen: Boolean? = null,
    icon: ImageVector? = if (isChosen == true) SessionIcons.Check else null,
    note: String? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { if (isChosen != null) selected = isChosen }
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.padding(end = 12.dp).size(20.dp)) {
            val tint = if (isChosen == true) colors.primary else colors.onSurface
            if (icon != null) Icon(icon, contentDescription = null, tint = tint)
        }
        Text(text, Modifier.weight(1f), style = SessionText.Body)
        if (note != null) {
            Text(note, Modifier.padding(start = 16.dp), color = colors.onSurfaceVariant, style = SessionText.Body)
        }
    }
}

/** Under the button of the bar, or next to the one beside the video. It scrolls if it is taller than what is left. */
private fun Modifier.besideItsButton(view: SessionView): Modifier = layout { measurable, constraints ->
    val gap = 8.dp.roundToPx()
    val bar = view.layout.topBar
    val button = view.layout.cameraSide.firstOrNull()
    val video = view.layout.video.area
    val top = (bar?.bottom ?: button?.y ?: 0f).roundToInt()
    val list = measurable.measure(
        constraints.copy(
            minWidth = 0,
            minHeight = 0,
            maxWidth = max(0, constraints.maxWidth - 2 * gap),
            maxHeight = max(0, constraints.maxHeight - top - gap),
        ),
    )
    val left = when {
        bar != null -> bar.x.roundToInt() + 12.dp.roundToPx()
        button != null && button.x > video.x -> video.right.roundToInt() - gap - list.width
        else -> video.x.roundToInt() + gap
    }
    layout(list.width, list.height) {
        list.place(left.coerceIn(0, max(0, constraints.maxWidth - list.width)), top)
    }
}

// ---------------------------------------------------------------- the end

/** Asks before ending the session. A touch outside it is the same as giving up. */
@Composable
internal fun EndDialog(canReturnWithoutPin: Boolean, onCancel: () -> Unit, onEnd: () -> Unit) {
    val title = stringResource(R.string.session_end_confirm_title)
    val width = (DIALOG_WIDTH * LocalDensity.current.fontScale).coerceIn(DIALOG_WIDTH, 560.dp)
    val body = when (endDialogText(canReturnWithoutPin)) {
        ReturnText.WITHOUT_PIN -> R.string.session_end_confirm_body_authorized
        else -> R.string.session_end_confirm_body
    }
    OverSession(onClose = onCancel, Modifier.background(Color.Black.copy(alpha = 0.6f))) {
        Box(
            Modifier
                .align(Alignment.Center)
                .safeDrawingPadding()
                .padding(24.dp)
                .widthIn(max = width)
                .stopsTouches()
                .semantics {
                    paneTitle = title
                    dismiss {
                        onCancel()
                        true
                    }
                },
        ) {
            QuestionCard(title, stringResource(body), stringResource(R.string.session_end_confirm_action), onCancel, onEnd)
        }
    }
}
