package dev.lazyremote.client

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** A dp is a pixel. The frame shows at half its size. */
class VideoStageTest {
    private val area = Rect(80f, 0f, 960f, 540f)
    private val stage = VideoStage().apply {
        place(VideoPlace(area))
        stream(1920, 1080, resizable = true)
    }

    private fun cursor(x: Int, y: Int, atMs: Long = 0, visible: Boolean = true) =
        stage.cursorMoved(x, y, visible, atMs)

    private fun assertAt(x: Float, y: Float, at: ScreenPoint?) {
        assertNotNull(at)
        assertEquals(x, at.x, 0.6f)
        assertEquals(y, at.y, 0.6f)
    }

    /** SPEC-007 AC-9. */
    @Test
    fun `the arrow goes with the mouse at once and back to the computer's cursor 250 ms after it stops`() {
        cursor(100, 100)
        assertAt(130f, 50f, stage.arrow(0))

        stage.mouseMoved(480f, 270f, 1_000)
        assertAt(480f, 270f, stage.arrow(1_000))
        assertEquals(1_250, stage.arrowChangesAtMs(1_000))
        cursor(300, 300, atMs = 1_100)
        assertAt(480f, 270f, stage.arrow(1_249))
        assertAt(230f, 150f, stage.arrow(1_250))
        assertNull(stage.arrowChangesAtMs(1_250))

        // The next movement takes it back.
        stage.mouseMoved(481f, 270f, 5_000)
        assertAt(481f, 270f, stage.arrow(5_000))
    }

    /** SPEC-007 AC-9. */
    @Test
    fun `there is no arrow while the computer hides its cursor`() {
        cursor(100, 100, visible = false)
        assertNull(stage.arrow(0))
        stage.mouseMoved(480f, 270f, 0)
        assertNull(stage.arrow(0))
        cursor(100, 100)
        assertNotNull(stage.arrow(0))
    }

    @Test
    fun `there is no arrow before the computer or the mouse says where`() {
        assertNull(stage.arrow(0))
        stage.mouseMoved(480f, 270f, 0)
        assertAt(480f, 270f, stage.arrow(0))
    }

    /** SPEC-007 AC-9. */
    @Test
    fun `a finger that moves the cursor ends the arrow of the mouse at once`() {
        cursor(100, 100)
        stage.mouseMoved(480f, 270f, 1_000)
        stage.touchMovedCursor()
        assertAt(130f, 50f, stage.arrow(1_001))
    }

    /** SPEC-004 AC-6 and SPEC-009 AC-21. */
    @Test
    fun `the arrow and the touch agree on the pixel`() {
        stage.zoom(2.5f, FramePoint(700f, 300f))
        for (pixel in listOf(500 to 200, 700 to 300, 900 to 420)) {
            cursor(pixel.first, pixel.second)
            val at = stage.arrow(0)!!
            val touched = stage.geometry.toFrame(at.x, at.y)!!
            assertEquals(pixel, touched.x.toInt() to touched.y.toInt())
        }
    }

    /** SPEC-004 AC-9. */
    @Test
    fun `the enlarged image follows the cursor that fingers move`() {
        stage.zoom(2f, FramePoint(0f, 0f))
        val before = stage.geometry
        cursor(400, 300)
        assertEquals(before, stage.geometry)
        cursor(950, 300)
        assertTrue(stage.geometry.viewX > before.viewX)
        assertEquals(before.viewY, stage.geometry.viewY)
        val moved = stage.geometry
        cursor(1_900, 1_000, visible = false)
        assertEquals(moved, stage.geometry)
    }

    /** SPEC-004 AC-24. */
    @Test
    fun `the image waits for the finger that points at it and then follows once`() {
        stage.zoom(2f, FramePoint(0f, 0f))
        val before = stage.geometry
        stage.fingerOnImage(true)
        cursor(950, 300)
        cursor(1_500, 300)
        assertEquals(before, stage.geometry)
        stage.fingerOnImage(false)
        val followed = stage.geometry
        assertTrue(followed.viewX > before.viewX)
        stage.pan(-2_000f, 0f)
        val chosen = stage.geometry
        stage.fingerOnImage(true)
        stage.fingerOnImage(false)
        assertEquals(chosen, stage.geometry)
    }

    /** SPEC-004 AC-24. */
    @Test
    fun `the view the user chose stays when the finger leaves`() {
        stage.zoom(2f, FramePoint(0f, 0f))
        stage.fingerOnImage(true)
        cursor(1_500, 900)
        stage.pan(10f, 0f)
        val chosen = stage.geometry
        stage.fingerOnImage(false)
        assertEquals(chosen, stage.geometry)
    }

    /** SPEC-007 AC-9. */
    @Test
    fun `the image does not run under the mouse until a finger moves the cursor`() {
        stage.zoom(2f, FramePoint(0f, 0f))
        stage.mouseMoved(1_000f, 200f, 0)
        val before = stage.geometry
        cursor(950, 300)
        assertEquals(before, stage.geometry)
        stage.touchMovedCursor()
        cursor(951, 300)
        assertNotEquals(before, stage.geometry)
    }

