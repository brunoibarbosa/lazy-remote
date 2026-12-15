package dev.lazyremote.app.ui

import dev.lazyremote.app.R

import android.os.SystemClock
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.lazyremote.app.ControlMode
import dev.lazyremote.app.EndReason
import dev.lazyremote.app.Screen
import dev.lazyremote.app.SessionViewModel
import dev.lazyremote.app.UiState
import dev.lazyremote.app.qr.QrScannerDialog
import dev.lazyremote.app.video.VideoDecoder
import dev.lazyremote.client.Camera
import dev.lazyremote.client.DoubleTapTracker
import dev.lazyremote.client.FramePoint
import dev.lazyremote.client.KeyCodes
import dev.lazyremote.client.KeyModifier
import dev.lazyremote.client.ModifierMode
import dev.lazyremote.client.Rect
import dev.lazyremote.client.ScreenPoint
import dev.lazyremote.client.SessionState
import dev.lazyremote.client.TwoFingerGesture
import dev.lazyremote.protocol.SOURCE_COMPOSITE
import dev.lazyremote.client.frameToScreen
import dev.lazyremote.client.surfaceLayout
import dev.lazyremote.client.touchToFrame
import dev.lazyremote.client.videoViewport
import dev.lazyremote.client.visibleFrame
import dev.lazyremote.protocol.Codec
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Composable
fun LazyRemoteApp(vm: SessionViewModel) {
    val ui by vm.ui.collectAsState()
    when (ui.screen) {
        Screen.CONNECT -> ConnectScreen(ui, vm)
        Screen.PIN -> PinScreen(ui, vm)
        Screen.CONNECTING -> ConnectingScreen(ui, onCancel = vm::cancelConnecting)
        Screen.SESSION -> SessionScreen(ui, vm)
        Screen.ENDED -> EndedScreen(ui, vm)
    }
    if (ui.hostChanged) {
        HostChangedDialog(
            address = ui.address,
            onCancel = vm::dismissHostChanged,
            onForget = vm::forgetAndPair,
        )
    }
}

@Composable
private fun ConnectScreen(ui: UiState, vm: SessionViewModel) {
    var showScanner by remember { mutableStateOf(false) }
    var qrError by remember { mutableStateOf<String?>(null) }
    var forgetTarget by remember { mutableStateOf<String?>(null) }
    val invalidQr = stringResource(R.string.qr_invalid)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text(stringResource(R.string.connect_title), style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(
            value = ui.address,
            onValueChange = vm::onAddressChange,
            label = { Text(stringResource(R.string.connect_address_hint)) },
            placeholder = { Text(stringResource(R.string.connect_address_placeholder)) },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
                autoCorrectEnabled = false,
            ),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        ui.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(
            onClick = vm::continueToPin,
            enabled = ui.address.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.connect_action))
        }
        OutlinedButton(onClick = { showScanner = true }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.connect_scan_qr))
        }

        Text(stringResource(R.string.connect_known_title), style = MaterialTheme.typography.titleMedium)
        if (ui.knownHosts.isEmpty()) {
            Text(
                stringResource(R.string.connect_known_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            ui.knownHosts.forEach { host ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(host, style = MaterialTheme.typography.bodyLarge)
                    TextButton(onClick = { forgetTarget = host }) {
                        Text(stringResource(R.string.connect_forget))
                    }
                }
            }
        }
    }

    if (showScanner) {
        QrScannerDialog(
            onCode = { content ->
                val accepted = vm.onQrResult(content)
                qrError = if (accepted) null else invalidQr
                if (accepted) showScanner = false
                accepted
            },
            onDenied = {
                vm.onCameraDenied()
                showScanner = false
            },
            onDismiss = {
                showScanner = false
                qrError = null
            },
            error = qrError,
        )
    }

    forgetTarget?.let { host ->
        AlertDialog(
            onDismissRequest = { forgetTarget = null },
            title = { Text(stringResource(R.string.connect_forget_title, host)) },
            text = { Text(stringResource(R.string.connect_forget_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.forgetHost(host)
                        forgetTarget = null
                    },
                ) { Text(stringResource(R.string.connect_forget_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { forgetTarget = null }) {
                    Text(stringResource(R.string.session_cancel))
                }
            },
        )
    }
}

@Composable
private fun PinScreen(ui: UiState, vm: SessionViewModel) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text(stringResource(R.string.pin_title), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.pin_instruction, ui.address))
        if (ui.firstConnection) {
            Text(
                "\u2139 " + stringResource(R.string.pin_first_connection),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        PinBoxes(value = ui.pin, onValueChange = vm::onPinChange, focusRequester = focusRequester)

        if (ui.lockoutSeconds > 0) {
            Text(stringResource(R.string.pin_locked_out, lockoutText(ui.lockoutSeconds)))
        }
        ui.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        Button(
            onClick = vm::pair,
            enabled = ui.pin.length == 6 && ui.lockoutSeconds == 0,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.pin_action))
        }
        TextButton(onClick = vm::backToConnectFromPin, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.pin_back))
        }
    }
}

