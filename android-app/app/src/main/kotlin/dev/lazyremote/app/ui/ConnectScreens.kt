package dev.lazyremote.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.lazyremote.app.R
import dev.lazyremote.client.EndReason
import dev.lazyremote.client.ReturnText

/** Typing the address the computer shows. */
@Composable
internal fun AddressScreen(
    address: String,
    message: String?,
    onAddressChange: (String) -> Unit,
    onContinue: () -> Unit,
    onBack: () -> Unit,
) {
    ScreenLayout(topBar = { BackTopBar(stringResource(R.string.qr_type_address), onBack) }) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp)) {
            AddressField(address = address, message = message, onAddressChange = onAddressChange)
            if (message != null) {
                Notice(message, error = true, modifier = Modifier.padding(top = 8.dp))
            } else {
                Text(
                    text = stringResource(R.string.address_help),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            PrimaryButton(
                text = stringResource(R.string.connect_action),
                onClick = onContinue,
                enabled = address.isNotBlank(),
                modifier = Modifier.padding(top = 24.dp),
            )
        }
    }
}

/** The label is part of the field, so a screen reader names the field with it and still reads what is typed. */
@Composable
private fun AddressField(address: String, message: String?, onAddressChange: (String) -> Unit) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    var typed by remember { mutableStateOf(TextFieldValue(address, TextRange(address.length))) }
    // The address also changes from outside the field; the cursor then goes to the end.
    val shown = if (typed.text == address) typed else TextFieldValue(address, TextRange(address.length))
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)

    BasicTextField(
        value = shown,
        onValueChange = {
            typed = it
            // Moving the cursor keeps the message on screen.
            if (it.text != address) onAddressChange(it.text)
        },
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        cursorBrush = SolidColor(if (message == null) colors.primary else colors.onSurface),
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Done,
            autoCorrectEnabled = false,
        ),
        interactionSource = interaction,
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .semantics { if (message != null) error(message) },
        decorationBox = { field ->
            Column {
                Text(
                    text = stringResource(R.string.connect_address_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                val border = when {
                    message != null -> colors.error
                    focused -> colors.primary
                    else -> colors.outline
                }
                Box(
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .background(colors.surfaceContainer, shape)
                        .border(if (focused || message != null) 2.dp else 1.dp, border, shape)
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (shown.text.isEmpty()) {
                        Text(
                            text = stringResource(R.string.connect_address_placeholder),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    field()
                }
            }
        },
    )
}

/** [computer] is a name or an address. [line] is the text of the line with the information icon, if any. */
@Composable
internal fun PinScreen(
    computer: String,
    @StringRes line: Int?,
    pin: String,
    message: String?,
    lockoutSeconds: Int,
    onPinChange: (String) -> Unit,
    onPair: () -> Unit,
    onBack: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    val lockout = if (lockoutSeconds > 0) {
        stringResource(R.string.pin_locked_out, lockoutText(lockoutSeconds))
    } else {
        null
    }
    val error = lockout ?: message

    ScreenLayout(topBar = { BackTopBar(stringResource(R.string.pin_title), onBack) }) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(R.string.pin_instruction, computer),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PinBoxes(value = pin, onValueChange = onPinChange, focusRequester, message = error)
            if (error != null || line != null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // An error comes with the line and doesn't take its place.
                    if (error != null) Notice(error, error = true)
                    if (line != null) Notice(stringResource(line), error = false)
                }
            }
            PrimaryButton(
                text = stringResource(R.string.pin_action),
                onClick = onPair,
                enabled = pin.length == PIN_LENGTH && lockoutSeconds == 0,
            )
        }
    }
}

private const val PIN_LENGTH = 6

@Composable
private fun PinBoxes(
    value: String,
    onValueChange: (String) -> Unit,
    focusRequester: FocusRequester,
    message: String?,
) {
    val label = stringResource(R.string.pin_label)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
        cursorBrush = SolidColor(Color.Transparent),
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .semantics {
                contentDescription = label
                if (message != null) error(message)
            },
        decorationBox = { innerTextField ->
            Box {
                innerTextField()
                // The boxes only draw what the field already holds.
                Row(
                    modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    repeat(PIN_LENGTH) { index ->
                        PinBox(value.getOrNull(index), current = index == value.length, isError = message != null)
                    }
                }
            }
        },
    )
}

@Composable
private fun RowScope.PinBox(digit: Char?, current: Boolean, isError: Boolean) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val border = when {
        isError -> colors.error
        current -> colors.primary
        else -> colors.outline
    }
    Box(
        modifier = Modifier
            .weight(1f)
            .height(56.dp)
            .background(colors.surfaceContainer, shape)
            .border(if (current) 2.dp else 1.dp, border, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (digit != null) {
            Text(digit.toString(), style = MaterialTheme.typography.headlineSmall)
        } else if (current) {
            Box(Modifier.size(width = 2.dp, height = 24.dp).background(colors.onSurface))
        }
    }
}

/** [computer] is the name or the address of the computer being reached. */
@Composable
internal fun ConnectingScreen(computer: String, onCancel: () -> Unit) {
    ScreenLayout(
        verticalArrangement = Arrangement.Center,
        bottom = { TonalButton(stringResource(R.string.connecting_cancel), onCancel) },
    ) {
        CircularProgressIndicator(strokeWidth = 1.5.dp, modifier = Modifier.size(36.dp))
        Text(
            text = stringResource(R.string.connecting_title),
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 32.dp),
        )
        Text(
            text = shownAddress(computer),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp),
        )
    }
}

