package dev.lazyremote.app.qr

import com.google.zxing.InvertedLuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

/**
 * SPEC-002, QR code reader (AC-26): what the app reads from the Y plane of a camera frame, on the phone alone. The
 * frames are drawn here as the terminal of the computer shows the code: black on white, with the Windows colors.
 */
class QrDecoderTest {
    /** The order measured in RES-009: the small images and the inverted ones read what the whole image misses. */
    @Test
    fun `SPEC-002 AC-26 - tries six versions of the image, in order`() {
        val image = PlanarYUVLuminanceSource(ByteArray(60 * 60), 60, 60, 0, 0, 60, 60, false)

        val tried = ATTEMPTS.map { attempt ->
            val binarizer = attempt(image)
            val inverted = if (binarizer.luminanceSource is InvertedLuminanceSource) " inverted" else ""
            "${binarizer.javaClass.simpleName} ${binarizer.width}$inverted"
        }

        assertEquals(
            listOf(
                "HybridBinarizer 60",
                "GlobalHistogramBinarizer 30",
                "HybridBinarizer 60 inverted",
                "GlobalHistogramBinarizer 60",
                "HybridBinarizer 20",
                "GlobalHistogramBinarizer 60 inverted",
            ),
            tried,
        )
    }

    @Test
    fun `SPEC-002 AC-26 - a smaller image has the average of each square of pixels`() {
        // Two squares of 2x2: one of 10, 20, 30 and 40, and one of two light and two black pixels.
        val pixels = byteArrayOf(10, 20, 250.toByte(), 250.toByte(), 30, 40, 0, 0)
        val image = PlanarYUVLuminanceSource(pixels, 4, 2, 0, 0, 4, 2, false)

        assertArrayEquals(byteArrayOf(25, 125), ATTEMPTS[1](image).luminanceSource.matrix)
    }

    @Test
    fun `SPEC-002 AC-26 - reads both formats of the code, straight`() {
        for (text in TEXTS) assertEquals(text, terminal(text).read())
    }

    @Test
    fun `SPEC-002 AC-26 - reads the code with the phone lying down or upside down`() {
        for (text in TEXTS) {
            val turned = terminal(text).turned()
            assertEquals(text, turned.read())
            assertEquals(text, turned.turned().read())
        }
    }

    @Test
    fun `SPEC-002 AC-26 - reads a light code on a dark background`() {
        for (text in TEXTS) assertEquals(text, terminal(text).inverted().read())
    }

    @Test
    fun `SPEC-002 AC-26 - reads rows longer than the image, with a short last one`() {
        for (text in TEXTS) assertEquals(text, terminal(text).padded(64).read())
    }

    @Test
    fun `SPEC-002 AC-26 - reads through the gaps of one pixel that a terminal leaves between lines`() {
        for (text in TEXTS) {
            for (gap in Gap.entries) assertEquals("$gap", text, terminal(text, gap = gap).read())
        }
    }

    @Test
    fun `SPEC-002 AC-26 - reads only inside the crop`() {
        val text = TEXTS.first()
        val frame = terminal(text)

        assertEquals(text, frame.read(Crop(200, 100, 260, 280)))
        assertNull(frame.read(Crop(0, 0, 220, HEIGHT)))
    }

    @Test
    fun `SPEC-002 AC-26 - a frame without a code reads as nothing`() {
        val random = Random(2)
        // Lines of text: cells of 8x16 pixels, each with a few light dots.
        val page = ByteArray(WIDTH * HEIGHT) { if (random.nextInt(5) == 0) LIGHT else DARK }
        for (y in 0 until HEIGHT) if (y % 16 > 11) page.fill(DARK, y * WIDTH, (y + 1) * WIDTH)

        assertNull(Frame(WIDTH, HEIGHT, page).read())
        assertNull(Frame(WIDTH, HEIGHT, ByteArray(WIDTH * HEIGHT) { LIGHT }).read())
    }

    @Test
    fun `SPEC-002 AC-26 - random bytes of any size read as nothing`() {
        val random = Random(3)
        for ((width, height) in listOf(1280 to 720, 640 to 480, 41 to 39, 40 to 40, 3 to 5, 2 to 2, 1 to 1)) {
            assertNull("${width}x$height", Frame(width, height, random.nextBytes(width * height)).read())
        }
    }