@Composable
private fun PinBoxes(value: String, onValueChange: (String) -> Unit, focusRequester: FocusRequester) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
        cursorBrush = SolidColor(Color.Transparent),
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .focusRequester(focusRequester),
        decorationBox = { innerTextField ->
            Box {
                innerTextField()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    repeat(6) { index ->
                        val digit = value.getOrNull(index)?.toString().orEmpty()
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(64.dp)
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(digit, style = MaterialTheme.typography.headlineSmall)
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun ConnectingScreen(ui: UiState, onCancel: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
        Text(stringResource(R.string.connecting_title), style = MaterialTheme.typography.headlineSmall)
        Text(ui.connectingAddress, style = MaterialTheme.typography.bodyLarge)
        TextButton(onClick = onCancel) { Text(stringResource(R.string.connecting_cancel)) }
    }
}

// ------------------------------------------------------------------ sessão

@Composable
private fun SessionScreen(ui: UiState, vm: SessionViewModel) {
    var confirmEnd by remember { mutableStateOf(false) }
    var functionKeys by remember { mutableStateOf(false) }
    var modeNotice by remember { mutableStateOf<String?>(null) }
    val noticeTrackpad = stringResource(R.string.mode_notice_trackpad)
    val noticeDirect = stringResource(R.string.mode_notice_direct)
    val keyboardController = LocalSoftwareKeyboardController.current

    if (confirmEnd) {
        AlertDialog(
            onDismissRequest = { confirmEnd = false },
            title = { Text(stringResource(R.string.session_end_confirm_title)) },
            text = { Text(stringResource(R.string.session_end_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmEnd = false
                        vm.endSession()
                    },
                ) { Text(stringResource(R.string.session_end_confirm_action)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmEnd = false }) {
                    Text(stringResource(R.string.session_cancel))
                }
            },
        )
    }

    LaunchedEffect(modeNotice) {
        if (modeNotice != null) {
            delay(1_500)
            modeNotice = null
        }
    }

    LaunchedEffect(ui.keyboardVisible) {
        if (!ui.keyboardVisible) keyboardController?.hide()
    }

    LaunchedEffect(ui.notice) {
        if (ui.notice != null) {
            delay(3_000)
            vm.clearNotice()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding(),
    ) {
        if (ui.state == SessionState.RECONNECTING) {
            Text(
                text = stringResource(
                    R.string.reconnecting,
                    ui.reconnectAttempt.coerceAtLeast(1),
                    ui.reconnectTotal.coerceAtLeast(1),
                ),
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.tertiaryContainer)
                    .padding(12.dp),
            )
        }
        SessionToolbar(
            ui = ui,
            onToggleMode = {
                vm.toggleControlMode()
                modeNotice = if (ui.controlMode == ControlMode.TRACKPAD) {
                    noticeDirect
                } else {
                    noticeTrackpad
                }
            },
            onToggleKeyboard = { if (ui.keyboardVisible) vm.hideKeyboard() else vm.showKeyboard() },
            onTogglePause = vm::togglePause,
            onZoomReset = vm::resetZoom,
            onSelectScreen = vm::selectScreen,
            onEnd = { confirmEnd = true },
        )
        ui.notice?.let { notice ->
            Text(
                text = notice,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.tertiaryContainer)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            VideoArea(ui = ui, vm = vm)
            modeNotice?.let { notice ->
                Text(
                    text = notice,
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(12.dp)
                        .background(
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                            RoundedCornerShape(16.dp),
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
        if (ui.keyboardVisible) {
            SpecialKeysBar(
                ui = ui,
                showFunctionKeys = functionKeys,
                onToggleFunctionKeys = { functionKeys = !functionKeys },
                onKey = vm::tapSpecialKey,
                onModifier = vm::tapModifier,
                onModifierLongPress = vm::longPressModifier,
            )
            ImeField(vm = vm, visible = ui.keyboardVisible)
        }
    }
}

@Composable
private fun SessionToolbar(
    ui: UiState,
    onToggleMode: () -> Unit,
    onToggleKeyboard: () -> Unit,
    onTogglePause: () -> Unit,
    onZoomReset: () -> Unit,
    onSelectScreen: (Int) -> Unit,
    onEnd: () -> Unit,
) {
    val enabled = ui.inputEnabled
    val otherMode = if (ui.controlMode == ControlMode.TRACKPAD) {
        stringResource(R.string.session_mode_direct)
    } else {
        stringResource(R.string.session_mode_trackpad)
    }
    val currentMode = if (ui.controlMode == ControlMode.TRACKPAD) {
        stringResource(R.string.session_mode_trackpad)
    } else {
        stringResource(R.string.session_mode_direct)
    }
    val modeDescription = stringResource(R.string.session_mode_description, currentMode, otherMode)
    val zoomDescription = stringResource(R.string.zoom_reset_description)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TextButton(
            onClick = onToggleMode,
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = modeDescription },
        ) {
            Text(currentMode)
        }
        if (ui.screens.selectorVisible) {
            ScreenSelector(ui = ui, enabled = enabled && !ui.paused, onSelect = onSelectScreen)
        }
        if (ui.zoomed) {
            TextButton(
                onClick = onZoomReset,
                enabled = enabled,
                modifier = Modifier.semantics {
                    contentDescription = zoomDescription
                },
            ) {
                Text(stringResource(R.string.zoom_reset))
            }
        }
        TextButton(onClick = onToggleKeyboard, enabled = enabled) {
            Text(
                stringResource(
                    if (ui.keyboardVisible) R.string.session_hide_keyboard else R.string.session_show_keyboard,
                ),
            )
        }
        TextButton(onClick = onTogglePause, enabled = enabled) {
            Text(
                stringResource(if (ui.paused) R.string.session_resume else R.string.session_pause),
            )
        }
        TextButton(onClick = onEnd) {
            Text(stringResource(R.string.session_end), color = MaterialTheme.colorScheme.error)
        }
    }
}

/** Nome da fonte exibida: "Todas as telas" ou "Tela N" (SPEC-003). */
@Composable
private fun sourceName(source: Int): String =
    if (source == SOURCE_COMPOSITE) {
        stringResource(R.string.screens_all)
    } else {
        stringResource(R.string.screens_n, source)
    }

/**
 * Seletor de telas da barra de ferramentas (SPEC-003): "Todas as telas" e cada monitor, com o
 * principal indicado. Só aparece com mais de um monitor e fica desabilitado em `Reconnecting`,
 * `Ended` e na pausa.
 */
@Composable
private fun ScreenSelector(ui: UiState, enabled: Boolean, onSelect: (Int) -> Unit) {
    val list = ui.screens.list ?: return
    var open by remember { mutableStateOf(false) }
    // Enquanto a troca não termina, o rótulo já mostra a fonte pedida.
    val shown = ui.screens.pending ?: ui.screens.source
    val name = sourceName(shown)
    val description = if (shown == SOURCE_COMPOSITE) {
        stringResource(R.string.screens_description_all)
    } else {
        stringResource(R.string.screens_description_n, shown, list.monitors.size)
    }
    Box {
        TextButton(
            onClick = { open = true },
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = description },
        ) {
            Text(name)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val options = listOf(SOURCE_COMPOSITE) + list.monitors.map { it.index }
            for (option in options) {
                val primary = list.monitors.firstOrNull { it.index == option }?.primary == true
                val label = sourceName(option) +
                    if (primary) stringResource(R.string.screens_primary_suffix) else ""
                DropdownMenuItem(
                    text = { Text(if (option == shown) "✓ $label" else label) },
                    onClick = {
                        open = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

@Composable
private fun VideoArea(ui: UiState, vm: SessionViewModel) {
    val config = ui.streamConfig
    val haptics = LocalHapticFeedback.current
    // O H.264 é decodificado direto na superfície, que não pode crescer sem invadir a
    // barra; por isso o zoom vale só para JPEG, desenhado no canvas com a câmera
    // (limitação registrada na SPEC-003). A câmera efetiva mantém desenho, cursor e toque
    // coerentes em qualquer codec.
    val camera = if (config?.codec == Codec.JPEG) ui.camera else Camera()
    val zoomed by rememberUpdatedState(camera.zoom > 1f)
    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(Color.Black).clipToBounds()) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val viewport = remember(widthPx, heightPx, config?.frameW, config?.frameH) {
            if (config != null) {
                videoViewport(widthPx, heightPx, config.frameW, config.frameH)
            } else {
                Rect(0f, 0f, widthPx, heightPx)
            }
        }
        val frameAt: (Offset) -> FramePoint? by rememberUpdatedState { position ->
            if (config == null) {
                null
            } else {
                touchToFrame(position.x, position.y, viewport, camera, config.frameW, config.frameH)
            }
        }
        // O ponto focal da pinça pode cair nas barras: usa o ponto mais próximo do vídeo.
        val focusAt: (Offset) -> FramePoint? by rememberUpdatedState { position ->
            frameAt(
                Offset(
                    position.x.coerceIn(viewport.x, viewport.x + viewport.w - 0.01f),
                    position.y.coerceIn(viewport.y, viewport.y + viewport.h - 0.01f),
                ),
            )
        }
        // SPEC-004: o segundo toque do duplo clique reaproveita o ponto do primeiro.
        val tapTolerancePx = with(density) { 24.dp.toPx() }
        val twoFingerSlopPx = with(density) { 10.dp.toPx() }
        val pinchThresholdPx = with(density) { 12.dp.toPx() }
        val doubleTap = remember(tapTolerancePx) { DoubleTapTracker(tolerancePx = tapTolerancePx) }
        LaunchedEffect(ui.controlMode) { doubleTap.reset() }

        if (config != null) {
            VideoSurface(ui = ui, vm = vm, viewport = viewport, camera = camera)
            CursorOverlay(ui = ui, viewport = viewport, camera = camera)
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .sessionGestures(
                        enabled = ui.inputEnabled,
                        mode = ui.controlMode,
                        isZoomed = { zoomed },
                        viewport = viewport,
                        frameAt = { frameAt(it) },
                        twoFingerSlopPx = twoFingerSlopPx,
                        pinchThresholdPx = pinchThresholdPx,
                        onTap = { screen ->
                            if (ui.controlMode == ControlMode.TRACKPAD) {
                                vm.trackpadTap()
                            } else {
                                val point = doubleTap.reuse(
                                    SystemClock.elapsedRealtime(),
                                    ScreenPoint(screen.x, screen.y),
                                )
                                frameAt(Offset(point.x, point.y))?.let { vm.directTap(it.x, it.y) }
                            }
                        },
                        onTwoFingerTap = { frame ->
                            if (ui.controlMode == ControlMode.TRACKPAD) {
                                vm.trackpadRightClick()
                            } else {
                                frame?.let { vm.directRightClick(it.x, it.y) }
                            }
                        },
                        onLongPressStart = { frame ->
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (ui.controlMode == ControlMode.TRACKPAD) {
                                vm.trackpadDragStart()
                            } else {
                                frame?.let { vm.directDragStart(it.x, it.y) }
                            }
                        },
                        onCursorMove = { delta, frame ->
                            if (ui.controlMode == ControlMode.TRACKPAD) {
                                vm.trackpadMove(delta.x, delta.y)
                            } else {
                                frame?.let { vm.directMove(it.x, it.y) }
                            }
                        },
                        onDrag = { delta, frame ->
                            if (ui.controlMode == ControlMode.TRACKPAD) {
                                vm.trackpadDrag(delta.x.roundToInt(), delta.y.roundToInt())
                            } else {
                                frame?.let { vm.directDragMove(it.x, it.y) }
                            }
                        },
                        onDragEnd = { frame ->
                            if (ui.controlMode == ControlMode.TRACKPAD) {
                                vm.trackpadDragEnd()
                            } else {
                                frame?.let { vm.directDragEnd(it.x, it.y) }
                            }
                        },
                        onScroll = { delta -> vm.scroll(delta.x, delta.y) },
                        onZoom = { factor, position ->
                            doubleTap.reset()
                            focusAt(position)?.let { vm.applyZoom(factor, it.x, it.y) }
                        },
                        onPan = { delta ->
                            doubleTap.reset()
                            vm.panByScreen(delta.x, delta.y, viewport.w)
                        },
                    ),
            )
        }

        if (ui.paused) {
            PausedOverlay(
                onResume = vm::togglePause,
                showHint = ui.controlMode == ControlMode.DIRECT,
            )
        } else if (ui.protectedScreen) {
            ProtectedOverlay()
        } else if (ui.screens.switching) {
            SwitchingOverlay()
        } else if (config == null || !ui.hasFrame) {
            LoadingOverlay()
        }
        if (config != null && ui.hasFrame && !ui.paused && !ui.screens.switching) {
            SourceBadge(ui = ui, config = config)
        }
        if (ui.recovering) {
            Text(
                text = stringResource(R.string.video_recovering),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(8.dp)
                    .background(
                        MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        RoundedCornerShape(12.dp),
                    )
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        if (ui.state == SessionState.RECONNECTING) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = 0.5f)),
            )
        }
    }
}

@Composable
private fun VideoSurface(ui: UiState, vm: SessionViewModel, viewport: Rect, camera: Camera) {
    val config = ui.streamConfig ?: return
    val context = LocalContext.current
    val surfaceView = remember { SurfaceView(context) }
    var surfaceReady by remember { mutableStateOf(false) }
    val decoder = remember(surfaceView) {
        VideoDecoder(
            surfaceView,
            onError = { vm.onVideoDecodeError() },
            onRendered = { vm.onFrameRendered() },
            onTiming = { captureUs, decodedUs, displayedUs ->
                vm.onFrameTiming(captureUs, decodedUs, displayedUs)
            },
        )
    }

    DisposableEffect(surfaceView) {
        val callback = object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                surfaceReady = true
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                surfaceReady = false
                decoder.suspendOutput()
            }
        }
        surfaceView.holder.addCallback(callback)
        onDispose {
            surfaceView.holder.removeCallback(callback)
            decoder.release()
        }
    }

    LaunchedEffect(config.codec, config.frameW, config.frameH, surfaceReady) {
        if (surfaceReady) {
            decoder.configure(config.codec, config.frameW, config.frameH)
            vm.requestKeyframe()
        }
    }
    // Só coleta depois que a superfície existe. O `StateFlow` de quadros guarda o último
    // quadro aceito, então este coletor o recebe ao começar em vez de perder o primeiro.
    LaunchedEffect(decoder, surfaceReady) {
        if (!surfaceReady) return@LaunchedEffect
        vm.frames.collect { frame -> frame?.let { decoder.decode(it.data, it.keyframe, it.captureUs) } }
    }

    val density = LocalDensity.current
    val layout = surfaceLayout(viewport)
    // A superfície fica sempre na área útil; o zoom e o pan vão para o conteúdo desenhado
    // nela. `lockCanvas`/`MediaCodec` desenham dentro destes limites, e a camada nativa
    // não invade a barra superior (SPEC-004).
    val window = visibleFrame(camera, config.frameW, config.frameH)
    LaunchedEffect(window) { decoder.setFrameWindow(window) }

    AndroidView(
        factory = { surfaceView },
        modifier = Modifier
            .offset { IntOffset(layout.left, layout.top) }
            .size(
                width = with(density) { layout.width.toDp() },
                height = with(density) { layout.height.toDp() },
            ),
    )
}

@Composable
private fun CursorOverlay(ui: UiState, viewport: Rect, camera: Camera) {
    val config = ui.streamConfig ?: return
    val cursor = ui.cursor ?: return
    if (!cursor.visible) return
    val screen = frameToScreen(camera, viewport, config.frameW, config.frameH, cursor.x, cursor.y)
        ?: return
    val density = LocalDensity.current
    val arrow = with(density) {
        Path().apply {
            moveTo(0f, 0f)
            lineTo(0f, 18.dp.toPx())
            lineTo(4.5.dp.toPx(), 13.5.dp.toPx())
            lineTo(7.5.dp.toPx(), 20.dp.toPx())
            lineTo(10.5.dp.toPx(), 18.5.dp.toPx())
            lineTo(7.5.dp.toPx(), 12.dp.toPx())
            lineTo(13.dp.toPx(), 12.dp.toPx())
            close()
        }
    }
    val ringRadius = with(density) { 14.dp.toPx() }

    Canvas(modifier = Modifier.fillMaxSize()) {
        if (ui.dragging) {
            drawCircle(
                color = Color.White,
                radius = ringRadius,
                center = Offset(screen.x, screen.y),
                style = Stroke(width = 2.dp.toPx()),
            )
        }
        translate(screen.x, screen.y) {
            drawPath(arrow, Color.White, style = Stroke(width = 4.dp.toPx()))
            drawPath(arrow, Color.Black)
        }
    }
}

@Composable
private fun PausedOverlay(onResume: () -> Unit, showHint: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.6f)),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.video_paused),
            color = Color.White,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        if (showHint) {
            Text(
                text = stringResource(R.string.video_paused_hint),
                color = Color.White,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Button(onClick = onResume) { Text(stringResource(R.string.video_resume)) }
    }
}

