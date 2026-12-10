package dev.lazyremote.app.video

import android.graphics.BitmapFactory
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaFormat
import android.view.SurfaceView
import dev.lazyremote.protocol.Codec

/**
 * Decodifica o vídeo do host e desenha no SurfaceView (ADR-0006): H.264 pelo
 * MediaCodec direto na superfície; JPEG decodificado e desenhado no canvas.
 * Sempre descarta quadros antigos a favor do mais recente.
 */
class VideoDecoder(private val surfaceView: SurfaceView) {
    private var codec: MediaCodec? = null
    private var kind: Codec? = null
    private var width = 0
    private var height = 0

    fun configure(codec: Codec, frameW: Int, frameH: Int) {
        release()
        kind = codec
        width = frameW
        height = frameH
        if (codec == Codec.H264) {
            val decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, frameW, frameH)
            format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            decoder.configure(format, surfaceView.holder.surface, null, 0)
            decoder.start()
            codec = decoder
        }
    }

    fun decode(data: ByteArray, keyframe: Boolean) {
        when (kind) {
            Codec.H264 -> decodeH264(data)
            Codec.JPEG -> drawJpeg(data)
            null -> Unit
        }
    }

    private fun decodeH264(data: ByteArray) {
        val decoder = codec ?: return
        val inputIndex = decoder.dequeueInputBuffer(0)
        if (inputIndex >= 0) {
            val buffer = decoder.getInputBuffer(inputIndex) ?: return
            buffer.clear()
            buffer.put(data)
            decoder.queueInputBuffer(inputIndex, 0, data.size, System.nanoTime() / 1000, 0)
        }
        val info = MediaCodec.BufferInfo()
        while (true) {
            val outputIndex = decoder.dequeueOutputBuffer(info, 0)
            if (outputIndex < 0) break
            decoder.releaseOutputBuffer(outputIndex, true)
        }
    }

    private fun drawJpeg(data: ByteArray) {
        val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size) ?: return
        val holder = surfaceView.holder
        val canvas = holder.lockCanvas() ?: return
        try {
            canvas.drawBitmap(bitmap, null, destination(), null)
        } finally {
            holder.unlockCanvasAndPost(canvas)
        }
    }

    private fun destination(): Rect {
        val viewW = surfaceView.width
        val viewH = surfaceView.height
        if (width <= 0 || height <= 0) return Rect(0, 0, viewW, viewH)
        val scale = minOf(viewW.toFloat() / width, viewH.toFloat() / height)
        val w = (width * scale).toInt()
        val h = (height * scale).toInt()
        val left = (viewW - w) / 2
        val top = (viewH - h) / 2
        return Rect(left, top, left + w, top + h)
    }

    fun release() {
        codec?.let {
            runCatching { it.stop() }
            it.release()
        }
        codec = null
        kind = null
    }
}
