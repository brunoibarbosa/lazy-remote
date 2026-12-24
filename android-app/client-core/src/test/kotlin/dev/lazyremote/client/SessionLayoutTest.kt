package dev.lazyremote.client

import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

/** The density is 1: a dp is a pixel. */
class SessionLayoutTest {
    private val layouts = SessionLayouts(density = 1f)

    private val upright = SessionWindow(360f, 800f, bars = Edges(top = 28f, bottom = 24f), labelLine = 14f)
    private val cameraHole = Rect(8f, 168f, 24f, 24f)
    private val sideways = SessionWindow(
        800f,
        360f,
        cutouts = listOf(cameraHole),
        cutoutEdges = Edges(left = 32f),
        labelLine = 14f,
    )

    private fun portrait(
        window: SessionWindow = upright,
        frameW: Int = 1920,
        frameH: Int = 1080,
        keys: KeysBar = KeysBar.HIDDEN,
        panel: Boolean = false,
    ) = layouts.portrait(window, frameW, frameH, keys, panel)

    private fun landscape(
        window: SessionWindow = sideways,
        keys: KeysBar = KeysBar.HIDDEN,
        panel: Boolean = false,
    ) = layouts.landscape(window, keys, panel)

    private fun SessionLayout.everything(): List<Rect> =
        listOfNotNull(video.area, topBar, pad, strip, leftClick, rightClick, keys) + tools + cameraSide + otherSide

    private fun Rect.touches(other: Rect): Boolean = common(other).let { it.w > 0.01f && it.h > 0.01f }

    private fun assertApart(layout: SessionLayout, window: SessionWindow) {
        val all = layout.everything()
        val screen = window.without(window.bars.atLeast(Edges(bottom = window.keyboard)))
        for ((index, one) in all.withIndex()) {
            assertTrue(one.x >= screen.x - 0.01f && one.right <= screen.right + 0.01f, "$one leaves the window")
            assertTrue(one.y >= screen.y - 0.01f && one.bottom <= screen.bottom + 0.01f, "$one leaves the window")
            for (other in all.drop(index + 1)) assertFalse(one.touches(other), "$one is over $other")
            for (hole in window.cutouts) assertFalse(one.touches(hole), "$one is under the camera")
        }
    }

    // ---------------------------------------------------------------- portrait

    /** SPEC-009, "Modo retrato": the approved design. */
    @Test
    fun `everything in portrait is where the design has it`() {
        val layout = portrait()
        assertEquals(Rect(0f, 28f, 360f, 52f), layout.topBar)
        assertEquals(Rect(0f, 80f, 360f, 202.5f), layout.video.area)
        assertEquals(Rect(12f, 294.5f, 280f, 353.5f), layout.pad)
        assertEquals(Rect(300f, 294.5f, 48f, 353.5f), layout.strip)
        assertEquals(Rect(12f, 656f, 164f, 52f), layout.leftClick)
        assertEquals(Rect(184f, 656f, 164f, 52f), layout.rightClick)
        assertEquals(listOf(8f, 94f, 180f, 266f), layout.tools.map { it.x })
        assertTrue(layout.tools.all { it.y == 716f && it.bottom == 776f && it.w == 86f })
        assertApart(layout, upright)
    }

    /** SPEC-009 AC-3. */
    @ParameterizedTest
    @CsvSource(
        // width, height, frame, height of the video
        "360, 800, 1920, 1080, 202.5",
        "360, 800, 1920, 1200, 225",
        "360, 800, 1600, 1200, 270",
        "360, 800, 1920, 540, 202.5",
        "360, 800, 1080, 1920, 360",
        "360, 560, 1080, 1920, 252",
        "500, 560, 1920, 1080, 252",
        "360, 800, 0, 0, 202.5",
    )
    fun `the height of the video follows the image between 16 by 9 and 45 percent of the window`(
        width: Float,
        height: Float,
        frameW: Int,
        frameH: Int,
        expected: Float,
    ) {
        // Without the buttons under it, the video doesn't have to give up any space.
        val window = SessionWindow(width, height, labelLine = 0f)
        assertEquals(expected, portrait(window, frameW, frameH, KeysBar.HIDDEN).video.area.h, 0.01f)
    }

