package dev.lazyremote.app

import android.app.Application
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.lazyremote.app.net.HostChangedException
import dev.lazyremote.app.net.HostConnection
import dev.lazyremote.client.AbortHandle
import dev.lazyremote.client.Camera
import dev.lazyremote.client.ClientInput
import dev.lazyremote.client.ImeCapture
import dev.lazyremote.client.InputQueue
import dev.lazyremote.client.KeyCodes
import dev.lazyremote.client.KeyModifier
import dev.lazyremote.client.KeyOutcome
import dev.lazyremote.client.KeyboardController
import dev.lazyremote.client.LatencyMeter
import dev.lazyremote.client.ModifierBar
import dev.lazyremote.client.ModifierMode
import dev.lazyremote.client.ReconnectPolicy
import dev.lazyremote.client.Reconnector
import dev.lazyremote.client.ScreenSelection
import dev.lazyremote.client.SessionEvent
import dev.lazyremote.client.SessionMachine
import dev.lazyremote.client.SessionState
import dev.lazyremote.client.VideoFrameDecision
import dev.lazyremote.client.VideoStreamReducer
import dev.lazyremote.client.WheelAccumulator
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
import dev.lazyremote.protocol.VideoPause
import dev.lazyremote.protocol.VideoResume
import dev.lazyremote.protocol.VideoState
import dev.lazyremote.protocol.WheelAxis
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

/** Modo de controle da sessão (SPEC-004). */
enum class ControlMode { TRACKPAD, DIRECT }

/** Motivo exibido na tela `Ended`; os textos ficam nos recursos de string (SPEC-006). */
enum class EndReason {
    ENDED_BY_CLIENT,
    ENDED_BY_HOST,
    HOST_SHUTDOWN,
    CONNECTION_LOST,
    PROTOCOL_ERROR,
    VERSION_INCOMPATIBLE,
    NO_COMMON_CODEC,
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

    /** Zoom diferente de 100%, que mostra o botão de redefinir (SPEC-004). */
    val zoomed: Boolean get() = camera.zoom > 1f
}

private val CLIENT_CODECS = setOf(Codec.JPEG, Codec.H264)

/** Sensibilidade do trackpad; cada pixel deslizado vale mais que um pixel do cursor. */
private const val TRACKPAD_SENSITIVITY = 1.6f

