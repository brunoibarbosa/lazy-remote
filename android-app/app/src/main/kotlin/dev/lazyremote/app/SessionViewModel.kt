package dev.lazyremote.app

import android.app.Application
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.lazyremote.app.net.HostChangedException
import dev.lazyremote.app.net.HostConnection
import dev.lazyremote.client.AbortHandle
import dev.lazyremote.client.Camera
import dev.lazyremote.client.ClientInput
import dev.lazyremote.client.ControlMode
import dev.lazyremote.client.CursorFollower
import dev.lazyremote.client.FramePoint
import dev.lazyremote.client.GestureAction
import dev.lazyremote.client.ImeCapture
import dev.lazyremote.client.InputQueue
import dev.lazyremote.client.KeyCodes
import dev.lazyremote.client.KeyModifier
import dev.lazyremote.client.KeyOutcome
import dev.lazyremote.client.KeyboardController
import dev.lazyremote.client.LatencyMeter
import dev.lazyremote.client.ModifierBar
import dev.lazyremote.client.ModifierMode
import dev.lazyremote.client.PauseControl
import dev.lazyremote.client.ReconnectPolicy
import dev.lazyremote.client.Reconnector
import dev.lazyremote.client.ScreenSelection
import dev.lazyremote.client.SessionEvent
import dev.lazyremote.client.SessionMachine
import dev.lazyremote.client.SessionState
import dev.lazyremote.client.VideoFrameDecision
import dev.lazyremote.client.VideoStreamReducer
import dev.lazyremote.client.abortable
import dev.lazyremote.client.followCursor
import dev.lazyremote.client.panCamera
import dev.lazyremote.client.sendFarewell
import dev.lazyremote.client.zoomCamera
import dev.lazyremote.protocol.AuthRejectReason
import dev.lazyremote.protocol.AuthRejected
import dev.lazyremote.protocol.Close
import dev.lazyremote.protocol.CloseReason
import dev.lazyremote.protocol.Codec
import dev.lazyremote.protocol.CursorPosition
import dev.lazyremote.protocol.Hello
import dev.lazyremote.protocol.InputAck
import dev.lazyremote.protocol.InputMessage
import dev.lazyremote.protocol.InputRejected
import dev.lazyremote.protocol.KeyEvent
import dev.lazyremote.protocol.KeyframeRequest
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.MonitorList
import dev.lazyremote.protocol.MonitorSelect
import dev.lazyremote.protocol.MouseButton
import dev.lazyremote.protocol.MouseButtonEvent
import dev.lazyremote.protocol.MouseMoveAbsolute
import dev.lazyremote.protocol.MouseMoveRelative
import dev.lazyremote.protocol.MouseWheel
import dev.lazyremote.protocol.PROTOCOL_VERSION
import dev.lazyremote.protocol.PairRequest
import dev.lazyremote.protocol.ReleaseAll
import dev.lazyremote.protocol.Ping
import dev.lazyremote.protocol.Pong
import dev.lazyremote.protocol.ProtocolException
import dev.lazyremote.protocol.ResumeRequest
import dev.lazyremote.protocol.Role
import dev.lazyremote.protocol.SessionAccepted
import dev.lazyremote.protocol.StreamConfig
import dev.lazyremote.protocol.Text
import dev.lazyremote.protocol.TruncatedFrameException
import dev.lazyremote.protocol.VideoFrame
import dev.lazyremote.protocol.VideoState
import java.io.IOException
import java.util.Base64
import java.util.Locale
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Telas do cliente, uma para cada estado visual de SPEC-002 e SPEC-006. */
enum class Screen { CONNECT, PIN, CONNECTING, SESSION, ENDED }

/** Motivo exibido na tela `Ended`; os textos ficam nos recursos de string (SPEC-006). */
enum class EndReason {
    ENDED_BY_CLIENT,
    ENDED_BY_HOST,
    HOST_SHUTDOWN,
    CONNECTION_LOST,
    PROTOCOL_ERROR,
    VERSION_INCOMPATIBLE,
    NO_COMMON_CODEC;

    /** The two programs cannot work together as they are, so trying the same address again is useless. */
    val incompatible: Boolean get() = this == VERSION_INCOMPATIBLE || this == NO_COMMON_CODEC
}

/** Posição do cursor recebida do host, em pixels do quadro (SPEC-003). */
data class CursorUi(val x: Float, val y: Float, val visible: Boolean)

/** Estado imutável lido pela interface. */
data class UiState(
    val screen: Screen = Screen.CONNECT,
    val address: String = "",
    val pin: String = "",
    val message: String? = null,
    val notice: String? = null,
    val state: SessionState = SessionState.IDLE,
    val streamConfig: StreamConfig? = null,
    val lockoutSeconds: Int = 0,
    val firstConnection: Boolean = false,
    val knownHosts: List<String> = emptyList(),
    val hostChanged: Boolean = false,
    val connectingAddress: String = "",
    val reconnectAttempt: Int = 0,
    val reconnectTotal: Int = 0,
    val controlMode: ControlMode = ControlMode.TRACKPAD,
    val paused: Boolean = false,
    val protectedScreen: Boolean = false,
    val recovering: Boolean = false,
    val hasFrame: Boolean = false,
    /** The image comes from the stream the host sends now; right after a reconnection it is still the old one. */
    val imageCurrent: Boolean = false,
    val endedReason: EndReason? = null,
    val cursor: CursorUi? = null,
    val camera: Camera = Camera(),
    /** Telas do computador, fonte exibida e troca em andamento (SPEC-003). */
    val screens: ScreenSelection = ScreenSelection(),
    val dragging: Boolean = false,
    val keyboardVisible: Boolean = false,
    val modifierModes: Map<KeyModifier, ModifierMode> =
        KeyModifier.entries.associateWith { ModifierMode.INACTIVE },
) {
    /** A sessão aceita entrada do usuário (SPEC-004 e SPEC-005). */
    val inputEnabled: Boolean get() = state == SessionState.ACTIVE

    /** Touches over the video. In Direct mode they point at the image, so it must be the current one. */
    val touchEnabled: Boolean get() = inputEnabled && (controlMode == ControlMode.TRACKPAD || imageCurrent)

    /** Zoom diferente de 100%, que mostra o botão de redefinir (SPEC-004). */
    val zoomed: Boolean get() = camera.zoom > 1f
}