    /** SPEC-009 AC-4. */
    @Test
    fun `the buttons that click leave first and then the trackpad, which is never too low`() {
        var before = portrait()
        var stages = 0
        for (height in 800 downTo 200) {
            val window = upright.copy(height = height.toFloat())
            val layout = portrait(window)
            val pad = layout.pad
            assertEquals(pad == null, layout.strip == null)
            assertEquals(layout.leftClick == null, layout.rightClick == null)
            if (pad != null) assertTrue(pad.h >= 120f)
            if (pad == null) assertNull(layout.leftClick)
            if ((before.leftClick != null) != (layout.leftClick != null)) stages++
            if ((before.pad != null) != (pad != null)) stages++
            assertApart(layout, window)
            before = layout
        }
        assertEquals(2, stages)
        assertNull(before.pad)
    }

    /** SPEC-009 AC-4: the video gets the space that the trackpad leaves. */
    @Test
    fun `without the trackpad the video goes down to the buttons`() {
        val layout = portrait(upright.copy(height = 400f))
        assertNull(layout.pad)
        assertEquals(layout.tools.first().y, layout.video.area.bottom)
    }

    /** SPEC-009, "Modo retrato", "Teclado aberto". */
    @Test
    fun `the special keys are on top of the phone's keyboard, and the trackpad gets lower`() {
        val window = upright.copy(keyboard = 280f)
        val layout = portrait(window, keys = KeysBar.ON_KEYBOARD)
        assertEquals(Rect(0f, 464f, 360f, 56f), layout.keys)
        assertEquals(portrait().video, layout.video)
        assertEquals(456f, layout.pad?.bottom)
        assertNull(layout.leftClick)
        assertEquals(emptyList(), layout.tools)
        assertApart(layout, window)
    }

    /** SPEC-009, "Casos-limite": the phone's keyboard doesn't open. */
    @Test
    fun `the special keys by themselves are at the bottom, under the other buttons`() {
        val layout = portrait(keys = KeysBar.ALONE)
        assertEquals(776f, layout.keys?.bottom)
        assertEquals(layout.keys?.y, layout.tools.first().bottom)
        assertNotNull(layout.leftClick)
        assertTrue(layout.pad!!.h < portrait().pad!!.h)
        assertApart(layout, upright)
    }

    /** SPEC-009, "Casos-limite": the phone's keyboard doesn't open, but leaves a strip without keys. */
    @Test
    fun `nothing goes under the strip that the phone's keyboard leaves at the bottom`() {
        val window = upright.copy(keyboard = 48f)
        val layout = portrait(window, keys = KeysBar.ALONE)
        assertEquals(752f, layout.keys?.bottom)
        assertEquals(4, layout.tools.size)
        assertNotNull(layout.leftClick)
        assertApart(layout, window)
    }

    /** SPEC-009, "Casos-limite": the heights are the ones seen on a phone, and three buttons of Android under them. */
    @ParameterizedTest
    @CsvSource("48, 0, false", "144, 48, false", "248, 0, true", "296, 48, true")
    fun `only what is over the bar of Android tells the strip from the keys`(height: Float, bar: Float, hasKeys: Boolean) {
        for (density in listOf(1f, 2.75f)) {
            val bars = Edges(bottom = bar * density)
            val window = SessionWindow(bars = bars, keyboard = height * density, density = density)
            assertEquals(hasKeys, window.hasKeyboardKeys, "$density pixels in a dp")
        }
    }

    /** SPEC-009, "Estrutura e layout": beside another app there may be no bar of Android under them. */
    @Test
    fun `the names under the buttons stay away from the side of the window`() {
        val window = upright.copy(bars = Edges(top = 28f))
        assertEquals(792f, portrait(window).tools.first().bottom)
        assertEquals(800f, portrait(window, keys = KeysBar.ALONE).keys?.bottom)
        assertEquals(500f, portrait(window.copy(keyboard = 300f), keys = KeysBar.ON_KEYBOARD).keys?.bottom)
    }

    /** SPEC-009, "Painel de atalhos". */
    @Test
    fun `the panel takes the place of the trackpad and of the buttons under it`() {
        val layout = portrait(panel = true)
        val usual = portrait()
        assertEquals(Rect(12f, usual.pad!!.y, 336f, usual.leftClick!!.bottom - usual.pad!!.y), layout.shortcuts)
        assertNull(layout.pad)
        assertNull(layout.strip)
        assertNull(layout.leftClick)
        assertEquals(usual.video, layout.video)
        assertEquals(usual.tools, layout.tools)
    }