    /** SPEC-007 AC-9. */
    @Test
    fun `next to a side with more image the pointer moves it, and the cursor goes too`() {
        stage.zoom(2f, FramePoint(960f, 540f))
        val before = stage.geometry
        val first = stage.mouseMoved(area.right - 15f, 270f, 0)!!
        assertTrue(stage.movesAtEdge)
        assertNull(stage.moveAtEdge(0))
        val next = assertNotNull(stage.moveAtEdge(20))
        // 300 pixels of the screen per second, and each one is a pixel of the frame.
        assertEquals(6f, stage.geometry.viewX - before.viewX, 0.01f)
        assertEquals(6f, next.x - first.x, 0.01f)
        assertAt(area.right - 15f, 270f, stage.arrow(20))

        // The movement counts as the mouse's.
        cursor(500, 500, atMs = 200)
        assertAt(area.right - 15f, 270f, stage.arrow(260))
    }

    /** SPEC-007 AC-9. */
    @Test
    fun `the image stops at its end, away from the side and when a finger comes`() {
        stage.zoom(2f, FramePoint(960f, 540f))
        stage.mouseMoved(area.x + 15f, 5f, 0)
        for (at in 0L..10_000L step 50) stage.moveAtEdge(at)
        assertEquals(480f, stage.geometry.viewX, 0.01f)
        assertEquals(270f, stage.geometry.viewY, 0.01f)
        assertFalse(stage.movesAtEdge)

        stage.mouseMoved(area.right - 1f, 270f, 11_000)
        assertTrue(stage.movesAtEdge)
        stage.mouseMoved(area.right - 17f, 270f, 11_010)
        assertFalse(stage.movesAtEdge)
        stage.mouseMoved(area.right - 1f, 270f, 11_020)
        stage.mouseLeft()
        assertFalse(stage.movesAtEdge)
        val still = stage.geometry
        stage.moveAtEdge(11_040)
        assertEquals(still, stage.geometry)
    }

    /** A drag can take the pointer beyond the side of the video. */
    @Test
    fun `beyond the side the image goes on`() {
        stage.zoom(2f, FramePoint(960f, 540f))
        stage.mouseMoved(area.right + 60f, 270f, 0)
        assertTrue(stage.movesAtEdge)
    }

    @Test
    fun `a pause without drawing does not throw the image away`() {
        stage.zoom(4f, FramePoint(0f, 0f))
        stage.mouseMoved(area.right - 1f, 270f, 0)
        stage.moveAtEdge(0)
        val before = stage.geometry
        stage.moveAtEdge(5_000)
        assertEquals(30f, (stage.geometry.viewX - before.viewX) * stage.geometry.scale, 0.01f)
    }

    /** SPEC-009 AC-13. */
    @Test
    fun `when the keyboard hides a part of the image, the cursor stays in sight`() {
        cursor(960, 1_000)
        stage.place(VideoPlace(Rect(80f, 0f, 960f, 200f), fitW = 960f, fitH = 540f))
        assertEquals(1f, stage.geometry.zoom)
        assertNotNull(stage.arrow(0))
        stage.place(VideoPlace(area))
        assertFalse(stage.geometry.isCut)
        assertEquals(area, stage.geometry.image)
    }

    /** SPEC-009 AC-13. */
    @Test
    fun `without a cursor in sight, what shows is the middle of what showed`() {
        cursor(960, 1_000, visible = false)
        stage.place(VideoPlace(Rect(80f, 0f, 960f, 200f), fitW = 960f, fitH = 540f))
        assertEquals(540f, stage.geometry.viewY, 0.01f)
    }

    /** SPEC-003 AC-23. */
    @Test
    fun `another stream shows whole and without the old cursor`() {
        cursor(100, 100)
        stage.zoom(3f, FramePoint(0f, 0f))
        stage.stream(1280, 1024, resizable = true)
        assertEquals(1f, stage.geometry.zoom)
        assertEquals(1280, stage.geometry.frameW)
        assertNull(stage.arrow(0))
    }

    /** SPEC-009 AC-7. */
    @Test
    fun `a pinch away from the image enlarges around the cursor, or the middle of what shows`() {
        assertEquals(FramePoint(960f, 540f), stage.pinchFocus())
        cursor(100, 200)
        assertEquals(FramePoint(100.5f, 200.5f), stage.pinchFocus())
        cursor(100, 200, visible = false)
        assertEquals(FramePoint(960f, 540f), stage.pinchFocus())
        cursor(100, 200)
        stage.zoom(4f, FramePoint(1_900f, 1_000f))
        stage.touchMovedCursor()
        val focus = stage.pinchFocus()
        assertEquals(stage.geometry.viewX, focus.x, 0.01f)
        assertEquals(stage.geometry.viewY, focus.y, 0.01f)
    }
}
