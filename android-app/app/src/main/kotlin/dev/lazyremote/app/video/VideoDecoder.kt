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
 * substituem o pendente (SPEC-003).
 */
class VideoDecoder(
    private val surfaceView: SurfaceView,
    private val onError: () -> Unit = {},
) {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "lazy-remote-video")
    }
    private val latest = AtomicReference<Frame?>(null)
    private val draining = AtomicBoolean(false)

    @Volatile
    private var released = false
    private var kind: Codec? = null
    private var frameW = 0
    private var frameH = 0
    private var mediaCodec: MediaCodec? = null

    /** Configura o codec e o tamanho do quadro; reaplica quando a superfície ainda não existe. */
    fun configure(codec: Codec, frameWidth: Int, frameHeight: Int) {
        if (released) return
        executor.execute {
            if (released) return@execute
            kind = codec
            frameW = frameWidth
            frameH = frameHeight
            releaseCodec()
            if (codec == Codec.H264) {
                runCatching { startH264() }.onFailure { onError() }
            }
        }
    }

    /** Enfileira um quadro; só o mais recente sobrevive. */
    fun decode(data: ByteArray, keyframe: Boolean) {
        if (released) return
        latest.set(Frame(data, keyframe))
        scheduleDrain()
    }

    private fun scheduleDrain() {
        if (!draining.compareAndSet(false, true)) return
        executor.execute {
            try {
                while (true) {
                    val frame = latest.getAndSet(null) ?: break
                    try {
                        render(frame)
                    } catch (e: Exception) {
                        onError()
                    }
                }
            } finally {
                draining.set(false)
                if (latest.get() != null) scheduleDrain()
            }
        }
    }

    private fun render(frame: Frame) {
        if (released) return
        when (kind) {
            Codec.H264 -> decodeH264(frame)
            Codec.JPEG -> drawJpeg(frame.data)
            null -> Unit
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

    private fun decodeH264(frame: Frame) {
        val decoder = mediaCodec ?: run {
            startH264()
            return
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
        val info = MediaCodec.BufferInfo()
        while (true) {
            when (val outputIndex = decoder.dequeueOutputBuffer(info, 0)) {
                MediaCodec.INFO_TRY_AGAIN_LATER -> break
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                else -> if (outputIndex >= 0) decoder.releaseOutputBuffer(outputIndex, true)
            }
        }
    }

    private fun drawJpeg(data: ByteArray) {
        val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size)
            ?: throw IllegalStateException("quadro JPEG inválido")
        try {
            val holder = surfaceView.holder
            val canvas = holder.lockCanvas() ?: return
            try {
                // A superfície já tem a proporção do quadro; desenhar nela inteira mantém a escala.
                canvas.drawBitmap(bitmap, null, Rect(0, 0, canvas.width, canvas.height), null)
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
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