/** [computer] is a name or an address. [lostText] says how to come back after a lost connection. */
@Composable
internal fun EndedScreen(reason: EndReason, computer: String, lostText: ReturnText, onPrimary: () -> Unit) {
    val warning = reason != EndReason.ENDED_BY_CLIENT
    val colors = MaterialTheme.colorScheme
    val titleFocus = remember { FocusRequester() }
    // A screen reader starts at the title.
    LaunchedEffect(Unit) { titleFocus.requestFocus() }

    ScreenLayout(
        verticalArrangement = Arrangement.Center,
        bottom = {
            PrimaryButton(
                text = stringResource(
                    if (reason.isIncompatible) R.string.ended_back_home else R.string.ended_connect_again,
                ),
                onClick = onPrimary,
            )
        },
    ) {
        Icon(
            imageVector = if (warning) AppIcons.Warning else AppIcons.Info,
            contentDescription = stringResource(if (warning) R.string.ended_warning else R.string.ended_neutral),
            tint = if (warning) colors.error else colors.onSurfaceVariant,
            modifier = Modifier.size(36.dp),
        )
        Text(
            text = stringResource(endedTitle(reason)),
            style = MaterialTheme.typography.titleLarge.copy(lineHeight = 1.4.em),
            textAlign = TextAlign.Center,
            modifier = Modifier
                .padding(start = 32.dp, end = 32.dp, top = 30.dp)
                .focusRequester(titleFocus)
                .focusable()
                .semantics { heading() },
        )
        Text(
            text = stringResource(endedBody(reason, lostText), computer),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 8.dp),
        )
    }
}

/** Asked before the computer of [name] is forgotten, with the key the phone had for it. */
@Composable
internal fun ForgetDialog(name: String, onCancel: () -> Unit, onConfirm: () -> Unit) {
    AppDialog(onDismiss = onCancel) {
        QuestionCard(
            title = stringResource(R.string.connect_forget_title, name),
            text = stringResource(R.string.connect_forget_body),
            action = stringResource(R.string.connect_forget_confirm),
            onCancel = onCancel,
            onConfirm = onConfirm,
        )
    }
}

/**
 * Says that who answered at [address] isn't the computer that should be there, which has the name [expected] if it has
 * one. When [forgets], the second action forgets that computer, after the question of the list, and pairs again.
 * Otherwise it pairs with who answered and forgets nothing.
 */
@Composable
internal fun DifferentComputerDialog(
    address: String,
    expected: String?,
    forgets: Boolean,
    onCancel: () -> Unit,
    onPair: () -> Unit,
) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    if (confirming) {
        ForgetDialog(expected ?: address, onCancel = { confirming = false }, onConfirm = onPair)
        return
    }
    val colors = MaterialTheme.colorScheme
    AppDialog(onDismiss = onCancel) {
        DialogCard(
            actions = {
                PrimaryButton(
                    text = stringResource(R.string.host_changed_cancel),
                    onClick = onCancel,
                    modifier = Modifier.padding(top = 20.dp),
                    minHeight = 48.dp,
                )
                PlainButton(
                    text = stringResource(if (forgets) R.string.host_changed_forget else R.string.host_changed_pair),
                    onClick = { if (forgets) confirming = true else onPair() },
                    modifier = Modifier.padding(top = 4.dp).align(Alignment.CenterHorizontally),
                    color = colors.error,
                )
            },
        ) {
            Icon(
                imageVector = AppIcons.Warning,
                contentDescription = stringResource(R.string.ended_warning),
                tint = colors.error,
                modifier = Modifier.padding(bottom = 16.dp).size(24.dp),
            )
            DialogTitle(stringResource(R.string.host_changed_title))
            DialogText(
                if (expected == null) {
                    stringResource(R.string.host_changed_body, address)
                } else {
                    stringResource(R.string.host_changed_body_named, address, expected)
                },
            )
        }
    }
}

private fun lockoutText(seconds: Int): String {
    val minutes = seconds / 60
    val rest = seconds % 60
    return if (minutes > 0) "$minutes min $rest s" else "$rest s"
}

private fun endedTitle(reason: EndReason): Int = when (reason) {
    EndReason.ENDED_BY_CLIENT -> R.string.ended_client_title
    EndReason.ENDED_BY_HOST -> R.string.ended_host_title
    EndReason.HOST_SHUTDOWN -> R.string.ended_shutdown_title
    EndReason.CONNECTION_LOST -> R.string.ended_lost_title
    EndReason.PROTOCOL_ERROR -> R.string.ended_protocol_title
    EndReason.VERSION_INCOMPATIBLE -> R.string.ended_version_title
    EndReason.NO_COMMON_CODEC -> R.string.ended_codec_title
}

private fun endedBody(reason: EndReason, lostText: ReturnText): Int = when (reason) {
    EndReason.ENDED_BY_CLIENT -> R.string.ended_client_body
    EndReason.ENDED_BY_HOST -> R.string.ended_host_body
    EndReason.HOST_SHUTDOWN -> R.string.ended_shutdown_body
    EndReason.CONNECTION_LOST -> when (lostText) {
        ReturnText.NEW_PIN -> R.string.ended_lost_body
        ReturnText.WITHOUT_PIN -> R.string.ended_lost_body_authorized
        ReturnText.SESSION_OVER -> R.string.ended_lost_body_over
    }
    EndReason.PROTOCOL_ERROR -> R.string.ended_protocol_body
    EndReason.VERSION_INCOMPATIBLE -> R.string.ended_version_body
    EndReason.NO_COMMON_CODEC -> R.string.ended_codec_body
}
