package dev.lazyremote.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.lazyremote.app.net.HostConnection
import dev.lazyremote.client.InputQueue
import dev.lazyremote.client.SessionMachine
import dev.lazyremote.client.SessionState
import dev.lazyremote.protocol.AuthRejectReason
import dev.lazyremote.protocol.AuthRejected
import dev.lazyremote.protocol.Close
import dev.lazyremote.protocol.Codec
import dev.lazyremote.protocol.Hello
import dev.lazyremote.protocol.InputAck
import dev.lazyremote.protocol.InputMessage
import dev.lazyremote.protocol.KeyframeRequest
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.MouseButton
import dev.lazyremote.protocol.MouseButtonEvent
import dev.lazyremote.protocol.MouseMoveAbsolute
import dev.lazyremote.protocol.MouseMoveRelative
import dev.lazyremote.protocol.PROTOCOL_VERSION
import dev.lazyremote.protocol.PairRequest
import dev.lazyremote.protocol.Pong
import dev.lazyremote.protocol.ProtocolException
import dev.lazyremote.protocol.ResumeRequest
import dev.lazyremote.protocol.SessionAccepted
import dev.lazyremote.protocol.StreamConfig
import dev.lazyremote.protocol.Text
import dev.lazyremote.protocol.VideoFrame
import dev.lazyremote.protocol.VideoPause
import dev.lazyremote.protocol.VideoResume
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class Screen { CONNECT, PIN, SESSION, ENDED }

data class UiState(
    val screen: Screen = Screen.CONNECT,
    val address: String = "",
    val pin: String = "",
    val message: String? = null,
    val state: SessionState = SessionState.IDLE,
    val streamConfig: StreamConfig? = null,
    val lockoutSeconds: Int = 0,
)

/**
 * Conduz a sessão do cliente: abre a conexão TLS, faz o handshake, autentica,
 * lê as mensagens do host e envia os eventos de entrada.
 */
class SessionViewModel(app: Application) : AndroidViewModel(app) {
    private val machine = SessionMachine()
    private val inputQueue = InputQueue()
    private val prefs = app.getSharedPreferences("lazy-remote", 0)

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private val _frames = MutableSharedFlow<VideoFrame>(extraBufferCapacity = 1)
    val frames: SharedFlow<VideoFrame> = _frames.asSharedFlow()

    private var connection: HostConnection? = null
    private var readJob: Job? = null
    private var heartbeatJob: Job? = null
    private var sessionToken: ByteArray? = null
    private var cursorX = 960
    private var cursorY = 540

    fun onAddressChange(value: String) {
        _ui.value = _ui.value.copy(address = value, message = null)
    }

    fun onPinChange(value: String) {
        if (value.length <= 6 && value.all { it in '0'..'9' }) {
            _ui.value = _ui.value.copy(pin = value, message = null)
        }
    }

    fun backToConnect() {
        closeConnection()
        machine.on(dev.lazyremote.client.SessionEvent.Cancelled)
        _ui.value = _ui.value.copy(screen = Screen.CONNECT, pin = "", state = machine.state)
    }

    fun connect() {
        val address = _ui.value.address
        runCatching { HostConnection.parseAddress(address) }
            .onFailure { _ui.value = _ui.value.copy(message = it.message); return }
        machine.on(dev.lazyremote.client.SessionEvent.AddressConfirmed(address))
        _ui.value = _ui.value.copy(screen = Screen.PIN, state = machine.state, message = null)
    }

