package dev.lazyremote.app.video

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.SurfaceView
import dev.lazyremote.client.Drawing
import dev.lazyremote.client.H264
import dev.lazyremote.client.H264ParameterSets
import dev.lazyremote.client.Shown
import dev.lazyremote.client.VideoSink
import dev.lazyremote.protocol.Codec
import dev.lazyremote.protocol.StreamConfig
import dev.lazyremote.protocol.VideoFrame
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

/**
 * Decodes the host's video and draws it on the [SurfaceView]: H.264 with `MediaCodec`, straight to the surface; JPEG
 * decoded and drawn on the canvas.
 *
 * The surface is a separate layer that ignores the clipping of its parents, so it never leaves the area of the video.
 * In JPEG it covers the area, and the zoom and the position go to what is drawn on it; in H.264 it has the size of the
 * image, and `MediaCodec` always draws the whole frame.
 *
 * `VideoOutput` decides when each function runs, always on the video thread.
 */
class VideoDecoder(
    private val surfaceView: SurfaceView,
    private val onTiming: (captureUs: Long, decodedUs: Long, displayedUs: Long) -> Unit = { _, _, _ -> },
) : VideoSink {
    /** Smooths the resized image: without it, small text loses strokes. */
    private val smoothing = Paint(Paint.FILTER_BITMAP_FLAG)

    // Instante em que o quadro de um PTS foi liberado ao renderizador (H.264), para o
    // callback de exibição separar decodificação de exibição na medição.
    private val releasedAt = ConcurrentHashMap<Long, Long>()

    private var codec = Codec.JPEG
    private var frameW = 0
    private var frameH = 0
    private var mediaCodec: MediaCodec? = null

    // SPS/PPS do fluxo H.264: o MediaCodec exige-os no formato (csd-0/csd-1).
    private var csd: H264ParameterSets? = null

    // Alguns decodificadores de hardware recusam fluxos válidos; depois de uma
    // falha o de software é tentado no próximo quadro-chave.
    private var softwareDecoder = false
    private var emptyInputTries = 0

    override fun open(config: StreamConfig) {
        codec = config.codec
        frameW = config.frameW
        frameH = config.frameH
        // H.264 só inicia no primeiro quadro-chave: o MediaCodec exige SPS/PPS
        // na configuração, e eles vêm dentro do próprio fluxo (decodeH264).
    }

    override fun show(frame: VideoFrame, drawing: Drawing?): Shown = when (codec) {
        Codec.JPEG -> showJpeg(frame, drawing) { decodedUs ->
            onTiming(frame.captureUs, decodedUs, System.nanoTime() / 1_000)
        }
        Codec.H264 -> try {
            decodeH264(frame)
        } catch (e: MediaCodec.CodecException) {
            Log.e(
                TAG,
                "CodecException code=${e.errorCode} recoverable=${e.isRecoverable} transient=${e.isTransient} " +
                    "info=${e.diagnosticInfo}",
                e,
            )
            startOverInSoftware()
        } catch (e: Exception) {
            Log.e(TAG, "decode failed", e)
            startOverInSoftware()
        }
    }

    override fun showAgain(frame: VideoFrame, drawing: Drawing?): Shown = showJpeg(frame, drawing) {}

    override fun close() = releaseCodec()

    // ---------------------------------------------------------------- JPEG

    private fun showJpeg(frame: VideoFrame, drawing: Drawing?, onDrawn: (decodedUs: Long) -> Unit): Shown {
        val bitmap = BitmapFactory.decodeByteArray(frame.data, 0, frame.data.size)
        if (bitmap == null) {
            Log.w(TAG, "invalid JPEG frame")
            return Shown.FAILED
        }
        val decodedUs = System.nanoTime() / 1_000
        try {
            val holder = surfaceView.holder
            // `lockCanvas` returns null while the surface is not ready for drawing.
            val canvas = holder.lockCanvas() ?: return Shown.REFUSED
            try {
                draw(bitmap, canvas, drawing)
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
            onDrawn(decodedUs)
            return Shown.YES
        } catch (e: Exception) {
            Log.w(TAG, "the image was not drawn", e)
            return if (surfaceView.holder.surface.isValid) Shown.FAILED else Shown.REFUSED
        } finally {
            bitmap.recycle()
        }
    }

    /** Draws the visible part of the image in its place, and black around it: the canvas brings an older image. */
    private fun draw(bitmap: Bitmap, canvas: Canvas, drawing: Drawing?) {
        val whole = RectF(0f, 0f, canvas.width.toFloat(), canvas.height.toFloat())
        val part = drawing?.run { Rect(left, top, right, bottom) } ?: Rect(0, 0, bitmap.width, bitmap.height)
        val target = drawing?.target?.run { RectF(x, y, right, bottom) } ?: whole
        if (!target.contains(whole)) canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(bitmap, part, target, smoothing)
    }

    // ---------------------------------------------------------------- H.264

    /** Waits for the next keyframe with a clean decoder, this time in software. */
    private fun startOverInSoftware(): Shown {
        softwareDecoder = true
        releaseCodec()
        return Shown.FAILED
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
        // Known from here on, so that a failure below releases it too.
        mediaCodec = decoder
        // configure() runs only after surfaceCreated; log it so a bad surface is visible.
        Log.d(TAG, "surface valid=${surfaceView.holder.surface.isValid}")
        decoder.configure(format, surfaceView.holder.surface, null, 0)
        // O PTS enfileirado é o capture_us do host, então o callback de exibição
        // devolve o mesmo identificador do quadro para a medição de latência.
        decoder.setOnFrameRenderedListener({ _, presentationTimeUs, nanoTime ->
            val displayedUs = nanoTime / 1_000
            val decodedUs = releasedAt.remove(presentationTimeUs) ?: displayedUs
            onTiming(presentationTimeUs, decodedUs, displayedUs)
        }, Handler(Looper.getMainLooper()))
        decoder.start()
        Log.i(TAG, "H.264 ${decoder.name} ${frameW}x${frameH} sps=${params.sps.size} pps=${params.pps.size}")
    }

    private fun decodeH264(frame: VideoFrame): Shown {
        var decoder = mediaCodec
        if (decoder == null) {
            // Primeiro quadro-chave: guarda SPS/PPS e inicia o codec com eles.
            csd = H264.parameterSets(frame.data) ?: csd
            startH264()
            decoder = mediaCodec ?: return Shown.NOT_YET
        }
        // SPS/PPS já foram para csd-0/csd-1: reenviá-los em banda faz alguns
        // decodificadores (Qualcomm) recusarem o fluxo.
        val payload = if (csd != null) H264.withoutParameterSets(frame.data) else frame.data
        // Um quadro só com parâmetros fica vazio depois da remoção, e o MediaCodec não
        // aceita um buffer de tamanho zero como se fosse um quadro.
        if (payload.isEmpty()) return Shown.NOT_YET
        val inputIndex = decoder.dequeueInputBuffer(10_000)
        if (inputIndex < 0) {
            emptyInputTries++
            if (emptyInputTries < 100) return Shown.NOT_YET
            // O decodificador não devolve buffers: troca para o de software no
            // próximo quadro-chave em vez de ficar preso em um codec quebrado.
            emptyInputTries = 0
            return startOverInSoftware()
        }
        emptyInputTries = 0
        val buffer = decoder.getInputBuffer(inputIndex)
        if (buffer == null || payload.size > buffer.capacity()) {
            // O quadro não cabe no buffer de entrada: descarta em vez de estourar o codec.
            Log.w(TAG, "frame ${payload.size} > buffer ${buffer?.capacity()}")
            decoder.queueInputBuffer(inputIndex, 0, 0, frame.captureUs, 0)
            return Shown.NOT_YET
        }
        buffer.clear()
        buffer.put(payload)
        decoder.queueInputBuffer(inputIndex, 0, payload.size, frame.captureUs, 0)

        var shown = Shown.NOT_YET
        val info = MediaCodec.BufferInfo()
        while (true) {
            when (val outputIndex = decoder.dequeueOutputBuffer(info, 0)) {
                MediaCodec.INFO_TRY_AGAIN_LATER -> break
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                else -> if (outputIndex >= 0) {
                    // Stored before releasing: the render callback may run immediately.
                    releasedAt[info.presentationTimeUs] = System.nanoTime() / 1_000
                    decoder.releaseOutputBuffer(outputIndex, true)
                    shown = Shown.YES
                }
            }
        }
        return shown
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

    private fun releaseCodec() {
        mediaCodec?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        mediaCodec = null
        csd = null
        releasedAt.clear()
    }

    private companion object {
        const val TAG = "LazyRemoteVideo"
    }
}