@Composable
private fun ProtectedOverlay() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.7f))
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.video_protected),
            color = Color.White,
            textAlign = TextAlign.Center,
        )
    }
}

/** Selo da fonte, só com mais de um monitor, e aviso de que o composto é visão geral (SPEC-003). */
@Composable
private fun BoxScope.SourceBadge(ui: UiState, config: dev.lazyremote.protocol.StreamConfig) {
    if (!ui.screens.selectorVisible) return
    val chipShape = RoundedCornerShape(12.dp)
    val chipColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
    Text(
        text = sourceName(ui.screens.source),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .align(Alignment.TopStart)
            .padding(8.dp)
            .background(chipColor, chipShape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
    if (ui.screens.compositeBelowMinimum(config.frameW, config.frameH)) {
        Text(
            text = stringResource(R.string.screens_composite_warning),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(8.dp)
                .background(chipColor, chipShape)
                .padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

/** Último quadro esmaecido até o primeiro quadro da nova configuração (SPEC-003). */
@Composable
private fun SwitchingOverlay() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.6f)),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = Color.White)
        Text(stringResource(R.string.screens_switching), color = Color.White)
    }
}

@Composable
private fun LoadingOverlay() {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = Color.White)
        Text(stringResource(R.string.video_loading), color = Color.White)
    }
}

