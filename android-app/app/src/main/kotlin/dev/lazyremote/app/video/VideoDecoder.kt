package dev.lazyremote.app.video

import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.SurfaceView
import dev.lazyremote.client.FrameWindow
import dev.lazyremote.client.H264
import dev.lazyremote.client.H264ParameterSets
import dev.lazyremote.protocol.Codec
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.ceil

/**
 * Decodifica o vídeo do host e desenha no `SurfaceView` (ADR-0006): H.264 pelo
 * `MediaCodec` direto na superfície; JPEG decodificado e desenhado no canvas.
 *
 * A superfície fica sempre limitada à área útil do vídeo, abaixo da barra: ela é uma
 * camada separada e não respeita o recorte dos pais. Por isso o zoom e o deslocamento
 * não crescem a superfície. No JPEG o bitmap é desenhado com a escala e a origem da
 * câmera, recortado pelo canvas; no H.264 o `MediaCodec` desenha o quadro inteiro em 1×
 * (limitação registrada na SPEC-003).
 *
 * Toda a decodificação acontece em uma thread própria, nunca na thread da interface.
 * Somente o quadro mais recente é exibido: quadros que chegam durante uma decodificação
 * substituem o pendente (SPEC-003). Um quadro que chega antes de `configure` fica retido
 * e é desenhado assim que o codec existir, em vez de ser perdido.
 */