    fun pair() {
        val pin = _ui.value.pin
        if (pin.length != 6) {
            _ui.value = _ui.value.copy(message = "Informe os 6 dígitos do PIN.")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val conn = openConnection()
                connection = conn
                send(Hello(PROTOCOL_VERSION, dev.lazyremote.protocol.Role.CLIENT, listOf(Codec.JPEG, Codec.H264)))
                val hostHello = conn.reader.read() as? Hello ?: error("host não enviou Hello")
                if (hostHello.version != PROTOCOL_VERSION) {
                    error("versão incompatível com o host")
                }
                machine.on(dev.lazyremote.client.SessionEvent.PinConfirmed(pin))
                _ui.value = _ui.value.copy(state = machine.state)
                send(PairRequest(pin))
                handleAuthResult(conn.reader.read())
            } catch (e: Exception) {
                failWith(e.message ?: "falha ao conectar")
            }
        }
    }

    fun resumeSession() {
        val token = prefs.getString("token", null)?.let { Base64.getDecoder().decode(it) } ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val conn = openConnection()
                connection = conn
                send(Hello(PROTOCOL_VERSION, dev.lazyremote.protocol.Role.CLIENT, listOf(Codec.JPEG, Codec.H264)))
                conn.reader.read()
                send(ResumeRequest(token))
                handleAuthResult(conn.reader.read())
            } catch (e: Exception) {
                failWith(e.message ?: "falha ao reconectar")
            }
        }
    }

    private fun openConnection(): HostConnection {
        val expected = prefs.getString("fingerprint", null)?.let { Base64.getDecoder().decode(it) }
        return HostConnection.connect(_ui.value.address, expected)
    }

    private fun handleAuthResult(message: Message?) {
        when (message) {
            is SessionAccepted -> {
                sessionToken = message.token
                prefs.edit().putString("token", Base64.getEncoder().encodeToString(message.token)).apply()
                machine.on(dev.lazyremote.client.SessionEvent.Accepted(message.token))
                _ui.value = _ui.value.copy(screen = Screen.SESSION, state = machine.state, message = null)
                startReading()
                startHeartbeat(message.heartbeatMs.toLong(), message.timeoutMs.toLong())
            }
            is AuthRejected -> {
                if (message.reason == AuthRejectReason.LOCKED_OUT) {
                    _ui.value = _ui.value.copy(
                        lockoutSeconds = (message.retryAfterMs / 1000).toInt(),
                        message = "Muitas tentativas. Aguarde para tentar de novo.",
                    )
                } else {
                    _ui.value = _ui.value.copy(message = rejectText(message.reason))
                }
                machine.on(dev.lazyremote.client.SessionEvent.Rejected(message.reason))
                _ui.value = _ui.value.copy(state = machine.state)
                closeConnection()
            }
            else -> failWith("resposta inesperada do host")
        }
    }

    private fun rejectText(reason: AuthRejectReason): String = when (reason) {
        AuthRejectReason.PIN_INVALID -> "PIN inválido. Confira os 6 dígitos no computador."
        AuthRejectReason.PIN_EXPIRED -> "O PIN expirou. Peça um novo PIN no computador."
        AuthRejectReason.LOCKED_OUT -> "Muitas tentativas. Aguarde para tentar de novo."
        AuthRejectReason.SESSION_BUSY -> "O computador já está em outra sessão."
        AuthRejectReason.TOKEN_INVALID -> "A sessão anterior expirou. Conecte de novo."
    }

    private fun startReading() {
        readJob?.cancel()
        readJob = viewModelScope.launch(Dispatchers.IO) {
            val conn = connection ?: return@launch
            try {
                while (true) {
                    when (val msg = conn.reader.read() ?: return@launch) {
                        is StreamConfig -> _ui.value = _ui.value.copy(streamConfig = msg)
                        is VideoFrame -> _frames.tryEmit(msg)
                        is InputAck -> inputQueue.onAck(msg.lastSeq)
                        is Pong -> Unit
                        is dev.lazyremote.protocol.CursorPosition -> {
                            cursorX = msg.x
                            cursorY = msg.y
                        }
                        is Close -> {
                            endSession(closeText(msg))
                            return@launch
                        }
                        else -> Unit
                    }
                }
            } catch (e: Exception) {
                if (_ui.value.screen == Screen.SESSION) reconnect()
            }
        }
    }

    private fun startHeartbeat(intervalMs: Long, timeoutMs: Long) {
        heartbeatJob?.cancel()
        heartbeatJob = viewModelScope.launch(Dispatchers.IO) {
            val conn = connection ?: return@launch
            while (true) {
                kotlinx.coroutines.delay(intervalMs)
                runCatching { conn.send(dev.lazyremote.protocol.Ping(System.nanoTime() / 1000)) }
            }
        }
    }

    private fun reconnect() {
        machine.on(dev.lazyremote.client.SessionEvent.ConnectionLost)
        _ui.value = _ui.value.copy(state = machine.state, message = "Conexão caiu. Reconectando…")
        closeConnection()
        resumeSession()
    }

    fun endSession() {
        sendQuietly(Close(dev.lazyremote.protocol.CloseReason.ENDED_BY_CLIENT))
        endSession("Sessão encerrada")
    }

    private fun endSession(text: String) {
        machine.on(dev.lazyremote.client.SessionEvent.Ended())
        closeConnection()
        _ui.value = _ui.value.copy(screen = Screen.ENDED, state = machine.state, message = text)
    }

    fun forgetHost() {
        prefs.edit().remove("fingerprint").remove("token").apply()
        endSession("Computador esquecido. Pareie de novo.")
    }

    fun pauseVideo(paused: Boolean) {
        sendQuietly(if (paused) VideoPause else VideoResume)
    }

    fun requestKeyframe() {
        sendQuietly(KeyframeRequest)
    }

    fun tap(button: MouseButton = MouseButton.LEFT) {
        sendInput { MouseButtonEvent(it, button, true) }
        sendInput { MouseButtonEvent(it, button, false) }
    }

    fun moveRelative(dx: Int, dy: Int) {
        if (dx == 0 && dy == 0) return
        sendInput { MouseMoveRelative(it, dx.coerceIn(-2048, 2048).toShort(), dy.coerceIn(-2048, 2048).toShort()) }
    }

    fun moveAbsolute(x: Int, y: Int) {
        val config = _ui.value.streamConfig ?: return
        sendInput { MouseMoveAbsolute(it, config.configId, x.coerceIn(0, config.frameW - 1), y.coerceIn(0, config.frameH - 1)) }
    }

    fun sendText(text: String) {
        if (text.isEmpty()) return
        sendInput { Text(it, text) }
    }

    private fun sendInput(factory: (Long) -> InputMessage) {
        val conn = connection ?: return
        val event = inputQueue.enqueue(factory)
        runCatching { conn.send(event) }
    }

    private fun send(message: Message) {
        connection?.send(message) ?: error("sem conexão")
    }

    private fun sendQuietly(message: Message) {
        runCatching { connection?.send(message) }
    }

    private fun closeConnection() {
        readJob?.cancel()
        heartbeatJob?.cancel()
        connection?.close()
        connection = null
    }

    private fun failWith(text: String) {
        closeConnection()
        _ui.value = _ui.value.copy(message = text)
    }

    private fun closeText(close: Close): String = when (close.reason) {
        dev.lazyremote.protocol.CloseReason.ENDED_BY_HOST -> "Sessão encerrada pelo computador."
        dev.lazyremote.protocol.CloseReason.HOST_SHUTDOWN -> "O computador foi desligado."
        dev.lazyremote.protocol.CloseReason.REPLACED -> "Outra conexão assumiu a sessão."
        dev.lazyremote.protocol.CloseReason.PROTOCOL_ERROR -> "Falha de comunicação. Tente de novo."
        else -> "Sessão encerrada."
    }

    override fun onCleared() {
        closeConnection()
        super.onCleared()
    }
}