// ------------------------------------------------------------------ teclas especiais

@Composable
private fun SpecialKeysBar(
    ui: UiState,
    showFunctionKeys: Boolean,
    onToggleFunctionKeys: () -> Unit,
    onKey: (Int) -> Unit,
    onModifier: (KeyModifier) -> Unit,
    onModifierLongPress: (KeyModifier) -> Unit,
) {
    val enabled = ui.inputEnabled
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showFunctionKeys) {
            KeyButton(
                label = stringResource(R.string.keys_back),
                description = stringResource(R.string.keys_back),
                enabled = enabled,
                onClick = onToggleFunctionKeys,
            )
            for (index in 1..12) {
                val code = KeyCodes.functionKey(index)
                if (code != null) {
                    KeyButton(
                        label = "F$index",
                        description = "F$index",
                        enabled = enabled,
                        onClick = { onKey(code) },
                    )
                }
            }
        } else {
            KeyButton(stringResource(R.string.keys_escape), stringResource(R.string.keys_escape), enabled) {
                onKey(KeyCodes.ESC)
            }
            KeyButton("Tab", "Tab", enabled) { onKey(KeyCodes.TAB) }
            ModifierKeyButton(KeyModifier.CTRL, "Ctrl", ui, enabled, onModifier, onModifierLongPress)
            ModifierKeyButton(KeyModifier.ALT, "Alt", ui, enabled, onModifier, onModifierLongPress)
            ModifierKeyButton(KeyModifier.SHIFT, "Shift", ui, enabled, onModifier, onModifierLongPress)
            ModifierKeyButton(KeyModifier.WIN, "Win", ui, enabled, onModifier, onModifierLongPress)
            KeyButton("Del", stringResource(R.string.keys_delete), enabled) { onKey(KeyCodes.DELETE) }
            KeyButton("Backspace", stringResource(R.string.keys_backspace), enabled) {
                onKey(KeyCodes.BACKSPACE)
            }
            KeyButton("Enter", "Enter", enabled) { onKey(KeyCodes.ENTER) }
            KeyButton("\u2190", stringResource(R.string.keys_arrow_left), enabled) { onKey(KeyCodes.LEFT) }
            KeyButton("\u2191", stringResource(R.string.keys_arrow_up), enabled) { onKey(KeyCodes.UP) }
            KeyButton("\u2193", stringResource(R.string.keys_arrow_down), enabled) { onKey(KeyCodes.DOWN) }
            KeyButton("\u2192", stringResource(R.string.keys_arrow_right), enabled) { onKey(KeyCodes.RIGHT) }
            KeyButton(stringResource(R.string.keys_space), stringResource(R.string.keys_space), enabled) {
                onKey(KeyCodes.SPACE)
            }
            KeyButton(
                label = "F1\u2013F12",
                description = stringResource(R.string.keys_group_function),
                enabled = enabled,
                onClick = onToggleFunctionKeys,
            )
        }
    }
}

