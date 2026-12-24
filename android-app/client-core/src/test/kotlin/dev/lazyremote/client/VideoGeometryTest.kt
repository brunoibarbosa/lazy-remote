package dev.lazyremote.client

import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

private const val FRAME_W = 1920
private const val FRAME_H = 1080

/** An upright phone, with the video in the middle and neutral bars above and below. */
private val UPRIGHT = VideoPlace(Rect(0f, 0f, 1080f, 2000f))

/** The video between the sides of a phone on its side. */
private val SIDEWAYS = VideoPlace(Rect(220f, 0f, 1960f, 1080f))

private fun geometry(place: VideoPlace = UPRIGHT, frameW: Int = FRAME_W, frameH: Int = FRAME_H) =
    VideoGeometry(place, frameW, frameH)

/** The view of [zoom] around a pixel of the frame, or as close to it as the edges allow. */
private fun VideoGeometry.at(zoom: Float, x: Float, y: Float) = copy(zoom = zoom, centreX = x, centreY = y).panned(0f, 0f)

private fun assertPoint(x: Float, y: Float, actual: FramePoint?, tolerance: Float = 0.02f) {
    assertNotNull(actual)
    assertTrue(abs(x - actual.x) <= tolerance && abs(y - actual.y) <= tolerance, "expected ($x, $y), was $actual")
}

/** No empty strip next to an edge of an axis where the image is larger than the area. */
private fun VideoGeometry.assertFull() {
    if (image.w > area.w) assertTrue(image.x <= area.x + 0.01f && image.right >= area.right - 0.01f, "$this")
    if (image.h > area.h) assertTrue(image.y <= area.y + 0.01f && image.bottom >= area.bottom - 0.01f, "$this")
}

class VideoGeometryTest {

    @Test
    fun `at 100 percent the whole image is in the middle, in its proportion - SPEC-003 AC-7`() {
        assertEquals(Rect(0f, 696.25f, 1080f, 607.5f), geometry().image)
        assertEquals(Rect(240f, 0f, 1920f, 1080f), geometry(SIDEWAYS).image)
        assertEquals(geometry().image, geometry().visible)
        assertFalse(geometry().isCut)
    }

    @Test
    fun `a touch gives the pixel under it, with less than one pixel of error - SPEC-004 AC-3`() {
        for (place in listOf(UPRIGHT, SIDEWAYS)) {
            val view = geometry(place)
            assertPoint(960f, 540f, view.toFrame(view.image.middleX, view.image.middleY))
            assertPoint(0f, 0f, view.toFrame(view.image.x, view.image.y))
            assertPoint(1919.99f, 1079.99f, view.toFrame(view.image.right - 0.01f, view.image.bottom - 0.01f))
            for (x in 0 until FRAME_W step 7) {
                val shown = assertNotNull(view.toScreen(FramePoint(x + 0.5f, 100.5f)))
                assertEquals(x, view.toFrame(shown.x, shown.y)?.x?.toInt())
            }
        }
    }

    @Test
    fun `one pixel of the finger is less than 5 pixels of the computer - SPEC-004 AC-3`() {
        val view = geometry()
        val step = view.toFrame(501f, 1000f)!!.x - view.toFrame(500f, 1000f)!!.x

        assertTrue(step in 0f..5f, "$step")
    }

    @Test
    fun `outside the image there is nothing to touch - SPEC-004 AC-4`() {
        val view = geometry()
        assertNull(view.toFrame(540f, 600f))
        assertNull(view.toFrame(540f, 1304f))
        assertNull(view.toFrame(-1f, 1000f))

        val enlarged = view.zoomed(2f, FramePoint(960f, 540f))
        assertNull(enlarged.toFrame(5f, 5f))
        assertNull(geometry(VideoPlace(Rect(0f, 0f, 0f, 0f))).toFrame(0f, 0f))
    }

    @Test
    fun `beyond the visible part the closest pixel of it counts - SPEC-007 AC-5`() {
        val view = geometry(SIDEWAYS)
        assertPoint(0f, 540f, view.nearest(100f, 540f))
        assertPoint(1919.99f, 1079.99f, view.nearest(5_000f, 5_000f))

        // At 2x around the middle it shows the pixels from 470 to 1450 and from 270 to 810.
        val enlarged = view.zoomed(2f, FramePoint(960f, 540f))
        assertEquals(470, enlarged.nearest(0f, 540f).x.toInt())
        assertEquals(1449, enlarged.nearest(5_000f, 540f).x.toInt())
        assertEquals(809, enlarged.nearest(1_000f, 5_000f).y.toInt())
    }

