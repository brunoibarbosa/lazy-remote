package dev.lazyremote.app.ui

import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lazyremote.app.R
import dev.lazyremote.app.session.LiveSession
import dev.lazyremote.client.ImeCapture
import dev.lazyremote.client.KeyCodes
import dev.lazyremote.client.KeyModifier
import dev.lazyremote.client.ModifierMode
import dev.lazyremote.client.Rect
import dev.lazyremote.client.ScreenMode
import dev.lazyremote.client.SessionView

// ---------------------------------------------------------------- the bar

/** The measures of the bar, which has more room with the phone lying down. */
private class BarLook(
    val start: Dp,
    val gap: Dp,
    val keyWidth: Dp,
    val keyPadding: Dp,
    /** Above and below what is drawn of a key. The touch counts there too. */
    val margin: Dp,
    /** Between the last key on the screen and the button that hides the keyboard. */
    val beforeEnd: Dp,
    val end: Dp,
)

private val NARROW = BarLook(12.dp, 4.dp, 52.dp, 12.dp, margin = 4.dp, beforeEnd = 4.dp, end = 4.dp)
private val WIDE = BarLook(24.dp, 8.dp, 56.dp, 14.dp, margin = 6.dp, beforeEnd = 12.dp, end = 12.dp)

/** The keys that the phone's keyboard doesn't have. They slide, and the button at the end hides everything. */
@Composable
internal fun SpecialKeys(place: Rect, session: LiveSession, view: SessionView) {
    val look = if (view.mode == ScreenMode.PORTRAIT) NARROW else WIDE
    var showsFunctions by remember { mutableStateOf(false) }
    Row(Modifier.at(place).background(MaterialTheme.colorScheme.background)) {
        // Each group starts from its first key.
        key(showsFunctions) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = look.start),
                horizontalArrangement = Arrangement.spacedBy(look.gap),
            ) {
                if (showsFunctions) {
                    FunctionKeys(session, look, onBack = { showsFunctions = false })
                } else {
                    MainKeys(session, view, look, onFunctions = { showsFunctions = true })
                }
            }
        }
        SessionButton(
            onClick = session::close,
            modifier = Modifier.padding(start = look.beforeEnd, end = look.end).width(48.dp).fillMaxHeight(),
            description = stringResource(R.string.session_hide_keyboard),
        ) { isDown ->
            val behind = if (isDown) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent
            Box(Modifier.size(48.dp).background(behind, KeyShape), contentAlignment = Alignment.Center) {
                Icon(SessionIcons.HideKeyboard, contentDescription = null, modifier = Modifier.size(24.dp))
            }
        }
    }
}

@Composable
private fun MainKeys(session: LiveSession, view: SessionView, look: BarLook, onFunctions: () -> Unit) {
    @Composable
    fun Key(name: String, code: Int, spoken: String = name) =
        KeyButton(name, look, spoken) { session.act { specialKey(code) } }

    Key("Esc", KeyCodes.ESC, stringResource(R.string.keys_escape))
    Key("Tab", KeyCodes.TAB)
    MODIFIERS.forEach { (modifier, name) ->
        ModifierKey(name, view.modifiers[modifier] ?: ModifierMode.INACTIVE, modifier, session, look)
    }
    Key("Del", KeyCodes.DELETE, stringResource(R.string.keys_delete))
    Key("Backspace", KeyCodes.BACKSPACE, stringResource(R.string.keys_backspace))
    Key("Enter", KeyCodes.ENTER)
    Key("←", KeyCodes.LEFT, stringResource(R.string.keys_arrow_left))
    Key("↑", KeyCodes.UP, stringResource(R.string.keys_arrow_up))
    Key("↓", KeyCodes.DOWN, stringResource(R.string.keys_arrow_down))
    Key("→", KeyCodes.RIGHT, stringResource(R.string.keys_arrow_right))
    Key(stringResource(R.string.keys_space), KeyCodes.SPACE)
    KeyButton("F1–F12", look, stringResource(R.string.keys_group_function), onFunctions)
}

private val MODIFIERS = listOf(
    KeyModifier.CTRL to "Ctrl",
    KeyModifier.ALT to "Alt",
    KeyModifier.SHIFT to "Shift",
    KeyModifier.WIN to "Win",
)

@Composable
private fun FunctionKeys(session: LiveSession, look: BarLook, onBack: () -> Unit) {
    val back = stringResource(R.string.keys_back)
    KeyButton(back, look, back, onBack)
    for (index in 1..12) {
        val code = KeyCodes.functionKey(index) ?: continue
        KeyButton("F$index", look, "F$index") { session.act { specialKey(code) } }
    }
}

@Composable
private fun KeyButton(name: String, look: BarLook, spoken: String, onClick: () -> Unit) {
    SessionButton(onClick, Modifier.fillMaxHeight(), description = spoken) { isDown ->
        val colors = MaterialTheme.colorScheme
        KeyFace(look, if (isDown) colors.outlineVariant else colors.surfaceContainerHigh) {
            Text(name, style = SessionText.Body, maxLines = 1)
        }
    }
}

