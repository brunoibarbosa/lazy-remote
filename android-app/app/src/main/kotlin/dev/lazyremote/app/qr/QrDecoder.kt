package dev.lazyremote.app.qr

import com.google.zxing.Binarizer
import com.google.zxing.BinaryBitmap
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/** The part of a camera frame to read, in pixels. */
internal data class Crop(val left: Int, val top: Int, val width: Int, val height: Int)

/**
 * What is tried on each frame, in this order, until one reads: RES-009 measured them. The smaller images take out noise
 * and the thin gaps between the lines of a terminal; the inverted ones read a light code on a dark background.
 */
internal val ATTEMPTS: List<(LuminanceSource) -> Binarizer> = listOf(
    { HybridBinarizer(it) },
    { GlobalHistogramBinarizer(shrunk(it, 2)) },
    { HybridBinarizer(it.invert()) },
    { GlobalHistogramBinarizer(it) },
    { HybridBinarizer(shrunk(it, 3)) },
    { GlobalHistogramBinarizer(it.invert()) },
)

/**
 * The text of the QR code in the luminance (Y) plane of a camera frame, or null. Each row of [luma] starts [rowStride]
 * bytes after the one before, which can be more than [width], and the last one can end at [width]. A frame that makes
 * no sense reads as one without a code. All of it happens on the phone (SPEC-002 AC-26).
 */
internal fun decodeQr(luma: ByteArray, rowStride: Int, width: Int, height: Int, crop: Crop): String? {
    // ZXing only knows the length of the rows, and not how much of each is image. The rest it checks by itself.
    if (crop.left + crop.width > width || rowStride < width) return null
    if ((height - 1L) * rowStride + width > luma.size) return null
    return ATTEMPTS.firstNotNullOfOrNull { attempt ->
        try {
            val image =
                PlanarYUVLuminanceSource(luma, rowStride, height, crop.left, crop.top, crop.width, crop.height, false)
            QRCodeReader().decode(BinaryBitmap(attempt(image))).text
        } catch (e: Exception) {
            // Nothing read, or a frame that the library cannot take: neither is a reason to stop reading.
            null
        }
    }
}

/** The image at 1/[factor] of its size, each pixel the average of a square. */
private fun shrunk(source: LuminanceSource, factor: Int): LuminanceSource {
    val pixels = source.matrix
    val stride = source.width
    val width = source.width / factor
    val height = source.height / factor
    val small = ByteArray(width * height) { index ->
        val left = index % width * factor
        val top = index / width * factor
        var sum = 0
        for (y in top until top + factor) {
            for (x in left until left + factor) sum += pixels[y * stride + x].toInt() and 0xFF
        }
        (sum / (factor * factor)).toByte()
    }
    return PlanarYUVLuminanceSource(small, width, height, 0, 0, width, height, false)
}