    @Test
    fun `in a window too low for the trackpad the panel goes over the video`() {
        val layout = portrait(upright.copy(height = 400f), panel = true)
        val video = layout.video.area
        val panel = layout.shortcuts!!
        assertTrue(panel.y > video.y && panel.bottom < video.bottom && panel.x > 0f && panel.right < 360f)
    }

    // ---------------------------------------------------------------- landscape

    /** SPEC-009, "Modo paisagem": the approved design. */
    @Test
    fun `everything in landscape is where the design has it`() {
        val layout = landscape()
        assertEquals(Rect(80f, 0f, 640f, 360f), layout.video.area)
        assertEquals(listOf(8f, 72f, 224f, 288f), layout.cameraSide.map { it.y })
        assertEquals(listOf(8f, 224f, 288f), layout.otherSide.map { it.y })
        assertTrue(layout.cameraSide.all { it.x == 0f && it.w == 80f && it.h == 64f })
        assertTrue(layout.otherSide.all { it.x == 720f && it.w == 80f && it.h == 64f })
        assertEquals(Rect(736f, 80f, 48f, 136f), layout.strip)
        assertTrue(layout.hasLabels)
        assertApart(layout, sideways)
    }

    /** SPEC-009 AC-5. */
    @Test
    fun `the sides change places with the camera`() {
        val turned = sideways.copy(cutouts = listOf(Rect(768f, 168f, 24f, 24f)), cutoutEdges = Edges(right = 32f))
        val layout = landscape(turned)
        assertTrue(layout.cameraSide.all { it.x == 720f })
        assertTrue(layout.otherSide.all { it.x == 0f })
        assertEquals(24f + 16f, layout.strip?.middleX)
        assertEquals(Rect(80f, 0f, 640f, 360f), layout.video.area)
        assertApart(layout, turned)
    }

    /** SPEC-009 AC-5. */
    @Test
    fun `without a camera in the screen its side is the left one`() {
        val window = sideways.copy(cutouts = emptyList(), cutoutEdges = Edges())
        assertEquals(landscape().copy(), landscape(window))
    }

    /** SPEC-009 AC-5. */
    @ParameterizedTest
    @ValueSource(floats = [0f, 10f, 40f, 90f, 150f, 210f, 260f, 300f, 336f])
    fun `no button goes under the camera, wherever it is`(y: Float) {
        for (height in listOf(24f, 60f, 160f)) {
            val hole = Rect(0f, y, 32f, minOf(height, 360f - y))
            val window = sideways.copy(cutouts = listOf(hole))
            val layout = landscape(window)
            assertApart(layout, window)
            assertEquals(4, layout.cameraSide.size)
            assertEquals(layout.cameraSide.sortedBy { it.y }, layout.cameraSide)
            assertTrue(layout.cameraSide.all { it.h >= 48f && it.w == 80f })
        }
    }

    /** SPEC-009 AC-5: a wide notch leaves no room above and below it. */
    @Test
    fun `with a wide notch the buttons go beside it`() {
        val window = sideways.copy(cutouts = listOf(Rect(0f, 100f, 30f, 160f)), cutoutEdges = Edges(left = 30f))
        val layout = landscape(window)
        assertTrue(layout.cameraSide.all { it.x == 30f })
        assertEquals(110f, layout.video.area.x)
        assertTrue(layout.hasLabels)
        assertApart(layout, window)
    }

    /** SPEC-009 AC-5. */
    @Test
    fun `with little height the names leave, then the strip gets lower and leaves`() {
        var before = landscape()
        var stripAfterLabels = 0f
        val order = mutableListOf<String>()
        for (height in 360 downTo 216) {
            val window = SessionWindow(800f, height.toFloat(), labelLine = 14f)
            val layout = landscape(window)
            if (before.hasLabels && !layout.hasLabels) {
                order += "labels"
                stripAfterLabels = layout.strip!!.h
            }
            if (before.strip != null && layout.strip == null) {
                order += "strip"
                assertEquals(96f, before.strip!!.h, 1.01f)
            }
            assertEquals(layout.hasLabels, layout.cameraSide.first().h > 48f)
            assertTrue((layout.cameraSide + layout.otherSide).all { it.h >= 48f })
            assertEquals(Rect(80f, 0f, 640f, height.toFloat()), layout.video.area)
            assertApart(layout, window)
            before = layout
        }
        assertEquals(listOf("labels", "strip"), order)
        assertTrue(stripAfterLabels > 136f)
    }