@Composable
private fun ModifierKeyButton(
    modifier: KeyModifier,
    label: String,
    ui: UiState,
    enabled: Boolean,
    onModifier: (KeyModifier) -> Unit,
    onModifierLongPress: (KeyModifier) -> Unit,
) {
    val mode = ui.modifierModes[modifier] ?: ModifierMode.INACTIVE
    val description = when (mode) {
        ModifierMode.INACTIVE -> label
        ModifierMode.ONE_SHOT -> stringResource(R.string.modifier_one_shot, label)
        ModifierMode.LOCKED -> stringResource(R.string.modifier_locked, label)
    }
    val marker = when (mode) {
        ModifierMode.INACTIVE -> ""
        ModifierMode.ONE_SHOT -> "\u2022 "
        ModifierMode.LOCKED -> "\uD83D\uDD12 "
    }
    val container = when (mode) {
        ModifierMode.INACTIVE -> MaterialTheme.colorScheme.surface
        ModifierMode.ONE_SHOT -> MaterialTheme.colorScheme.secondaryContainer
        ModifierMode.LOCKED -> MaterialTheme.colorScheme.primaryContainer
    }
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(container)
            .border(
                width = if (mode == ModifierMode.LOCKED) 2.dp else 1.dp,
                color = MaterialTheme.colorScheme.outline,
                shape = RoundedCornerShape(8.dp),
            )
            .alpha(if (enabled) 1f else 0.38f)
            .modifierKeys(enabled = enabled, onTap = { onModifier(modifier) }, onLongPress = {
                onModifierLongPress(modifier)
            })
            .semantics { contentDescription = description }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text("$marker$label", style = MaterialTheme.typography.labelLarge)
    }
}