class VideoDecoder(
    private val surfaceView: SurfaceView,
    private val onError: () -> Unit = {},
    private val onRendered: (configId: Long) -> Unit = {},
    private val onTiming: (captureUs: Long, decodedUs: Long, displayedUs: Long) -> Unit = { _, _, _ -> },
) {
    private val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "lazy-remote-video")
    }
    /** Smooths the resized image: without it, small text loses strokes. */
    private val smoothing = Paint(Paint.FILTER_BITMAP_FLAG)

    private val latest = AtomicReference<Frame?>(null)
    private val draining = AtomicBoolean(false)
    // Instante em que o quadro de um PTS foi liberado ao renderizador (H.264), para o
    // callback de exibição separar decodificação de exibição na medição (SPEC-003).
    private val releasedAt = ConcurrentHashMap<Long, Long>()

    @Volatile
    private var released = false

    /** Mesma câmera usada pelo cursor e pelo toque; o desenho JPEG usa o recorte visível. */
    @Volatile
    private var frameWindow = FrameWindow(left = 0f, top = 0f, width = 0f, height = 0f)

    /** Last JPEG on the surface and the view it was drawn with. Used only on the video thread. */
    private var drawn: Frame? = null
    private var drawnWindow: FrameWindow? = null

    /** Falso enquanto a superfície não existe: quadros são descartados e erros ignorados. */
    @Volatile
    private var active = true
    private var kind: Codec? = null
    private var frameW = 0
    private var frameH = 0
    private var mediaCodec: MediaCodec? = null
    // SPS/PPS do fluxo H.264: o MediaCodec exige-os no formato (csd-0/csd-1).
    private var csd: H264ParameterSets? = null
    // Alguns decodificadores de hardware recusam fluxos válidos; depois de uma
    // falha o de software é tentado no próximo quadro-chave.
    private var softwareDecoder = false
    private var emptyInputTries = 0

    /** Atualiza o recorte visível do quadro; chamado na thread da interface. */
    fun setFrameWindow(window: FrameWindow) {
        if (released || window == frameWindow) return
        frameWindow = window
        // The next frame brings the new view. With the video paused or cut there is no next frame, and the
        // cursor and the touches would point at an image that is somewhere else.
        executor.schedule(::redraw, REDRAW_DELAY_MS, TimeUnit.MILLISECONDS)
    }

    private fun redraw() {
        val frame = drawn ?: return
        if (released || !active || latest.get() != null || drawnWindow == frameWindow) return
        runCatching { drawJpeg(frame) }.onFailure { Log.w("LazyRemoteVideo", "redraw failed", it) }
    }

    /** Configura o codec e o tamanho do quadro; reaplica quando a superfície ainda não existe. */
    fun configure(codec: Codec, frameWidth: Int, frameHeight: Int) {
        if (released) return
        active = true
        executor.execute {
            if (released) return@execute
            kind = codec
            frameW = frameWidth
            frameH = frameHeight
            releaseCodec()
            csd = null
            drawn = null
            // H.264 só inicia no primeiro quadro-chave: o MediaCodec exige SPS/PPS
            // na configuração, e eles vêm dentro do próprio fluxo (decodeH264).
            // Desenha um quadro que tenha chegado antes do codec ficar pronto.
            scheduleDrain()
        }
    }

    /** Enfileira um quadro; só o mais recente sobrevive. */
    fun decode(data: ByteArray, keyframe: Boolean, captureUs: Long, configId: Long) {
        if (released || !active) return
        latest.set(Frame(data, keyframe, captureUs, configId))
        scheduleDrain()
    }

    private fun scheduleDrain() {
        if (!draining.compareAndSet(false, true)) return
        executor.execute {
            try {
                // Sem codec configurado, o quadro mais recente fica retido para o
                // `configure` seguinte; descartá-lo perderia o primeiro quadro-chave.
                while (kind != null && active && !released) {
                    val frame = latest.getAndSet(null) ?: break
                    val rendered = try {
                        render(frame)
                    } catch (e: MediaCodec.CodecException) {
                        Log.e("LazyRemoteVideo", "CodecException code=${e.errorCode} recoverable=${e.isRecoverable} transient=${e.isTransient} info=${e.diagnosticInfo}", e)
                        if (active) {
                            softwareDecoder = true
                            csd = null
                            releaseCodec()
                            onError()
                        }
                        false
                    } catch (e: Exception) {
                        Log.e("LazyRemoteVideo", "decode failed", e)
                        if (active) {
                            softwareDecoder = true
                            csd = null
                            releaseCodec()
                            onError()
                        }
                        false
                    }
                    if (rendered) onRendered(frame.configId)
                }
            } finally {
                draining.set(false)
                if (latest.get() != null && kind != null && active && !released) scheduleDrain()
            }
        }
    }

    /** Devolve true somente quando um quadro foi realmente desenhado. */
    private fun render(frame: Frame): Boolean {
        if (released || !active) return false
        return when (kind) {
            Codec.H264 -> decodeH264(frame)
            Codec.JPEG -> {
                val decodedUs = drawJpeg(frame)
                drawn = frame
                onTiming(frame.captureUs, decodedUs, System.nanoTime() / 1_000)
                true
            }
            null -> false
        }
    }

    private fun startH264() {
        val params = csd ?: return
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, frameW, frameH)
        // O decodificador espera os conjuntos de parâmetros em Annex B, com start code.
        format.setByteBuffer("csd-0", ByteBuffer.wrap(byteArrayOf(0, 0, 0, 1) + params.sps))
        format.setByteBuffer("csd-1", ByteBuffer.wrap(byteArrayOf(0, 0, 0, 1) + params.pps))
        format.setInteger(MediaFormat.KEY_PRIORITY, 0) // tempo real
        // Um IDR de tela inteira é grande: pede buffers de entrada do tamanho do quadro.
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxOf(frameW * frameH, 1 shl 20))
        val decoder = createAvcDecoder()
        // configure() runs only after surfaceCreated; log it so a bad surface is visible.
        Log.d("LazyRemoteVideo", "surface valid=${surfaceView.holder.surface.isValid}")
        decoder.configure(format, surfaceView.holder.surface, null, 0)
        // O PTS enfileirado é o capture_us do host, então o callback de exibição
        // devolve o mesmo identificador do quadro para a medição de latência.
        decoder.setOnFrameRenderedListener({ _, presentationTimeUs, nanoTime ->
            val displayedUs = nanoTime / 1_000
            val decodedUs = releasedAt.remove(presentationTimeUs) ?: displayedUs
            onTiming(presentationTimeUs, decodedUs, displayedUs)
        }, Handler(Looper.getMainLooper()))
        decoder.start()
        Log.i("LazyRemoteVideo", "H.264 ${decoder.name} ${frameW}x${frameH} sps=${params.sps.size} pps=${params.pps.size}")
        mediaCodec = decoder
    }

    private fun decodeH264(frame: Frame): Boolean {
        var decoder = mediaCodec
        if (decoder == null) {
            // Primeiro quadro-chave: guarda SPS/PPS e inicia o codec com eles.
            csd = H264.parameterSets(frame.data) ?: csd
            runCatching { startH264() }.onFailure { onError() }
            decoder = mediaCodec ?: return false
        }
        val inputIndex = decoder.dequeueInputBuffer(10_000)
        if (inputIndex < 0) {
            emptyInputTries++
            if (emptyInputTries >= 100) {
                // O decodificador não devolve buffers: troca para o de software no
                // próximo quadro-chave em vez de ficar preso em um codec quebrado.
                emptyInputTries = 0
                softwareDecoder = true
                releaseCodec()
                csd = null
                onError()
            }
            return false
        }
        emptyInputTries = 0
        if (inputIndex >= 0) {
            // SPS/PPS já foram para csd-0/csd-1: reenviá-los em banda faz alguns
            // decodificadores (Qualcomm) recusarem o fluxo.
            val payload = if (csd != null) H264.withoutParameterSets(frame.data) else frame.data
            // Um buffer só com parâmetros vira vazio depois da remoção: o MediaCodec
            // não aceita um buffer de tamanho zero como se fosse um quadro.
            if (payload.isEmpty()) return false
            val buffer = decoder.getInputBuffer(inputIndex)
            if (buffer == null || payload.size > buffer.capacity()) {
                // O quadro não cabe no buffer de entrada: descarta e pede um novo
                // quadro-chave em vez de estourar o codec.
                if (buffer != null) Log.w("LazyRemoteVideo", "frame ${payload.size} > buffer ${buffer.capacity()}")
                decoder.queueInputBuffer(inputIndex, 0, 0, frame.captureUs, 0)
                return false
            }
            buffer.clear()
            buffer.put(payload)
            decoder.queueInputBuffer(inputIndex, 0, payload.size, frame.captureUs, 0)
        }
        var rendered = false
        val info = MediaCodec.BufferInfo()
        while (true) {
            when (val outputIndex = decoder.dequeueOutputBuffer(info, 0)) {
                MediaCodec.INFO_TRY_AGAIN_LATER -> break
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                else -> if (outputIndex >= 0) {
                    // Stored before releasing: the render callback may run immediately.
                    releasedAt[info.presentationTimeUs] = System.nanoTime() / 1_000
                    decoder.releaseOutputBuffer(outputIndex, true)
                    rendered = true
                }
            }
        }
        return rendered
    }

    /** Decodificador AVC: de hardware por padrão, de software após uma falha dele. */
    private fun createAvcDecoder(): MediaCodec {
        if (softwareDecoder) {
            val info = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { candidate ->
                !candidate.isEncoder &&
                    candidate.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) } &&
                    candidate.isSoftwareOnly
            }
            if (info != null) return MediaCodec.createByCodecName(info.name)
        }
        return MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    }

    /** Draws the visible part of the frame and returns when the image was decoded. */
    private fun drawJpeg(frame: Frame): Long {
        val bitmap = BitmapFactory.decodeByteArray(frame.data, 0, frame.data.size)
            ?: throw IllegalStateException("invalid JPEG frame")
        val decodedUs = System.nanoTime() / 1_000
        try {
            val holder = surfaceView.holder
            // `lockCanvas` devolve null quando a superfície não está pronta: é erro, não
            // um quadro exibido; o chamador pede um quadro-chave e mantém o carregamento.
            val canvas = holder.lockCanvas() ?: throw IllegalStateException("video surface unavailable")
            try {
                // O canvas é a área útil do vídeo. O recorte visível do quadro é desenhado
                // no canvas inteiro: o zoom amplia o conteúdo sem crescer a superfície, e
                // o pan limitado nunca expõe área vazia. Sem câmera definida (primeiro
                // quadro), desenha o quadro inteiro.
                val window = frameWindow
                val fullFrame = window.width <= 0f || window.height <= 0f
                val left = if (fullFrame) 0f else window.left.coerceIn(0f, (bitmap.width - 1).toFloat())
                val top = if (fullFrame) 0f else window.top.coerceIn(0f, (bitmap.height - 1).toFloat())
                val right = if (fullFrame) {
                    bitmap.width
                } else {
                    ceil(window.right).toInt().coerceIn(left.toInt() + 1, bitmap.width)
                }
                val bottom = if (fullFrame) {
                    bitmap.height
                } else {
                    ceil(window.bottom).toInt().coerceIn(top.toInt() + 1, bitmap.height)
                }
                canvas.drawBitmap(
                    bitmap,
                    Rect(left.toInt(), top.toInt(), right, bottom),
                    Rect(0, 0, canvas.width, canvas.height),
                    smoothing,
                )
                drawnWindow = window
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
            return decodedUs
        } finally {
            bitmap.recycle()
        }
    }

    private fun releaseCodec() {
        mediaCodec?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        mediaCodec = null
        releasedAt.clear()
    }

    /**
     * A superfície foi destruída (app em segundo plano): libera o `MediaCodec` e descarta
     * quadros até o próximo [configure], que recria o codec na nova superfície.
     */
    fun suspendOutput() {
        if (released) return
        active = false
        latest.set(null)
        executor.execute {
            releaseCodec()
            drawn = null
        }
    }

    /** Libera codec e thread de decodificação. */
    fun release() {
        if (released) return
        released = true
        executor.execute { releaseCodec() }
        executor.shutdown()
    }

    private class Frame(val data: ByteArray, val keyframe: Boolean, val captureUs: Long, val configId: Long)

    private companion object {
        /** More than one frame at 30 fps, so that a running video never draws the same image twice. */
        const val REDRAW_DELAY_MS = 50L
    }
}
