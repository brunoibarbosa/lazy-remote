package dev.lazyremote.app.ui

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.lazyremote.app.R
import dev.lazyremote.app.Screen
import dev.lazyremote.app.SessionViewModel
import dev.lazyremote.app.video.VideoDecoder
import dev.lazyremote.protocol.Codec
import dev.lazyremote.protocol.StreamConfig
import dev.lazyremote.protocol.VideoFrame
import kotlinx.coroutines.flow.SharedFlow

@Composable
fun LazyRemoteApp(vm: SessionViewModel) {
    val ui by vm.ui.collectAsState()
    when (ui.screen) {
        Screen.CONNECT -> ConnectScreen(ui.address, ui.message, vm::onAddressChange, vm::connect, vm::resumeSession)
        Screen.PIN -> PinScreen(ui.pin, ui.message, ui.lockoutSeconds, vm::onPinChange, vm::pair, vm::backToConnect)
        Screen.SESSION -> SessionScreen(vm, ui.streamConfig, vm.frames)
        Screen.ENDED -> EndedScreen(ui.message, vm::backToConnect)
    }
}

@Composable
private fun ConnectScreen(
    address: String,
    message: String?,
    onAddressChange: (String) -> Unit,
    onConnect: () -> Unit,
    onResume: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text(stringResource(R.string.connect_title), style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(
            value = address,
            onValueChange = onAddressChange,
            label = { Text(stringResource(R.string.connect_address_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(onClick = onConnect, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.connect_action))
        }
        TextButton(onClick = onResume, modifier = Modifier.fillMaxWidth()) {
            Text("Reconectar à última sessão")
        }
    }
}

@Composable
private fun PinScreen(
    pin: String,
    message: String?,
    lockoutSeconds: Int,
    onPinChange: (String) -> Unit,
    onPair: () -> Unit,
    onBack: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text(stringResource(R.string.pin_title), style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(
            value = pin,
            onValueChange = onPinChange,
            label = { Text(stringResource(R.string.pin_hint)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (lockoutSeconds > 0) Text("Aguarde $lockoutSeconds s.")
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(onClick = onPair, enabled = pin.length == 6 && lockoutSeconds == 0, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.pin_action))
        }
        TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Voltar") }
    }
}

@Composable
private fun SessionScreen(vm: SessionViewModel, config: StreamConfig?, frames: SharedFlow<VideoFrame>) {
    var directMode by remember { mutableStateOf(false) }
    var paused by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { directMode = !directMode }) {
                Text(stringResource(if (directMode) R.string.mode_trackpad else R.string.mode_direct))
            }
            TextButton(onClick = { paused = !paused; vm.pauseVideo(paused) }) {
                Text(if (paused) "Retomar vídeo" else "Pausar vídeo")
            }
            TextButton(onClick = { vm.endSession() }) { Text(stringResource(R.string.session_end)) }
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            VideoSurface(
                config = config,
                frames = frames,
                modifier = Modifier.fillMaxSize(),
                onTap = { x, y ->
                    if (directMode) vm.moveAbsolute(x, y)
                    vm.tap()
                },
                onDrag = { dx, dy -> vm.moveRelative(dx.toInt(), dy.toInt()) },
            )
        }
        OutlinedTextField(
            value = "",
            onValueChange = { vm.sendText(it) },
            label = { Text("Digite para o computador") },
            modifier = Modifier.fillMaxWidth().padding(8.dp),
        )
    }
}

@Composable
private fun VideoSurface(
    config: StreamConfig?,
    frames: SharedFlow<VideoFrame>,
    modifier: Modifier,
    onTap: (Int, Int) -> Unit,
    onDrag: (Float, Float) -> Unit,
) {
    var decoder by remember { mutableStateOf<VideoDecoder?>(null) }
    AndroidView(
        modifier = modifier.pointerInput(Unit) {
            detectTapGestures { offset -> onTap(offset.x.toInt(), offset.y.toInt()) }
        }.pointerInput(Unit) {
            detectDragGestures { change, drag ->
                change.consume()
                onDrag(drag.x, drag.y)
            }
        },
        factory = { context ->
            SurfaceView(context).also { view ->
                view.holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) {
                        decoder = VideoDecoder(view)
                        config?.let {
                            decoder?.configure(it.codec, it.frameW, it.frameH)
                        }
                    }
                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                        decoder?.release()
                        decoder = null
                    }
                })
            }
        },
    )
    LaunchedEffect(config) {
        config?.let { decoder?.configure(it.codec, it.frameW, it.frameH) }
    }
    LaunchedEffect(frames, decoder) {
        frames.collect { frame ->
            decoder?.decode(frame.data, frame.keyframe)
        }
    }
}

@Composable
private fun EndedScreen(message: String?, onBack: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.session_ended), style = MaterialTheme.typography.headlineMedium)
        message?.let { Text(it) }
        Button(onClick = onBack) { Text(stringResource(R.string.connect_action)) }
    }
}
