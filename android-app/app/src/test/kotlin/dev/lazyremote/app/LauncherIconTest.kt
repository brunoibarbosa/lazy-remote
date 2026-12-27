package dev.lazyremote.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/** Draws the layers of the icon that the app gives to Android, as a launcher does. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LauncherIconTest {
    private val app = RuntimeEnvironment.getApplication()

    private val icon get() = app.getDrawable(app.applicationInfo.icon) as AdaptiveIconDrawable

    @Test
    fun `SPEC-013 AC-1 - the layer for one color has the same drawing as the colored one`() {
        assertNotNull(icon.background)
        val drawing = pixels(icon.foreground).map(Color::alpha)
        assertTrue(drawing.any { it > 0 })
        assertArrayEquals(drawing.toIntArray(), pixels(icon.monochrome!!).map(Color::alpha).toIntArray())
    }

    @Test
    fun `SPEC-013 AC-2 - the whole drawing is inside the circle that no launcher cuts`() {
        val pixels = pixels(icon.foreground)
        val farthest = pixels.indices.filter { Color.alpha(pixels[it]) > 0 }.maxOf {
            hypot(it % SIDE + 0.5 - MIDDLE, it / SIDE + 0.5 - MIDDLE) / SCALE
        }
        assertTrue("$farthest dp from the center", farthest <= 33)
    }

    @Test
    fun `SPEC-013 AC-3 - the colors are the same in the light and dark themes of the phone`() {
        for (theme in listOf("notnight", "night")) {
            RuntimeEnvironment.setQualifiers("+$theme")
            assertEquals(BACKGROUND, (icon.background as ColorDrawable).color)
            val pixels = pixels(icon.foreground)
            // The pixels on the edges are partly transparent.
            assertEquals(setOf(ARMCHAIR, POINTER), pixels.filter { Color.alpha(it) == 255 }.toSet())
            assertEquals(POINTER, pixels.at(53, 40))
            // The seat, where each foot is drawn over it.
            assertEquals(ARMCHAIR, pixels.at(47, 67))
            assertEquals(ARMCHAIR, pixels.at(71, 68))
        }
    }

    @Test
    fun `SPEC-013 AC-4 - the pointer is at least 3 dp away from the armchair`() {
        val pixels = pixels(icon.foreground)
        val armchair = pixels.edgeOf(ARMCHAIR)
        val nearest = pixels.edgeOf(POINTER).minOf { pointer -> armchair.minOf { gap(it, pointer) } }
        assertTrue("$nearest dp", nearest >= 3)
    }

    /** The colors of a layer, line by line, with [SCALE] pixels for each dp. */
    private fun pixels(layer: Drawable): IntArray {
        val bitmap = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        layer.setBounds(0, 0, SIDE, SIDE)
        layer.draw(Canvas(bitmap))
        return IntArray(SIDE * SIDE).also { bitmap.getPixels(it, 0, SIDE, 0, 0, SIDE, SIDE) }
    }

    /** The color at a place given in dp. */
    private fun IntArray.at(x: Int, y: Int): Int = this[y * SCALE * SIDE + x * SCALE]

    /** The pixels of a shape that have an empty one beside, above or below them, even if they are partly transparent. */
    private fun IntArray.edgeOf(shape: Int): List<Int> = indices.filter { place ->
        Color.alpha(this[place]) > 0 && shapeOf(this[place]) == shape &&
            listOf(place - 1, place + 1, place - SIDE, place + SIDE).any { Color.alpha(getOrElse(it) { 0 }) == 0 }
    }

    /** Almost transparent pixels lose part of their color, but the red of the two shapes is far apart. */
    private fun shapeOf(color: Int): Int = if (Color.red(color) < 160) ARMCHAIR else POINTER

    /** In dp, the empty space between two pixels. */
    private fun gap(from: Int, to: Int): Double =
        hypot(pixelsBetween(from % SIDE, to % SIDE), pixelsBetween(from / SIDE, to / SIDE)) / SCALE

    private fun pixelsBetween(from: Int, to: Int): Double = maxOf(abs(from - to) - 1, 0).toDouble()

    private companion object {
        const val SCALE = 10
        const val SIDE = 108 * SCALE
        const val MIDDLE = SIDE / 2.0

        val BACKGROUND = Color.parseColor("#242A2E")
        val ARMCHAIR = Color.parseColor("#5FD3B2")
        val POINTER = Color.parseColor("#E9EDEF")
    }
}