/**
 * Toque e toque longo (≥ 350 ms) de uma tecla de modificador, com o limiar de SPEC-005 em
 * vez do padrão do sistema.
 */
private fun Modifier.modifierKeys(
    enabled: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
): Modifier = pointerInput(enabled) {
    if (!enabled) return@pointerInput
    awaitEachGesture {
        awaitFirstDown()
        var cancelled = false
        val up = withTimeoutOrNull(LONG_PRESS_MS) {
            waitForUpOrCancellation().also { cancelled = it == null }
        }
        when {
            up != null -> onTap()
            !cancelled -> {
                onLongPress()
                waitForUpOrCancellation()
            }
        }
    }
}

@Composable
private fun KeyButton(
    label: String,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
            .alpha(if (enabled) 1f else 0.38f)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun ImeField(vm: SessionViewModel, visible: Boolean) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    var value by remember { mutableStateOf(TextFieldValue("")) }

    LaunchedEffect(visible) {
        if (visible) {
            value = vm.newImeField()
            focusRequester.requestFocus()
            keyboardController?.show()
        } else {
            keyboardController?.hide()
        }
    }

    BasicTextField(
        value = value,
        onValueChange = { updated -> value = vm.onImeValueChange(updated) ?: updated },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.None, autoCorrectEnabled = false),
        cursorBrush = SolidColor(Color.Transparent),
        textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .alpha(0f)
            .focusRequester(focusRequester),
    )
}