    @Test
    fun `the pinch keeps the pixel between the fingers in its place, from 1x to 4x - SPEC-004 AC-5 SPEC-003 AC-21`() {
        var view = geometry()
        val focus = view.toFrame(700f, 1100f)!!
        for (factor in listOf(1.2f, 1.3f, 1.1f, 1.4f)) {
            view = view.zoomed(factor, focus)
            val shown = assertNotNull(view.toScreen(focus))
            assertEquals(700f, shown.x, 0.1f)
            // The bars above and below are covered first, so vertically it only settles after that.
            if (view.image.h > view.area.h) assertEquals(1100f, shown.y, 0.1f)
        }
        assertEquals(VideoGeometry.MAX_ZOOM, view.zoomed(10f, focus).zoom)
        assertEquals(1f, view.zoomed(0.01f, focus).zoom)
        assertEquals(geometry().image, view.zoomed(0.01f, focus).image)
        assertEquals(view, view.zoomed(0f, focus))
        assertEquals(view, view.zoomed(Float.NaN, focus))
    }

    @Test
    fun `small steps of the pinch never make the size go the other way`() {
        val focus = FramePoint(960f, 540f)
        var view = geometry()
        repeat(10) {
            val next = view.zoomed(1.1f, focus)
            assertTrue(next.scale >= view.scale)
            view = next
        }
        repeat(20) {
            val next = view.zoomed(0.9f, focus)
            assertTrue(next.scale <= view.scale)
            view = next
        }
        assertEquals(geometry().image, view.image)
    }

    @Test
    fun `the enlarged image grows over the bars and stays centred on the other axis - SPEC-009 AC-21`() {
        // 2000 px of height for an image of 607.5 px: at 2x it still doesn't fill it.
        val twice = geometry().zoomed(2f, FramePoint(0f, 0f))
        assertEquals(Rect(0f, 392.5f, 2160f, 1215f), twice.image)
        assertEquals(Rect(0f, 392.5f, 1080f, 1215f), twice.visible)
        twice.assertFull()

        val four = geometry().zoomed(4f, FramePoint(0f, 0f))
        assertEquals(Rect(0f, 0f, 1080f, 2000f), four.visible)
        assertEquals(Rect(0f, 0f, 4320f, 2430f), four.image)
    }

    @Test
    fun `nothing beyond the frame ever shows - SPEC-003 AC-7 SPEC-004 AC-5`() {
        val views = listOf(
            geometry().at(2f, 0f, 0f),
            geometry().at(3f, 1e9f, 1e9f),
            geometry(SIDEWAYS).at(4f, 1e9f, -1e9f),
            geometry(SIDEWAYS).at(2f, 960f, 540f).panned(-5_000f, 5_000f),
            geometry().at(4f, 100f, 100f).movedTo(SIDEWAYS),
            geometry(SIDEWAYS).at(4f, 1_900f, 1_000f).movedTo(UPRIGHT),
        )
        for (view in views) {
            view.assertFull()
            // Going further in the same direction changes nothing.
            assertEquals(view.image, view.panned(0f, 0f).image)
        }
    }

    @Test
    fun `the image goes with the fingers - SPEC-004 AC-14`() {
        val view = geometry(SIDEWAYS).at(2f, 960f, 540f)
        val moved = view.panned(-100f / view.scale, 30f / view.scale)

        assertEquals(view.image.x + 100f, moved.image.x, 0.01f)
        assertEquals(view.image.y - 30f, moved.image.y, 0.01f)
    }

    @Test
    fun `turning the phone keeps the zoom and the middle of the view - SPEC-003 AC-23`() {
        val view = geometry(SIDEWAYS).at(2f, 1_100f, 600f)
        val turned = view.movedTo(UPRIGHT)

        assertEquals(2f, turned.zoom)
        assertEquals(1_100f, turned.viewX, 0.01f)
        turned.assertFull()
        assertEquals(view.viewX, turned.movedTo(SIDEWAYS).viewX, 0.01f)
    }

    @Test
    fun `the view moves only when the cursor enters the margin of 10 percent - SPEC-004 AC-6`() {
        // An area with the shape of the frame: at 2x it shows 960 x 540 pixels, so the margins are 96 and 54 wide.
        val view = geometry(VideoPlace(Rect(0f, 0f, 960f, 540f))).at(2f, 960f, 540f)
        for ((x, y) in listOf(577f to 540f, 1343f to 540f, 960f to 325f, 960f to 755f)) {
            assertEquals(view, view.following(FramePoint(x, y)), "$x, $y")
        }
        assertEquals(959f, view.following(FramePoint(575f, 540f)).viewX, 0.01f)
        assertEquals(961f, view.following(FramePoint(1345f, 540f)).viewX, 0.01f)
        assertEquals(539f, view.following(FramePoint(960f, 323f)).viewY, 0.01f)
        assertEquals(541f, view.following(FramePoint(960f, 757f)).viewY, 0.01f)
    }