    @Test
    fun `SPEC-002 AC-26 - a frame whose sizes do not match its bytes reads as nothing instead of failing`() {
        val frame = terminal(TEXTS.first())
        for (crop in listOf(
            Crop(0, 0, 0, 0),
            Crop(0, 0, WIDTH, HEIGHT + 1),
            Crop(-10, 0, 300, 300),
            Crop(0, -10, 300, 300),
            Crop(0, 0, -1, -1),
            // The whole code would be in this one: what comes before a row is the end of the row above.
            Crop(-10, 10, 500, 400),
        )) {
            assertNull("$crop", frame.read(crop))
        }
        val all = Crop(0, 0, WIDTH, HEIGHT)
        assertNull(decodeQr(frame.luma, WIDTH / 2, WIDTH, HEIGHT, all))
        // Rows too short for the image, with a crop that has the whole code.
        assertNull(decodeQr(frame.luma, WIDTH, 2 * WIDTH, HEIGHT - 1, Crop(0, 0, WIDTH, HEIGHT - 1)))
        assertNull(decodeQr(frame.luma.copyOf(frame.luma.size / 3), WIDTH, WIDTH, HEIGHT, all))
        assertNull(decodeQr(ByteArray(0), WIDTH, WIDTH, HEIGHT, all))
        assertNull(decodeQr(frame.luma, 100_000, 100_000, 100_000, Crop(0, 0, 100_000, 100_000)))
    }

    /** The padding after each row is not part of the image, even if a code could be read there. */
    @Test
    fun `SPEC-002 AC-26 - a crop that goes into the padding of the rows reads as nothing`() {
        val frame = terminal(TEXTS.first())

        assertNull(decodeQr(frame.luma, WIDTH, WIDTH / 3, HEIGHT, Crop(0, 0, WIDTH, HEIGHT)))
    }

    private companion object {
        /** The two formats of the code (SPEC-002, "Host: inicialização e exibição"). */
        val TEXTS = listOf("192.168.0.10:47321", "192.168.0.10/10.0.0.5:47321")

        const val WIDTH = 640
        const val HEIGHT = 480

        /** The black and white of Windows Terminal. */
        const val DARK: Byte = 12
        const val LIGHT = 204.toByte()

        /** The margin of the code, in modules. */
        const val QUIET = 4
    }

    /** The line of one pixel between two lines of text: of the background, or of the white inside the blocks. */
    private enum class Gap { BETWEEN_LINES, IN_BLOCKS }

    private class Frame(val width: Int, val height: Int, val luma: ByteArray, val rowStride: Int = width) {
        fun read(crop: Crop = Crop(0, 0, width, height)) = decodeQr(luma, rowStride, width, height, crop)

        /** A quarter turn clockwise. */
        fun turned(): Frame {
            val pixels = ByteArray(luma.size) { luma[(height - 1 - it % height) * width + it / height] }
            return Frame(height, width, pixels)
        }

        fun inverted() = Frame(width, height, ByteArray(luma.size) { (255 - (luma[it].toInt() and 0xFF)).toByte() })

        /** As cameras can give it: leftover bytes after each row, and none after the last. */
        fun padded(padding: Int): Frame {
            val stride = width + padding
            val bytes = Random(1).nextBytes(stride * (height - 1) + width)
            for (y in 0 until height) luma.copyInto(bytes, y * stride, y * width, (y + 1) * width)
            return Frame(width, height, bytes, stride)
        }
    }

    /** The code of [text] in a dark window, as the host draws it: two rows of modules to each line of text. */
    private fun terminal(text: String, module: Int = 6, gap: Gap? = null): Frame {
        val code = Encoder.encode(text, ErrorCorrectionLevel.M).matrix
        val side = (code.width + 2 * QUIET) * module
        val luma = ByteArray(WIDTH * HEIGHT) { DARK }
        for (y in 0 until side) {
            val edge = y % (2 * module) == 0
            for (x in 0 until side) {
                val column = x / module - QUIET
                val row = y / module - QUIET
                val black = column in 0 until code.width && row in 0 until code.height && code.get(column, row) == ON
                luma[((HEIGHT - side) / 2 + y) * WIDTH + (WIDTH - side) / 2 + x] = when {
                    edge && gap == Gap.BETWEEN_LINES -> DARK
                    edge && gap == Gap.IN_BLOCKS && black -> LIGHT
                    black -> DARK
                    else -> LIGHT
                }
            }
        }
        return Frame(WIDTH, HEIGHT, luma)
    }
}

/** A black module of the matrix of ZXing. */
private const val ON: Byte = 1