// ------------------------------------------------------------------ gestos

/**
 * Gestos de SPEC-004: toque, arrastar após toque longo, pinça para zoom do vídeo (nos dois
 * modos) e deslocamento paralelo com dois dedos. Em Trackpad o dedo move o cursor de forma
 * relativa e o deslocamento paralelo rola; em Toque Direto o dedo aponta para a coordenada do
 * quadro e o deslocamento paralelo move a visualização ampliada.
 */
private fun Modifier.sessionGestures(
    enabled: Boolean,
    mode: ControlMode,
    isZoomed: () -> Boolean,
    viewport: Rect,
    frameAt: (Offset) -> FramePoint?,
    twoFingerSlopPx: Float,
    pinchThresholdPx: Float,
    onTap: (Offset) -> Unit,
    onTwoFingerTap: (FramePoint?) -> Unit,
    onLongPressStart: (FramePoint?) -> Unit,
    onCursorMove: (Offset, FramePoint?) -> Unit,
    onDrag: (Offset, FramePoint?) -> Unit,
    onDragEnd: (FramePoint?) -> Unit,
    onScroll: (Offset) -> Unit,
    onZoom: (Float, Offset) -> Unit,
    onPan: (Offset) -> Unit,
): Modifier = pointerInput(enabled, mode, viewport, twoFingerSlopPx, pinchThresholdPx) {
    if (!enabled) return@pointerInput
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (!viewport.contains(down.position.x, down.position.y)) {
            // Fora da área útil do vídeo: aguarda o fim sem gerar eventos (SPEC-004).
            waitForUpOrCancellation()
            return@awaitEachGesture
        }

        var moved = false
        var multi = false
        var dragging = false
        var lastPosition = down.position
        var lastFrame = frameAt(down.position)
        var lastCentroid = Offset.Unspecified
        // Pinça, deslocamento paralelo ou toque: decidido pelo núcleo (SPEC-004).
        val twoFinger = TwoFingerGesture(pinchThresholdPx, twoFingerSlopPx)

        var holdTriggered = false
        try {
            while (true) {
                val heldMs = SystemClock.uptimeMillis() - down.uptimeMillis
                val event = if (!moved && !multi && !holdTriggered && heldMs < LONG_PRESS_MS) {
                    withTimeoutOrNull(LONG_PRESS_MS - heldMs) { awaitPointerEvent() }
                } else {
                    awaitPointerEvent()
                }
                if (event == null) {
                    holdTriggered = true
                    dragging = true
                    onLongPressStart(frameAt(lastPosition))
                    continue
                }
                val pressed = event.changes.filter { it.pressed }
                if (!multi && pressed.size >= 2) {
                    multi = true
                    // Com um arrastar em andamento a pinça é ignorada até soltar o botão.
                    twoFinger.pinchAllowed = !dragging
                    twoFinger.begin(
                        pressed[0].position.x, pressed[0].position.y,
                        pressed[1].position.x, pressed[1].position.y,
                    )
                }
                if (multi) {
                    if (pressed.size >= 2) {
                        val a = pressed[0].position
                        val b = pressed[1].position
                        lastCentroid = Offset((a.x + b.x) / 2f, (a.y + b.y) / 2f)
                        val step = twoFinger.move(a.x, a.y, b.x, b.y)
                        when (step.kind) {
                            TwoFingerGesture.Kind.PINCH ->
                                if (step.zoomFactor != 1f) onZoom(step.zoomFactor, Offset(step.focusX, step.focusY))
                            TwoFingerGesture.Kind.PAN -> {
                                val delta = Offset(step.panDx, step.panDy)
                                // Ampliado, dois dedos deslocam a visualização nos dois modos
                                // (SPEC-004); sem zoom, só o Toque Direto desloca a câmera.
                                if (mode == ControlMode.DIRECT || isZoomed()) onPan(delta) else onScroll(delta)
                            }
                            TwoFingerGesture.Kind.UNDECIDED -> Unit
                        }
                    }
                    event.changes.forEach { it.consume() }
                } else {
                    val change = event.changes.firstOrNull { it.id == down.id }
                        ?: event.changes.firstOrNull()
                    if (change != null && change.pressed) {
                        val delta = change.position - lastPosition
                        lastPosition = change.position
                        if (!moved && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                            moved = true
                        }
                        if (dragging) {
                            lastFrame = frameAt(change.position)
                            onDrag(delta, lastFrame)
                            change.consume()
                        } else if (moved) {
                            lastFrame = frameAt(change.position)
                            onCursorMove(delta, lastFrame)
                            change.consume()
                        }
                    }
                }
                if (event.changes.all { !it.pressed }) {
                    val heldMs = event.changes.first().uptimeMillis - down.uptimeMillis
                    if (multi) {
                        // Só um toque sem pinça nem deslocamento vira clique direito.
                        if (twoFinger.end(heldMs)) {
                            val point = if (lastCentroid != Offset.Unspecified) lastCentroid else lastPosition
                            onTwoFingerTap(frameAt(point))
                        }
                    } else if (dragging) {
                        dragging = false
                        onDragEnd(lastFrame)
                    } else if (!moved) {
                        onTap(lastPosition)
                    }
                    break
                }
            }
        } finally {
            if (dragging) {
                dragging = false
                onDragEnd(lastFrame)
            }
        }
    }
}