private val CLIENT_CODECS = setOf(Codec.JPEG, Codec.H264)

/** Último `seq` válido de `u32` antes de encerrar a sessão (SPEC-001). */
private const val MAX_SEQ = 0xFFFF_FFFFL

/** Prazo da conexão TCP no pareamento (SPEC-002, "Erros"). */
private const val CONNECT_TIMEOUT_MS = 5_000

/** Prazo de `Connecting`: TCP, TLS, `Hello` e autenticação (SPEC-002, "Estados"). */
private const val HANDSHAKE_TIMEOUT_MS = 10_000

/** Resposta do host ao handshake. */
private sealed interface Handshake {
    class Reply(val message: Message) : Handshake
    class Incompatible(val reason: CloseReason) : Handshake
}

/** Resultado definitivo de uma tentativa de pareamento ou de retomada. */
private sealed interface Attempt {
    class Answered(val link: HostConnection, val handshake: Handshake) : Attempt
    data object HostChanged : Attempt
    class Malformed(val link: HostConnection) : Attempt
}

/** Estado inicial da barra de modificadores, usado ao limpar a sessão. */
private val INACTIVE_MODIFIERS: Map<KeyModifier, ModifierMode> =
    KeyModifier.entries.associateWith { ModifierMode.INACTIVE }

/**
 * Conduz a sessão do cliente: abre a conexão TLS, faz o handshake, autentica, lê as
 * mensagens do host, envia os eventos de entrada e aplica a política de reconexão.
 *
 * A máquina de estados, `_ui` e os campos mutáveis são usados só na thread principal
 * (`viewModelScope`); a rede bloqueante roda em `Dispatchers.IO` e na fila de escrita
 * (ADR-0006). O token fica apenas na máquina, em memória (SPEC-002).
 */
class SessionViewModel(app: Application) : AndroidViewModel(app) {
    private val machine = SessionMachine()
    private val inputQueue = InputQueue()
    private val modifiers = ModifierBar()
    private val imeCapture = ImeCapture()
    private val keyboard = KeyboardController(modifiers, imeCapture)
    private val reconnectPolicy = ReconnectPolicy()
    private val reconnector = Reconnector(reconnectPolicy) { SystemClock.elapsedRealtime() }
    private val prefs = app.getSharedPreferences("lazy-remote", 0)