    /** SPEC-009 AC-5. */
    @Test
    fun `with large letters the names leave the sides`() {
        assertTrue(landscape(sideways.copy(labelLine = 14f)).hasLabels)
        assertFalse(landscape(sideways.copy(labelLine = 20f)).hasLabels)
    }

    /** SPEC-009 AC-13. */
    @Test
    fun `with the keyboard open the image keeps its size and its place`() {
        val typing = sideways.copy(keyboard = 180f, bars = Edges(bottom = 24f))
        val layout = landscape(typing, KeysBar.ON_KEYBOARD)
        assertEquals(Rect(0f, 124f, 800f, 56f), layout.keys)
        assertEquals(Rect(0f, 0f, 800f, 124f), layout.video.area)
        assertEquals(emptyList(), layout.cameraSide + layout.otherSide)
        assertNull(layout.strip)

        val before = VideoGeometry(landscape().video, 1920, 1080)
        val after = before.movedTo(layout.video)
        assertEquals(before.scale, after.scale)
        assertEquals(before.image.x, after.image.x)
        assertEquals(before.image, after.movedTo(before.place).image)

        // An image that can't be resized fits whole in what is left.
        val fixed = VideoGeometry(layout.video, 1920, 1080, resizable = false)
        assertEquals(124f, fixed.visible.h, 0.01f)
        assertFalse(fixed.isCut)
    }

    /** SPEC-009 AC-13 and AC-5: enlarged, the image takes the whole width, but not the part of the camera. */
    @Test
    fun `with the keyboard open the camera only takes its part from the rows it is in`() {
        val corner = sideways.copy(cutouts = listOf(Rect(0f, 10f, 32f, 24f)), keyboard = 180f)
        assertEquals(32f, landscape(corner, KeysBar.ON_KEYBOARD).video.area.x)
        val turned = corner.copy(cutouts = listOf(Rect(768f, 10f, 32f, 24f)), cutoutEdges = Edges(right = 32f))
        assertEquals(768f, landscape(turned, KeysBar.ON_KEYBOARD).video.area.right)
    }

    /** SPEC-009 AC-6: the bar of Android comes back with the keyboard. */
    @Test
    fun `nothing goes under the bar that Android shows with its keyboard`() {
        val beside = sideways.copy(keyboard = 180f, bars = Edges(right = 48f))
        val layout = landscape(beside, KeysBar.ON_KEYBOARD)
        assertEquals(752f, layout.keys?.right)
        assertEquals(752f, layout.video.area.right)
        assertEquals(landscape().video.fitW, layout.video.fitW)
        assertEquals(landscape().video.middleX, layout.video.middleX)
    }

    /** SPEC-009, "Casos-limite": the phone's keyboard doesn't open. */
    @Test
    fun `the special keys by themselves stay between the sides, and the whole image fits above them`() {
        val layout = landscape(keys = KeysBar.ALONE)
        assertEquals(Rect(80f, 304f, 640f, 56f), layout.keys)
        assertEquals(VideoPlace(Rect(80f, 0f, 640f, 304f)), layout.video)
        assertEquals(landscape().cameraSide, layout.cameraSide)
        assertApart(layout, sideways)
    }

    /** SPEC-009, "Casos-limite": the phone's keyboard doesn't open, but leaves a strip without keys. */
    @ParameterizedTest
    @CsvSource("0, 0", "24, 0", "0, 48")
    fun `the sides stay above the strip that the phone's keyboard leaves at the bottom`(under: Float, beside: Float) {
        val window = sideways.copy(keyboard = 48f, bars = Edges(right = beside, bottom = under))
        val layout = landscape(window, KeysBar.ALONE)
        assertEquals(312f, layout.keys?.bottom)
        assertEquals(256f, layout.video.area.h)
        assertEquals(listOf(4, 3), listOf(layout.cameraSide.size, layout.otherSide.size))
        assertApart(layout, window)
    }

    /** SPEC-009, "Painel de atalhos". */
    @Test
    fun `the panel opens over the video, next to its button`() {
        assertEquals(Rect(88f, 8f, 608f, 344f), landscape(panel = true).shortcuts)
        val turned = sideways.copy(cutouts = listOf(Rect(768f, 168f, 24f, 24f)), cutoutEdges = Edges(right = 32f))
        assertEquals(712f, landscape(turned, panel = true).shortcuts?.right)
        assertNull(landscape().shortcuts)
        assertEquals(landscape().video, landscape(panel = true).video)
    }