/** `Ctrl`, `Alt`, `Shift` or `Win`: a tap is for the next key, and two quick ones or a long one lock it. */
@Composable
private fun ModifierKey(
    name: String,
    mode: ModifierMode,
    modifier: KeyModifier,
    session: LiveSession,
    look: BarLook,
) {
    val colors = MaterialTheme.colorScheme
    var isDown by remember { mutableStateOf(false) }
    fun tap() = session.act { tapModifier(modifier, SystemClock.uptimeMillis()) }
    fun lock() = session.act { longPressModifier(modifier) }
    val spoken = when (mode) {
        ModifierMode.INACTIVE -> name
        ModifierMode.ONE_SHOT -> stringResource(R.string.modifier_one_shot, name)
        ModifierMode.LOCKED -> stringResource(R.string.modifier_locked, name)
    }
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .tapOrHold(onDown = { isDown = it }, onTap = ::tap, onHold = ::lock)
            .clearAndSetSemantics {
                contentDescription = spoken
                role = Role.Button
                onClick {
                    tap()
                    true
                }
                onLongClick {
                    lock()
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val behind = when {
            mode != ModifierMode.INACTIVE -> colors.primary
            isDown -> colors.outlineVariant
            else -> colors.surfaceContainerHigh
        }
        val color = if (mode == ModifierMode.INACTIVE) colors.onSurface else colors.onPrimary
        KeyFace(look, behind, isLocked = mode == ModifierMode.LOCKED) {
            if (mode == ModifierMode.LOCKED) {
                Icon(
                    imageVector = SessionIcons.Locked,
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.padding(end = 6.dp).size(16.dp),
                )
            }
            val text = if (mode == ModifierMode.ONE_SHOT) "$name •" else name
            Text(text, color = color, style = SessionText.Body, maxLines = 1)
        }
    }
}

/** What is drawn of a key. One that is locked has a ring around it. */
@Composable
private fun KeyFace(look: BarLook, color: Color, isLocked: Boolean = false, content: @Composable RowScope.() -> Unit) {
    val ring = MaterialTheme.colorScheme.primary
    val shape = if (isLocked) {
        Modifier.border(2.dp, ring, KeyShape).padding(4.dp).background(color, RoundedCornerShape(8.dp))
    } else {
        Modifier.background(color, KeyShape)
    }
    val inner = look.keyPadding - if (isLocked) 4.dp else 0.dp
    Row(
        modifier = Modifier
            .padding(vertical = look.margin)
            .fillMaxHeight()
            .widthIn(min = look.keyWidth)
            .then(shape)
            .padding(horizontal = inner),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

private val KeyShape = RoundedCornerShape(12.dp)

// ---------------------------------------------------------------- the phone's keyboard

/** The invisible field that the phone's keyboard writes in. The keyboard is open for as long as the field is there. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ImeField(session: LiveSession, modifier: Modifier = Modifier) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(session) {
        session.act { newImeField() }
        focus.requestFocus()
        keyboard?.show()
    }
    DisposableEffect(keyboard) { onDispose { keyboard?.hide() } }
    // Another interceptor would make the keyboard start over.
    val interceptor = remember(session) { plainKeyboard(session) }
    InterceptPlatformTextInput(interceptor) {
        val generation = session.imeGeneration
        BasicTextField(
            value = session.imeField,
            onValueChange = { session.imeChanged(it, generation) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.None, autoCorrectEnabled = false),
            cursorBrush = SolidColor(Color.Transparent),
            textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
            modifier = modifier.size(1.dp).alpha(0f).focusRequester(focus),
        )
    }
}

/** Asks for a keyboard that only writes: no suggestions, and never a field of its own over the whole screen. */
@OptIn(ExperimentalComposeUiApi::class)
private fun plainKeyboard(session: LiveSession) = PlatformTextInputInterceptor { request, next ->
    next.startInputMethod { attributes ->
        val connection = request.createInputConnection(attributes)
        attributes.inputType = attributes.inputType or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        attributes.imeOptions = attributes.imeOptions or
            EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_FLAG_NO_EXTRACT_UI
        EmptyFieldBackspace(connection) { session.act { specialKey(KeyCodes.BACKSPACE) } }
    }
}

/**
 * Takes the Backspaces of a field that shows nothing straight to the computer. In the field, each one would erase the
 * hidden character that is there for that and make the field start over, and the phone's keyboard stops repeating a
 * key that is held when that happens.
 */
private class EmptyFieldBackspace(
    target: InputConnection,
    private val onBackspace: () -> Unit,
) : InputConnectionWrapper(target, false) {
    private var isDown = false

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean =
        erase(beforeLength, afterLength) || super.deleteSurroundingText(beforeLength, afterLength)

    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean =
        erase(beforeLength, afterLength) || super.deleteSurroundingTextInCodePoints(beforeLength, afterLength)

    override fun sendKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_DEL) return super.sendKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN) {
            isDown = erase(1, 0)
            return isDown || super.sendKeyEvent(event)
        }
        // The release goes where the press went.
        return (isDown && event.action == KeyEvent.ACTION_UP).also { isDown = false } || super.sendKeyEvent(event)
    }

    private fun erase(before: Int, after: Int): Boolean {
        if (before < 1 || after > 0 || !showsNothing()) return false
        onBackspace()
        return true
    }

    private fun showsNothing(): Boolean =
        getTextBeforeCursor(2, 0)?.toString() == ImeCapture.SENTINEL.toString() &&
            getTextAfterCursor(1, 0).isNullOrEmpty()
}