    /**
     * Thread única de escrita no socket. Eventos de entrada nascem na thread da interface e
     * não podem escrever na rede ali (`NetworkOnMainThreadException`); a fila única também
     * preserva a ordem dos `seq` enviados.
     */
    private val sendExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "lazy-remote-send")
    }
    private val sendDispatcher = sendExecutor.asCoroutineDispatcher()

    /** Sobrevive ao `viewModelScope`, já cancelado em `onCleared`. */
    private val farewellScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _ui = MutableStateFlow(UiState(knownHosts = loadKnownHosts()))
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    /**
     * Último quadro aceito pelo redutor. É um `StateFlow` para que um coletor que surja
     * depois (superfície criada, rotação, reconexão) receba o quadro atual em vez de
     * perder os primeiros quadros — o decodificador sempre mostra o mais recente.
     */
    private val _frames = MutableStateFlow<VideoFrame?>(null)
    val frames: StateFlow<VideoFrame?> = _frames.asStateFlow()

    /** Decide quais quadros podem ir ao decodificador e quando o primeiro foi exibido. */
    private val video = VideoStreamReducer()
    private val cursorFollower = CursorFollower()

    /**
     * Modo instrumentado (SPEC-003, "Medição de NFR-001"): ligado por opção de
     * desenvolvedor, registra fps e latência p95 no Logcat e nada fora dele.
     */
    private val latencyMeter = LatencyMeter()
    @Volatile
    private var instrumented = false
    private var metricsJob: Job? = null

    /** Conexão autenticada; tentativas em andamento não passam por aqui. */
    private var connection: HostConnection? = null
    private var readJob: Job? = null
    private var heartbeatJob: Job? = null
    private var connectJob: Job? = null
    private var reconnectJob: Job? = null
    private var lockoutJob: Job? = null
    private var recoveryJob: Job? = null

    /** Pausa do usuário e do app em segundo plano (SPEC-003 e SPEC-006). */
    private val pause = PauseControl()

    // ---------------------------------------------------------------- endereço e pareamento

    fun onAddressChange(value: String) {
        // O bloqueio do host é por IP; trocar o endereço reinicia a contagem local.
        lockoutJob?.cancel()
        lockoutJob = null
        _ui.update { it.copy(address = value, message = null, notice = null, lockoutSeconds = 0) }
    }

    fun onPinChange(value: String) {
        if (value.length <= 6 && value.all { it in '0'..'9' }) {
            _ui.update { it.copy(pin = value, message = null) }
        }
    }

    /** Conteúdo lido do QR Code: só aceita `IP:porta` (FR-001). */
    fun onQrResult(content: String): Boolean {
        val trimmed = content.trim()
        if (!HostConnection.isValidAddress(trimmed)) {
            _ui.update { it.copy(message = getApplication<Application>().getString(R.string.qr_invalid)) }
            return false
        }
        if (trimmed == _ui.value.address) _ui.update { it.copy(message = null, notice = null) }
        else onAddressChange(trimmed)
        return true
    }

    /** Câmera negada pelo usuário (SPEC-002). */
    fun onCameraDenied() {
        _ui.update { it.copy(message = getApplication<Application>().getString(R.string.qr_camera_denied)) }
    }

    /** Confirma o endereço e abre a tela de PIN, ainda sem rede (ADR-0007). */
    fun continueToPin() {
        val address = _ui.value.address.trim()
        if (!HostConnection.isValidAddress(address)) {
            _ui.update { it.copy(message = getApplication<Application>().getString(R.string.connect_invalid_address)) }
            return
        }
        if (machine.state == SessionState.IDLE) {
            machine.on(SessionEvent.AddressConfirmed(address))
        }
        _ui.update {
            it.copy(
                screen = Screen.PIN,
                address = address,
                pin = "",
                message = null,
                notice = null,
                firstConnection = expectedFingerprint(address) == null,
                state = machine.state,
            )
        }
    }

    /** Volta da tela de PIN para a de endereço. */
    fun backToConnectFromPin() {
        machine.on(SessionEvent.Cancelled)
        _ui.update { it.copy(screen = Screen.CONNECT, state = machine.state, pin = "", message = null) }
    }

    /** Esquece um computador conhecido (SPEC-002). */
    fun forgetHost(address: String) {
        prefs.edit().remove(fingerprintKey(address)).apply()
        _ui.update { it.copy(knownHosts = loadKnownHosts()) }
    }

    /** Ação "Esquecer e parear de novo" do aviso de computador diferente. */
    fun forgetAndPair() {
        val address = _ui.value.address
        prefs.edit().remove(fingerprintKey(address)).apply()
        machine.reset()
        if (address.isNotEmpty()) {
            machine.on(SessionEvent.AddressConfirmed(address))
            _ui.update {
                it.copy(
                    screen = Screen.PIN,
                    state = machine.state,
                    hostChanged = false,
                    pin = "",
                    message = null,
                    firstConnection = true,
                    knownHosts = loadKnownHosts(),
                )
            }
        } else {
            _ui.update {
                it.copy(
                    screen = Screen.CONNECT,
                    state = machine.state,
                    hostChanged = false,
                    knownHosts = loadKnownHosts(),
                )
            }
        }
    }

    fun dismissHostChanged() {
        _ui.update { it.copy(hostChanged = false) }
    }

    /** Cancela a tentativa de conexão em andamento e volta ao PIN (ADR-0007). */
    fun cancelConnecting() {
        connectJob?.cancel()
        connectJob = null
        closeTransport()
        machine.on(SessionEvent.Cancelled)
        _ui.update {
            it.copy(screen = Screen.PIN, state = machine.state, message = null, notice = null, pin = "")
        }
    }

    // ---------------------------------------------------------------- conexão

    fun pair() {
        if (_ui.value.state == SessionState.CONNECTING) return
        val pin = _ui.value.pin
        if (pin.length != 6) {
            _ui.update { it.copy(message = getApplication<Application>().getString(R.string.pin_incomplete)) }
            return
        }
        if (_ui.value.lockoutSeconds > 0) return
        machine.on(SessionEvent.PinConfirmed(pin))
        _ui.update {
            it.copy(
                screen = Screen.CONNECTING,
                state = machine.state,
                connectingAddress = it.address,
                message = null,
                notice = null,
            )
        }
        connectJob?.cancel()
        connectJob = viewModelScope.launch { runPairing(pin) }
    }

    private suspend fun runPairing(pin: String) {
        val address = machine.address ?: _ui.value.address
        val handle = AbortHandle()
        val attempt = try {
            withTimeoutOrNull(HANDSHAKE_TIMEOUT_MS.toLong()) {
                attempt(handle, address, PairRequest(pin), CONNECT_TIMEOUT_MS, HANDSHAKE_TIMEOUT_MS)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        when (attempt) {
            null -> onConnectFailure()
            Attempt.HostChanged -> onHostChanged()
            is Attempt.Malformed -> endWithProtocolError(attempt.link)
            is Attempt.Answered -> when (val handshake = attempt.handshake) {
                is Handshake.Incompatible -> {
                    farewell(attempt.link, Close(handshake.reason))
                    finishEnded(endReasonOf(handshake.reason))
                }
                is Handshake.Reply -> applyAuthResult(attempt.link, handshake.message)
            }
        }
    }

    /**
     * Abre uma conexão e faz o handshake fora da thread principal. Um cancelamento ou prazo
     * estourado fecha o socket de [handle]; falhas de rede sobem como exceção.
     */
    private suspend fun attempt(
        handle: AbortHandle,
        address: String,
        auth: Message,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): Attempt {
        val fingerprint = expectedFingerprint(address)
        return abortable(Dispatchers.IO, handle::abort) {
            var link: HostConnection? = null
            try {
                val opened = HostConnection.connect(
                    address,
                    fingerprint,
                    connectTimeoutMs,
                    readTimeoutMs,
                    handle::attach,
                )
                link = opened
                Attempt.Answered(opened, handshake(opened, auth))
            } catch (e: HostChangedException) {
                Attempt.HostChanged
            } catch (e: TruncatedFrameException) {
                handle.abort()
                throw IOException(e)
            } catch (e: ProtocolException) {
                link?.let { Attempt.Malformed(it) } ?: throw IOException(e)
            } catch (e: Exception) {
                handle.abort()
                throw e
            }
        }
    }

    private fun handshake(link: HostConnection, auth: Message): Handshake {
        link.send(Hello(PROTOCOL_VERSION, Role.CLIENT, CLIENT_CODECS.toList()))
        val first = link.reader.read() ?: throw IOException("conexão encerrada antes do Hello")
        if (first is Close) return Handshake.Reply(first)
        val hello = first as? Hello ?: throw ProtocolException("host não enviou Hello")
        if (hello.version != PROTOCOL_VERSION) {
            return Handshake.Incompatible(CloseReason.VERSION_INCOMPATIBLE)
        }
        if (hello.codecs.toSet().intersect(CLIENT_CODECS).isEmpty()) {
            return Handshake.Incompatible(CloseReason.NO_COMMON_CODEC)
        }
        link.send(auth)
        return Handshake.Reply(link.reader.read() ?: throw IOException("conexão encerrada na autenticação"))
    }

    private fun applyAuthResult(link: HostConnection, message: Message) {
        when (message) {
            is SessionAccepted -> onAccepted(link, message, resumed = false)
            is AuthRejected -> {
                link.close()
                onRejected(message)
            }
            is Close -> {
                link.close()
                // `replaced` não tem texto especificado: vale como falha de conexão.
                if (message.reason == CloseReason.REPLACED) onConnectFailure()
                else finishEnded(endReasonOf(message.reason))
            }
            else -> endWithProtocolError(link)
        }
    }

    private fun onAccepted(link: HostConnection, message: SessionAccepted, resumed: Boolean) {
        val address = machine.address ?: _ui.value.address
        connection = link
        saveFingerprint(address, link.fingerprint)
        machine.on(SessionEvent.Accepted(message.token))
        inputQueue.resetForNewConnection()
        link.setReadTimeout(message.timeoutMs)
        _ui.update {
            it.copy(
                screen = Screen.SESSION,
                state = machine.state,
                message = null,
                notice = null,
                connectingAddress = "",
                // Na reconexão o host reenvia o `StreamConfig`; manter o último quadro evita
                // esconder o vídeo antigo atrás do indicador de carregamento.
                streamConfig = if (resumed) it.streamConfig else null,
                hasFrame = resumed && it.hasFrame,
                imageCurrent = false,
                controlMode = if (resumed) it.controlMode else ControlMode.TRACKPAD,
                camera = if (resumed) it.camera else Camera(),
                // O host reenvia `MonitorList` e começa de novo pelo composto.
                screens = ScreenSelection(),
                protectedScreen = false,
                recovering = false,
                cursor = null,
                reconnectAttempt = 0,
                reconnectTotal = 0,
                lockoutSeconds = 0,
            )
        }
        startReading(link)
        startHeartbeat(message.heartbeatMs.toLong())
        if (resumed) {
            sendQuietly(KeyframeRequest)
        }
        applyPause(pause.onConnected(resumed))
    }

    private fun onRejected(message: AuthRejected) {
        machine.on(SessionEvent.Rejected(message.reason))
        when (machine.state) {
            SessionState.PAIRING -> {
                val lockoutSeconds = (message.retryAfterMs / 1000).toInt()
                val waitingLockout = message.reason == AuthRejectReason.LOCKED_OUT && lockoutSeconds > 0
                _ui.update {
                    it.copy(
                        screen = Screen.PIN,
                        state = machine.state,
                        pin = "",
                        message = if (waitingLockout) null else rejectText(message.reason),
                        notice = null,
                    )
                }
                if (waitingLockout) startLockout(lockoutSeconds)
            }
            SessionState.IDLE -> {
                _ui.update {
                    it.copy(
                        screen = Screen.CONNECT,
                        state = machine.state,
                        pin = "",
                        message = rejectText(message.reason),
                        notice = null,
                    )
                }
            }
            SessionState.ENDED -> finishEnded(EndReason.CONNECTION_LOST)
            else -> finishEnded(EndReason.CONNECTION_LOST)
        }
    }

    private fun startLockout(seconds: Int) {
        lockoutJob?.cancel()
        if (seconds <= 0) {
            _ui.update { it.copy(lockoutSeconds = 0) }
            return
        }
        lockoutJob = viewModelScope.launch {
            var remaining = seconds
            while (remaining > 0) {
                _ui.update { it.copy(lockoutSeconds = remaining) }
                delay(1_000)
                remaining -= 1
            }
            _ui.update { it.copy(lockoutSeconds = 0) }
        }
    }

    private fun onConnectFailure() {
        closeTransport()
        machine.on(SessionEvent.ConnectionLost)
        val address = _ui.value.address
        _ui.update {
            it.copy(
                screen = Screen.CONNECT,
                state = machine.state,
                pin = "",
                message = getApplication<Application>().getString(R.string.connect_failed, address),
                notice = null,
            )
        }
    }

    private fun onHostChanged() {
        machine.on(SessionEvent.FingerprintMismatch)
        closeAll()
        video.reset()
        latencyMeter.reset()
        _frames.value = null
        _ui.update {
            it.copy(
                screen = Screen.CONNECT,
                state = machine.state,
                hostChanged = true,
                pin = "",
                message = null,
                notice = null,
                reconnectAttempt = 0,
                reconnectTotal = 0,
                endedReason = null,
                keyboardVisible = false,
                dragging = false,
                modifierModes = INACTIVE_MODIFIERS,
                streamConfig = null,
                hasFrame = false,
                imageCurrent = false,
                camera = Camera(),
                screens = ScreenSelection(),
                cursor = null,
                connectingAddress = "",
            )
        }
    }

    // ---------------------------------------------------------------- leitura e reconexão

    private fun startReading(conn: HostConnection) {
        readJob?.cancel()
        readJob = viewModelScope.launch {
            try {
                while (true) {
                    val message = withContext(Dispatchers.IO) { conn.reader.read() } ?: break
                    if (connection !== conn) return@launch
                    // `replaced` não tem texto especificado: é tratado como queda.
                    if (message is Close && message.reason == CloseReason.REPLACED) break
                    onIncoming(message)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: TruncatedFrameException) {
                // Enlace cortado no meio de um quadro: queda.
            } catch (e: ProtocolException) {
                if (connection === conn) endWithProtocolError(conn)
                return@launch
            } catch (e: Exception) {
                // Falha de leitura: queda.
            }
            if (connection === conn) beginReconnect()
        }
    }

    /** Avisa o host e encerra com a falha de comunicação (SPEC-001, "Erros"). */
    private fun endWithProtocolError(link: HostConnection) {
        if (connection === link) connection = null
        finishEnded(EndReason.PROTOCOL_ERROR)
        farewell(link, Close(CloseReason.PROTOCOL_ERROR))
    }

    /** `Close` com prazo, na mesma fila das demais escritas (SPEC-006). */
    private fun farewell(link: HostConnection, message: Close) {
        farewellScope.sendFarewell(link, message, sendExecutor)
    }

    private fun onIncoming(message: Message) {
        when (message) {
            is StreamConfig -> {
                video.onStreamConfig(message.configId)
                // Um novo fluxo pode vir de outro processo do host, com outra base
                // de relógio: descarta o deslocamento e as amostras anteriores.
                latencyMeter.reset()
                _frames.value = null
                stopRecovery()
                _ui.update {
                    it.copy(
                        streamConfig = message,
                        hasFrame = false,
                        imageCurrent = false,
                        // Nova região, nova geometria: zoom em 100% e centralizado (SPEC-003).
                        camera = Camera(),
                        cursor = null,
                    )
                }
            }
            is VideoFrame -> {
                // Só entrega ao decodificador o primeiro quadro-chave de cada configuração;
                // `hasFrame` muda quando o decodificador confirma que desenhou o quadro.
                if (video.onFrame(message.configId, message.keyframe) == VideoFrameDecision.DELIVER) {
                    if (message.keyframe) stopRecovery()
                    if (instrumented) latencyMeter.onFrameReceived(message.captureUs, nowUs())
                    _frames.value = message
                }
            }
            is MonitorList -> onMonitorList(message)
            is CursorPosition -> {
                val config = _ui.value.streamConfig
                if (config != null && message.configId == config.configId) {
                    val cursor = CursorUi(message.x.toFloat(), message.y.toFloat(), message.visible)
                    _ui.update { it.copy(cursor = cursor) }
                    if (cursorFollower.onCursor()) goAfterCursor()
                }
            }
            is VideoState -> _ui.update {
                when (message.state) {
                    VideoState.STREAMING -> it.copy(protectedScreen = false)
                    VideoState.PROTECTED_SCREEN -> it.copy(protectedScreen = true)
                    // `PAUSED` só confirma o que o app pediu, e pode chegar depois de um pedido mais novo.
                    else -> it
                }
            }
            is InputAck -> inputQueue.onAck(message.lastSeq)
            is InputRejected -> Unit // diagnóstico sem registrar conteúdo (SPEC-005)
            is Pong -> if (instrumented) latencyMeter.onPong(message.echoUs, message.responderUs, nowUs())
            is Close -> finishEnded(endReasonOf(message.reason))
            else -> Unit
        }
    }

    /** Lista de telas do host; avisa quando a tela exibida foi desconectada (SPEC-003). */
    private fun onMonitorList(message: MonitorList) {
        _ui.update {
            val next = it.screens.onMonitorList(message)
            it.copy(
                screens = next.dismissDisconnected(),
                notice = if (next.disconnected && !it.screens.disconnected) {
                    getApplication<Application>().getString(R.string.screen_disconnected)
                } else {
                    it.notice
                },
            )
        }
    }

    private fun startHeartbeat(intervalMs: Long) {
        heartbeatJob?.cancel()
        if (intervalMs <= 0) return
        heartbeatJob = viewModelScope.launch {
            while (true) {
                delay(intervalMs)
                sendQuietly(Ping(System.nanoTime() / 1_000))
            }
        }
    }

    private fun beginReconnect() {
        if (machine.state != SessionState.ACTIVE) return
        val detectedAt = SystemClock.elapsedRealtime()
        machine.on(SessionEvent.ConnectionLost)
        pause.onDisconnected()
        inputQueue.discardUnconfirmed()
        recoveryJob?.cancel()
        recoveryJob = null
        closeTransport()
        modifiers.clear()
        imeCapture.reset()
        video.reset()
        latencyMeter.reset()
        _frames.value = null
        _ui.update {
            it.copy(
                state = machine.state,
                screen = Screen.SESSION,
                reconnectAttempt = 0,
                reconnectTotal = reconnectPolicy.delaysMs.size,
                notice = null,
                cursor = null,
                screens = it.screens.copy(pending = null),
                paused = false,
                protectedScreen = false,
                recovering = false,
                dragging = false,
                keyboardVisible = false,
                modifierModes = INACTIVE_MODIFIERS,
            )
        }
        reconnectJob = viewModelScope.launch { runReconnect(detectedAt) }
    }

    private suspend fun runReconnect(detectedAtMs: Long) {
        val token = machine.token
        val address = machine.address
        if (token == null || address == null) {
            finishEnded(EndReason.CONNECTION_LOST)
            return
        }
        val timeoutMs = reconnectPolicy.attemptTimeoutMs.toInt()
        val result = reconnector.run(
            detectedAtMs,
            onAttempt = { number -> _ui.update { it.copy(reconnectAttempt = number) } },
        ) {
            val handle = AbortHandle()
            val attempt = try {
                attempt(handle, address, ResumeRequest(token), timeoutMs, timeoutMs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (attempt is Attempt.Answered && !attempt.handshake.isDefinitive()) {
                attempt.link.close()
                null
            } else {
                attempt
            }
        }
        when (result) {
            null -> finishEnded(EndReason.CONNECTION_LOST)
            Attempt.HostChanged -> onHostChanged()
            is Attempt.Malformed -> endWithProtocolError(result.link)
            is Attempt.Answered -> applyResume(result.link, result.handshake)
        }
    }

    /** `replaced` e respostas fora de hora levam a uma nova tentativa. */
    private fun Handshake.isDefinitive(): Boolean = when (this) {
        is Handshake.Incompatible -> true
        is Handshake.Reply -> message is SessionAccepted ||
            message is AuthRejected ||
            (message is Close && message.reason != CloseReason.REPLACED)
    }

    private fun applyResume(link: HostConnection, handshake: Handshake) {
        val message = (handshake as? Handshake.Reply)?.message
        if (message is SessionAccepted) {
            onAccepted(link, message, resumed = true)
            return
        }
        if (handshake is Handshake.Incompatible) {
            farewell(link, Close(handshake.reason))
            finishEnded(endReasonOf(handshake.reason))
            return
        }
        link.close()
        finishEnded(if (message is Close) endReasonOf(message.reason) else EndReason.CONNECTION_LOST)
    }

    // ---------------------------------------------------------------- entrada de mouse e toque

    /** A finger landed on the video area, or the last one left it. */
    fun onTouching(touching: Boolean) {
        val pointing = touching && _ui.value.controlMode == ControlMode.DIRECT
        if (cursorFollower.onFinger(pointing)) goAfterCursor()
    }

    /**
     * Carries out what the touch gestures decided over the image of [configId]. The host can have changed
     * the stream meanwhile, and then the action points at an image that no longer exists.
     */
    fun onGesture(action: GestureAction, configId: Long) {
        if (action != GestureAction.Release && configId != _ui.value.streamConfig?.configId) return
        when (action) {
            is GestureAction.Click -> {
                sendEvents(keyboard.finishTyping())
                action.at?.let(::moveTo)
                sendInput { MouseButtonEvent(it, action.button, true) }
                sendInput { MouseButtonEvent(it, action.button, false) }
                sendEvents(keyboard.commandClick())
                syncImeField()
            }
            is GestureAction.Press -> {
                sendEvents(keyboard.finishTyping())
                action.at?.let(::moveTo)
                _ui.update { it.copy(dragging = true) }
                sendInput { MouseButtonEvent(it, MouseButton.LEFT, true) }
                syncImeField()
            }
            GestureAction.Release -> releaseDrag()
            is GestureAction.MoveBy ->
                sendInput { MouseMoveRelative(it, action.dx.toShort(), action.dy.toShort()) }
            is GestureAction.MoveTo -> moveTo(action.at)
            is GestureAction.Scroll -> sendInput { MouseWheel(it, action.axis, action.delta) }
            is GestureAction.Pan -> applyPan(action.dx, action.dy)
            is GestureAction.Zoom -> applyZoom(action.factor, action.focus.x, action.focus.y)
        }
    }

    /** Ends a drag wherever it is, so the left button never stays pressed on the computer. */
    private fun releaseDrag() {
        if (!_ui.value.dragging) return
        _ui.update { it.copy(dragging = false) }
        sendEvents(keyboard.finishTyping())
        sendInput { MouseButtonEvent(it, MouseButton.LEFT, false) }
        sendEvents(keyboard.commandClick())
        syncImeField()
    }

    private fun moveTo(at: FramePoint) {
        val config = _ui.value.streamConfig ?: return
        sendInput {
            MouseMoveAbsolute(
                it,
                config.configId,
                at.x.toInt().coerceIn(0, config.frameW - 1),
                at.y.toInt().coerceIn(0, config.frameH - 1),
            )
        }
    }

    fun toggleControlMode() {
        releaseDrag()
        val next = when (_ui.value.controlMode) {
            ControlMode.TRACKPAD -> ControlMode.DIRECT
            ControlMode.DIRECT -> ControlMode.TRACKPAD
        }
        _ui.update { it.copy(controlMode = next) }
    }

    // ---------------------------------------------------------------- telas

    /**
     * Escolhe a fonte de captura: 0 = todas as telas, n = tela n da última lista. Um arrastar
     * em andamento é encerrado antes, para não atravessar a troca de `config_id` com o botão
     * pressionado (SPEC-004). `MonitorSelect` não é evento de entrada: sem `seq`.
     */
    fun selectScreen(source: Int) {
        val state = _ui.value
        val (next, send) = state.screens.request(source, enabled = state.inputEnabled && !state.paused)
        if (send == null) return
        releaseDrag()
        _ui.update { it.copy(screens = next) }
        sendQuietly(MonitorSelect(send))
    }

    // ---------------------------------------------------------------- zoom e câmera

    private fun applyZoom(factor: Float, focusFrameX: Float, focusFrameY: Float) {
        val config = _ui.value.streamConfig ?: return
        // O H.264 é decodificado direto na superfície e não pode ser ampliado sem que a
        // superfície cresça sobre a barra; nele o vídeo fica em 1× (SPEC-003).
        if (config.codec != Codec.JPEG) return
        cursorFollower.onViewChosen()
        _ui.update {
            it.copy(camera = zoomCamera(it.camera, factor, focusFrameX, focusFrameY, config.frameW, config.frameH))
        }
    }

    private fun applyPan(dxFrame: Float, dyFrame: Float) {
        val config = _ui.value.streamConfig ?: return
        if (config.codec != Codec.JPEG) return
        cursorFollower.onViewChosen()
        _ui.update { it.copy(camera = panCamera(it.camera, dxFrame, dyFrame, config.frameW, config.frameH)) }
    }

    /** Keeps the cursor in the visible part of an enlarged video. */
    private fun goAfterCursor() {
        _ui.update {
            val cursor = it.cursor ?: return
            val config = it.streamConfig ?: return
            val camera = followCursor(it.camera, cursor.x, cursor.y, cursor.visible, config.frameW, config.frameH)
            it.copy(camera = camera)
        }
    }

    fun resetZoom() {
        _ui.update { it.copy(camera = Camera()) }
    }

    // ---------------------------------------------------------------- teclado

    /** The invisible IME field. Compose state, not a `StateFlow`: a text field needs its value updated at once. */
    var imeField by mutableStateOf(TextFieldValue(""))
        private set

    /** The [ImeCapture.generation] that [imeField] shows, handed back with each change made to it. */
    var imeGeneration by mutableIntStateOf(0)
        private set

    fun showKeyboard() {
        _ui.update { it.copy(keyboardVisible = true, notice = null) }
    }

    /** Oculta o teclado e solta qualquer modificador pressionado (SPEC-005). */
    fun hideKeyboard() {
        sendEvents(keyboard.hideKeyboard())
        syncImeField()
        _ui.update { it.copy(keyboardVisible = false, modifierModes = INACTIVE_MODIFIERS) }
    }

    /** Campo do IME novo, com o sentinela e sem histórico. */
    fun newImeField() {
        imeCapture.reset()
        showImeField()
    }

    /**
     * Captura o campo do IME sem perder caracteres: composição fica local, o delta
     * confirmado vira `Backspace` e/ou `Text` (SPEC-005). `generation` is the one of the field
     * the phone's keyboard changed.
     */
    fun onImeValueChange(value: TextFieldValue, generation: Int) {
        if (!_ui.value.inputEnabled || !_ui.value.keyboardVisible) return
        val composition = value.composition
        val events = keyboard.imeChanged(
            value.text,
            composition?.start ?: -1,
            composition?.end ?: -1,
            generation,
        ) ?: return
        // The text field is controlled: it keeps what the phone's keyboard wrote unless it has to be rewritten.
        imeField = value.withCursorAfterSentinel()
        sendEvents(events)
        syncImeField()
    }

    /** Redraws the field when the keyboard logic rewrote it; the new text also restarts the phone's keyboard. */
    private fun syncImeField() {
        if (imeGeneration != imeCapture.generation || imeField.text != imeCapture.displayedValue()) showImeField()
    }

    /** The phone's keyboard can take the cursor to the start of the field, where the sentinel has to stay. */
    private fun TextFieldValue.withCursorAfterSentinel(): TextFieldValue =
        if (text.isEmpty() || selection.min >= 1) {
            this
        } else {
            copy(selection = TextRange(maxOf(1, selection.start), maxOf(1, selection.end)))
        }

    private fun showImeField() {
        val text = imeCapture.displayedValue()
        imeField = TextFieldValue(text, TextRange(text.length))
        imeGeneration = imeCapture.generation
    }

    fun tapSpecialKey(code: Int) {
        val outcome = keyboard.specialKey(code)
        sendEvents(outcome.events)
        syncImeField()
        if (outcome.warning == KeyOutcome.Warning.CTRL_ALT_DEL) {
            _ui.update { it.copy(notice = getApplication<Application>().getString(R.string.ctrl_alt_del_blocked)) }
        } else {
            _ui.update { it.copy(notice = null) }
        }
    }

    /** Fecha o aviso discreto da tela de sessão. */
    fun clearNotice() {
        _ui.update { it.copy(notice = null) }
    }

    fun tapModifier(modifier: KeyModifier) {
        _ui.update { it.copy(notice = null) }
        sendEvents(keyboard.tapModifier(modifier, SystemClock.elapsedRealtime()))
        syncImeField()
    }

    fun longPressModifier(modifier: KeyModifier) {
        _ui.update { it.copy(notice = null) }
        sendEvents(keyboard.longPressModifier(modifier))
        syncImeField()
    }

    fun tapEscape() = tapSpecialKey(KeyCodes.ESC)

    // ---------------------------------------------------------------- vídeo

    fun togglePause() {
        if (_ui.value.inputEnabled) applyPause(pause.toggle())
    }

    /** Envia o que a pausa pede ao host e mostra o estado dela. */
    private fun applyPause(messages: List<Message>) {
        messages.forEach(::sendQuietly)
        _ui.update {
            it.copy(
                paused = it.inputEnabled && pause.paused,
                // Depois de uma pausa, o host avisa de novo se a tela ainda estiver protegida.
                protectedScreen = it.protectedScreen && messages.isEmpty(),
            )
        }
    }

    /** Chamado pela thread de vídeo quando o decodificador desenhou um quadro de [configId]. */
    fun onFrameRendered(configId: Long) {
        if (_ui.value.imageCurrent) return
        viewModelScope.launch {
            if (video.onRendered(configId)) {
                _ui.update {
                    it.copy(
                        hasFrame = true,
                        imageCurrent = true,
                        screens = it.screens.onFrameRendered(),
                    )
                }
                applyPause(pause.onImage())
            }
        }
    }

    /**
     * Liga o modo instrumentado (SPEC-003). A opção de desenvolvedor é o extra de
     * intent [EXTRA_INSTRUMENTED], sem controle visível; as métricas vão ao Logcat.
     */
    fun setInstrumented(enabled: Boolean) {
        instrumented = enabled
        if (!enabled) {
            metricsJob?.cancel()
            metricsJob = null
            return
        }
        if (metricsJob?.isActive == true) return
        metricsJob = viewModelScope.launch {
            while (true) {
                delay(1_000)
                val metrics = latencyMeter.snapshot(nowUs())
                Log.i(
                    TAG_METRICS,
                    String.format(
                        Locale.US,
                        "fps=%.1f p95=%dms dec=%dms frames=%d offset=%s",
                        metrics.fps,
                        metrics.p95LatencyUs / 1_000,
                        metrics.p95DecodeUs / 1_000,
                        metrics.frames,
                        metrics.clockOffsetUs,
                    ),
                )
            }
        }
    }

    /** Instantes de decodificação e exibição de um quadro, vindos da thread de vídeo. */
    fun onFrameTiming(captureUs: Long, decodedUs: Long, displayedUs: Long) {
        if (instrumented) latencyMeter.onFrameDisplayed(captureUs, decodedUs, displayedUs)
    }

    private fun nowUs(): Long = System.nanoTime() / 1_000

    fun onVideoDecodeError() {
        // Chamado pela thread de vídeo.
        viewModelScope.launch {
            video.onDecodeError()
            recoverVideo()
        }
    }

    private fun recoverVideo() {
        // Em "Recuperando", um novo erro ainda pede outro quadro-chave: o anterior
        // pode ter sido descartado pelo decodificador.
        if (recoveryJob?.isActive == true) return
        sendQuietly(KeyframeRequest)
        recoveryJob = viewModelScope.launch {
            // SPEC-003: só mostra "Recuperando vídeo…" se o quadro-chave não chegar em 1 s.
            delay(1_000)
            video.onKeyframeLate()
            _ui.update { it.copy(recovering = video.recovering) }
        }
    }

    /** O quadro-chave chegou, ou não é mais esperado. */
    private fun stopRecovery() {
        recoveryJob?.cancel()
        recoveryJob = null
        if (_ui.value.recovering) _ui.update { it.copy(recovering = false) }
    }

    /** Pede um quadro-chave novo, por exemplo ao recriar a superfície de vídeo. */
    fun requestKeyframe() {
        viewModelScope.launch { sendQuietly(KeyframeRequest) }
    }

    // ---------------------------------------------------------------- encerramento

    /** Encerra a sessão pelo usuário, inclusive durante a reconexão (SPEC-006). */
    fun endSession() {
        // Desanexada antes de `finishEnded`, que a fecharia sem escrever o `Close`.
        val link = connection
        connection = null
        // Estado e entrada mudam antes de qualquer escrita na rede.
        finishEnded(EndReason.ENDED_BY_CLIENT)
        if (link != null) farewell(link, Close(CloseReason.ENDED_BY_CLIENT))
    }

    /**
     * App em segundo plano (`onStop`): solta botões e modificadores presos e pausa o vídeo,
     * mantendo o canal de controle (SPEC-006, SPEC-003, SPEC-004 e SPEC-005). O decodificador
     * é liberado pela interface quando a superfície some. Chamado só pela thread principal;
     * `ReleaseAll` e `VideoPause` saem na ordem pela fila única de envio.
     */
    fun onAppBackground() {
        if (pause.inBackground) return
        if (_ui.value.inputEnabled) {
            releaseDrag()
            hideKeyboard()
            sendInput { ReleaseAll(it) }
        }
        applyPause(pause.onBackground())
    }

    /**
     * App de volta ao primeiro plano (`onStart`): retoma o vídeo que o app pausou e pede um
     * quadro-chave. Sem sessão ativa (por exemplo, durante uma reconexão), não envia nada: o
     * fluxo de reconexão já pede o quadro-chave.
     */
    fun onAppForeground() = applyPause(pause.onForeground())

    /**
     * Activity sendo finalizada (inclusive pela lista de recentes): `Close(ended_by_client)`
     * com prazo e socket fechado, sem esperar `onCleared` (SPEC-006).
     */
    fun onAppClosing() {
        val link = connection ?: return
        connection = null
        closeAll()
        farewell(link, Close(CloseReason.ENDED_BY_CLIENT))
    }

    private fun finishEnded(reason: EndReason) {
        // Um encerramento atrasado não pode aparecer por cima da tela de conexão, e a
        // primeira decisão vence.
        if (_ui.value.screen == Screen.CONNECT || machine.state == SessionState.ENDED) return
        pause.onDisconnected()
        machine.on(SessionEvent.Ended(closeReasonOf(reason)))
        _ui.update {
            it.copy(
                screen = Screen.ENDED,
                state = machine.state,
                endedReason = reason,
                message = null,
                notice = null,
                pin = "",
                camera = Camera(),
                screens = ScreenSelection(),
                cursor = null,
                dragging = false,
                keyboardVisible = false,
                modifierModes = INACTIVE_MODIFIERS,
                paused = false,
                protectedScreen = false,
                recovering = false,
                hasFrame = false,
                imageCurrent = false,
                reconnectAttempt = 0,
                reconnectTotal = 0,
                lockoutSeconds = 0,
            )
        }
        inputQueue.discardUnconfirmed()
        modifiers.clear()
        imeCapture.reset()
        video.reset()
        latencyMeter.reset()
        _frames.value = null
        closeAll()
    }

    /** Leaves the ended session. The address stays when connecting again can work. */
    fun leaveEnded() {
        closeAll()
        machine.reset()
        modifiers.clear()
        imeCapture.reset()
        video.reset()
        latencyMeter.reset()
        _frames.value = null
        val address = if (_ui.value.endedReason?.incompatible == true) "" else _ui.value.address
        _ui.value = UiState(address = address, knownHosts = loadKnownHosts())
    }

    // ---------------------------------------------------------------- envio

    private fun sendEvents(events: List<ClientInput>) {
        events.forEach { input ->
            when (input) {
                is ClientInput.Key -> sendInput { KeyEvent(it, input.code, input.pressed) }
                is ClientInput.TypedText -> sendInput { Text(it, input.text) }
            }
        }
        // A key or a click can release a modifier: the bar always shows what is really pressed.
        _ui.update { state -> state.copy(modifierModes = KeyModifier.entries.associateWith { modifiers.mode(it) }) }
    }

    private fun sendInput(factory: (Long) -> InputMessage) {
        if (!_ui.value.inputEnabled) return
        val conn = connection ?: return
        // SPEC-001: o cliente encerra antes de reutilizar o último `seq` de `u32`.
        if (inputQueue.lastEnqueuedSeq() >= MAX_SEQ) {
            finishEnded(EndReason.PROTOCOL_ERROR)
            return
        }
        val event = inputQueue.enqueue(factory)
        // A thread da interface nunca escreve no socket; a fila única preserva a ordem.
        viewModelScope.launch {
            try {
                withContext(sendDispatcher) { conn.send(event) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (connection === conn) beginReconnect()
            }
        }
    }

    /** Envia sem bloquear a interface; falhas são tratadas pela leitura e pelo heartbeat. */
    private fun sendQuietly(message: Message) {
        val conn = connection ?: return
        viewModelScope.launch(sendDispatcher) {
            runCatching { conn.send(message) }
        }
    }

    private fun closeTransport() {
        heartbeatJob?.cancel()
        heartbeatJob = null
        connection?.close()
        connection = null
    }

    private fun closeAll() {
        readJob?.cancel()
        readJob = null
        connectJob?.cancel()
        connectJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        lockoutJob?.cancel()
        lockoutJob = null
        recoveryJob?.cancel()
        recoveryJob = null
        closeTransport()
    }

    override fun onCleared() {
        // `Close` em melhor esforço antes de fechar (SPEC-006, app encerrado); some se
        // `onAppClosing` já enviou.
        onAppClosing()
        closeAll()
        // A despedida já enfileirada ainda é executada.
        sendExecutor.shutdown()
        super.onCleared()
    }

    companion object {
        /** Extra de intent que liga o modo instrumentado; não há controle visível. */
        const val EXTRA_INSTRUMENTED = "instrumented"
        private const val TAG_METRICS = "LazyRemoteMetrics"
    }

    // ---------------------------------------------------------------- auxiliares

    private fun fingerprintKey(address: String): String = "fingerprint:$address"

    private fun expectedFingerprint(address: String): ByteArray? =
        prefs.getString(fingerprintKey(address), null)?.let { Base64.getDecoder().decode(it) }

    private fun saveFingerprint(address: String, fingerprint: ByteArray) {
        prefs.edit()
            .putString(fingerprintKey(address), Base64.getEncoder().encodeToString(fingerprint))
            .apply()
        _ui.update { it.copy(knownHosts = loadKnownHosts()) }
    }

    private fun loadKnownHosts(): List<String> = prefs.all.keys
        .filter { it.startsWith("fingerprint:") }
        .map { it.removePrefix("fingerprint:") }
        .sorted()

    private fun rejectText(reason: AuthRejectReason): String = when (reason) {
        AuthRejectReason.PIN_INVALID -> getApplication<Application>().getString(R.string.pin_invalid)
        AuthRejectReason.PIN_EXPIRED -> getApplication<Application>().getString(R.string.pin_expired)
        AuthRejectReason.LOCKED_OUT -> getApplication<Application>().getString(R.string.pin_locked_out_generic)
        AuthRejectReason.SESSION_BUSY -> getApplication<Application>().getString(R.string.session_busy)
        AuthRejectReason.TOKEN_INVALID -> getApplication<Application>().getString(R.string.connection_lost_body)
    }

    private fun endReasonOf(reason: CloseReason): EndReason = when (reason) {
        CloseReason.ENDED_BY_HOST -> EndReason.ENDED_BY_HOST
        CloseReason.REPLACED -> EndReason.CONNECTION_LOST
        CloseReason.HOST_SHUTDOWN -> EndReason.HOST_SHUTDOWN
        CloseReason.VERSION_INCOMPATIBLE -> EndReason.VERSION_INCOMPATIBLE
        CloseReason.NO_COMMON_CODEC -> EndReason.NO_COMMON_CODEC
        CloseReason.PROTOCOL_ERROR -> EndReason.PROTOCOL_ERROR
        CloseReason.ENDED_BY_CLIENT -> EndReason.ENDED_BY_CLIENT
    }

    private fun closeReasonOf(reason: EndReason): CloseReason? = when (reason) {
        EndReason.ENDED_BY_CLIENT -> CloseReason.ENDED_BY_CLIENT
        EndReason.ENDED_BY_HOST -> CloseReason.ENDED_BY_HOST
        EndReason.HOST_SHUTDOWN -> CloseReason.HOST_SHUTDOWN
        EndReason.PROTOCOL_ERROR -> CloseReason.PROTOCOL_ERROR
        EndReason.VERSION_INCOMPATIBLE -> CloseReason.VERSION_INCOMPATIBLE
        EndReason.NO_COMMON_CODEC -> CloseReason.NO_COMMON_CODEC
        EndReason.CONNECTION_LOST -> null
    }
}