    // ---------------------------------------------------------------- immersive

    /** SPEC-008 AC-4. */
    @ParameterizedTest
    @CsvSource(
        // the frame and the image on a screen of 800x360 with a camera that reaches 32 pixels from the left
        "1920, 1080, 80, 640",
        "1920, 1200, 112, 576",
        "2560, 1080, 32, 768",
        "3840, 1080, 32, 768",
        "1080, 1920, 298.75, 202.5",
    )
    fun `the image is in the middle of the whole screen, out of the camera`(
        frameW: Int,
        frameH: Int,
        x: Float,
        width: Float,
    ) {
        val image = VideoGeometry(layouts.immersive(sideways).video, frameW, frameH).image
        assertEquals(x, image.x, 0.01f)
        assertEquals(width, image.w, 0.01f)
        assertTrue(abs(image.middleY - 180f) < 0.01f)
    }

    /** SPEC-009, "Avisos". */
    @Test
    fun `what goes over the image has its middle in the middle of the image`() {
        val video = layouts.immersive(sideways).video
        assertEquals(Rect(32f, 0f, 768f, 360f), video.area)
        assertEquals(Rect(32f, 0f, 736f, 360f), video.centred)
        val mirrored = sideways.copy(cutouts = listOf(cameraHole.copy(x = 768f)), cutoutEdges = Edges(right = 32f))
        assertEquals(Rect(32f, 0f, 736f, 360f), layouts.immersive(mirrored).video.centred)
        assertEquals(landscape().video.area, landscape().video.centred)
        assertEquals(portrait().video.area, portrait().video.centred)
    }

    /** SPEC-008 AC-4: enlarged too. */
    @Test
    fun `an enlarged image doesn't go under the camera`() {
        val video = VideoGeometry(layouts.immersive(sideways).video, 1920, 1080).zoomed(4f, FramePoint(0f, 0f))
        assertEquals(32f, video.visible.x)
        assertEquals(800f, video.visible.right)
    }

    /** SPEC-008, "Casos-limite": the screen is split and Android's bars may stay. */
    @Test
    fun `the image stays out of the bars that Android keeps`() {
        val window = sideways.copy(isShared = true, bars = Edges(top = 28f), cutouts = emptyList())
        assertEquals(28f, layouts.immersive(window).video.area.y)
        assertEquals(28f, landscape(window).video.area.y)
        assertEquals(36f, landscape(window).cameraSide.first().y)
    }

    // ---------------------------------------------------------------- the sides of the screen

    /** SPEC-009 AC-25. */
    @Test
    fun `the trackpad comes first in what Android leaves to the session at the sides`() {
        val whole = portrait()
        assertEquals(listOf(Rect(0f, 448f, 360f, 200f)), whole.reserved(200f, whole.video.area))

        val typing = portrait(upright.copy(keyboard = 300f), keys = KeysBar.ON_KEYBOARD)
        val pad = typing.pad!!
        assertTrue(pad.h < 200f)
        val rest = 200f - pad.h
        assertEquals(
            listOf(Rect(0f, pad.y, 360f, pad.h), Rect(0f, 282.5f - rest, 360f, rest)),
            typing.reserved(200f, typing.video.area),
        )

        val panel = portrait(panel = true)
        assertEquals(listOf(Rect(0f, 82.5f, 360f, 200f)), panel.reserved(200f, panel.video.area))
    }

    /** SPEC-009 AC-25 and SPEC-008 AC-13. */
    @Test
    fun `in landscape only the video over the keyboard needs the sides`() {
        val typing = landscape(sideways.copy(keyboard = 180f), KeysBar.ON_KEYBOARD)
        assertEquals(listOf(typing.video.area), typing.reserved(200f, typing.video.area))
        for (layout in listOf(landscape(), landscape(keys = KeysBar.ALONE), layouts.immersive(sideways))) {
            assertEquals(emptyList(), layout.reserved(200f, layout.video.area))
        }
    }

    /** SPEC-009, "Modos de tela". */
    @Test
    fun `a square window is in landscape`() {
        assertEquals(Orientation.LANDSCAPE, SessionWindow(500f, 500f).orientation)
        assertEquals(Orientation.PORTRAIT, SessionWindow(499f, 500f).orientation)
        assertEquals(Orientation.LANDSCAPE, SessionWindow(501f, 500f).orientation)
    }
}