/** Limite de `dx`/`dy` de `MouseMoveRelative` (SPEC-001). */
private const val MAX_RELATIVE = 2048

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
    private val keyboard = KeyboardController(modifiers)
    private val imeCapture = ImeCapture()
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

    /** O app está em segundo plano (`onStop` até `onStart`). */
    private var inBackground = false

    /** O vídeo foi pausado pelo app ao ir para segundo plano, não pelo usuário (SPEC-006). */
    private var backgroundPaused = false

    /** Quadros-chave recebidos, para detectar se a recuperação de vídeo respondeu em 1 s. */
    private var keyframeCount: Int = 0

    private val scrollVertical = WheelAccumulator()
    private val scrollHorizontal = WheelAccumulator()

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
        _ui.update { it.copy(address = trimmed, message = null, notice = null) }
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
                camera = if (resumed) it.camera else Camera(),
                // O host reenvia `MonitorList` e começa de novo pelo composto.
                screens = ScreenSelection(),
                paused = false,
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
        // A conexão pode voltar com o app em segundo plano: ninguém decodifica o vídeo.
        if (inBackground) pauseForBackground()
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
                _ui.update {
                    it.copy(
                        streamConfig = message,
                        hasFrame = false,
                        // Nova região, nova geometria: zoom em 100% e centralizado (SPEC-003).
                        camera = Camera(),
                        cursor = null,
                        recovering = false,
                    )
                }
            }
            is VideoFrame -> {
                if (message.keyframe) {
                    keyframeCount += 1
                    recoveryJob?.cancel()
                    recoveryJob = null
                }
                // Só entrega ao decodificador o primeiro quadro-chave de cada configuração;
                // `hasFrame` muda quando o decodificador confirma que desenhou o quadro.
                if (video.onFrame(message.configId, message.keyframe) == VideoFrameDecision.DELIVER) {
                    if (instrumented) latencyMeter.onFrameReceived(message.captureUs, nowUs())
                    _frames.value = message
                }
            }
            is MonitorList -> onMonitorList(message)
            is CursorPosition -> {
                val config = _ui.value.streamConfig
                if (config != null && message.configId == config.configId) {
                    val camera = followCursor(
                        _ui.value.camera,
                        message.x.toFloat(),
                        message.y.toFloat(),
                        config.frameW,
                        config.frameH,
                    )
                    _ui.update {
                        it.copy(
                            cursor = CursorUi(message.x.toFloat(), message.y.toFloat(), message.visible),
                            camera = camera,
                        )
                    }
                }
            }
            is VideoState -> _ui.update {
                when (message.state) {
                    VideoState.STREAMING -> it.copy(paused = false, protectedScreen = false, recovering = false)
                    VideoState.PAUSED -> it.copy(paused = true)
                    VideoState.PROTECTED_SCREEN -> it.copy(protectedScreen = true)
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
        backgroundPaused = false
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

    fun trackpadTap() {
        clickLeft()
        sendEvents(keyboard.commandClick())
    }

    /** Clique direito por toque com dois dedos no modo Trackpad (SPEC-004). */
    fun trackpadRightClick() {
        sendInput { MouseButtonEvent(it, MouseButton.RIGHT, true) }
        sendInput { MouseButtonEvent(it, MouseButton.RIGHT, false) }
        sendEvents(keyboard.commandClick())
    }

    /** Deslizar um dedo no modo Trackpad move o cursor de forma relativa. */
    fun trackpadMove(dx: Float, dy: Float) {
        // O deslize escala com o desktop virtual para continuar atravessando todas as telas.
        val sensitivity = TRACKPAD_SENSITIVITY * _ui.value.screens.trackpadScale()
        val scaledX = (dx * sensitivity).coerceIn(-MAX_RELATIVE.toFloat(), MAX_RELATIVE.toFloat())
        val scaledY = (dy * sensitivity).coerceIn(-MAX_RELATIVE.toFloat(), MAX_RELATIVE.toFloat())
        if (scaledX.toInt() == 0 && scaledY.toInt() == 0) return
        sendInput { MouseMoveRelative(it, scaledX.toInt().toShort(), scaledY.toInt().toShort()) }
    }

    fun trackpadDragStart() {
        _ui.update { it.copy(dragging = true) }
        sendInput { MouseButtonEvent(it, MouseButton.LEFT, true) }
    }

    fun trackpadDrag(dx: Int, dy: Int) {
        if (dx == 0 && dy == 0) return
        sendInput { MouseMoveRelative(it, dx.coerceIn(-2048, 2048).toShort(), dy.coerceIn(-2048, 2048).toShort()) }
    }

    fun trackpadDragEnd() {
        _ui.update { it.copy(dragging = false) }
        sendInput { MouseButtonEvent(it, MouseButton.LEFT, false) }
        sendEvents(keyboard.commandClick())
    }

    fun directTap(frameX: Float, frameY: Float) {
        moveAbsolute(frameX.toInt(), frameY.toInt())
        clickLeft()
        sendEvents(keyboard.commandClick())
    }

    /** Clique direito por toque com dois dedos no modo Toque Direto (SPEC-004). */
    fun directRightClick(frameX: Float, frameY: Float) {
        moveAbsolute(frameX.toInt(), frameY.toInt())
        sendInput { MouseButtonEvent(it, MouseButton.RIGHT, true) }
        sendInput { MouseButtonEvent(it, MouseButton.RIGHT, false) }
        sendEvents(keyboard.commandClick())
    }

    /** Um dedo arrastando sem clique longo move o cursor no modo Toque Direto. */
    fun directMove(frameX: Float, frameY: Float) {
        moveAbsolute(frameX.toInt(), frameY.toInt())
    }

    fun directDragStart(frameX: Float, frameY: Float) {
        _ui.update { it.copy(dragging = true) }
        moveAbsolute(frameX.toInt(), frameY.toInt())
        sendInput { MouseButtonEvent(it, MouseButton.LEFT, true) }
    }

    fun directDragMove(frameX: Float, frameY: Float) {
        moveAbsolute(frameX.toInt(), frameY.toInt())
    }

    fun directDragEnd(frameX: Float, frameY: Float) {
        moveAbsolute(frameX.toInt(), frameY.toInt())
        _ui.update { it.copy(dragging = false) }
        sendInput { MouseButtonEvent(it, MouseButton.LEFT, false) }
        sendEvents(keyboard.commandClick())
    }

    private fun clickLeft() {
        sendInput { MouseButtonEvent(it, MouseButton.LEFT, true) }
        sendInput { MouseButtonEvent(it, MouseButton.LEFT, false) }
    }

    private fun moveAbsolute(x: Int, y: Int) {
        val config = _ui.value.streamConfig ?: return
        sendInput {
            MouseMoveAbsolute(
                it,
                config.configId,
                x.coerceIn(0, config.frameW - 1),
                y.coerceIn(0, config.frameH - 1),
            )
        }
    }

    /** Rolagem de dois dedos; pixels viram passos de 120 unidades (SPEC-004). */
    fun scroll(dpX: Float, dpY: Float) {
        if (kotlin.math.abs(dpY) >= kotlin.math.abs(dpX)) {
            scrollHorizontal.reset()
            scrollVertical.add(dpY).forEach { delta ->
                sendInput { MouseWheel(it, WheelAxis.VERTICAL, delta) }
            }
        } else {
            scrollVertical.reset()
            scrollHorizontal.add(dpX).forEach { delta ->
                sendInput { MouseWheel(it, WheelAxis.HORIZONTAL, delta) }
            }
        }
    }

    fun toggleControlMode() {
        if (_ui.value.dragging) {
            _ui.update { it.copy(dragging = false) }
            sendInput { MouseButtonEvent(it, MouseButton.LEFT, false) }
            sendEvents(keyboard.commandClick())
        }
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
        if (state.dragging) {
            _ui.update { it.copy(dragging = false) }
            sendInput { MouseButtonEvent(it, MouseButton.LEFT, false) }
            sendEvents(keyboard.commandClick())
        }
        _ui.update { it.copy(screens = next) }
        sendQuietly(MonitorSelect(send))
    }

    // ---------------------------------------------------------------- zoom e câmera

    fun applyZoom(factor: Float, focusFrameX: Float, focusFrameY: Float) {
        val config = _ui.value.streamConfig ?: return
        // O H.264 é decodificado direto na superfície e não pode ser ampliado sem que a
        // superfície cresça sobre a barra; nele o vídeo fica em 1× (SPEC-003).
        if (config.codec != Codec.JPEG) return
        _ui.update {
            it.copy(camera = zoomCamera(it.camera, factor, focusFrameX, focusFrameY, config.frameW, config.frameH))
        }
    }

    fun applyPan(dxFrame: Float, dyFrame: Float) {
        val config = _ui.value.streamConfig ?: return
        if (config.codec != Codec.JPEG) return
        _ui.update { it.copy(camera = panCamera(it.camera, dxFrame, dyFrame, config.frameW, config.frameH)) }
    }

    /**
     * Desloca a câmera a partir de um movimento de dedos na tela. O conteúdo acompanha o
     * dedo, por isso o deslocamento do quadro é oposto ao da tela (SPEC-004).
     */
    fun panByScreen(dxScreen: Float, dyScreen: Float, viewportWidth: Float) {
        val config = _ui.value.streamConfig ?: return
        val zoom = _ui.value.camera.zoom
        if (viewportWidth <= 0f || zoom <= 1f) return
        val scale = config.frameW / (viewportWidth * zoom)
        applyPan(-dxScreen * scale, -dyScreen * scale)
    }

    fun resetZoom() {
        _ui.update { it.copy(camera = Camera()) }
    }

    // ---------------------------------------------------------------- teclado

    fun showKeyboard() {
        _ui.update { it.copy(keyboardVisible = true, notice = null) }
    }

    /** Oculta o teclado e solta qualquer modificador pressionado (SPEC-005). */
    fun hideKeyboard() {
        sendEvents(modifiers.releaseAll())
        imeCapture.reset()
        _ui.update { it.copy(keyboardVisible = false, modifierModes = INACTIVE_MODIFIERS) }
    }

    /** Campo do IME novo, com o sentinela e sem histórico. */
    fun newImeField(): TextFieldValue {
        imeCapture.reset()
        val text = imeCapture.displayedValue()
        return TextFieldValue(text, TextRange(text.length))
    }

    /**
     * Captura o campo do IME sem perder caracteres: composição fica local, o delta
     * confirmado vira `Backspace` e/ou `Text` (SPEC-005). Devolve o campo corrigido quando
     * o sentinela precisa ser restaurado.
     */
    fun onImeValueChange(value: TextFieldValue): TextFieldValue? {
        if (!_ui.value.inputEnabled || !_ui.value.keyboardVisible) return null
        val composition = value.composition
        val update = imeCapture.update(
            value.text,
            composition?.start ?: -1,
            composition?.end ?: -1,
        )
        if (update.removed > 0) {
            sendEvents(keyboard.backspaces(update.removed))
            sendEvents(keyboard.commandClick())
        }
        if (update.committed.isNotEmpty()) sendEvents(keyboard.commitText(update.committed).events)
        if (update.restoreSentinel) {
            val text = imeCapture.displayedValue()
            return TextFieldValue(text, TextRange(text.length))
        }
        return null
    }

    fun tapSpecialKey(code: Int) {
        val outcome = keyboard.specialKey(code)
        sendEvents(outcome.events)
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
        sendEvents(modifiers.tap(modifier, SystemClock.elapsedRealtime()))
        syncModifierModes()
    }

    fun longPressModifier(modifier: KeyModifier) {
        _ui.update { it.copy(notice = null) }
        sendEvents(modifiers.longPress(modifier))
        syncModifierModes()
    }

    private fun syncModifierModes() {
        val modes = KeyModifier.entries.associateWith { modifiers.mode(it) }
        _ui.update { it.copy(modifierModes = modes) }
    }

    fun tapEscape() = tapSpecialKey(KeyCodes.ESC)

    // ---------------------------------------------------------------- vídeo

    fun togglePause() {
        val paused = !_ui.value.paused
        sendQuietly(if (paused) VideoPause else VideoResume)
        _ui.update { it.copy(paused = paused, protectedScreen = false) }
    }

    /** Chamado pela thread de vídeo quando o decodificador desenhou um quadro. */
    fun onFrameRendered() {
        if (_ui.value.hasFrame) return
        viewModelScope.launch {
            if (video.onRendered()) {
                _ui.update {
                    it.copy(hasFrame = true, recovering = false, screens = it.screens.onFrameRendered())
                }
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
        val seen = keyframeCount
        sendQuietly(KeyframeRequest)
        recoveryJob = viewModelScope.launch {
            // SPEC-003: só mostra "Recuperando vídeo…" se o quadro-chave não chegar em 1 s.
            delay(1_000)
            if (keyframeCount == seen) {
                _ui.update { it.copy(recovering = true) }
            }
        }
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
        if (inBackground) return
        inBackground = true
        if (!_ui.value.inputEnabled) return
        if (_ui.value.dragging) {
            sendInput { MouseButtonEvent(it, MouseButton.LEFT, false) }
            _ui.update { it.copy(dragging = false) }
        }
        hideKeyboard()
        sendInput { ReleaseAll(it) }
        pauseForBackground()
    }

    /** Pausa o vídeo por causa do segundo plano, sem mexer numa pausa feita pelo usuário. */
    private fun pauseForBackground() {
        if (_ui.value.paused || backgroundPaused) return
        backgroundPaused = true
        sendQuietly(VideoPause)
        _ui.update { it.copy(paused = true, protectedScreen = false) }
    }

    /**
     * App de volta ao primeiro plano (`onStart`): retoma o vídeo que o app pausou e pede um
     * quadro-chave. Sem sessão ativa (por exemplo, durante uma reconexão), não envia nada: o
     * fluxo de reconexão já pede o quadro-chave.
     */
    fun onAppForeground() {
        if (!inBackground) return
        inBackground = false
        if (!backgroundPaused) return
        backgroundPaused = false
        _ui.update { it.copy(paused = false) }
        if (_ui.value.inputEnabled) {
            sendQuietly(VideoResume)
            sendQuietly(KeyframeRequest)
        }
    }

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
        backgroundPaused = false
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
                reconnectAttempt = 0,
                reconnectTotal = 0,
                lockoutSeconds = 0,
            )
        }
        inputQueue.discardUnconfirmed()
        scrollVertical.reset()
        scrollHorizontal.reset()
        modifiers.clear()
        imeCapture.reset()
        video.reset()
        latencyMeter.reset()
        _frames.value = null
        closeAll()
    }

    /** Volta para a tela de Conectar, com o endereço quando a ação pede (SPEC-006). */
    fun backToConnect(reconnectAgain: Boolean) {
        closeAll()
        machine.reset()
        modifiers.clear()
        imeCapture.reset()
        video.reset()
        latencyMeter.reset()
        _frames.value = null
        val address = if (reconnectAgain) _ui.value.address else ""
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
