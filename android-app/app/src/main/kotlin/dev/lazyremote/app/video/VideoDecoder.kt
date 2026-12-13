package dev.lazyremote.app.video

import android.graphics.BitmapFactory
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.view.SurfaceView
import dev.lazyremote.protocol.Codec
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Decodifica o vídeo do host e desenha no `SurfaceView` (ADR-0006): H.264 pelo
 * `MediaCodec` direto na superfície; JPEG decodificado e desenhado no canvas.
 *
 * Toda a decodificação acontece em uma thread própria, nunca na thread da interface.
 * Somente o quadro mais recente é exibido: quadros que chegam durante uma decodificação
 * substituem o pendente (SPEC-003). Um quadro que chega antes de `configure` fica retido
 * e é desenhado assim que o codec existir, em vez de ser perdido.
 */
class VideoDecoder(
    private val surfaceView: SurfaceView,
    private val onError: () -> Unit = {},
    private val onRendered: () -> Unit = {},
) {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "lazy-remote-video")
    }
    private val latest = AtomicReference<Frame?>(null)
    private val draining = AtomicBoolean(false)

    @Volatile
    private var released = false

    /** Falso enquanto a superfície não existe: quadros são descartados e erros ignorados. */
    @Volatile
    private var active = true
    private var kind: Codec? = null
    private var frameW = 0
    private var frameH = 0
    private var mediaCodec: MediaCodec? = null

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
            if (codec == Codec.H264) {
                runCatching { startH264() }.onFailure { onError() }
            }
            // Desenha um quadro que tenha chegado antes do codec ficar pronto.
            scheduleDrain()
        }
    }

    /** Enfileira um quadro; só o mais recente sobrevive. */
    fun decode(data: ByteArray, keyframe: Boolean) {
        if (released || !active) return
        latest.set(Frame(data, keyframe))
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
                    } catch (e: Exception) {
                        if (active) onError()
                        false
                    }
                    if (rendered) onRendered()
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
            Codec.JPEG -> drawJpeg(frame.data)
            null -> false
        }
    }

    private fun startH264() {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, frameW, frameH)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        }
        val decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        decoder.configure(format, surfaceView.holder.surface, null, 0)
        decoder.start()
        mediaCodec = decoder
    }

    private fun decodeH264(frame: Frame): Boolean {
        val decoder = mediaCodec ?: run {
            runCatching { startH264() }.onFailure { onError() }
            return false
        }
        val inputIndex = decoder.dequeueInputBuffer(10_000)
        if (inputIndex >= 0) {
            val buffer = decoder.getInputBuffer(inputIndex)
            if (buffer == null) {
                decoder.queueInputBuffer(inputIndex, 0, 0, frame.captureUs(), 0)
            } else {
                buffer.clear()
                buffer.put(frame.data)
                decoder.queueInputBuffer(inputIndex, 0, frame.data.size, frame.captureUs(), 0)
            }
        }
        var rendered = false
        val info = MediaCodec.BufferInfo()
        while (true) {
            when (val outputIndex = decoder.dequeueOutputBuffer(info, 0)) {
                MediaCodec.INFO_TRY_AGAIN_LATER -> break
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                else -> if (outputIndex >= 0) {
                    decoder.releaseOutputBuffer(outputIndex, true)
                    rendered = true
                }
            }
        }
        return rendered
    }

    private fun drawJpeg(data: ByteArray): Boolean {
        val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size)
            ?: throw IllegalStateException("invalid JPEG frame")
        try {
            val holder = surfaceView.holder
            // `lockCanvas` devolve null quando a superfície não está pronta: é erro, não
            // um quadro exibido; o chamador pede um quadro-chave e mantém o carregamento.
            val canvas = holder.lockCanvas() ?: throw IllegalStateException("video surface unavailable")
            try {
                // Preserva a proporção do quadro dentro da superfície: sem isso, qualquer
                // diferença de aspecto durante o zoom estica a imagem (SPEC-003).
                val scale = minOf(
                    canvas.width.toFloat() / bitmap.width,
                    canvas.height.toFloat() / bitmap.height,
                )
                val w = bitmap.width * scale
                val h = bitmap.height * scale
                val left = (canvas.width - w) / 2f
                val top = (canvas.height - h) / 2f
                canvas.drawBitmap(bitmap, null, Rect(left.toInt(), top.toInt(), (left + w).toInt(), (top + h).toInt()), null)
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
            return true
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
    }

    /**
     * A superfície foi destruída (app em segundo plano): libera o `MediaCodec` e descarta
     * quadros até o próximo [configure], que recria o codec na nova superfície.
     */
    fun suspendOutput() {
        if (released) return
        active = false
        latest.set(null)
        executor.execute { releaseCodec() }
    }

    /** Libera codec e thread de decodificação. */
    fun release() {
        if (released) return
        released = true
        executor.execute { releaseCodec() }
        executor.shutdown()
    }

    private class Frame(val data: ByteArray, val keyframe: Boolean) {
        fun captureUs(): Long = System.nanoTime() / 1_000
    }
}