    @Test
    fun `the cursor is always in view, up to the edge of the frame - SPEC-004 AC-6 SPEC-003 AC-21`() {
        for (place in listOf(UPRIGHT, SIDEWAYS)) {
            var view = geometry(place).at(2f, 480f, 270f)
            for (x in 400..1919 step 17) {
                val cursor = FramePoint(x + 0.5f, 270.5f)
                view = view.following(cursor)
                assertNotNull(view.toScreen(cursor), "$x")
                view.assertFull()
            }
            assertEquals(view.area.right, view.image.right, 0.5f)
        }
        assertEquals(geometry(), geometry().following(FramePoint(1_900f, 1_000f)))
    }

    @Test
    fun `a cursor in the hidden part isn't on the screen`() {
        assertNull(geometry(SIDEWAYS).at(2f, 1_440f, 540f).toScreen(FramePoint(100f, 540f)))
    }

    @Test
    fun `with the keyboard open the image keeps its size and a part of it shows - SPEC-009 AC-13`() {
        val whole = geometry(SIDEWAYS)
        // The sides leave and the keyboard takes the lower part.
        val typing = VideoPlace(Rect(0f, 0f, 2400f, 400f), fitW = 1960f, fitH = 1080f)
        val cut = whole.movedTo(typing)

        assertEquals(whole.scale, cut.scale)
        assertEquals(1f, cut.zoom)
        assertTrue(cut.isCut && cut.moreAbove && cut.moreBelow)
        assertFalse(cut.moreLeft || cut.moreRight)
        assertEquals(540f, cut.viewY, 0.01f)
        assertEquals(1200f, cut.image.middleX, 0.01f)

        val field = FramePoint(700f, 1_000f)
        assertNotNull(cut.following(field).toScreen(field))
        assertEquals(whole.image, cut.following(field).movedTo(SIDEWAYS).image)

        // A larger zoom is the same with and without the keyboard.
        val enlarged = whole.at(2f, 960f, 540f).movedTo(typing)
        assertEquals(2f, enlarged.zoom)
        assertEquals(2f * whole.scale, enlarged.scale)
    }

    @Test
    fun `an image that can't be resized is always whole - SPEC-009 AC-13`() {
        val typing = VideoPlace(Rect(0f, 0f, 2400f, 400f), fitW = 1960f, fitH = 1080f)
        val view = VideoGeometry(typing, FRAME_W, FRAME_H, resizable = false)

        assertEquals(400f, view.image.h, 0.01f)
        assertFalse(view.isCut)
        assertEquals(view, view.zoomed(2f, FramePoint(0f, 0f)))
    }

    @Test
    fun `the image goes to the wanted middle while there is room for it - SPEC-008 AC-4`() {
        // A cutout takes the first 90 px of a screen of 2400 px. The image is centred on the screen.
        val area = Rect(90f, 0f, 2310f, 1080f)
        assertEquals(240f, geometry(VideoPlace(area, middleX = 1200f)).image.x)
        // A wider image would go under the cutout, so it moves.
        assertEquals(90f, geometry(VideoPlace(area, middleX = 1200f), frameW = 4000, frameH = 1870).image.x)
    }

    @Test
    fun `what is drawn is what shows, and never leaves the area - SPEC-009 AC-21`() {
        val whole = assertNotNull(geometry().drawing())
        assertEquals(Drawing(0, 0, FRAME_W, FRAME_H, Rect(0f, 696.25f, 1080f, 607.5f)), whole)

        for (view in listOf(geometry(SIDEWAYS), geometry(SIDEWAYS).at(1.7f, 700f, 500f), geometry().at(3f, 300f, 900f))) {
            val drawing = assertNotNull(view.drawing())
            // Both corners are in the same place for the drawing and for the touches.
            val left = view.area.x + drawing.target.x
            val top = view.area.y + drawing.target.y
            assertEquals(view.image.x + drawing.left * view.scale, left, 0.01f)
            assertEquals(view.image.y + drawing.top * view.scale, top, 0.01f)
            assertEquals(view.image.x + drawing.right * view.scale, left + drawing.target.w, 0.05f)
            // Everything that shows is drawn, with less than one pixel of the frame to spare.
            assertTrue(left <= view.visible.x + 0.01f && left > view.visible.x - view.scale - 0.01f)
            assertTrue(top + drawing.target.h >= view.visible.bottom - 0.01f)
        }
        assertNull(geometry(frameW = 0, frameH = 0).drawing())
    }

    @Test
    fun `a frame with several monitors converts like any other - SPEC-004 AC-17`() {
        val view = geometry(frameW = 1920, frameH = 540).zoomed(2f, FramePoint(960f, 270f))

        assertPoint(960f, 270f, view.toFrame(view.area.middleX, view.area.middleY))
    }
}