private const val LONG_PRESS_MS = 350L

// ------------------------------------------------------------------ encerrada

@Composable
private fun EndedScreen(ui: UiState, vm: SessionViewModel) {
    val reason = ui.endedReason ?: EndReason.CONNECTION_LOST
    val title = stringResource(endedTitle(reason))
    val body = stringResource(endedBody(reason), ui.address)
    val backHome = reason == EndReason.VERSION_INCOMPATIBLE || reason == EndReason.NO_COMMON_CODEC
    val warning = reason != EndReason.ENDED_BY_CLIENT
    val iconDescription = stringResource(if (warning) R.string.ended_warning else R.string.ended_neutral)

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = if (warning) "\u26A0" else "\u2139",
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.semantics { contentDescription = iconDescription },
        )
        Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        Text(body, textAlign = TextAlign.Center)
        Button(onClick = { vm.backToConnect(reconnectAgain = !backHome) }) {
            Text(stringResource(if (backHome) R.string.ended_back_home else R.string.ended_connect_again))
        }
    }
}

@Composable
private fun HostChangedDialog(address: String, onCancel: () -> Unit, onForget: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.host_changed_title)) },
        text = { Text(stringResource(R.string.host_changed_body, address)) },
        confirmButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.host_changed_cancel)) }
        },
        dismissButton = {
            TextButton(onClick = onForget) { Text(stringResource(R.string.host_changed_forget)) }
        },
    )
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

private fun endedBody(reason: EndReason): Int = when (reason) {
    EndReason.ENDED_BY_CLIENT -> R.string.ended_client_body
    EndReason.ENDED_BY_HOST -> R.string.ended_host_body
    EndReason.HOST_SHUTDOWN -> R.string.ended_shutdown_body
    EndReason.CONNECTION_LOST -> R.string.ended_lost_body
    EndReason.PROTOCOL_ERROR -> R.string.ended_protocol_body
    EndReason.VERSION_INCOMPATIBLE -> R.string.ended_version_body
    EndReason.NO_COMMON_CODEC -> R.string.ended_codec_body
}
